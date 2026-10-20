# EduMerge 生产运维手册

> 适用：`work-tong.cn` 单机生产环境（ECS 约 2GB，MySQL/Redis/RabbitMQ/Milvus/Nginx 由宝塔管理，backend/frontend 由 Docker Compose 管理）。
> 目标：把“能跑的演示”收口成“可发布、可回滚、可排障”的生产环境。

---

## 1. 拓扑与端口

| 组件 | 位置 | 端口 | 说明 |
|---|---|---|---|
| Nginx（宝塔） | 宿主机 | 80/443 | `/api/*` → 8085，`/` → 3000 |
| backend | Docker，`network_mode: host` | 8085 | Spring Boot 3 / Java 17 |
| frontend | Docker，bridge | 3000 | Next.js standalone |
| MySQL | 宿主机 / 宝塔 | 3306 | 库名 `edumerge` |
| Redis | 宿主机 / 宝塔 | 26739 | 配额、锁、缓存 |
| RabbitMQ | 宿主机 / 宝塔 | 5672 | 文档异步处理 |
| Milvus | 宿主机 / 宝塔 | 19530 | 向量检索 |

关键文件：

- `nginx-baota.conf`：宝塔站点配置（线上实际使用）
- `nginx.conf`：Docker 全栈/本地 Nginx 配置
- `docker-compose.prod.yml`：生产 backend + frontend 的仓库模板；服务器实际文件为 `/opt/edumerge/docker-compose.yml`
- `scripts/deploy_prod.sh`：部署脚本（CI 调用，也可手工）
- `scripts/check_migration_status.sh`：迁移核对
- `scripts/check_capacity.sh`：容量巡检

---

## 2. 发布流程

### 2.1 正常发布

推 `main` → GitHub Actions：

1. `ci.yml`：后端 `mvn clean verify`（默认只跑单元测试）、前端 `tsc` / `lint` / `vitest` / `build`、运维脚本/Compose/Nginx 语法检查。
2. **CI 成功后才触发** `deploy.yml`（`workflow_run`）；CI 失败/取消不会构建、不会上线。手动 `workflow_dispatch` 是应急通道。
3. `deploy.yml`：checkout 触发 CI 的 `head_sha`，构建并推送 `latest` + `head_sha` 镜像。
4. 部署 job：
   - `scp` 当前 commit 的 `scripts/deploy_prod.sh`、`check_migration_status.sh`、`backend/src/main/resources/db` 与 `docker-compose.prod.yml` 到 `/tmp/edumerge-deploy`；
   - SSH 执行 `scripts/deploy_prod.sh`；
   - 脚本依次做：**同步 compose 模板（备份 + `config -q` 校验，失败还原并中止）** → DB 备份 → 迁移门禁 → 保留 `:previous` 镜像 → `docker compose pull` → 启动 → 健康检查；
   - 任一步失败：拉取前失败直接中止；启动后失败自动回滚 `:previous`，并还原替换前的 compose。
   - 紧急情况下可用 `SKIP_COMPOSE_SYNC=1` 沿用服务器现有 compose（不推荐，仅用于模板与服务器特殊定制冲突时）。

### 2.2 手工部署（应急）

先把当前 commit 的脚本与 SQL 拷到服务器 `/tmp/edumerge-deploy`，然后：

```bash
DEPLOY_PATH=/opt/edumerge \
REGISTRY=crpi-9i6kdfwy4xjfjwa4.cn-beijing.personal.cr.aliyuncs.com \
BACKEND_IMAGE=crpi-9i6kdfwy4xjfjwa4.cn-beijing.personal.cr.aliyuncs.com/edumerge/edumerge-backend \
FRONTEND_IMAGE=crpi-9i6kdfwy4xjfjwa4.cn-beijing.personal.cr.aliyuncs.com/edumerge/edumerge-frontend \
ACR_USERNAME=aliyun3964827101 \
ACR_PASSWORD='***' \
bash /tmp/edumerge-deploy/scripts/deploy_prod.sh
```

应急逃生开关（仅在明确知道后果时使用）：

```bash
SKIP_DB_BACKUP=1
SKIP_MIGRATION_CHECK=1
```

### 2.3 回滚

自动回滚已内置：健康检查失败时脚本会把 `:previous` 重新打回 `:latest` 并启动。

手工回滚：

```bash
cd /opt/edumerge
docker tag <BACKEND_IMAGE>:previous <BACKEND_IMAGE>:latest
docker tag <FRONTEND_IMAGE>:previous <FRONTEND_IMAGE>:latest
docker compose -f docker-compose.prod.yml up -d --remove-orphans backend frontend
curl -fsS http://127.0.0.1:8085/api/actuator/health
curl -fsS -o /dev/null http://127.0.0.1:3000/login
```

