# ShowTicket · 高并发演出票务平台

面向演出购票场景的全栈票务平台：高并发抢票、退票、电子票核销、RBAC 权限与操作审计，形成完整的票务业务闭环。

技术栈：Spring Boot 3.5 · MyBatis-Plus · MySQL · Redis · RabbitMQ · Spring Security · JWT · AOP · WebSocket · Vue 3

---

## 核心亮点

### 1. 抢票：Redis + Lua 原子预扣，RabbitMQ 异步削峰

- 抢票接口只执行一次 `grab.lua`，把「开售窗口 + 库存 + 一人一票」三个判断和预扣放在 Redis 内原子完成，正常路径不查数据库（仅库存键未预热时回源一次）；
- 下单消息投递 RabbitMQ 后立即返回订单号，扣 DB 库存与插订单在消费者事务内完成，`orderId` 查重保证重复投递幂等；
- 消费失败本地重试 3 次后进死信队列；发送侧开启 publisher confirm + return，nack/路由失败时回补 Redis 预扣；
- 超时关单用「延迟队列 TTL + 死信路由」实现，条件更新 `status 1→4` 与支付互斥，定时扫表兜底；所有回补统一走 `compensate.lua`（SETNX 幂等 + 原子 INCR/SREM），多路径触发只回补一次；
- 一人一票有 Redis Set 与 MySQL 生成列唯一索引两道防线。



### 2. 认证与权限：JWT 双 Token + Spring Security RBAC

- access token 15 分钟、refresh token 7 天，无状态鉴权，刷新与登出走 Redis；
- `@EnableMethodSecurity` + `@PreAuthorize` 做方法级鉴权，权限集合按用户缓存在 Redis（`auth:permissions:<userId>`，TTL 30 分钟），未命中回源数据库并回填；
- 订单、票券额外校验数据归属，越权统一返回「不存在」；
- `@OperationLog` + AOP 环绕通知记录敏感操作，事务提交后才写成功，失败原因只接受白名单，审计写入使用事务，写日志失败不影响业务结果。

细节：[03 RBAC 与操作审计](docs/03-RBAC与操作审计.md)

### 3. 交易一致性：电子票、核销与退票

- 支付成功在同一事务内签发 UUID v4 电子票，出票失败则支付回滚；
- 核销用 `WHERE id = ? AND status = 'UNUSED'` 条件更新，只有更新成功才写核销记录，同一张票并发只成功一次；
- `requestId` 唯一索引实现请求重试幂等：重复请求返回原核销时间与 `replayed=true`，换凭证/换场次判冲突；
- 退票在同一事务内作废票券、订单转已退款、恢复 MySQL 库存并写入 Outbox。提交后同步回补 Redis，失败由定时任务重试，票券变更通过 WebSocket 推送。
- 票主订阅 `/user/queue/ticket-status`，验票端订阅 `/topic/admission/{showId}`，入场统计实时刷新。

细节：[04 电子票核销与退票](docs/04-电子票核销与退票.md)

### 4. 自动化测试与 CI

- JUnit 5 + Mockito 单元测试、MockMvc Web 测试、Testcontainers 集成测试三层，共 **61 项**；
- Testcontainers 记录并启动 MySQL 8 / Redis 7 / RabbitMQ中间件，覆盖并发抢票、重复消费、退票回滚、核销并发与幂等、401/403、审计事务结果；
- 用 `MockitoSpyBean` 注入写入故障，验证出票失败回滚支付、核销写失败回滚票券、库存回补失败回滚退票；
- GitHub Actions 在 push / PR 时执行 `mvn -B clean test`，当前 **61 项全部通过**。

细节：[05 自动化测试与 CI](docs/05-自动化测试与CI.md)

---

## 其他功能（略）

| 模块    | 实现                                              |
| ----- | ----------------------------------------------- |
| 场馆    | 详情缓存（逻辑过期防击穿 + 空值缓存防穿透）、GEO 附近场馆、HyperLogLog UV |
| 剧评与社交 | 点赞 ZSet、关注流推模式、共同关注 Set 交集、关注/收藏                |
| 开售提醒  | 收藏演出，开售前 15 分钟经 STOMP over WebSocket 推送         |
| 登录风控  | 验证码同手机号 60 秒冷却、同 IP 小时配额，Lua 原子执行               |

---

## 技术栈

