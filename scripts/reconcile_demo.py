"""小现场 2026-12-12 演示库升级的后续核对。默认只读，--finish 执行联调和定向修复。"""
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager, ExitStack
from datetime import timedelta, timezone
from pathlib import Path
from urllib.parse import quote
import argparse
import hashlib
import os
import re
import secrets
import socket
import subprocess
import sys
import time
import uuid
import zipfile

import jwt
import pymysql
import redis
import requests
import yaml

ROOT = Path(__file__).resolve().parents[1]
YAML = ROOT / "backend/src/main/resources/application.yaml"
SPRING = yaml.safe_load(YAML.read_text(encoding="utf-8"))["spring"]
MYSQL, REDIS, MQ = SPRING["datasource"], SPRING["data"]["redis"], SPRING["rabbitmq"]
JAR = ROOT / "backend/target/show-ticket-0.0.1-SNAPSHOT.jar"
DUMP = ROOT / "local-backups/show_ticket_pre_refund_20261212122403.sql"
DIGEST = "b641e362f6d47927e95dc2655f239243c02b783f2c650aba9b469f8bfbded116"
PREFIX = "show-ticket:"
KEPT = {*range(1, 9), *range(13, 23)}
REMOVED = {*range(9, 13), *range(9001, 9007), 9100}
OLD_VENUES = {10, 11, 13, 14}
OLD_REVIEWS = {"7", "12"}
KINDS = ("stock", "window", "order")
CN = timezone(timedelta(hours=8))
QUEUES = {f"ticket.{name}.queue" for name in ("grab", "delay", "timeout", "dead")}


def check(ok, message):
    if not ok:
        raise RuntimeError(message)


def mysql(database="show_ticket"):
    return pymysql.connect(host="127.0.0.1", user=MYSQL["username"], password=str(MYSQL["password"]),
                           database=database, charset="utf8mb4", connect_timeout=5, read_timeout=12,
                           autocommit=True)


def sql(conn, stmt, params=()):
    with conn.cursor() as cur:
        cur.execute(stmt, params)
        return cur.fetchall()


def cache(index=0):
    return redis.Redis(host=REDIS["host"], port=REDIS["port"], password=str(REDIS["password"]),
                       db=index, decode_responses=True, socket_timeout=6, socket_connect_timeout=4)


def api(path, method="GET", **kwargs):
    with requests.Session() as client:
        client.trust_env = False
        url = f"http://{MQ['host']}:15672/api/{path}"
        resp = client.request(method, url, auth=(str(MQ["username"]), str(MQ["password"])),
                              timeout=10, **kwargs)
        check(resp.ok, f"RabbitMQ 管理接口 {method} {path.split('/')[0]} 返回 {resp.status_code}")
        return resp.json() if resp.content else None


def idle(conn, r):
    rows = api("queues/show-ticket")
    seen = set()
    for row in rows:
        if row["name"] in QUEUES:
            seen.add(row["name"])
            check(row.get("state") == "running" and all(row.get(k) == 0 for k in
                  ("messages", "messages_ready", "messages_unacknowledged", "consumers")),
                  f"{row['name']} 存在未完成交易、消费者或状态未知，先确认后端已停止")
    check(seen == QUEUES or not rows, "票务队列不完整，请核对 RabbitMQ vhost")
    check(not any(c.get("vhost") == "show-ticket" for c in api("connections")),
          "show-ticket 仍有 RabbitMQ 连接")
    check(not sql(conn, "SELECT 1 FROM information_schema.processlist WHERE id<>connection_id() "
                        "AND db=database() AND command<>'Sleep'"), "MySQL 有其他活动请求")
    check(next(r.scan_iter(match=PREFIX + "order:creating:*", count=250), None) is None,
          "仍有下单请求在处理中")


