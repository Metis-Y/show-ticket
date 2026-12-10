# 03 RBAC 与操作审计

## 数据库与初始化

RBAC 表与种子数据已并入 [show_ticket.sql](../sql/show_ticket.sql)。该脚本是含 `DROP TABLE` 的全量重建脚本，只用于全新库或可丢弃的测试库；已有数据先备份。默认只给种子账号 USER 角色，STAFF / ADMIN 由授权人员按已核实的账号 ID 手工绑定。

| 表 | 数据及约束 |
| --- | --- |
| `tb_user` | 复用现有账户，手机号唯一 |
| `role` | `id`、`code`、`name`，角色编码唯一 |
| `permission` | `id`、`code`、`name`，权限编码唯一 |
| `user_role` | `user_id`、`role_id` 为联合主键，另有角色到用户的反向索引 |
| `role_permission` | `role_id`、`permission_id` 为联合主键，另有权限到角色的反向索引 |
| `operation_log` | 保存事件快照。按时间、操作人加时间、模块加时间、结果加时间建立索引，主键用于相同时间的排序 |

验证码首次登录会调用独立的 `UserRegistrationService.register`。用户插入和 `USER` 绑定在同一个 MySQL 事务中，默认角色缺失也会导致注册回滚。手机号唯一键处理并发首登，竞争失败的登录请求会尝试读回已经提交的账号。客户端只提供登录数据，角色赋值由服务端固定完成。初始化脚本给当时没有角色的旧用户补上 `USER`。

| 角色 | 权限与当前用途 |
| --- | --- |
| USER | `order:buy` 抢票及支付，`order:read` 查看本人订单，`ticket:read` 查看本人电子票，`account:use` 查询用户资料及签到，`social:use` 评论、关注和收藏，`review:upload` 上传评论图片。退票同时要求 `ticket:read` 和 `order:buy` |
| STAFF | `ticket:verify` 核销票券，`ticket:verification:read` 查看演出、入场统计与核销记录 |
| ADMIN | `audit:read` 查询操作日志列表及详情 |

验票员和管理员应先完成正常账号注册，再由授权人员根据已核实的账号 ID 执行绑定。默认 SQL 数据中没有特权账号。以下示例用于配置独立的管理员账号，保留 `USER` 关联即可分配多角色。配置验票员时将 `ADMIN` 替换为 `STAFF`。

```sql
SET @staff_user_id = NULL; -- 执行前填入已核实的账号 ID
SET @staff_role = 'ADMIN';

START TRANSACTION;
INSERT INTO user_role (user_id, role_id)
SELECT u.id, r.id FROM tb_user u JOIN `role` r ON r.code = @staff_role
WHERE u.id = @staff_user_id
ON DUPLICATE KEY UPDATE role_id = user_role.role_id;

-- 独立特权账号只使用指定角色时，移除该账号的默认 USER 关联。
DELETE ur FROM user_role ur
JOIN `role` r ON r.id = ur.role_id AND r.code = 'USER'
JOIN user_role assigned ON assigned.user_id = ur.user_id
JOIN `role` privileged ON privileged.id = assigned.role_id
    AND privileged.code = @staff_role AND privileged.code IN ('ADMIN', 'STAFF')
WHERE ur.user_id = @staff_user_id;
COMMIT;
```

SQL 提交后，手动删除对应的 Redis 键 `auth:permissions:<userId>`。如果修改的是角色权限关联，先查出持有该角色的账号，再逐个清理。调整权限时应考虑正在进行的请求可能已经加载了旧权限，或者在清理后回填旧集合。当前没有跨库失效协调。

## 请求鉴权

1. Spring Security 按 HTTP 方法和路径判断公开接口、认证接口及拒绝范围。
2. `JwtAuthenticationFilter` 使用原有 `JwtUtil` 验证 access token，取出用户 ID 和已有的昵称、头像快照，兼容旧前端的裸 JWT 请求头以及 `Bearer` 格式。
3. `PermissionService` 通过账号 ID 读取最终权限。缓存未命中时，`PermissionMapper` 连接两张关联表和权限表，查询所有角色对应的去重权限编码。
4. 过滤器把 `UserDTO` 和权限集合放进 `Authentication`，写入 `SecurityContextHolder`。已有业务读取身份的 `UserHolder` 直接使用该上下文，生命周期由 Spring Security 管理。
5. `@EnableMethodSecurity` 启用 `@PreAuthorize`。接口以 `hasAuthority` 检查指定权限。订单服务继续校验当前用户与订单的归属关系，对他人订单统一返回“订单不存在”。

