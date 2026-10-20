#!/usr/bin/env bash
# ============================================================
# EduMerge 生产部署脚本
#
# 由 GitHub Actions 调用，也可在服务器上手工执行：
#   DEPLOY_PATH=/opt/edumerge \
#   REGISTRY=... BACKEND_IMAGE=... FRONTEND_IMAGE=... \
#   ACR_USERNAME=... ACR_PASSWORD=... \
#   bash scripts/deploy_prod.sh
#
# 设计原则（Week 1 运维加固）：
#   1. 先备份数据库，备份失败不部署；
#   2. 先核对迁移状态，缺失迁移不部署；
#   3. 镜像拉取失败不再 `|| true` 吞掉；
#   4. 启动后做后端 + 前端健康检查，失败自动回滚上一版；
#   5. 保留 `:previous` 镜像，回滚不依赖重新构建。
#
# 可选逃生开关（仅限人工应急，CI 不设置）：
#   SKIP_DB_BACKUP=1        跳过数据库备份
#   SKIP_MIGRATION_CHECK=1  跳过迁移状态检查
#   SKIP_COMPOSE_SYNC=1     沿用服务器现有 compose（不推荐）
#   ALLOW_JWT_ROTATION=1    允许更换 JWT 密钥（会导致所有用户登出）
# ============================================================
set -Eeuo pipefail
# 临时/备份文件（含数据库备份）仅属主可读写
umask 077

DEPLOY_PATH="${DEPLOY_PATH:-/opt/edumerge}"
REGISTRY="${REGISTRY:?REGISTRY 未设置}"
BACKEND_IMAGE="${BACKEND_IMAGE:?BACKEND_IMAGE 未设置}"
FRONTEND_IMAGE="${FRONTEND_IMAGE:?FRONTEND_IMAGE 未设置}"
ACR_USERNAME="${ACR_USERNAME:-aliyun3964827101}"
ACR_PASSWORD="${ACR_PASSWORD:?ACR_PASSWORD 未设置}"

MIGRATION_DIR="${MIGRATION_DIR:-/tmp/edumerge-deploy/backend/src/main/resources/db}"
MIGRATION_CHECK_SCRIPT="${MIGRATION_CHECK_SCRIPT:-/tmp/edumerge-deploy/scripts/check_migration_status.sh}"
# backend 配置了 server.servlet.context-path=/api，actuator 也在 /api 下
HEALTH_URL="${HEALTH_URL:-http://127.0.0.1:8085/api/actuator/health}"
FRONTEND_URL="${FRONTEND_URL:-http://127.0.0.1:3000/login}"
BACKUP_DIR="${BACKUP_DIR:-$DEPLOY_PATH/backups}"
BACKUP_KEEP_DAYS="${BACKUP_KEEP_DAYS:-7}"
HEALTH_RETRIES="${HEALTH_RETRIES:-60}"
HEALTH_INTERVAL="${HEALTH_INTERVAL:-3}"

# scp-action 的目录保留策略可能随版本变化：默认路径找不到时自动探测一次
if [ ! -f "$MIGRATION_CHECK_SCRIPT" ]; then
    DETECTED="$(find /tmp/edumerge-deploy -type f -name check_migration_status.sh 2>/dev/null | head -1 || true)"
    if [ -n "$DETECTED" ]; then MIGRATION_CHECK_SCRIPT="$DETECTED"; fi
fi
if [ ! -d "$MIGRATION_DIR" ]; then
    DETECTED="$(find /tmp/edumerge-deploy -type d -name db 2>/dev/null | head -1 || true)"
    if [ -n "$DETECTED" ]; then MIGRATION_DIR="$DETECTED"; fi
fi

BACKEND_PREV_SAVED=0
FRONTEND_PREV_SAVED=0
DEPLOY_STARTED=0
COMPOSE_BACKUP=""

log() { printf '\n[%s] %s\n' "$(date '+%F %T')" "$*"; }
fail() { printf '\nERROR: %s\n' "$*" >&2; exit 1; }

