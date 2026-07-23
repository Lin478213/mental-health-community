# 心岛网关（I-02A）

本目录承载心岛第一版本地部署入口 Nginx 的配置。I-02A/I-02B 覆盖 HTTP/API 与 WebSocket 代理、粗限流、Trace 透传、安全头、Origin 白名单和长连接参数。

## 目录结构

| 路径 | 用途 |
|---|---|
| `nginx.conf` | 主配置（events/http include conf.d） |
| `conf.d/heart-island.conf` | server 块：upstream、限流 zone、log_format、安全头、location 配置 |
| `snippets/heart-island-proxy.conf` | 通用 proxy 指令片段（Host/Forward/Trace/HTTP 1.1/keepalive），由 location `include` |
| `html/index.html` | 前端占位首页，plan §8.4 验收一用；真实前端构建产物由前端项目在 Q-01 输出到同目录 |
| `stub/nginx.conf` | dev-only backend-stub 的 nginx 配置（模拟 backend 回 200 + 固定 `X-Trace-Id` + 回显 `traceparent`）。C-10 接入真实 backend 后删除 stub service 并把 `conf.d/heart-island.conf` 的 upstream 改为 `heart-island-app:8080` |

`docker-compose.yml` 把本目录挂载到 nginx 容器的 `/etc/nginx` 与 `/usr/share/nginx/html`，并在同一 compose 网络中跑 `backend-stub` service 作为 I-02A 范围的转发目标。

## 镜像版本

`nginx:1.27-alpine`（默认 NGINX_VERSION）。本地拉不到 docker hub 时用 `m.daocloud.io/docker.io/library/nginx:1.27-alpine` 镜像加速再 `docker tag`。

## 启动

```powershell
cp .env.example .env       # .env 不得提交
docker compose up -d
docker compose ps          # mysql、redis、nginx、backend-stub 应都为 healthy
```

浏览器访问 `http://localhost:${GATEWAY_PORT:-8080}` 应能看到占位前端首页（plan §8.4 验收一）。本地同时 `mvnw -pl backend/heart-island-app spring-boot:run` 跑后端时把 `GATEWAY_PORT` 改为 `8081` 避免 host 端口冲突（注意此时 nginx 仍指向 compose 网络的 `backend-stub`，不是本机后端；真实端到端打通归 C-10/Q-01）。

## 验收点（I-02A）

| 验收 | 命令 |
|---|---|
| `nginx -t` 配置合法 | 本仓库无 `nginx` CLI 时通过容器校验：`docker compose exec nginx nginx -t` 输出 `syntax is ok / test is successful` |
| 浏览器访问根路径拿到占位首页 | `curl -i http://localhost:8080/` 应返回 `200` 与 `Content-Security-Policy` 等安全头 |
| `/api/` 反向代理到 backend | `curl -i http://localhost:8080/api/actuator/health` 应返回 `backend-stub-ok`（通过网关到 stub） |
| Trace 透传：请求 `traceparent` 注入后端、响应 `X-Trace-Id` 透传回客户端 | `curl -i -H 'traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01' http://localhost:8080/api/echo-traceparent` 应在响应体里看到 `received-traceparent=00-...` 且响应头含 `X-Trace-Id: stub-fixed-trace-id-...` |
| 上传超过 96 MB 返回明确 `413` | `curl -i -X POST -H 'Content-Type: application/octet-stream' --data-binary @<(head -c 100000000 /dev/urandom) http://localhost:8080/api/files/images` 应返回 `413 Request Entity Too Large`（默认 2 MB 也会在普通 `/api/` 路径触发；上传路径放宽到 96 MB，发送 > 96 MB 才触发） |
| 登录 IP 粗限流触发 `429` | 在 60 秒内连续向 `/api/auth/login` 发送 30+ 次请求，第 21+ 次开始返回 `429 Too Many Requests` |
| 安全头出现在响应 | `curl -i http://localhost:8080/` 检查响应头含 `Content-Security-Policy`、`X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy: strict-origin-when-cross-origin`、`Permissions-Policy` |
| 访问日志不记录 query/Cookie/Authorization/正文 | `docker compose exec nginx cat /var/log/nginx/access.log` 行格式只含 `$remote_addr ... request_method $uri ...`，无查询串、Cookie、Auth、body |
| WebSocket 缺失/未登记 Origin 拒绝 | `curl -i -H 'Upgrade: websocket' -H 'Connection: Upgrade' -H 'Origin: https://not-allowed.example' http://localhost:8080/api/ws` 返回 `403` |
| WebSocket 合法 Origin 进入上游 | `curl -i -H 'Upgrade: websocket' -H 'Connection: Upgrade' -H 'Origin: http://localhost:5173' http://localhost:8080/api/ws`；dev stub 返回 `200` 也可用于确认入口命中，真实 backend 接入后应返回 `101` |
| WebSocket 代理配置 | `docker compose exec nginx nginx -T` 检查 `/api/ws`、`proxy_set_header Upgrade`、`proxy_set_header Connection`、`proxy_buffering off`、`proxy_read_timeout 1h` |

## 业务边界（plan §8.3）

- WebSocket 转发 `/api/ws` → backend `/ws`，握手 Origin 白名单、IP 限流、心跳/长连接超时已由 I-02B 配置
- 业务鉴权（仅在 nginx 做 IP 级粗限流；角色、所有权、状态机校验由 backend 完成）
- 直接公开本地存储目录（资质材料不公开，公开头像/帖子图片的受控下载仍由 backend 在 `/api/files/...` 提供）

## 接入真实 backend（C-10 / Q-01）

1. 在 `docker-compose.yml` 删除 `backend-stub` service
2. 在 `conf.d/heart-island.conf` 把 `upstream heart_island_backend` 的 `server` 改为 `heart-island-app:8080;`
3. `docker-compose.yml` 加 `heart-island-app` service（真实 backend 镜像，归 C-10）
4. 真实前端构建产物 Q-01 时输出到 `gateway/html/`，无需改 nginx 配置