异步抢票的 `order:creating` 标记现在保存内部账号标识 `user:<userId>`，仅发起人能看到订单正在落库。升级前的旧值 `1` 不带归属数据，升级窗口内要等对应订单落库后才能查到。

HTTP 会话采用 `STATELESS`。原 MVC 登录拦截器及旧 UUID access token 模式已移除。已有 Redis refresh token 协议继续使用。配置 `SHOW_TICKET_JWT_SECRET` 可在多个进程或重启后复用 access token，密钥至少需要 32 字节。省略时使用每次启动生成的随机密钥，原有 refresh token 仍可换取新 access token。

| 情形 | 响应 |
| --- | --- |
| 受保护请求缺少 token，或 token 无效、过期 | HTTP 401，JSON `Result.fail`，含 `WWW-Authenticate: Bearer` |
| 身份有效但缺少权限，或路径未授予任何角色 | HTTP 403，JSON `Result.fail` |
| 无有效权限缓存且数据库查询失败 | 受保护请求返回 HTTP 503 和 `Result.fail`，公开读取按游客请求处理 |

## Redis 权限缓存

`auth:permissions:<userId>` 只存最终权限编码的 JSON 数组，由 `app.auth.permissions-ttl` 配置有效期，默认 `30m`。键不存在时查库，`[]` 是已缓存的空权限集合。Redis 读取故障、格式错误或未命中时，以数据库查询结果为准。Redis 回填失败会记录告警，当前请求仍使用已经查到的权限。数据库无结果时缓存空集合，数据库查询异常时拒绝受保护操作。

## 操作审计

`@OperationLog` 显式标记需要审计的 Spring Bean 方法，`OperationLogAspect` 使用 `@Around` 获取业务返回及异常。模拟扫码和手动输入都进入同一核销方法。核销成功和重复核销失败记为 `verify`，原请求的成功重试记为 `verify_retry`。普通登录、购票、退票、订单查询和审计日志查询均不进入切面。

| 字段 | 写入内容 |
| --- | --- |
| `user_id`、`module`、`action`、`target_id` | 操作人 ID、业务模块、动作、显式选取的内部数字主键 |
| `success`、`reason` | 执行结果和失败原因。异常使用类名，`Result.fail` 仅允许注解事先列出的固定原因，其余统一记录“业务返回失败” |
| `duration_ms`、`create_time` | 使用 `System.nanoTime` 计算方法执行耗时，使用服务器本地时间记下操作开始时间 |
| `path`、`method` | Spring MVC 路由模板和 HTTP 方法。没有 MVC 请求时可为空 |

切面会识别 `Result.success=false`、返回布尔 `false` 和异常。切面顺序为 300，事务通知为 250，使切面执行时能够注册 `afterCompletion`。事务提交后才能写成功。事务回滚或提交状态未知时，表面成功会转为失败。已经识别出的业务失败会保留原本的安全失败原因。

审计在业务方法的调用线程同步执行。核销方法内部的本地事务结束后才保存审计数据。通用切面发现尚有活动事务时，会等 `afterCompletion` 再保存。日志写入经过独立 Bean 的 `REQUIRES_NEW` 事务，写入错误只记应用日志，调用方原本的返回值或异常保持有效。审计只保存路由模板、HTTP 方法和白名单字段，核销凭证及异常原文不写入审计。核心核销事实仍由业务事务写入 `ticket_verify`。

## 接口与前端

| 方法及路径 | 要求 |
| --- | --- |
| POST `/user/code`、`/user/login`、`/user/refresh`、`/user/logout` | 不要求 access token，各接口沿用原有验证码或 refresh token 校验 |
| GET `/venue/{id}`、`/venue/of/type`、`/venue/of/name`、`/venue/uv/{id}`、`/show/list/{venueId}`、`/show-type/list`、`/review/hot` | 公开浏览 |
| GET `/user/me`、`/user/permissions` | 登录即可，权限接口返回编码数组 |
| POST `/ticket-order/grab/{id}`、`/ticket-order/pay/{id}` | `order:buy` |
| GET `/ticket-order/{id}`、`/ticket-order/of/me` | `order:read` |
| `/user/info/{id}`、`/user/{id}`、`/user/sign`、`/user/sign/count` 对应原 HTTP 方法 | `account:use` |
| 已有评论、关注、演出收藏的非公开接口 | `social:use` |
| POST `/upload/review` | `review:upload` |
| GET `/tickets`、`/tickets/{id}` | `ticket:read` |
| POST `/tickets/{id}/refund` | `ticket:read` 和 `order:buy` |
| POST `/staff/ticket-verifications` | `ticket:verify` |
| GET `/staff/shows`、`/staff/shows/{id}/admission`、`/staff/shows/{id}/verifications` | `ticket:verification:read` |
| GET `/admin/operation-logs`、`/admin/operation-logs/{id}` | `audit:read` |