> 如果服务器上的 Compose 文件叫 `docker-compose.yml`，把 `-f` 参数换成实际文件。

### 2.4 JWT_SECRET 一致性（部署前必查）

`docker-compose.yml` 里的 `${JWT_SECRET}` 可能来自 `/opt/edumerge/.env`，也可能来自 shell（`/root/.bashrc` 的 export）。两者不一致时，下一次 `docker compose up` 会换签名密钥，**所有用户被登出**。

`deploy_prod.sh` 已内置保护：比较 compose 解析值与运行中容器，不一致默认拒绝部署；确认要轮换时设置 `ALLOW_JWT_ROTATION=1`。

手工核对（只比较哈希，不打印明文）：

```bash
cd /opt/edumerge
docker inspect edumerge-backend -f '{{range .Config.Env}}{{println .}}{{end}}' \
  | sed -n 's/^JWT_SECRET=//p' | sha256sum
docker compose -f docker-compose.yml config \
  | sed -n 's/^[[:space:]]*JWT_SECRET:[[:space:]]*//p' | head -1 | tr -d '"' | sha256sum
```

`.env` 及其备份包含数据库/AI/JWT 密钥，权限必须是 `600`：

```bash
chmod 600 /opt/edumerge/.env /opt/edumerge/.env.bak*
chmod 700 /opt/edumerge/backups
chmod 600 /opt/edumerge/backups/*.sql.gz
```

---

## 3. SSE 验证（最常见的线上“卡住/504”）

### 3.1 配置覆盖范围

两套 Nginx 配置都已改成统一正则：

```nginx
location ~ ^/api/(?:.*/)?(?:stream|plan|actions/confirm)$ {
    proxy_buffering off;
    proxy_request_buffering off;
    proxy_cache off;
    gzip off;
    chunked_transfer_encoding on;
    proxy_http_version 1.1;
    proxy_set_header Connection '';
    proxy_read_timeout 1900s;
    proxy_send_timeout 1900s;
}
```

覆盖：

- `/api/chat/stream`
- `/api/chat/v2/stream`
- `/api/chat/v2/actions/confirm`
- `/api/notes/stream`
- `/api/mindmap/stream`
- `/api/slides/stream`
- `/api/lectures/{id}/stream`
- `/api/agent/plan`

新增 SSE 接口只要以 `/stream`、`/plan`、`/actions/confirm` 结尾，无需再改 Nginx。

### 3.2 重载 Nginx

```bash
# 宝塔
/www/server/nginx/sbin/nginx -t && /www/server/nginx/sbin/nginx -s reload
# 或系统 nginx
nginx -t && nginx -s reload
```

### 3.3 curl 验证

从浏览器 DevTools 复制一个 access token：

```bash
TOKEN='...'
# 对话流：应逐条出现 data:，而不是等 2 分钟后一次性返回/504
curl -N -sS -X POST 'https://work-tong.cn/api/chat/v2/stream' \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"message":"用三句话解释贝叶斯定理"}'

# 讲解文稿（把 1 换成真实 lectureId）
curl -N -sS -X POST 'https://work-tong.cn/api/lectures/1/stream' \
  -H "Authorization: Bearer $TOKEN"
```

判断标准：

- 事件在生成过程中持续到达；
- 没有 120s 整点断开；
- 后端已设置 `X-Accel-Buffering: no`（Nginx 可能消费该头，不一定会透传给浏览器），最终以 Nginx 的 `proxy_buffering off` 为准；
- 失败时先看 Nginx error log 与 `docker logs edumerge-backend --tail 200`。

---

## 4. 数据库备份与恢复

### 4.1 自动备份

`deploy_prod.sh` 每次发布前执行：

- 路径：`/opt/edumerge/backups/edumerge-YYYYmmdd-HHMMSS.sql.gz`
- 保留：默认 7 天（`BACKUP_KEEP_DAYS`）
- 前置：备份目录至少 512MB 空闲；`mysqldump` 不存在则拒绝部署
- 校验：`gzip -t` + 非空

> 备份在应用同机磁盘上，只解决“误操作/迁移失败”，不解决磁盘损坏。**每天把备份复制到 OSS/另一台机器**，并定期做恢复演练。

### 4.2 手工恢复

```bash
cd /opt/edumerge
docker compose -f docker-compose.prod.yml stop backend
gunzip -c backups/edumerge-YYYYmmdd-HHMMSS.sql.gz \
  | MYSQL_PWD="$(sed -n 's/^MYSQL_PASSWORD=//p' .env | head -1)" \
    mysql -h 127.0.0.1 -u edumerge edumerge
docker compose -f docker-compose.prod.yml start backend
```

