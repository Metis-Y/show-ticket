# 小现场 ｜艺术演出票务平台

## 项目全景

观众可以按城市、日期和票价搜索演出，查看入场须知和场次退票规则，抢票并支付后获得电子票。退票前可预览可退金额。验票员扫码核销，实时查看入场人数，管理员可通过审计日志追溯操作。

## 技术栈

| 层次      | 技术                                                                                                             |
| ------- | -------------------------------------------------------------------------------------------------------------- |
| 后端      | Java 21、Spring Boot 3.5、Spring MVC、Spring Security、Spring AOP                                                  |
| 持久层     | MySQL 8.0、MyBatis-Plus                                                                                         |
| 缓存 / 消息 | Redis 7（String / Hash / Set / ZSet / GEO / BitMap / HyperLogLog / Lua）、RabbitMQ 3.12（TTL 延迟、死信、confirm/return） |
| 鉴权 / 实时 | JWT（jjwt）、WebSocket + STOMP                                                                                    |
| 前端      | Vue 3 + Vite + Vue Router + Axios，nginx 托管并反向代理                                                                |
| 测试 / 交付 | JUnit 5、Mockito、MockMvc、Testcontainers 1.21.4、GitHub Actions                                                   |

---

## 快速开始

### 环境要求

JDK 21、Maven 3.9+、Node 18+、MySQL 8、Redis 7、RabbitMQ 3.12+。跑自动化测试还需要本机 Docker。

### 1. 初始化数据库

全新环境或可丢弃的测试库导入全量脚本（含建库、建表、种子数据、RBAC、电子票和 Outbox 表）：

```bash
mysql -u root -p --default-character-set=utf8mb4 < sql/show_ticket.sql
```

脚本含 `DROP TABLE`，会重建 `show_ticket` 库中的表。需要保留数据时请勿导入，也不要批量执行 `sql/` 下的脚本。