rollback() {
    local exit_code="${1:-1}"
    trap - ERR
    set +e

    # compose 模板若已替换，无论是否已启动都先还原，避免留下未验证的配置
    if [ -n "$COMPOSE_BACKUP" ] && [ -f "$COMPOSE_BACKUP" ]; then
        cp -p "$COMPOSE_BACKUP" "$DEPLOY_PATH/$COMPOSE_FILE"
        echo "已还原部署配置: $COMPOSE_BACKUP"
    fi

    if [ "$DEPLOY_STARTED" -ne 1 ]; then
        echo "部署未进入启动阶段，无需回滚（exit=$exit_code）"
        exit "$exit_code"
    fi

    echo "!!! 部署失败（exit=$exit_code），开始回滚到上一版"
    if [ "$BACKEND_PREV_SAVED" -eq 1 ]; then
        docker tag "${BACKEND_IMAGE}:previous" "${BACKEND_IMAGE}:latest"
    else
        echo "WARN: 没有上一版后端镜像，无法回滚后端"
    fi
    if [ "$FRONTEND_PREV_SAVED" -eq 1 ]; then
        docker tag "${FRONTEND_IMAGE}:previous" "${FRONTEND_IMAGE}:latest"
    else
        echo "WARN: 没有上一版前端镜像，无法回滚前端"
    fi

    "${COMPOSE[@]}" up -d --remove-orphans backend frontend || true
    "${COMPOSE[@]}" ps || true
    docker logs edumerge-backend --tail 50 2>/dev/null || true
    docker logs edumerge-frontend --tail 50 2>/dev/null || true
    exit "$exit_code"
}
trap 'rollback $?' ERR

# ---------- 0. 预检 ----------
[ -d "$DEPLOY_PATH" ] || fail "部署目录不存在: $DEPLOY_PATH"
cd "$DEPLOY_PATH"
[ -f .env ] || fail ".env 不存在: $DEPLOY_PATH/.env"
command -v docker >/dev/null || fail "docker 未安装"
docker compose version >/dev/null 2>&1 || fail "docker compose v2 不可用"
command -v curl >/dev/null || fail "curl 未安装（健康检查依赖）"

if [ -n "${COMPOSE_FILE:-}" ]; then
    :
elif [ -f docker-compose.prod.yml ]; then
    COMPOSE_FILE=docker-compose.prod.yml
elif [ -f docker-compose.yml ]; then
    COMPOSE_FILE=docker-compose.yml
else
    fail "未找到 docker-compose.prod.yml 或 docker-compose.yml"
fi
[ -f "$COMPOSE_FILE" ] || fail "Compose 文件不存在: $COMPOSE_FILE"
COMPOSE=(docker compose -f "$COMPOSE_FILE")
log "部署目录: $DEPLOY_PATH"
log "Compose:  $COMPOSE_FILE"

# 仓库中的 compose 是唯一事实源：服务器实际文件为 docker-compose.yml，
# 不再依赖手工维护（历史多次因两边漂移导致环境变量静默不生效）。
# 替换前先备份并校验；配置不合法立即中止且不触碰容器。
REPO_COMPOSE="$(find /tmp/edumerge-deploy -maxdepth 2 -type f -name docker-compose.prod.yml 2>/dev/null | head -1 || true)"
if [ -n "$REPO_COMPOSE" ] && [ -f "$REPO_COMPOSE" ]; then
    if [ "${SKIP_COMPOSE_SYNC:-0}" = "1" ]; then
        echo "WARN: SKIP_COMPOSE_SYNC=1，沿用服务器现有 compose"
    elif cmp -s "$REPO_COMPOSE" "$COMPOSE_FILE"; then
        log "Compose 与仓库模板一致，跳过替换"
    else
        COMPOSE_BACKUP="$DEPLOY_PATH/$COMPOSE_FILE.bak-$(date +%Y%m%d%H%M%S)"
        cp -p "$COMPOSE_FILE" "$COMPOSE_BACKUP"
        cp "$REPO_COMPOSE" "$COMPOSE_FILE"
        if ! "${COMPOSE[@]}" config -q; then
            cp -p "$COMPOSE_BACKUP" "$COMPOSE_FILE"
            COMPOSE_BACKUP=""
            fail "仓库 compose 模板解析失败（已还原服务器原文件），部署中止"
        fi
        log "已同步 compose 模板（备份: $COMPOSE_BACKUP）"
    fi