| 层次 | 技术 |
| --- | --- |
| 后端 | Java 21、Spring Boot 3.5、Spring MVC、Spring Security、Spring AOP |
| 持久层 | MySQL 8.0、MyBatis-Plus |
| 缓存 / 消息 | Redis 7（String / Hash / Set / ZSet / GEO / BitMap / HyperLogLog / Lua）、RabbitMQ 3.12（TTL 延迟、死信、confirm/return） |
| 鉴权 / 实时 | JWT（jjwt）、WebSocket + STOMP |
| 前端 | Vue 3 + Vite + Vue Router + Axios，nginx 托管并反向代理 |
| 测试 / 交付 | JUnit 5、Mockito、MockMvc、Testcontainers 1.21.4、GitHub Actions |

---

## 快速开始

### 环境要求

JDK 21、Maven 3.9+、Node 18+、MySQL 8、Redis 7、RabbitMQ 3.12+。跑自动化测试还需要本机 Docker。

### 1. 初始化数据库

全新环境或可丢弃的测试库导入全量脚本（含建库、建表、种子数据、RBAC、电子票和 Outbox 表）：

```bash
mysql -u root -p --default-character-set=utf8mb4 < sql/show_ticket.sql
```

脚本含 `DROP TABLE`，会重建 `show_ticket` 库中的表；已有数据请先备份，不要直接在生产库执行。

### 2. 准备中间件

连接地址、账号密码在 `backend/src/main/resources/application.yaml` 的 `spring.datasource`、`spring.data.redis`、`spring.rabbitmq` 三段里按本地环境填写。

RabbitMQ 需要先建 vhost 并授权（交换机、队列由应用启动时自动声明）：

```bash
rabbitmqctl add_vhost show-ticket
rabbitmqctl set_permissions -p show-ticket <用户名> ".*" ".*" ".*"
```

也可以用仓库根目录的 `docker-compose.yml` 一键起 MySQL / Redis / RabbitMQ（地址与账号需和配置文件对齐）。

### 3. 启动后端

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

需要 Docker 可用，Testcontainers 会自动启动 MySQL、Redis、RabbitMQ 并执行 `sql/` 下的初始化脚本。

### 6. 压测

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

| 方法 | 路径 | 说明 | 权限 |
| --- | --- | --- | --- |
| POST | `/user/code?phone=` | 发送验证码（打印在后端日志） | 公开 |
| POST | `/user/login` | 登录，返回 access / refresh token | 公开 |
| POST | `/user/refresh` | refresh token 换新 access token | 公开 |
| POST | `/ticket-order/grab/{showId}` | 抢票，立即返回订单号 | `order:buy` |
| POST | `/ticket-order/pay/{orderId}` | 支付并出票 | `order:buy` |
| GET | `/ticket-order/{orderId}` | 订单详情（落库前返回「处理中」） | `order:read` |
| GET | `/ticket-order/of/me` | 我的订单 | `order:read` |
| GET | `/tickets` | 我的电子票 | `ticket:read` |
| POST | `/tickets/{id}/refund` | 退票 | `ticket:read` + `order:buy` |
| POST | `/staff/ticket-verifications` | 核销（`showId` + `code` + `requestId`） | `ticket:verify` |
| GET | `/staff/shows/{id}/admission` | 入场统计 | `ticket:verification:read` |
| GET | `/admin/operation-logs` | 操作审计日志 | `audit:read` |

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
│   └── src/test/java/        # 61 项自动化测试
├── frontend/                 # Vue 3 + Vite + nginx
├── sql/                      # 基础脚本与迁移脚本
├── docs/                     # 技术文档
├── loadtest/                 # JMeter 计划与压测脚本
└── docker-compose.yml        # 本地中间件环境
```

---

## 已知不足 / 后续

- 抢票采用 Redis 预扣与 MQ 异步落库。超时关单和退票通过同一张 Outbox 表记录回补任务，提交后同步回补 Redis，失败由定时任务重试。流程见 [06](docs/06-本地消息表与事务性Outbox.md)。
- Redis 与 MySQL 的库存回补是两步操作，进程崩在中间会短暂不一致；
- 未接 Actuator / Micrometer，缺少指标、链路追踪和告警；
- 前端覆盖登录、场馆、抢票、订单、票券与核验主流程，未做响应式适配；

---

## 文档

- [docs/README.md](docs/README.md) — 文档索引
- [01 核心链路：抢票与异步下单](docs/01-核心链路-抢票与异步下单.md)
- [02 压测实战：冷启动、峰值与防超卖](docs/02-压测实战-冷启动与峰值.md)
- [03 RBAC 与操作审计](docs/03-RBAC与操作审计.md)
- [04 电子票核销与退票](docs/04-电子票核销与退票.md)
- [05 自动化测试与 CI](docs/05-自动化测试与CI.md)
- [06 本地消息表与事务性 Outbox](docs/06-本地消息表与事务性Outbox.md)
