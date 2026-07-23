# 心岛网关（I-02A/B + Q-01）

本目录承载心岛第一版本地部署入口 Nginx 的配置。I-02A/I-02B 覆盖 HTTP/API 与 WebSocket 代理、粗限流、Trace 透传、安全头、Origin 白名单和长连接参数。

## 目录结构

| 路径 | 用途 |
|---|---|
| `nginx.conf` | 主配置（events/http include conf.d） |
| `conf.d/heart-island.conf` | server 块：upstream、限流 zone、log_format、安全头、location 配置 |
| `snippets/heart-island-proxy.conf` | 通用 proxy 指令片段（Host/Forward/Trace/HTTP 1.1/keepalive），由 location `include` |
| `html/index.html` | 历史占位入口；实际运行时由 Nginx 镜像构建阶段复制 `frontend/dist` |

`docker-compose.yml` 把本目录配置挂载到 nginx 容器的 `/etc/nginx`，并在同一 Compose 网络中运行真实 `heart-island-app:8080` 上游；前端构建产物由 `docker/heart-island-nginx/Dockerfile` 写入 `/usr/share/nginx/html`。

## 镜像版本

`nginx:1.27-alpine`（默认 `NGINX_IMAGE`）。本地拉不到 Docker Hub 时将 `NGINX_IMAGE` 覆盖为团队批准的镜像加速地址。

## 启动

```powershell
cp .env.example .env       # .env 不得提交
docker compose up --build -d
docker compose ps          # mysql、redis、nginx healthy；db-migrate exited (0)；heart-island-app running
```

浏览器访问 `http://localhost:${GATEWAY_PORT:-8080}` 应能看到心岛前端；`http://localhost:${GATEWAY_PORT:-8080}/api/actuator/health` 必须经 Nginx 到真实应用并返回 `UP`。

## 验收点（I-02A）

| 验收 | 命令 |
|---|---|
| `nginx -t` 配置合法 | 本仓库无 `nginx` CLI 时通过容器校验：`docker compose exec nginx nginx -t` 输出 `syntax is ok / test is successful` |
| 浏览器访问根路径拿到前端 | `curl -i http://localhost:8080/` 应返回 `200` 与 `Content-Security-Policy` 等安全头 |
| `/api/` 反向代理到 backend | `curl -i http://localhost:8080/api/actuator/health` 应返回 `200` 和 JSON `{"status":"UP"...}` |
| Trace 透传：请求 `traceparent` 注入后端、响应 `X-Trace-Id` 透传回客户端 | `curl -i -H 'traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01' http://localhost:8080/api/actuator/health` 应在响应头得到 `X-Trace-Id` |
| 上传超过 96 MB 返回明确 `413` | `curl -i -X POST -H 'Content-Type: application/octet-stream' --data-binary @<(head -c 100000000 /dev/urandom) http://localhost:8080/api/files/images` 应返回 `413 Request Entity Too Large`（默认 2 MB 也会在普通 `/api/` 路径触发；上传路径放宽到 96 MB，发送 > 96 MB 才触发） |
| 登录 IP 粗限流触发 `429` | 在 60 秒内连续向 `/api/auth/login` 发送 30+ 次请求，第 21+ 次开始返回 `429 Too Many Requests` |
| 安全头出现在响应 | `curl -i http://localhost:8080/` 检查响应头含 `Content-Security-Policy`、`X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy: strict-origin-when-cross-origin`、`Permissions-Policy` |
| 访问日志不记录 query/Cookie/Authorization/正文 | `docker compose exec nginx cat /var/log/nginx/access.log` 行格式只含 `$remote_addr ... request_method $uri ...`，无查询串、Cookie、Auth、body |
| WebSocket 缺失/未登记 Origin 拒绝 | `curl -i -H 'Upgrade: websocket' -H 'Connection: Upgrade' -H 'Origin: https://not-allowed.example' http://localhost:8080/api/ws` 返回 `403` |
| WebSocket 合法 Origin 进入上游 | 使用带有效 STOMP CONNECT 帧的客户端连接 `ws://localhost:8080/api/ws`；真实 backend 执行 CONNECT 鉴权并返回 `101` |
| WebSocket 代理配置 | `docker compose exec nginx nginx -T` 检查 `/api/ws`、`proxy_set_header Upgrade`、`proxy_set_header Connection`、`proxy_buffering off`、`proxy_read_timeout 1h` |

## 业务边界（plan §8.3）

- WebSocket 转发 `/api/ws` → backend `/api/ws`（应用 context-path 为 `/api`），握手 Origin 白名单、IP 限流、心跳/长连接超时已由 I-02B 配置
- 业务鉴权（仅在 nginx 做 IP 级粗限流；角色、所有权、状态机校验由 backend 完成）
- 直接公开本地存储目录（资质材料不公开，公开头像/帖子图片的受控下载仍由 backend 在 `/api/files/...` 提供）