恢复后必须验证：登录、文档列表、闪卡/测验、讲解文稿、`/api/actuator/health`。

---

## 5. 迁移门禁

部署不会自动执行 SQL。发布前脚本用 `check_migration_status.sh` 对比：

- 新增表（`CREATE TABLE`）
- 新增列（`ADD COLUMN`）
- 新增索引（`ADD INDEX/KEY`）

若缺失，部署中止。处理方式：

```bash
cd /opt/edumerge
# 1) 看缺哪些
ENV_FILE=/opt/edumerge/.env \
MIGRATION_DIR=/tmp/edumerge-deploy/backend/src/main/resources/db \
bash /tmp/edumerge-deploy/scripts/check_migration_status.sh -v

# 2) 手工执行缺失的 migration_0xx.sql
MYSQL_PWD="$(sed -n 's/^MYSQL_PASSWORD=//p' .env | head -1)" \
mysql -h 127.0.0.1 -u edumerge edumerge < /path/to/migration_0xx.sql

# 3) 再跑一次核对，全 OK 后重新发布
```

注意：`DROP COLUMN` 等“对象应不存在”的变更不在脚本正向检查范围内；这类迁移仍需人工确认。

---

## 6. 容量红线（2GB 单机）

先跑：

```bash
DEPLOY_PATH=/opt/edumerge bash scripts/check_capacity.sh
```

红线：

| 指标 | WARN | FAIL | 处理 |
|---|---|---|---|
| 可用内存 | < 500MB | < 300MB | 迁 Milvus / 扩容 / 加 swap |
| Swap | 0（总内存 <4GB） | — | 加 2GB swap |
| 磁盘使用率 | ≥ 75% | ≥ 85% | 清日志/镜像/上传；备份转 OSS |
| 后端健康 | — | 非 UP | 看日志，必要时回滚 |

当前容量策略（2026-10-20 收口）：保留 Milvus `default` 库，不引入付费迁移或临时改库名；通过应用预算、低并发和既有 3GB Swap 保护同机 MySQL。单机容量边界不等于高可用承诺。

1. **固定应用预算**：backend `mem_limit=768m` / `memswap_limit=1280m`，JVM `-Xms128m -Xmx512m`；frontend `256m` / `512m`。HTTP AI 请求全实例最多 2 个，SSE 持有槽直到完成/错误/超时；超限返回 429 + `Retry-After: 5`，不扣日配额。文档 MQ 消费并发固定 1，OCR 并发 2。
2. **加 swap**（临时缓冲，不替代扩容）：

   ```bash
   fallocate -l 2G /swapfile && chmod 600 /swapfile
   mkswap /swapfile && swapon /swapfile
   echo '/swapfile none swap sw 0 0' >> /etc/fstab
   ```

3. **容器内存上限**（按实测调整，不要照抄）：

   ```bash
   docker update --memory 768m --memory-swap 1280m edumerge-backend
   docker update --memory 256m --memory-swap 512m edumerge-frontend
   ```

4. **并发与日配额**：`AI_MAX_CONCURRENT_REQUESTS` 默认 2，`AI_DAILY_QUOTA` 默认 300。真实 SSE 路由（包括 `/chat/v2/stream`、`/notes/stream`、确认执行与失败页重试）均登记到 `RateLimitFilter`。异步文档工作另由 MQ/OCR 并发控制，不把 HTTP 门闸冒称为所有后台模型调用的统一限额。容器和 JVM 固定 `Asia/Shanghai`，自然日口径按北京时间。

---

## 7. 故障排查

### 502 / 504

```bash
docker compose -f docker-compose.prod.yml ps
docker logs edumerge-backend --tail 200
docker logs edumerge-frontend --tail 200
curl -v http://127.0.0.1:8085/api/actuator/health
curl -v -o /dev/null http://127.0.0.1:3000/login
tail -200 /www/wwwlogs/work-tong.cn.error.log
```

- 502：后端没起来 / 端口不一致 / Nginx upstream 错。
  - 已知根因：`MILVUS_DATABASE` 指向不存在的库（2026-10-07 事故，崩溃循环 18h 后表现为 502）。生产 Milvus 集合全在 `default` 库，改该默认值前必须先核实生产真实状态；`MilvusConfig` 启动即连，连不上 = 整个应用起不来（后续可改懒加载）。
- 504：SSE 或同步 AI 接口超时；先核对第 3 节配置，再看后端线程池与 LLM 超时。

### 生成卡住

1. 确认请求路径命中 SSE location（`/stream`、`/plan`、`/actions/confirm`）。
2. 确认 `proxy_buffering off`、`gzip off`、`proxy_read_timeout 1900s` 已生效。
3. 确认后端有心跳（讲解文稿 15s 一次）；Nginx 的 read timeout 会随心跳重置。
4. 看 `docker logs` 是否有 `client disconnected` / `SseEmitter` 异常。

