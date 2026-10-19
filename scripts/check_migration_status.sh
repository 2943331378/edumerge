#!/usr/bin/env bash
# ============================================================
# EduMerge 迁移状态自动核对脚本
#
# 作用
#   解析 migration_*.sql 中的 DDL（CREATE TABLE / ADD COLUMN /
#   ADD INDEX|KEY），逐项查询 information_schema，核对是否已落到
#   目标数据库。部署流程不会自动执行迁移，本脚本用来一眼看出
#   「哪些还没同步」。
#
# 用法
#   本地仓库内（连本地库）：
#       MYSQL_HOST=127.0.0.1 MYSQL_USER=root MYSQL_PWD=xxx \
#       bash scripts/check_migration_status.sh
#
#   服务器上（自动读 /opt/edumerge/.env 取密码，自动从运行容器
#   提取 migration 作为基线，无需源码目录）：
#       bash check_migration_status.sh --from-image
#
#   选项
#       --from-image   从运行中的容器提取 migration 文件作基线
#       -v             显示每一项明细
#       CONTAINER=xxx  指定容器名（默认 edumerge-backend）
#       MIGRATION_DIR=xxx  指定迁移目录（默认仓库内 db 目录）
#       ENV_FILE=xxx   指定读取密码的 .env（默认 /opt/edumerge/.env）
#
# 退出码
#   0 = 全部已应用   1 = 存在缺失   2 = 环境或连接错误
# ============================================================
set -uo pipefail

MIGRATION_DIR="${MIGRATION_DIR:-backend/src/main/resources/db}"
ENV_FILE="${ENV_FILE:-/opt/edumerge/.env}"
CONTAINER="${CONTAINER:-edumerge-backend}"
VERBOSE=0
FROM_IMAGE=0

for arg in "$@"; do
    case "$arg" in
        -v|--verbose) VERBOSE=1 ;;
        --from-image) FROM_IMAGE=1 ;;
        -h|--help) sed -n '2,32p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        *) echo "未知参数: $arg（用 --help 查看用法）" >&2; exit 2 ;;
    esac
done

# 未显式提供密码时，尝试从部署目录的 .env 读取
if [ -z "${MYSQL_PWD:-}" ] && [ -f "$ENV_FILE" ]; then
    MYSQL_PWD="$(sed -n 's/^MYSQL_PASSWORD=\(.*\)$/\1/p' "$ENV_FILE" | head -1)"
fi
MYSQL_HOST="${MYSQL_HOST:-127.0.0.1}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_USER="${MYSQL_USER:-edumerge}"
MYSQL_DATABASE="${MYSQL_DATABASE:-edumerge}"
export MYSQL_PWD   # 走环境变量，避免密码出现在命令行/进程列表

MYSQL_CMD=(mysql -h "$MYSQL_HOST" -P "$MYSQL_PORT" -u "$MYSQL_USER" -N -B "$MYSQL_DATABASE")
if ! "${MYSQL_CMD[@]}" -e "SELECT 1" >/dev/null 2>&1; then
    echo "ERROR: 无法连接数据库 ${MYSQL_USER}@${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE}" >&2
    exit 2
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK" 2>/dev/null || true' EXIT
CHECKS="$WORK/checks.tsv"
EXISTING="$WORK/existing.txt"
RESULT="$WORK/result.tsv"

# ---------- 0. 可选的：从运行中的容器提取 migration 作为基线 ----------
if [ "$FROM_IMAGE" -eq 1 ]; then
    if ! command -v docker >/dev/null 2>&1; then
        echo "ERROR: --from-image 需要 docker 环境" >&2
        exit 2
    fi
    if ! docker inspect "$CONTAINER" >/dev/null 2>&1; then
        echo "ERROR: 容器不存在或未运行: $CONTAINER" >&2
        exit 2
    fi
    mkdir -p "$WORK/db"
    docker exec "$CONTAINER" sh -c \
        'cd /tmp && rm -rf dbx && mkdir -p dbx && cd dbx && unzip -q -o /app/app.jar "BOOT-INF/classes/db/*"' \
        >/dev/null 2>&1
    docker cp "$CONTAINER:/tmp/dbx/BOOT-INF/classes/db/." "$WORK/db/" >/dev/null 2>&1
    MIGRATION_DIR="$WORK/db"
    echo "基线来源: 容器 $CONTAINER 内的 /app/app.jar（与当前部署版本一致）"