else
    echo "WARN: 部署包内未找到 docker-compose.prod.yml，沿用服务器现有 compose"
fi

# JWT_SECRET 一致性保护：compose 解析值与运行中容器不一致时，重建容器会换密钥，所有用户被登出。
# 注意：compose 的 ${JWT_SECRET} 可能来自 .env，也可能来自 shell 环境（/root/.bashrc），必须看解析后的值。
RUNNING_JWT="$(docker inspect edumerge-backend -f '{{range .Config.Env}}{{println .}}{{end}}' 2>/dev/null | sed -n 's/^JWT_SECRET=//p' | head -1)"
EFFECTIVE_JWT="$("${COMPOSE[@]}" config 2>/dev/null | sed -n 's/^[[:space:]]*JWT_SECRET:[[:space:]]*//p' | head -1 | tr -d '"')"
if [ -n "$RUNNING_JWT" ] && [ -n "$EFFECTIVE_JWT" ] && [ "$RUNNING_JWT" != "$EFFECTIVE_JWT" ]; then
    echo "ERROR: JWT_SECRET 不一致：compose 解析值与运行中容器不同。" >&2
    echo "       继续部署会更换签名密钥，所有用户被登出。" >&2
    echo "       先把 .env / shell 环境与运行中容器对齐；确认要轮换时设置 ALLOW_JWT_ROTATION=1。" >&2
    [ "${ALLOW_JWT_ROTATION:-0}" = "1" ] || exit 1
    echo "WARN: ALLOW_JWT_ROTATION=1，允许本次轮换。"
fi

read_env() {
    local key="$1" default="${2:-}" value
    value="$(sed -n "s/^${key}=//p" .env | head -1 | tr -d '\r')"
    printf '%s' "${value:-$default}"
}

MYSQL_HOST="$(read_env MYSQL_HOST 127.0.0.1)"
MYSQL_PORT="$(read_env MYSQL_PORT 3306)"
MYSQL_USER="$(read_env MYSQL_USER edumerge)"
MYSQL_DATABASE="$(read_env MYSQL_DATABASE edumerge)"
MYSQL_PASSWORD="$(read_env MYSQL_PASSWORD)"
[ -n "$MYSQL_PASSWORD" ] || fail ".env 缺少 MYSQL_PASSWORD"

# ---------- 1. 数据库备份 ----------
if [ "${SKIP_DB_BACKUP:-0}" = "1" ]; then
    echo "WARN: SKIP_DB_BACKUP=1，跳过数据库备份"
else
    command -v mysqldump >/dev/null || fail "mysqldump 未安装，拒绝无备份部署"
    mkdir -p "$BACKUP_DIR"
    FREE_KB="$(df -Pk "$BACKUP_DIR" | awk 'NR==2 {print $4}')"
    [ "${FREE_KB:-0}" -ge 524288 ] || fail "备份目录剩余空间不足 512MB: $BACKUP_DIR"

    BACKUP_FILE="$BACKUP_DIR/edumerge-$(date +%Y%m%d-%H%M%S).sql.gz"
    log "备份数据库到 $BACKUP_FILE"
    if ! MYSQL_PWD="$MYSQL_PASSWORD" mysqldump \
        -h "$MYSQL_HOST" -P "$MYSQL_PORT" -u "$MYSQL_USER" \
        --single-transaction --quick --no-tablespaces "$MYSQL_DATABASE" \
        | gzip > "$BACKUP_FILE"; then
        rm -f "$BACKUP_FILE"
        fail "数据库备份失败，部署中止"
    fi
    if ! gzip -t "$BACKUP_FILE"; then
        rm -f "$BACKUP_FILE"
        fail "备份文件校验失败: $BACKUP_FILE"
    fi
    if [ ! -s "$BACKUP_FILE" ]; then
        rm -f "$BACKUP_FILE"
        fail "备份文件为空: $BACKUP_FILE"
    fi
    find "$BACKUP_DIR" -name 'edumerge-*.sql.gz' -type f -mtime +"$BACKUP_KEEP_DAYS" -delete
    log "备份完成: $(du -h "$BACKUP_FILE" | cut -f1)"