### OOM

```bash
free -m
dmesg -T | grep -i -E 'oom|killed process' | tail -20
docker events --since 30m --until 0m --filter event=oom
docker stats --no-stream
```

优先保 MySQL：如果 OOM 杀到 MySQL，立即停 backend 生成类接口/回滚，恢复 DB 后再排查。

### 磁盘满

```bash
df -h
du -sh /opt/edumerge/backups /var/lib/docker /www/wwwlogs /data/uploads 2>/dev/null
docker image prune -f        # 只清 dangling；不要手删 :previous
```

不要直接删 MySQL 数据目录或 Milvus 数据目录。

---

## 8. 运行边界与资产保留策略

- 当前为低并发单机部署，不承诺 HA；MySQL/Milvus 与后端同机。应用限额和 Swap 是隔离保护，不是物理扩容。
- 发布前全库备份仍存本机；2026-10-20 验收另外保存了一份离机副本并校验 SHA-256。尚无长期自动跨地域灾备，不把一次复制视为完整灾备体系。
- 迁移由运维执行，部署门禁只负责拒绝缺失迁移；本轮学习闭环改动不新增迁移。
- 可观测性为 Actuator、健康检查与轮转日志；没有集中式监控平台的可用性承诺。
- 镜像使用 `latest` + `:previous` 回滚；每次构建同时保留 SHA 标签。
- CI 默认运行不依赖真实基础设施的单元测试；真实集成测试用 `mvn test -Pintegration`。
- backend/frontend 容器及 JVM 固定 `Asia/Shanghai`，日配额按北京时间零点重置。
- **Slides 冻结保留**：生产 `SLIDES_ENABLED=false`，关闭新增生成与失败重试；有效历史资产保留，归属校验下仍可读取，不删表、不清空。2026-10-20 盘点共 14 条文稿记录（6 条有效）、33 条有效页面，无真正孤儿记录。它们不作为本轮新增产品入口。

---

## 9. 2026-10-19 首次运维加固记录

在 `101.201.103.63`（`/opt/edumerge`）实际执行：

- **Nginx**：`/www/server/panel/vhost/nginx/html_work-tong.cn.conf` 与 `node_front.conf` 的旧 `location /api/chat/stream` 已替换为覆盖全部流式端点的正则；备份为 `*.bak-sse-20261019212551`；`nginx -t` + reload 成功。验证 `/api/actuator/health` 公网 200，`/api/chat/v2/actions/confirm` 的 SSE 冒烟返回 `data:{"error":...}` 与 `data:[DONE]`。
- **数据库**：执行 `migration_025_design_debt.sql`（删除 `document_chunks.milvus_id` + 补 11 个外键）；执行前全库备份 `backups/edumerge-pre025-20261019-212649.sql.gz`，无孤儿行；迁移核对 **78/78 通过**。
- **Compose**：`/opt/edumerge/docker-compose.yml` 已加 backend/frontend healthcheck 与 json-file 日志轮转（50MB × 3）；备份 `docker-compose.yml.bak-ops-20261019212727`；`docker compose config -q` 通过。健康检查路径对齐 `/api/actuator/health`。
- **JWT**：发现 `.env` 的 `JWT_SECRET`（65 字符）与运行中容器（50 字符，来自 `/root/.bashrc`）不一致；已把 `.env` 对齐到运行中值，备份 `.env.bak-jwtalign-20261019212834`。`deploy_prod.sh` 新增一致性保护，避免下次部署意外把全员登出。
- **权限**：`.env`、`.env.bak*`、`backups/*.sql.gz` 改为 `600`，`backups/` 改为 `700`。
- **容量**：1870MB 内存，可用约 350–410MB；Swap 3072MB（已用约 1660MB）；磁盘 40G 用 58%；MySQL 连接 11/500；Milvus 三容器与 MySQL/Redis/RabbitMQ 同机。`dmesg` 有 2026-05-18 的 OOM 历史（mysqld/java/bt），当前无新增，但 swap 已用一半以上，内存压力真实存在；优先评估迁出 Milvus 或扩容。
- **主机名解析**：`/etc/hosts` 增加 `127.0.0.1 <hostname>`，消除 Milvus 启动时 `UnknownHostException` 警告；备份 `/etc/hosts.bak-20261019213047`。
- **Actuator 暴露面**：`/api/actuator/prometheus` 公网曾返回 200；已在 `html_work-tong.cn.conf`、`node_front.conf` 加 `location = /api/actuator/prometheus { return 404; }`，验证公网 404、`/api/actuator/health` 仍 200。Prometheus 只允许本机 `127.0.0.1:8085` 抓取。
