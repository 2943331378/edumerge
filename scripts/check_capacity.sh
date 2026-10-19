#!/usr/bin/env bash
# ============================================================
# EduMerge 生产容量巡检
#
# 用法：
#   bash scripts/check_capacity.sh
#   DEPLOY_PATH=/opt/edumerge bash scripts/check_capacity.sh
#
# 说明：
#   - 只读巡检，不改配置、不重启服务；
#   - 面向 2GB 单机（MySQL/Redis/RabbitMQ/Milvus/Nginx + backend/frontend）；
#   - 退出码 1 表示存在 FAIL 项，需要先处理再发版。
# ============================================================
set -uo pipefail

DEPLOY_PATH="${DEPLOY_PATH:-/opt/edumerge}"
MIN_AVAILABLE_MB="${MIN_AVAILABLE_MB:-300}"
WARN_AVAILABLE_MB="${WARN_AVAILABLE_MB:-500}"
MAX_DISK_PCT="${MAX_DISK_PCT:-85}"
WARN_DISK_PCT="${WARN_DISK_PCT:-75}"

FAIL_COUNT=0
WARN_COUNT=0

ok()   { printf '  [OK]   %s\n' "$*"; }
warn() { printf '  [WARN] %s\n' "$*"; WARN_COUNT=$((WARN_COUNT + 1)); }
fail() { printf '  [FAIL] %s\n' "$*"; FAIL_COUNT=$((FAIL_COUNT + 1)); }
section() { printf '\n=== %s ===\n' "$*"; }

section "主机"
printf '  时间: %s\n' "$(date '+%F %T %Z')"
printf '  主机: %s\n' "$(hostname 2>/dev/null || echo unknown)"
printf '  内核: %s\n' "$(uname -sr 2>/dev/null || echo unknown)"
printf '  CPU:  %s 核\n' "$(nproc 2>/dev/null || echo unknown)"
printf '  负载: %s\n' "$(uptime 2>/dev/null | sed 's/^.*load average/load average/' || echo unknown)"

section "内存（2GB 机器的第一红线）"
if command -v free >/dev/null 2>&1; then
    MEM_TOTAL="$(free -m | awk '/^Mem:/{print $2}')"
    MEM_FREE="$(free -m | awk '/^Mem:/{print $4}')"
    MEM_AVAILABLE="$(free -m | awk '/^Mem:/{print $7}')"
    SWAP_TOTAL="$(free -m | awk '/^Swap:/{print $2}')"
    # 老版本 procps 的 free 没有 available 列，退回 free
    [ -n "$MEM_AVAILABLE" ] || MEM_AVAILABLE="$MEM_FREE"
    SWAP_TOTAL="${SWAP_TOTAL:-0}"
    printf '  总内存: %s MB\n' "${MEM_TOTAL:-unknown}"
    printf '  可用:   %s MB\n' "${MEM_AVAILABLE:-unknown}"
    printf '  Swap:   %s MB\n' "${SWAP_TOTAL:-unknown}"
    if [ "${MEM_AVAILABLE:-0}" -lt "$MIN_AVAILABLE_MB" ]; then
        fail "可用内存低于 ${MIN_AVAILABLE_MB}MB，长生成/OCR 很容易触发 OOM"
    elif [ "${MEM_AVAILABLE:-0}" -lt "$WARN_AVAILABLE_MB" ]; then
        warn "可用内存低于 ${WARN_AVAILABLE_MB}MB，建议先扩容或迁移 Milvus"
    else
        ok "可用内存充足"
    fi
    if [ "${SWAP_TOTAL:-0}" -eq 0 ] && [ "${MEM_TOTAL:-0}" -lt 4096 ]; then
        warn "无 Swap 且总内存 < 4GB；建议加 2GB swap 作为 OOM 缓冲"
    fi
else
    warn "free 命令不可用，跳过内存检查"
fi

section "磁盘"
for path in "$DEPLOY_PATH" / /var/lib/docker; do
    [ -e "$path" ] || continue
    # 从右取第 2 列：挂载点可能含空格，不能假设 Capacity 固定在第 5 列
    used_pct="$(df -Pk "$path" 2>/dev/null | awk 'NR==2 {gsub(/%/, "", $(NF-1)); print $(NF-1)}')"
    if [ -z "${used_pct:-}" ]; then
        warn "无法读取磁盘使用率: $path"
        continue
    fi
    printf '  %-18s %s%%\n' "$path" "$used_pct"
    if [ "$used_pct" -ge "$MAX_DISK_PCT" ]; then
        fail "$path 使用率 ${used_pct}% ≥ ${MAX_DISK_PCT}%"
    elif [ "$used_pct" -ge "$WARN_DISK_PCT" ]; then
        warn "$path 使用率 ${used_pct}% ≥ ${WARN_DISK_PCT}%"
    fi
done

section "容器"
if command -v docker >/dev/null 2>&1; then
    printf '  运行中容器:\n'
    docker ps --format '    {{.Names}}\t{{.Status}}\t{{.Image}}' 2>/dev/null || warn "docker ps 失败"
    printf '\n  资源快照（--no-stream）:\n'
    docker stats --no-stream --format '    {{.Name}}\t{{.MemUsage}}\t{{.MemPerc}}\t{{.CPUPerc}}' 2>/dev/null \
        || warn "docker stats 失败"
    for name in edumerge-backend edumerge-frontend; do
        if docker inspect "$name" >/dev/null 2>&1; then
            limit="$(docker inspect -f '{{.HostConfig.Memory}}' "$name" 2>/dev/null || echo 0)"
            if [ "${limit:-0}" -eq 0 ]; then
                warn "$name 未设置内存上限（便于隔离，但需配合 Swap）"
            else
                ok "$name 内存上限 $((limit / 1024 / 1024)) MB"
            fi
        fi
    done
    if docker inspect edumerge-backend >/dev/null 2>&1; then
        heap="$(docker inspect edumerge-backend -f '{{range .Config.Env}}{{println .}}{{end}}' 2>/dev/null | sed -n 's/^JAVA_OPTS=//p' | head -1)"
        printf '  backend JAVA_OPTS: %s\n' "${heap:-未设置}"
    fi
    milvus_count="$(docker ps --format '{{.Names}}' 2>/dev/null | grep -ci milvus || true)"
    if [ "${milvus_count:-0}" -gt 0 ]; then
        warn "本机运行 Milvus（${milvus_count} 个容器）；2GB 机器建议迁出或换托管向量库"
    fi
else
    warn "docker 不可用，跳过容器检查"
fi

section "后端健康"
if command -v curl >/dev/null 2>&1; then
    health="$(curl -fsS --max-time 5 http://127.0.0.1:8085/api/actuator/health 2>/dev/null || true)"
    if ! printf '%s' "$health" | grep -q '"status":"UP"'; then
        # 兼容未设置 context-path 的旧版本
        health="$(curl -fsS --max-time 5 http://127.0.0.1:8085/actuator/health 2>/dev/null || true)"
    fi
    if printf '%s' "$health" | grep -q '"status":"UP"'; then
        ok "actuator/health UP"
    else
        fail "actuator/health 不是 UP（或后端未启动）: ${health:-<empty>}"
    fi
else
    warn "curl 不可用，跳过健康检查"
fi

section "结论"
printf '  FAIL=%d  WARN=%d\n' "$FAIL_COUNT" "$WARN_COUNT"
if [ "$FAIL_COUNT" -gt 0 ]; then
    echo "  存在 FAIL 项：先处理再发布/压测。"
    exit 1
fi
echo "  未发现硬性容量红线。"