fi

if [ ! -d "$MIGRATION_DIR" ]; then
    echo "ERROR: 迁移目录不存在: $MIGRATION_DIR（可用 MIGRATION_DIR= 指定）" >&2
    exit 2
fi

# ---------- 1. 解析 migration，提取检查点 ----------
for f in "$MIGRATION_DIR"/migration_*.sql; do
    [ -f "$f" ] || continue
    base="$(basename "$f")"
    awk -v file="$base" '
        {
            line = $0
            sub(/^[ \t]+/, "", line)
            if (line ~ /^--/) next          # 跳过整行注释
            sub(/--.*$/, "", line)          # 去掉行内注释（避免注释里的 ALTER 误匹配）
            if (line ~ /^[ \t]*$/) next

            if (match(line, /CREATE TABLE[ ]+(IF NOT EXISTS[ ]+)?`?[A-Za-z_][A-Za-z0-9_]*`?/)) {
                s = substr(line, RSTART, RLENGTH)
                gsub(/CREATE TABLE[ ]+/, "", s); gsub(/IF NOT EXISTS[ ]+/, "", s); gsub(/`/, "", s)
                print file "\tTABLE\t" s
            }
            # ALTER TABLE 与 ADD COLUMN 可能分行，也可能同行（含 PREPARE 动态 SQL 字符串里）
            if (match(line, /ALTER TABLE[ ]+`?[A-Za-z_][A-Za-z0-9_]*`?/)) {
                s = substr(line, RSTART, RLENGTH)
                gsub(/ALTER TABLE[ ]+/, "", s); gsub(/`/, "", s)
                cur = s
            }
            if (match(line, /ADD COLUMN[ ]+`?[A-Za-z_][A-Za-z0-9_]*`?/)) {
                s = substr(line, RSTART, RLENGTH)
                gsub(/ADD COLUMN[ ]+/, "", s); gsub(/`/, "", s)
                if (cur != "") print file "\tCOLUMN\t" cur "." s
            }
            if (match(line, /ADD[ ]+(UNIQUE[ ]+)?(KEY|INDEX)[ ]+`?[A-Za-z_][A-Za-z0-9_]*`?/)) {
                s = substr(line, RSTART, RLENGTH)
                gsub(/ADD[ ]+/, "", s); gsub(/UNIQUE[ ]+/, "", s)
                gsub(/KEY[ ]+/, "", s); gsub(/INDEX[ ]+/, "", s); gsub(/`/, "", s)
                if (cur != "") print file "\tINDEX\t" cur "." s
            }
            # 外键：025 这类“补约束”迁移
            if (match(line, /ADD[ ]+CONSTRAINT[ ]+`?[A-Za-z_][A-Za-z0-9_]*`?/)) {
                s = substr(line, RSTART, RLENGTH)
                gsub(/ADD[ ]+CONSTRAINT[ ]+/, "", s); gsub(/`/, "", s)
                if (cur != "") print file "\tFK\t" cur "." s
            }
            # DROP COLUMN：预期结果是“列不存在”，与正向检查相反，单独用 DROP 类型
            if (match(line, /DROP[ ]+COLUMN[ ]+`?[A-Za-z_][A-Za-z0-9_]*`?/)) {
                s = substr(line, RSTART, RLENGTH)
                gsub(/DROP[ ]+COLUMN[ ]+/, "", s); gsub(/`/, "", s)
                if (cur != "") print file "\tDROP\t" cur "." s
            }
        }
    ' "$f" >> "$CHECKS" 2>/dev/null
done

if [ ! -s "$CHECKS" ]; then
    echo "ERROR: 未从 $MIGRATION_DIR 解析出任何检查点" >&2
    exit 2