def snapshot(conn):
    check(sql(conn, "SELECT DATABASE()")[0][0] == "show_ticket", "目标数据库错误")
    counts = sql(conn, "SELECT (SELECT COUNT(*) FROM tb_ticket_order),"
                       "(SELECT COUNT(*) FROM ticket),(SELECT COUNT(*) FROM ticket_verify),"
                       "(SELECT COUNT(*) FROM tb_stock_release_outbox),"
                       "(SELECT COUNT(*) FROM tb_review WHERE id IN (7,12)),"
                       "(SELECT COUNT(*) FROM tb_show),(SELECT COUNT(*) FROM tb_show_stock)")
    check(counts == ((0, 0, 0, 0, 0, 18, 18),), "升级后的业务数据已变化，停止清理")
    shows = sql(conn, "SELECT s.id,t.stock,t.begin_time,t.end_time,s.start_time "
                      "FROM tb_show s JOIN tb_show_stock t ON s.id=t.show_id "
                      "JOIN refund_policy p ON p.show_id=s.id WHERE s.status=1 "
                      "AND s.finish_time>s.start_time AND t.begin_time<LEAST(t.end_time,s.start_time)")
    venues = sql(conn, "SELECT id,type_id,x,y,name,city FROM tb_venue")
    check({s[0] for s in shows} == KEPT and {v[0] for v in venues} == set(range(1, 21))-OLD_VENUES,
          "场次或场馆已变化")
    expected = {}
    for sid, stock, *dates in shows:
        times = [str(int(d.replace(tzinfo=CN).timestamp())) for d in dates]
        expected[sid] = (str(stock), dict(zip(("begin", "end", "start"), times)))
    return expected, {v[0]: v[1:] for v in venues}


def ticket(kind, sid):
    return f"{PREFIX}ticket:{kind}:{sid}"


def plan(r, state):
    shows, venues = state
    stale = [ticket(k, i) for i in REMOVED for k in KINDS]
    stale += [PREFIX + f"cache:venue:{i}" for i in OLD_VENUES]
    stale += [PREFIX + f"review:liked:{i}" for i in OLD_REVIEWS]
    # 此次升级单独校验了订单、票券、回补表均为空，所有旧占位均失效。
    stale += [ticket("order", i) for i in KEPT]
    stale = [key for key in stale if r.exists(key)]
    members = {}
    def collect(key, ids, kind):
        if kind == "set":
            matched = {i for i in ids if r.sismember(key, i)}
        else:
            matched = {i for i in ids if r.zscore(key, i) is not None}
        if matched:
            members[key] = (kind, matched)
    collect(PREFIX + "venue:geo:5", {str(i) for i in OLD_VENUES}, "zset")
    for key in r.scan_iter(match=PREFIX + "user:collect:*", count=300):
        if key.split(":")[-1].isdigit():
            collect(key, {str(i) for i in REMOVED}, "set")
    for key in r.scan_iter(match=PREFIX + "feed:*", count=300):
        if key.split(":")[-1].isdigit():
            collect(key, OLD_REVIEWS, "zset")
    changed = [sid for sid, (value, window) in shows.items()
               if r.get(ticket("stock", sid)) != value or r.hgetall(ticket("window", sid)) != window]
    print(f"需同步 {len(changed)} 场，发现 {len(stale)} 个旧键、"
          f"{sum(len(x[1]) for x in members.values())} 个失效成员")
    return stale, members, changed


def reconcile(conn, r, state, venue_json):
    shows, venues = state
    with r.pipeline() as tx:
        watched = [ticket(k, i) for i in KEPT | REMOVED for k in KINDS]
        tx.watch(*watched)
        stale, members, changed = plan(r, state)
        for kind, *_ in venues.values():
            check(r.type(PREFIX + f"venue:geo:{kind}") in ("none", "zset"), "场馆 GEO 类型异常")
        idle(conn, r)
        check(snapshot(conn) == state, "核对期间数据发生变化")
        tx.multi()
        if stale:
            tx.delete(*stale)
        for key, (kind, ids) in members.items():
            (tx.srem if kind == "set" else tx.zrem)(key, *sorted(ids))
        for sid in changed:
            value, window = shows[sid]
            tx.set(ticket("stock", sid), value)
            tx.delete(ticket("window", sid))
            tx.hset(ticket("window", sid), mapping=window)
        for vid, (kind, x, y, *_) in venues.items():
            tx.set(PREFIX + f"cache:venue:{vid}", venue_json[vid])
            tx.execute_command("GEOADD", PREFIX + f"venue:geo:{kind}", float(x), float(y), str(vid))
        tx.execute()
    check(not any(plan(r, state)), "清理后缓存与数据库仍有差异")
    for vid, (kind, x, y, *_) in venues.items():
        pos = r.geopos(PREFIX + f"venue:geo:{kind}", str(vid))[0]
        check(pos and abs(pos[0]-float(x)) < .00001 and abs(pos[1]-float(y)) < .00001
              and r.get(PREFIX + f"cache:venue:{vid}") == venue_json[vid], "场馆缓存复核失败")
    idle(conn, r)
    check(snapshot(conn) == state, "清理后 MySQL 发生变化")
    print("演示库复核通过，18 场库存和窗口、16 个场馆及历史占位均已核对。")


