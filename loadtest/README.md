# 压测脚本

峰值方法与完整数据见 [docs/02 压测实战](../docs/02-压测实战-冷启动与峰值.md)。这里只列脚本和每轮操作顺序。

## 文件

| 文件 | 作用 |
| --- | --- |
| `benchmark.jmx` | 参数化 JMX：`-Jthreads` 线程数、`-Jloops` 每线程循环、`-Jramp` 启动秒数、`-Jshow` 演出 ID |
| `prepare_tokens.py` | 用与后端相同的 HS256 密钥签发 N 个 access token，写入 `tokens.csv`（不入库） |
| `seed_show_9100.sql` | 只在独立压测库创建 9100 场次、库存和退票规则，不覆盖已有场次 |
| `reset_round.py` | 轮间复位：清票/核销/订单、重置 DB 与 Redis 库存、清一人一票占位；`--purge-mq` 顺带清四个队列并等待在途消息排空 |
| `peak_run.py` | 编排权限预热、梯度轮、落库等待与 DB/Redis 快照，汇总写 `results/summary.json` |
| `grab.jmx` / `grab-1000.jmx` | 早期 GUI 直跑版（500 / 1000 两档），保留作对照 |
| `results/` | JTL 与 JMeter HTML 报告（运行产物，`.gitignore` 排除） |

## 前置条件

1. 使用独立压测库、Redis 和 RabbitMQ vhost。先核对后端和脚本的连接配置，避免重置演示数据或清空其他环境的消息。
2. 普通初始化脚本不再创建 9100。选中已初始化且含 1 号场馆的压测库，首次运行 [seed_show_9100.sql](seed_show_9100.sql) 创建场次，再启动后端（8081）预热库存和时间窗口。复用压测库时先确认场次尚在售，轮间复位不会延长售票期。
3. 用户 200001–201500 存在于 `tb_user` 且绑定 USER 角色；
4. `prepare_tokens.py` 里的 `SECRET` 与后端 `jwt.secret`（环境变量 `SHOW_TICKET_JWT_SECRET`）完全一致；
5. JMeter 5.6 可用，千级线程需要把堆调到 3g。

## 每轮标准流程

```bash
cd D:\quan_zhan\show-ticket

# 1) 造 1500 个 token（userId 200001 起）
python loadtest/prepare_tokens.py --count 1500 --start-id 200001

# 2) 复位：库存 3000、订单/票/核销清空、MQ 清空
python loadtest/reset_round.py --purge-mq --show 9100 --stock 3000

# 3) 预热轮（丢弃），例如 100 线程 × 1 循环
jmeter -n -t loadtest/benchmark.jmx -Jthreads=100 -Jloops=1 -Jramp=1 -Jshow=9100 \
  -l loadtest/results/warmup.jtl -e -o loadtest/results/warmup-report

# 4) 复位后再跑正式轮：100 线程 × 15 循环（连接复用）
python loadtest/reset_round.py --purge-mq --show 9100 --stock 3000
jmeter -n -t loadtest/benchmark.jmx -Jthreads=100 -Jloops=15 -Jramp=1 -Jshow=9100 \
  -l loadtest/results/reuse_100x15.jtl -e -o loadtest/results/reuse_100x15-report
```

跑完一轮先等 `ticket.grab.queue` 的 ready/unacked 归零，再取 DB/Redis 快照；不等 5 分钟自动关单，直接 `reset_round.py --purge-mq` 清掉延迟/超时/死信消息，进入下一轮。

防超卖复验：`reset_round.py --stock 300`，再跑 1500 个请求，断言 Redis 只受理 300、DB 订单 300、库存归零。

## 口径与注意事项

- 业务拒绝（售罄/限购/未开票）是 **HTTP 200 + success:false**，不计入 JMeter Error%；峰值统计只算 HTTP 成功请求；
- 重启后端后的第一轮是冷启动，必须丢弃；稳态从第二轮起算；
- 一次性起 1000/1500 线程会打满 Tomcat accept 队列、出现 `Connection refused`，那是客户端建连问题，不是业务错误；用「线程 × 循环」复用长连接测受理能力；
- 每轮用新的 `-l` 文件，避免聚合报告跨轮累加；
- 同机压测的数字只用于轮间对比，不能当后端绝对容量。