fi

# ---------- 2. 一次性拉取库中现有对象 ----------
"${MYSQL_CMD[@]}" -e "
    SELECT CONCAT('TABLE|', TABLE_NAME) FROM information_schema.TABLES
     WHERE TABLE_SCHEMA='${MYSQL_DATABASE}';
    SELECT CONCAT('COLUMN|', TABLE_NAME, '.', COLUMN_NAME) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA='${MYSQL_DATABASE}';
    SELECT CONCAT('INDEX|', TABLE_NAME, '.', INDEX_NAME) FROM information_schema.STATISTICS
     WHERE TABLE_SCHEMA='${MYSQL_DATABASE}' GROUP BY TABLE_NAME, INDEX_NAME;
    SELECT CONCAT('FK|', TABLE_NAME, '.', CONSTRAINT_NAME) FROM information_schema.TABLE_CONSTRAINTS
     WHERE TABLE_SCHEMA='${MYSQL_DATABASE}' AND CONSTRAINT_TYPE='FOREIGN KEY';
" 2>/dev/null | sort -u > "$EXISTING"

# ---------- 3. 逐项比对 ----------
TOTAL=0; MISSING=0
while IFS=$'\t' read -r file type obj; do
    [ -n "${obj:-}" ] || continue
    TOTAL=$((TOTAL + 1))
    if [ "$type" = "DROP" ]; then
        # DROP COLUMN 的预期是列不存在；仍存在 = 未应用
        if grep -qxF "COLUMN|$obj" "$EXISTING"; then
            printf '%s\t%s\t%s\t%s\n' "$file" "$type" "$obj" "MISSING" >> "$RESULT"
            MISSING=$((MISSING + 1))
        else
            printf '%s\t%s\t%s\t%s\n' "$file" "$type" "$obj" "OK" >> "$RESULT"
        fi
    else
        key="${type}|${obj}"
        if grep -qxF "$key" "$EXISTING"; then
            printf '%s\t%s\t%s\t%s\n' "$file" "$type" "$obj" "OK" >> "$RESULT"
        else
            printf '%s\t%s\t%s\t%s\n' "$file" "$type" "$obj" "MISSING" >> "$RESULT"
            MISSING=$((MISSING + 1))
        fi
    fi
done < "$CHECKS"

# ---------- 4. 输出报告 ----------
echo "============================================================"
echo " EduMerge 迁移状态核对"
echo " 数据库:   ${MYSQL_USER}@${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DATABASE}"
echo " 迁移目录: ${MIGRATION_DIR}"
echo "============================================================"
printf '%-38s %6s %6s %6s  %s\n' "迁移文件" "检查项" "已应用" "待应用" "状态"
printf '%-38s %6s %6s %6s  %s\n' "--------------------------------------" "------" "------" "------" "------"

awk -F'\t' '
    { t[$1]++; if ($4 == "MISSING") m[$1]++ }
    END { for (f in t) printf "%s\t%d\t%d\n", f, t[f], m[f] + 0 }
' "$RESULT" | sort | awk -F'\t' '{
    status = ($3 == 0) ? "OK" : "待应用 " $3 " 项"
    printf "%-38s %6d %6d %6d  %s\n", $1, $2, $2 - $3, $3, status
}'

echo "------------------------------------------------------------"
if [ "$MISSING" -eq 0 ]; then
    echo "结果: 全部 $TOTAL 个检查项均符合预期，迁移状态一致。"
else
    echo "结果: 共 $TOTAL 个检查项，其中 $MISSING 个未应用/不符合预期，需要同步迁移。"
    echo "以下为待应用明细："
    awk -F'\t' '$4 == "MISSING" { printf "  [%s] %-6s %s\n", $1, $2, $3 }' "$RESULT"
fi

if [ "$VERBOSE" -eq 1 ]; then
    echo ""
    echo "全部明细："
    awk -F'\t' '{ printf "  %-6s %-38s %s\n", $4, $1, $3 }' "$RESULT"
fi

[ "$MISSING" -eq 0 ] && exit 0 || exit 1