fi

# ---------- 2. 迁移门禁 ----------
if [ "${SKIP_MIGRATION_CHECK:-0}" = "1" ]; then
    echo "WARN: SKIP_MIGRATION_CHECK=1，跳过迁移检查"
else
    [ -f "$MIGRATION_CHECK_SCRIPT" ] || fail "迁移检查脚本不存在: $MIGRATION_CHECK_SCRIPT"
    [ -d "$MIGRATION_DIR" ] || fail "迁移目录不存在: $MIGRATION_DIR"
    log "检查数据库迁移状态"
    MYSQL_HOST="$MYSQL_HOST" MYSQL_PORT="$MYSQL_PORT" \
    MYSQL_USER="$MYSQL_USER" MYSQL_DATABASE="$MYSQL_DATABASE" MYSQL_PWD="$MYSQL_PASSWORD" \
    ENV_FILE="$DEPLOY_PATH/.env" MIGRATION_DIR="$MIGRATION_DIR" \
        bash "$MIGRATION_CHECK_SCRIPT" || fail "数据库迁移未同步，部署中止（先手工执行缺失 SQL）"
fi

# ---------- 3. 保留上一版镜像 ----------
if docker image inspect "${BACKEND_IMAGE}:latest" >/dev/null 2>&1; then
    docker tag "${BACKEND_IMAGE}:latest" "${BACKEND_IMAGE}:previous"
    BACKEND_PREV_SAVED=1
    log "已保留上一版后端镜像: ${BACKEND_IMAGE}:previous"
fi
if docker image inspect "${FRONTEND_IMAGE}:latest" >/dev/null 2>&1; then
    docker tag "${FRONTEND_IMAGE}:latest" "${FRONTEND_IMAGE}:previous"
    FRONTEND_PREV_SAVED=1
    log "已保留上一版前端镜像: ${FRONTEND_IMAGE}:previous"
fi

# ---------- 4. 登录并拉取 ----------
log "登录 ACR: $REGISTRY"
echo "$ACR_PASSWORD" | docker login "$REGISTRY" --username "$ACR_USERNAME" --password-stdin

log "拉取镜像（失败即中止，不再 || true）"
"${COMPOSE[@]}" pull backend frontend

# ---------- 5. 启动 ----------
log "启动新版本"
systemctl stop edumerge-backend 2>/dev/null || true
DEPLOY_STARTED=1
"${COMPOSE[@]}" up -d --remove-orphans backend frontend

# ---------- 6. 健康检查 ----------
log "等待后端健康检查: $HEALTH_URL"
BACKEND_OK=0
for _ in $(seq 1 "$HEALTH_RETRIES"); do
    if curl -fsS "$HEALTH_URL" 2>/dev/null | grep -q '"status":"UP"'; then
        BACKEND_OK=1
        break
    fi
    sleep "$HEALTH_INTERVAL"
done
if [ "$BACKEND_OK" -ne 1 ]; then
    echo "ERROR: 后端健康检查未通过（$((HEALTH_RETRIES * HEALTH_INTERVAL))s）" >&2
    rollback 1
fi

log "等待前端健康检查: $FRONTEND_URL"
FRONTEND_OK=0
for _ in $(seq 1 30); do
    if curl -fsS -o /dev/null "$FRONTEND_URL" 2>/dev/null; then
        FRONTEND_OK=1
        break
    fi
    sleep 2
done
if [ "$FRONTEND_OK" -ne 1 ]; then
    echo "ERROR: 前端健康检查未通过（60s）" >&2
    rollback 1
fi

# ---------- 7. 收尾 ----------
log "部署成功"
"${COMPOSE[@]}" ps || true
docker image prune -f >/dev/null 2>&1 || true