def seed(tmp):
    name = sql(tmp, "SELECT DATABASE()")[0][0]
    check(re.fullmatch(r"st_check_[a-f0-9]{16}", name), "只能在本次临时库创建测试数据")
    tables = sql(tmp, "SELECT table_name FROM information_schema.tables WHERE table_schema='show_ticket' "
                      "AND table_type='BASE TABLE'")
    copy = {"tb_show_type", "tb_venue", "tb_show", "tb_show_stock", "refund_policy",
            "refund_tier", "permission", "role", "role_permission"}
    for (table,) in tables:
        check(re.fullmatch(r"[a-z_]+", table), "表名异常")
        sql(tmp, f"CREATE TABLE `{table}` LIKE show_ticket.`{table}`")
        if table in copy:
            sql(tmp, f"INSERT INTO `{table}` SELECT * FROM show_ticket.`{table}`")
    for uid, role in [(101, "USER"), (102, "STAFF")]:
        sql(tmp, "INSERT INTO tb_user(id,phone,nick_name) VALUES (%s,%s,%s)",
            (uid, f"13900000{uid}", f"IT{uid}"))
        sql(tmp, "INSERT INTO user_role SELECT %s,id FROM `role` WHERE code=%s", (uid, role))
    # 101 免费，102 跨档，103 退票和核销同时开放，104 截止后可购买，105 已开演，106 超时关单。
    for sid, price, minutes, deadline in [(101,0,90,0),(102,28000,1500,2),(103,10000,80,1),
                                          (104,2000,90,2),(105,3000,-1,0),(106,4000,300,0)]:
        sql(tmp, "INSERT INTO tb_show(id,venue_id,title,pay_value,actual_value,type,status,start_time,finish_time) "
                 "VALUES(%s,1,%s,%s,%s,1,1,NOW()+INTERVAL %s MINUTE,NOW()+INTERVAL %s MINUTE)",
            (sid, f"IT_{sid}", price, price, minutes, minutes+120))
        sql(tmp, "INSERT INTO tb_show_stock(show_id,stock,begin_time,end_time) "
                 "VALUES(%s,2,NOW()-INTERVAL 1 DAY,NOW()+INTERVAL 2 DAY)", (sid,))
        sql(tmp, "INSERT INTO refund_policy(id,show_id,refund_enabled,deadline_hours) VALUES(%s,%s,1,%s)",
            (sid, sid, deadline))
        sql(tmp, "INSERT INTO refund_tier(policy_id,before_hours,refund_percent) VALUES(%s,%s,%s)",
            (sid, deadline, 50 if sid == 102 else 100))
    sql(tmp, "INSERT INTO refund_tier(policy_id,before_hours,refund_percent) VALUES(102,24,80)")


def wait_for(fn, message, seconds=18):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if fn():
            return
        time.sleep(.15)
    raise RuntimeError(message)