已有 `GET /ws` 继续验证 JWT 握手，并对票券通知和入场统计分别校验订阅权限。演出及场馆新增和修改、旧评论图片删除接口均没有角色授权。新增 HTTP 接口需要显式配置路由匹配和方法权限。

日志列表接收 `page`、`userId`、`module`、`success`、`startTime`、`endTime`。页码从 1 开始，模块按精确值匹配，时间上下界均包含，格式为不带时区的 ISO 本地日期时间。列表返回 `Result.data` 行数组及 `Result.total` 总条数，后端固定每页 15 条，顺序为 `create_time DESC, id DESC`。失败原因和请求信息在详情返回，日志及用户 ID 使用字符串，避免 JavaScript 大整数精度问题。

Vue 进入静态路由时加载当前权限。未登录用户访问受保护页面时进入登录页，权限不足则进入访问受限页面。菜单中的“我的订单”和“操作审计”分别使用 `order:read` 和 `audit:read`。管理员页面提供筛选、分页和只读详情。

## RBAC 阶段验证记录

| 验证项 | 实际结果 |
| --- | --- |
| Vue/Vite 生产构建 | 通过，共转换 114 个模块。Windows 沙箱阻止 Vite 的原生路径解析，验证时使用临时 `preserveSymlinks` 选项，项目构建配置保持默认 |
| 后端单元测试（无中间件） | **20 项通过**：`RbacWebTests` 6 项、`PermissionServiceTests` 4 项、`OrderOwnershipTests` 2 项、`OperationLogAspectTests` 7 项、`OperationLogWriterTests` 1 项，0 失败、0 跳过 |
| 后端集成与订单回归 | **6 项通过**：`RbacDatabaseTests` 2 项、`ShowTicketApplicationTests` 3 项、`TicketOrderFlowTests` 1 项，0 失败 |
| 完整 Maven 构建 | **通过**。`spring-boot-starter-security:3.5.7` 等依赖已从阿里云镜像解析，Maven 3.9.9 + Java 21 |
| MySQL / Redis / RabbitMQ 连通 | **均连通**（MySQL 127.0.0.1:3306，Redis 与 RabbitMQ 192.168.100.130） |
| MySQL 建表与种子 | `sql/show_ticket.sql` 全量建库成功：`role` 3 个（USER/STAFF/ADMIN）、`permission` 9 个，权限关系 USER 6 项、STAFF 2 项、ADMIN 1 项，6 个种子账号绑定 USER |
| 端到端回归 | 登录 → 异步抢票 → RabbitMQ 消费落库 → 查询本人订单 → 超时关单 → 库存回补均通过。测试订单 `163041577533441` 在 60 秒超时配置下自动关单，库存从 100 扣减后回到 100，本次链路无库存漂移。当前 `app.order.timeout-ms` 已设为 `300000`（5 分钟） |
| 最小修复 | `UserServiceImpl` 验证码日志 `log.debug` 改回 `log.info`（否则登录无法从日志取码）；`RbacDatabaseTests` 日志总数断言 18→19（测试实际插入 19 条，断言少算 1 条） |

上表为上一阶段的历史实测记录。权限缓存测试模拟键过期后的读取结果。管理员日志分页由 MockMvc 调用接口并访问真实 MySQL 验证。本阶段的同步审计和 STAFF 核销验证见 [04 电子票核销与退票](04-电子票核销与退票.md)；当前全量 61 项测试的分层与覆盖见 [05 自动化测试与 CI](05-自动化测试与CI.md)。

具备依赖与中间件访问的环境中，先在测试库导入 `sql/show_ticket.sql`（会重建表，仅用于可丢弃的测试库），再从 `backend` 执行以下命令。现有预热及订单测试会读写 MySQL 和 Redis，应使用测试数据。

```powershell
mvn -Dtest=PermissionServiceTests,OrderOwnershipTests,OperationLogAspectTests,OperationLogWriterTests,RbacWebTests test
mvn -Dtest=RbacDatabaseTests,ShowTicketApplicationTests,TicketOrderFlowTests test
```
