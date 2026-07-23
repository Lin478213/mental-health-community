# Q-01 本地性能基线

测量日期：2026-07-23（Asia/Shanghai）  
入口：`http://localhost:8088`  允许 Origin：`http://localhost:5173`

## 机器

| 项目 | 值 |
|---|---|
| 制造商/型号 | Micro-Star International Co., Ltd. / Pulse 15 B13VFK |
| CPU | 13th Gen Intel(R) Core(TM) i7-13700H |
| 逻辑处理器 | 20 |
| 内存 | 15.7 GB |
| 操作系统 | Windows 11 企业版 10.0.26200 |
| Java | 21.0.7 (`C:\Users\MSIK\.jdks\ms-21.0.7`) |
| Compose 项目 | `heart-island-q01` |
| MySQL / Redis / Gateway | `3308` / `6380` / `8088` |

## 结果

| 指标 | 参数 | 结果 |
|---|---:|---:|
| HTTP health P95 | 20 并发请求 | 32.88 ms |
| HTTP health 最大值 | 20 并发请求 | 33.17 ms |
| WebSocket 握手 P95 | 3 个额外连接请求 | 8.82 ms |
| WebSocket 实际额外保持数 | 3 个请求 | 1 个 |
| STOMP 消息端到端 P95 | 5 条真实普通私信 | 12.87 ms |
| STOMP 消息端到端最大值 | 5 条真实普通私信 | 12.87 ms |

WebSocket 实测受 Nginx `10 次/分钟/IP` 握手限流影响，实际保持数小于请求数是预期行为，不代表后端连接容量上限。正式连接容量压测必须在隔离环境调整握手限流，并记录调整值。

## Runtime image evidence

The Q-01 application was rebuilt from the repository Dockerfile and deployed through Compose. The latest verified image digest was `sha256:bdc4c885696c1082c510543b33d1ecda12b2982d3711c33cdd3a7a48ae77dd43`; `docker/q01/verify-image.ps1` confirmed the packaged security and messaging classes, executable entrypoint, and non-root runtime user. The real gateway smoke test passed against this image after deployment, including same-origin `http://localhost:8088`.

## 重复执行

```powershell
.\docker\q01\stomp-smoke.ps1 -GatewayUrl http://localhost:8088
.\docker\q01\baseline.ps1 -GatewayUrl http://localhost:8088 -HttpRequests 100 -WebSocketConnections 8 -MessageSamples 20
```

脚本会自动创建临时账号、普通私信会话和消息；结果默认写入 `target/q01-baseline-<timestamp>.json`，不应提交或用于生产容量承诺。

## 解释边界

该基线冻结本地机器和测量方法，供后续比较使用。它不替代生产硬件、真实网络、1 万用户/10 万帖子/100 万消息数据集或正式容量门槛；产品 P95 门槛和 500 长连接目标仍需在性能评审中确认。

## 当前前端 Compose smoke

2026-07-24 在当前默认 Compose 入口 `http://localhost:8080` 执行 `docker/q01/frontend-smoke.ps1`，结果为 `status=passed`，通过 9 项检查：Nginx 镜像包含 `frontend/dist`、根路径 200、SPA 深链接 200、健康端点 200、注册、登录并返回 Refresh `Set-Cookie`、`/users/me`、帖子列表和发帖，以及非法 WebSocket Origin 403。该脚本不包含同源 WebSocket 101 或 STOMP 消息投递；同源实时链路应以 `docker/q01/stomp-smoke.ps1` 的独立记录为准。该结果证明当前静态资源和基础 REST 部署闭环，不代表正式首屏性能或 500 长连接容量已获批准。

同日使用 `docker/q01/stomp-smoke.ps1 -GatewayUrl http://localhost:8080 -Origin http://localhost:8080` 复跑通过：非法 Origin 返回 403、STOMP CONNECT 完成认证、双方订阅成功，普通消息通过 SEND 投递到发送方和接收方。脚本的非法 Origin 检查已改为 HTTP Upgrade 探针，不依赖本地化的 .NET WebSocket 异常文本。