@contextmanager
def isolation():
    name = "st_check_" + secrets.token_hex(8)
    index = next((i for i in range(15, 0, -1) if cache(i).dbsize() == 0), None)
    check(index, "没有空闲的 Redis 逻辑库")
    r = cache(index)
    token = PREFIX + name
    with ExitStack() as stack:
        root = stack.enter_context(mysql())
        check(name not in {v["name"] for v in api("vhosts")}, "同名 vhost 已存在")
        api("vhosts/"+name, "PUT", json={"description": name})
        stack.callback(api, "vhosts/"+name, "DELETE")
        api("permissions/"+name+"/"+quote(str(MQ["username"]), safe=""), "PUT",
            json={"configure": ".*", "write": ".*", "read": ".*"})
        sql(root, f"CREATE DATABASE {name} CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci")
        stack.callback(sql, root, f"DROP DATABASE {name}")
        tmp = stack.enter_context(mysql(name))
        seed(tmp)
        check(r.eval("if redis.call('dbsize')==0 then redis.call('set',KEYS[1],ARGV[1]); "
                     "return 1 else return 0 end", 1, token, name), "测试 Redis 库正在使用")

        def clear_test_keys():
            check(index != 0 and r.get(token) == name, "测试库归属变化，停止清理")
            # 只在刚才独占的临时逻辑库中移除本次测试产生的键。
            ids = set(KEPT) | set(range(101,107))
            keys = {ticket(k, i) for i in ids for k in KINDS}
            keys.update(PREFIX + f"cache:venue:{i}" for i in range(1,21) if i not in OLD_VENUES)
            keys.update(PREFIX + f"venue:geo:{i}" for i in range(1,5))
            keys.update({"auth:permissions:101", "auth:permissions:102", PREFIX+"rate:grab"})
            for (oid,) in sql(tmp, "SELECT id FROM tb_ticket_order"):
                keys.update((PREFIX+f"compensate:{oid}", PREFIX+f"order:creating:{oid}"))
            keys.update(r.scan_iter(match=PREFIX+"refund:confirm:101:*"))
            keys.update(r.scan_iter(match=PREFIX+"icr:order:*"))
            r.delete(*keys, token)
            check(r.dbsize() == 0, f"临时 Redis DB {index} 有未知键，未删除未知键")
        stack.callback(clear_test_keys)
        print(f"临时测试环境 {name}，Redis DB {index}，端口仅绑定本机。")
        yield tmp, name, index, r


@contextmanager
def app(name, index):
    check(re.fullmatch("st_check_[a-f0-9]{16}", name) and 0 < index < 16, "测试环境校验失败")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    key = secrets.token_hex(16)
    env = {k:v for k,v in os.environ.items() if not k.upper().startswith(("SPRING_", "APP_", "JWT_"))}
    env["SHOW_TICKET_JWT_SECRET"] = key
    url = MYSQL["url"].replace("/show_ticket?", f"/{name}?")
    check(url.startswith(f"jdbc:mysql://127.0.0.1:3306/{name}?"), "隔离 JDBC URL 错误")
    java = Path(os.environ.get("JAVA_HOME", "D:/java_code/jdk")) / "bin/java.exe"
    args = [str(java) if java.exists() else "java", "-Duser.timezone=Asia/Shanghai", "-Dfile.encoding=UTF-8", "-jar", str(JAR),
            "--server.address=127.0.0.1", f"--server.port={port}", "--app.order.timeout-ms=10000",
            "--app.grab.mode=async", "--app.warmup.enabled=true", f"--spring.datasource.url={url}",
            f"--spring.data.redis.database={index}", f"--spring.rabbitmq.virtual-host={name}",
            "--logging.level.org.springframework.boot.autoconfigure.security=ERROR"]
    log = JAR.parent / "demo-http-check.log"
    with log.open("wb") as out:
        proc = subprocess.Popen(args, env=env, cwd=ROOT, stdout=out, stderr=subprocess.STDOUT)
        try:
            def call(path, method="GET", user=101, body=None, expect=True):
                now = int(time.time())
                encoded = jwt.encode({"sub":str(user), "nickName":f"IT{user}", "icon":"",
                                      "iat":now, "exp":now+180}, key, algorithm="HS256")
                with requests.Session() as client:
                    client.trust_env = False
                    response = client.request(method, f"http://127.0.0.1:{port}"+path, json=body,
                                              headers={"Authorization":"Bearer "+encoded}, timeout=10)
                check(response.status_code == 200, f"{path} HTTP {response.status_code}")
                result = response.json()
                if expect is not None:
                    check(result.get("success") is expect, f"{path} 响应异常 {result.get('errorMsg')}")
                return result

            def ready():
                check(proc.poll() is None, f"Java 服务启动失败，检查 {log.name}")
                with socket.socket() as probe:
                    probe.settimeout(.25)
                    return probe.connect_ex(("127.0.0.1", port)) == 0
            wait_for(ready, "Spring Boot 启动超时", 100)
            yield call
        finally:
            if proc.poll() is None:
                proc.terminate()
            proc.wait(timeout=20)


