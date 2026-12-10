# 06 超时关单和退票的库存回补

超时订单由延迟消息或定时扫单触发关闭，已支付订单由用户发起退票。两个入口共用本地事务任务表和 Redis 回补逻辑，正常路径同步处理，失败时由定时任务兜底。

## 事务提交与回补

1. 在同一个 MySQL 事务内执行关单或退票，恢复 MySQL 库存，并插入 `tb_stock_release_outbox`。`order_id` 是主键，超时关单和退票共用同一张表。
2. 提交后，事务监听器在调用线程同步执行 Redis Lua，按订单去重、恢复库存并释放限购占位。回补成功或已执行时，在独立事务中写 `completed_at`。
3. Redis 不可用或应用在提交后退出时，任务仍保留在表里。定时任务每 5 秒检查未完成任务，每条任务两次扫描处理之间至少间隔 30 秒。重试直接调用同一个回补方法。
4. Lua 成功后若在写完成时间前退出，重试会命中 Redis 去重标记并补写完成时间。

## 运行边界

- Redis 去重标记保留 24 小时，Outbox 只自动处理创建后 24 小时内的记录。超期未完成的记录留在表中，供人工核对。可以按 `completed_at IS NULL` 和 `created_at` 查找。
- 库存键缺失时释放限购占位，由现有预热流程按 MySQL 库存加载。若预热先用 MySQL 库存覆盖现有的 Redis 库存，再重放先前未完成的任务，可能重复加库存。
- Redis 回补属于提交后的操作。发生异常时，关单或退票结果以已提交的 MySQL 事务为准。
- RabbitMQ 仍负责抢票异步下单和延迟关单。关单、退票之后的库存回补通过应用和 Redis 直接完成。

全量脚本 [`sql/show_ticket.sql`](../sql/show_ticket.sql) 已包含该表。已有库若仍是旧表名，手工执行 `RENAME TABLE tb_timeout_stock_outbox TO tb_stock_release_outbox;`，并把索引 `idx_timeout_outbox_due` 改名为 `idx_stock_release_due`。