本机演示库已于 2026-12-12 使用 `sql/upgrade_show_ticket_refunds.sql` 完成一次性升级。它只适用于当时的旧数据，包含定向删除操作，请勿重跑。启动服务前请查看 [Redis 待办与联调清单](docs/07-智能票务助手实现计划.md#2026-12-12-本机数据更新与待办)。

### 2. 准备中间件

连接地址、账号密码在 `backend/src/main/resources/application.yaml` 的 `spring.datasource`、`spring.data.redis`、`spring.rabbitmq` 三段里按本地环境填写。

RabbitMQ 需要先建 vhost 并授权（交换机、队列由应用启动时自动声明）：

```bash
rabbitmqctl add_vhost show-ticket
rabbitmqctl set_permissions -p show-ticket <用户名> ".*" ".*" ".*"
```

也可以用仓库根目录的 `docker-compose.yml` 一键起 MySQL / Redis / RabbitMQ（地址与账号需和配置文件对齐）。

### 3. 启动后端

使用票务助手时，在 `backend/config` 下将 `application-local.example.yaml` 复制为 `application-local.yaml`（已有文件请保留）。在 `showticket.ai` 下填写兼容 Chat Completions 的 `base-url`、`model` 和 `api-key`，保存后重启后端。DeepSeek 地址可填 `https://api.deepseek.com`，请求已关闭思考模式。本机配置已加入 Git 忽略列表。

**按偏好推荐演出**使用同一份 `application-local.yaml`。在与 `ai` 同级的 `showticket.rag` 下填写 `api-key`，也可设置环境变量 `EMBEDDING_API_KEY` 或 `SILICONFLOW_API_KEY`。默认模型为 `BAAI/bge-m3`，`base-url` 为 `https://api.siliconflow.cn/v1`，后端会补上 `/embeddings`。Chroma 地址默认为 `http://127.0.0.1:8001`。

在仓库根目录打开 PowerShell 启动 Chroma，保持该窗口运行，然后正常启动或重启后端。脚本复用本机已有的 Chroma CLI，可加 `-Chroma '路径\chroma.exe'` 指定其他安装位置。小现场的数据单独保存在 `backend/data/chroma`。

```powershell
# 启动独立的 Chroma 服务
.\backend\scripts\start-chroma.ps1

# 可选，在另一窗口手动同步并验证，仅需要 MySQL、Chroma 和向量服务
mvn.cmd -f backend/pom.xml "-Dtest=ShowIndexLiveTests" "-DshowIndex=sync" test
```

配置向量密钥后，后端启动时异步核对两份索引，日志出现“演出索引同步成功，范围=全部”后即可测试。手动验证命令会额外输出 `RAG_CHECK`，列出演出数、条款数及查询状态。同步会向向量服务发送上架演出的标题、副标题、标签、简介和非空特殊条款，查询时仅发送偏好或事由。经服务新增、修改演出后，事务提交时自动按场次同步。每 5 分钟再次核对 MySQL，补齐遗漏的变更，清除已下架、已删除的演出和已撤销的条款。未变更的文本复用已有向量。设置 `showticket.rag.auto-sync: false` 可关闭自动同步。更换嵌入模型后重启后端，系统按模型名自动分开存放向量，旧集合保留。仅更换同一模型的密钥不影响索引。只按城市、日期、票价等条件找演出时无需向量服务。

已有数据库首次升级会话功能时，执行 `sql/upgrade_agent_context.sql` 新增两张表。新安装的完整建库脚本已包含这两张表。

已有数据库升级特殊退款功能时，执行 `sql/upgrade_special_refund.sql`，仅新增草稿、工单和图片材料表。新安装已包含这三张表。当前资格查询只判断本人票券能否申请，不建单、不退款。

登录后进入「票务助手」，先问「上海大剧院在哪里？」，再问「那里几点开门？」。刷新后可查看历史问答，清空会删除本人聊天记录和摘要。模型配置三项全空时，仅支持本地场馆查询和简单追问。部分填写或模型异常时会提示错误。

```bash
cd backend
mvn spring-boot:run
```

端口 8081。启动成功会打印预热日志：

```
[预热] 场馆 GEO 写入完成，共 5 个分类
[预热] 完成：场馆 12 个，票档 10 个
```

多实例部署或希望重启后 access token 不失效时，设置环境变量 `SHOW_TICKET_JWT_SECRET`（至少 32 字节）。
有idea用idea
### 4. 启动前端

开发模式（Vite 已配 `/api` 与 `/ws` 代理）：

```bash
cd frontend
npm install
npm run dev        # http://localhost:5173
```

nginx 方式（更接近部署形态）：

```bash
cd frontend
npm install && npm run build
# 双击 frontend/nginx/start.bat，访问 http://localhost:8080
```

nginx 配置在 `frontend/nginx/conf/nginx.conf`：静态托管 `dist`、history 路由回退、`/api` 与 `/ws` 反代到 8081，前后端同源。

### 5. 跑测试

```bash
cd backend
mvn test
```

需要 Docker 可用，Testcontainers 会自动启动 MySQL、Redis、RabbitMQ 并执行 `sql/show_ticket.sql`。

### 6. 压测

使用隔离的 MySQL、Redis 和 RabbitMQ 环境。普通演示库不包含 9100 场次，先按 [压测前置条件](loadtest/README.md#前置条件) 准备压测库，再启动后端。

压测 token 由 `prepare_tokens.py` 用固定密钥签发，启动后端时设置同值的 `SHOW_TICKET_JWT_SECRET`，否则请求全部 401。

```bash
python loadtest/prepare_tokens.py --count 1500 --start-id 200001
python loadtest/reset_round.py --purge-mq --show 9100 --stock 3000
jmeter -n -t loadtest/benchmark.jmx -Jthreads=100 -Jloops=15 -Jramp=1 -Jshow=9100 \
  -l loadtest/results/reuse_100x15.jtl -e -o loadtest/results/reuse_100x15-report
```

完整口径、结果与注意事项见 [02 压测实战](docs/02-压测实战-冷启动与峰值.md) 和 [loadtest/README.md](loadtest/README.md)。

---

## 关键接口

| 方法   | 路径                                | 说明                                  | 权限                          |
| ---- | --------------------------------- | ----------------------------------- | --------------------------- |
| POST | `/agent/chat` | 提交 `{"message":"上海大剧院在哪里？"}`，通过 SSE 接收回答、场馆卡片、演出卡片及退票试算 | 已登录 |
| GET | `/agent/history` | 查看本人会话的历史问答 | 已登录 |
| DELETE | `/agent/history` | 清空本人会话、摘要和缓存 | 已登录 |
| POST | `/user/code?phone=`               | 发送验证码（打印在后端日志）                      | 公开                          |
| POST | `/user/login`                     | 登录，返回 access / refresh token        | 公开                          |
| POST | `/user/refresh`                   | refresh token 换新 access token       | 公开                          |
| GET  | `/show/search`                    | 分页搜索演出                              | 公开                          |
| GET  | `/show/{id}/refund-policy`        | 查看场次退票规则                            | 公开                          |
| GET  | `/show/{id}/refund-estimate?at=…` | 按售价试算指定时间的退款                        | 公开                          |
| POST | `/ticket-order/grab/{showId}`     | 抢票，立即返回订单号                          | `order:buy`                 |
| POST | `/ticket-order/pay/{orderId}`     | 支付并出票                               | `order:buy`                 |
| GET  | `/ticket-order/{orderId}`         | 订单详情（落库前返回「处理中」）                    | `order:read`                |
| GET  | `/ticket-order/of/me`             | 我的订单                                | `order:read`                |
| GET  | `/tickets`                        | 我的电子票                               | `ticket:read`               |
| GET  | `/tickets/{id}/refund-preview`    | 按实付金额预览退票，获取确认凭据                    | `ticket:read` + `order:buy` |
| GET  | `/tickets/{id}/special-refund-eligibility` | 查询特殊退款申请资格，查看 `data.allowed` 和拒绝原因 `data.reason` | `ticket:read` + `order:buy` |
| POST | `/tickets/{id}/refund`            | 提交 `confirmationToken` 确认退票         | `ticket:read` + `order:buy` |
| POST | `/staff/ticket-verifications`     | 核销（`showId` + `code` + `requestId`） | `ticket:verify`             |
| GET  | `/staff/shows/{id}/admission`     | 入场统计                                | `ticket:verification:read`  |
| GET  | `/admin/operation-logs`           | 操作审计日志                              | `audit:read`                |

---

## 目录结构

```
show-ticket
├── backend/                  # Spring Boot 后端
│   ├── src/main/java/com/showticket/
│   │   ├── controller/       # 接口层
│   │   ├── service/impl/     # 业务实现
│   │   ├── mq/               # RabbitMQ 拓扑、生产者、消费者
│   │   ├── ticket/           # 电子票、核销、事务事件
│   │   ├── audit/            # AOP 审计
│   │   └── config/ utils/    # 安全、缓存、JWT、限流
│   ├── src/main/resources/   # application.yaml、Lua 脚本
│   └── src/test/java/        # 自动化测试
├── frontend/                 # Vue 3 + Vite + nginx
├── sql/                      # 基础脚本与迁移脚本
├── docs/                     # 技术文档
├── loadtest/                 # JMeter 计划与压测脚本
└── docker-compose.yml        # 本地中间件环境
```

---

## 文档

- [docs/README.md](docs/README.md) — 文档索引
- [01 核心链路：抢票与异步下单](docs/01-核心链路-抢票与异步下单.md)
- [02 压测实战：冷启动、峰值与防超卖](docs/02-压测实战-冷启动与峰值.md)
- [03 RBAC 与操作审计](docs/03-RBAC与操作审计.md)
- [04 电子票核销与退票](docs/04-电子票核销与退票.md)
- [05 自动化测试与 CI](docs/05-自动化测试与CI.md)
- [06 本地消息表与事务性 Outbox](docs/06-本地消息表与事务性Outbox.md)
- [10 OpenTelemetry 埋点与 Langfuse 追踪](docs/10-OpenTelemetry埋点与Langfuse追踪.md)