def smoke(tmp, r, call, state):
    shows, venues = state
    wait_for(lambda: all(r.exists(ticket("stock", i)) for i in (*KEPT, *range(101, 107))),
             "Java 预热未完成", 35)
    for sid, (stock, window) in shows.items():
        check(r.get(ticket("stock", sid)) == stock and r.hgetall(ticket("window", sid)) == window,
              f"{sid} 号场次 Java 预热不一致")
    payload = {}
    for vid, (_, _, _, title, city) in venues.items():
        key = PREFIX + f"cache:venue:{vid}"
        payload[vid] = r.get(key)
        info = call(f"/venue/{vid}")["data"]
        check(payload[vid] and info["city"] == city and info["name"] == title, "场馆接口校验失败")
    check(call("/show/search?keyword=哈姆雷特&refundEnabled=true&start=2000-01-01T00:00:00")
          ["data"]["total"] == 1, "搜索异常")
    check(call("/show/3/refund-policy")["data"]["refundEnabled"], "场次规则异常")

    def book(sid):
        order = int(call(f"/ticket-order/grab/{sid}", "POST")["data"])
        wait_for(lambda: sql(tmp, "SELECT status FROM tb_ticket_order WHERE id=%s", (order,)) == ((1,),),
                 f"{sid} 号订单未成功落库")
        return order

    def paid(sid):
        order = book(sid)
        duplicate = call(f"/ticket-order/grab/{sid}", "POST", expect=False)
        check("重复下单" in duplicate["errorMsg"], "未拦截重复购票")
        call(f"/ticket-order/pay/{order}", "POST")
        tid = sql(tmp, "SELECT id FROM ticket WHERE order_id=%s", (order,))[0][0]
        view = call(f"/tickets/{tid}")["data"]
        check(view["status"] == "UNUSED", "支付出票失败")
        return tid, view, call(f"/tickets/{tid}/refund-preview")["data"]

    def refund(tid, preview, ok=True):
        return call(f"/tickets/{tid}/refund", "POST",
                    body={"confirmationToken":preview["confirmationToken"]}, expect=ok)

    def restored(sid, status, amount):
        def done():
            actual = sql(tmp, "SELECT o.status,o.refund_amount,t.stock FROM tb_ticket_order o "
                              "JOIN tb_show_stock t ON t.show_id=o.show_id WHERE o.show_id=%s", (sid,))
            return (actual == ((status,amount,2),) and r.get(ticket("stock",sid)) == "2"
                    and not r.sismember(ticket("order",sid), "101"))
        wait_for(done, f"{sid} 号场次未按预期回补", 30)

    closed = call("/ticket-order/grab/105", "POST", expect=False)
    check("停止售票" in closed["errorMsg"] and r.get(ticket("stock",105)) == "2", "未按开演时间停售")
    tid, _, preview = paid(104)
    check(not preview["allowed"] and preview["reasonCode"] == "DEADLINE_PASSED", "退票截止检查异常")
    tid, _, preview = paid(101)
    check(preview["refundFen"] == 0, "免费票金额异常")
    refund(tid, preview)
    refund(tid, preview, False)
    restored(101, 6, 0)
    print("开演停售、重复购票、退票截止后支付、免费票退票及重复确认通过。")
    tid, _, preview = paid(102)
    check(preview["refundFen"] == 22400, "首档试算错误")
    # 只在隔离库快进场次到下一档，保留票价、档位及确认凭据。
    sql(tmp, "UPDATE tb_show SET start_time=start_time-INTERVAL 2 HOUR WHERE id=102")
    next_quote = refund(tid, preview, False)["data"]
    check(next_quote["refundFen"] == 14000 and r.get(ticket("stock",102)) == "1"
          and sql(tmp, "SELECT status FROM ticket WHERE id=%s", (tid,)) == (("UNUSED",),), "跨档未重新确认")
    refund(tid, next_quote)
    restored(102, 6, 14000)
    tid, view, preview = paid(103)
    body = {"showId":103, "code":view["code"], "requestId":str(uuid.uuid4())}
    with ThreadPoolExecutor(2) as pool:
        a = pool.submit(refund, tid, preview, None)
        b = pool.submit(call, "/staff/ticket-verifications", "POST", 102, body, None)
        refunded, verified = a.result()["success"], b.result()["success"]
    check(refunded != verified, "核销和退票互斥异常")
    count = sql(tmp, "SELECT count(*) FROM ticket_verify WHERE ticket_id=%s", (tid,))[0][0]
    check(count == int(verified), "核销记录数量异常")
    if refunded:
        restored(103, 6, 10000)
    else:
        check(sql(tmp, "SELECT status FROM tb_ticket_order WHERE show_id=103") == ((3,),)
              and r.get(ticket("stock",103)) == "1", "核销后库存异常")
    book(106)
    restored(106, 4, None)
    wait_for(lambda: sql(tmp, "SELECT COUNT(*) FROM tb_stock_release_outbox WHERE completed_at IS NULL")
             == ((0,),), "隔离库仍有回补任务")
    print("跨档重新确认、核销和退票并发互斥、超时关单及库存回补通过。")
    return payload


def original_backup():
    check(not DUMP.parent.is_symlink() and not DUMP.is_symlink()
          and DUMP.resolve() == DUMP and DUMP.is_file()
          and hashlib.sha256(DUMP.read_bytes()).hexdigest() == DIGEST, "原备份已变化或不存在，停止操作")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--redis-check", action="store_true", help="只读比较 MySQL 与 Redis，不连接 RabbitMQ")
    mode.add_argument("--finish", action="store_true", help="隔离联调，核对并修复缓存，全部通过后删除本次备份")
    args = parser.parse_args()
    check(MYSQL["url"].startswith("jdbc:mysql://127.0.0.1:3306/show_ticket?")
          and REDIS.get("database",0) == 0 and MQ["virtual-host"] == "show-ticket"
          and REDIS["host"] == MQ["host"] == "192.168.100.130"
          and REDIS["port"] == 6379 and MQ["port"] == 5672, "项目连接配置已变，请重新核对环境")
    with mysql() as conn:
        state = snapshot(conn)
        print(f"MySQL 核对通过，18 场，总库存 {sum(int(x[0]) for x in state[0].values())}，订单及回补记录均为空。")
        r = cache()
        check(r.ping(), "Redis 不可用")
        if args.redis_check:
            stale, _, changed = plan(r, state)
            occupied = sorted(i for i in KEPT if ticket("order", i) in stale)
            print("库存或时间窗口有差异的场次", sorted(changed))
            print("有购票占位的保留场次", occupied)
            print("只读检查完成。未检查 RabbitMQ，未改动缓存或备份。")
            return
        try:
            with socket.create_connection((MQ["host"], MQ["port"]), timeout=4):
                pass
        except OSError as exc:
            raise RuntimeError(f"RabbitMQ 业务端口 {MQ['port']} 无法连接，请检查现有容器与端口映射") from exc
        idle(conn, r)
        plan(r, state)
        if not args.finish:
            print("只读检查完成，未写入。")
            return
        original_backup()
        check(JAR.is_file() and JAR.stat().st_mtime >= max(
            p.stat().st_mtime for p in (ROOT/"backend/src/main").rglob("*") if p.is_file()),
            "请先重新打包最新后端")
        with zipfile.ZipFile(JAR) as jar:
            check(yaml.safe_load(jar.read("BOOT-INF/classes/application.yaml"))["spring"] == SPRING,
                  "JAR 内的连接配置与项目不一致，请重新打包")
        # 管理接口按采样周期报告消息量，连查两次以排除刚断开的消费者及其未确认消息。
        time.sleep(6)
        idle(conn, r)
        with isolation() as (tmp, name, index, test_redis):
            with app(name, index) as call:
                venue_json = smoke(tmp, test_redis, call, state)
        reconcile(conn, r, state, venue_json)
        original_backup()
        DUMP.unlink()
        check(not DUMP.exists(), "备份未删除")
        print(f"全部通过，已删除本次备份 {DUMP.name}。")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        print("中止：", type(error).__name__, str(error)[:240], file=sys.stderr)
        sys.exit(1)
