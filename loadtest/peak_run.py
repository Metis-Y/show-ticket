"""
ShowTicket 抢票峰值压测编排。

流程（每个被测轮）：
  1. 复位：清 MQ、清该场次订单/票/核销、重置 MySQL 与 Redis 库存、清一人一票占位
  2. 非 GUI 跑 JMeter，输出原始 JTL + JMeter 自带 HTML 报告
  3. 等 ticket.grab.queue 落库（ready/unacked=0），统计最终落库
  4. 清延迟/超时/死信队列，不等 5 分钟自动关单

额外做：权限缓存预热（1500 用户）、冷启动预热轮（丢弃）、超卖验证轮。
"""
import argparse
import base64
import csv
import json
import os
import shutil
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request

import redis

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LOADTEST = os.path.join(ROOT, "loadtest")
APP_YAML = os.path.join(ROOT, "backend", "src", "main", "resources", "application.yaml")
JMETER_BAT = r"D:\develop\JMeter\apache-jmeter-5.6.3\apache-jmeter-5.6.3\bin\jmeter.bat"
JAVA_HOME = r"D:\java_code\jdk"
JMX = os.path.join(LOADTEST, "benchmark.jmx")
RESULTS = os.path.join(LOADTEST, "results")

QUEUES = ("ticket.delay.queue", "ticket.timeout.queue", "ticket.grab.queue", "ticket.dead.queue")


def yaml_pw(key):
    lines = open(APP_YAML, encoding="utf-8").read().splitlines()
    for i, l in enumerate(lines):
        if l.strip() == key:
            for nxt in lines[i + 1:i + 8]:
                if "password:" in nxt:
                    return nxt.split("password:")[1].strip()
    raise RuntimeError(f"{key} password not found")


MYSQL_PW = yaml_pw("datasource:")
REDIS_PW = yaml_pw("redis:")
REDIS_HOST = "192.168.100.130"
MQ_MGMT = "http://192.168.100.130:15672"
MQ_VHOST = "show-ticket"
MQ_USER, MQ_PW = "admin", "123"


def db(sql):
    env = dict(os.environ, MYSQL_PWD=MYSQL_PW)
    p = subprocess.run(["mysql", "-h127.0.0.1", "-uroot", "--default-character-set=utf8mb4",
                        "-D", "show_ticket", "-N", "-B", "-e", sql],
                       capture_output=True, text=True, env=env)
    if p.returncode != 0:
        raise RuntimeError("mysql failed: " + p.stderr.strip())
    return p.stdout.strip()


def redis_client():
    return redis.Redis(host=REDIS_HOST, port=6379, password=REDIS_PW, decode_responses=True)


def mq_url(suffix):
    vhost = urllib.parse.quote(MQ_VHOST, safe="")
    return f"{MQ_MGMT}/api/queues/{vhost}/{suffix}"


def mq_req(suffix, method="GET"):
    auth = base64.b64encode(f"{MQ_USER}:{MQ_PW}".encode()).decode()
    req = urllib.request.Request(mq_url(suffix), method=method)
    req.add_header("Authorization", f"Basic {auth}")
    with urllib.request.urlopen(req, timeout=5) as resp:
        return json.load(resp) if method == "GET" else None


def purge(names):
    for q in names:
        try:
            mq_req(f"{q}/contents", "DELETE")
        except urllib.error.HTTPError as e:
            if e.code != 404:
                print(f"  [WARN] purge {q} HTTP {e.code}")
        except Exception as e:
            print(f"  [WARN] purge {q}: {e}")


def grab_queue_stats():
    try:
        d = mq_req("ticket.grab.queue")
        return d.get("messages_ready", 0), d.get("messages_unacknowledged", 0)
    except Exception:
        return None


def wait_grab_drain(timeout, label):
    deadline = time.time() + timeout
    while time.time() < deadline:
        s = grab_queue_stats()
        if s is None:
            print(f"  [{label}] MQ 管理台不可达，跳过落库等待")
            return False
        ready, unacked = s
        if ready == 0 and unacked == 0:
            print(f"  [{label}] 抢票队列已落库（ready=0, unacked=0）")
            return True
        time.sleep(1)
    print(f"  [{label}] 等待超时，抢票队列仍有残留: {grab_queue_stats()}")
    return False


def reset_round(r, show, stock):
    purge(QUEUES)
    db(f"DELETE FROM ticket_verify WHERE ticket_id IN (SELECT id FROM ticket WHERE show_id={show})")
    db(f"DELETE FROM ticket WHERE show_id={show}")
    db(f"DELETE FROM tb_ticket_order WHERE show_id={show}")
    db(f"UPDATE tb_show_stock SET stock={stock} WHERE show_id={show}")
    r.set(f"show-ticket:ticket:stock:{show}", str(stock))
    r.delete(f"show-ticket:ticket:order:{show}")
    print(f"  [reset] show={show} stock={stock}，订单/票/核销/占位/MQ 已清")


def parse_jtl(path):
    stamps = []
    total = success = 0
    elapsed = []
    with open(path, encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        for row in reader:
            total += 1
            ok = str(row.get("success", "")).strip().lower() == "true"
            success += 1 if ok else 0
            try:
                ts = int(row["timeStamp"])
                el = int(row["elapsed"])
            except (KeyError, ValueError):
                continue
            elapsed.append(el)
            if ok:
                stamps.append(ts // 1000)
    buckets = {}
    for s in stamps:
        buckets[s] = buckets.get(s, 0) + 1
    max1s = max(buckets.values()) if buckets else 0
    elapsed.sort()
    p99 = elapsed[int(len(elapsed) * 0.99) - 1] if elapsed else 0
    avg = int(sum(elapsed) / len(elapsed)) if elapsed else 0
    return {"total": total, "http_success": success, "http_error": total - success,
            "max_1s_success_qps": max1s, "avg_ms": avg, "p99_ms": p99,
            "buckets": buckets}


def run_jmeter(threads, ramp, show, tag, log, loops=1):
    jtl = os.path.join(RESULTS, f"{tag}.jtl")
    html = os.path.join(RESULTS, f"{tag}-report")
    for p in (jtl,):
        if os.path.exists(p):
            os.remove(p)
    if os.path.isdir(html):
        shutil.rmtree(html)
    env = dict(os.environ, JAVA_HOME=JAVA_HOME)
    env["PATH"] = JAVA_HOME + r"\bin;" + env.get("PATH", "")
    cmd = (f'"{JMETER_BAT}" -n -t "{JMX}" -j "{log}" '
           f'-Jthreads={threads} -Jramp={ramp} -Jshow={show} -Jloops={loops} '
           f'-Jjmeter.save.saveservice.output_format=csv '
           f'-l "{jtl}" -e -o "{html}"')
    t0 = time.time()
    p = subprocess.run(cmd, shell=True, env=env, cwd=LOADTEST,
                       capture_output=True, text=True, encoding="utf-8", errors="replace")
    dur = time.time() - t0
    if p.returncode != 0:
        raise RuntimeError(f"JMeter failed rc={p.returncode}: {p.stderr[-800:]}")
    return jtl, html, dur


def snapshot(show):
    orders = int(db(f"SELECT COUNT(*) FROM tb_ticket_order WHERE show_id={show} AND status IN (1,2,3)"))
    all_orders = int(db(f"SELECT COUNT(*) FROM tb_ticket_order WHERE show_id={show}"))
    db_stock = int(db(f"SELECT stock FROM tb_show_stock WHERE show_id={show}"))
    r = redis_client()
    rstock = r.get(f"show-ticket:ticket:stock:{show}")
    rset = r.scard(f"show-ticket:ticket:order:{show}")
    return {"db_orders": orders, "db_orders_all": all_orders, "db_stock": db_stock,
            "redis_stock": int(rstock) if rstock is not None else None, "redis_order_set": rset}


def prewarm_permissions():
    codes = [row for row in db(
        "SELECT DISTINCT p.code FROM role r JOIN role_permission rp ON rp.role_id=r.id "
        "JOIN permission p ON p.id=rp.permission_id WHERE r.code='USER'").splitlines() if row]
    value = json.dumps(codes)
    r = redis_client()
    pipe = r.pipeline()
    n = 0
    for uid in range(200001, 201501):
        pipe.set(f"auth:permissions:{uid}", value, ex=7200)
        n += 1
        if n % 500 == 0:
            pipe.execute()
    pipe.execute()
    print(f"[prewarm] 已预热 {n} 个用户权限缓存，权限集={codes}")
    return n


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--show", type=int, default=9100)
    ap.add_argument("--stock", type=int, default=3000)
    ap.add_argument("--threads", default="500,1000,1500")
    ap.add_argument("--ramp", type=float, default=1.0)
    ap.add_argument("--drain-timeout", type=float, default=120)
    ap.add_argument("--warmup", type=int, default=200, help="冷启动预热轮线程数，0=跳过")
    ap.add_argument("--oversell-stock", type=int, default=300)
    args = ap.parse_args()
    os.makedirs(RESULTS, exist_ok=True)

    r = redis_client()
    r.ping()
    prewarm_permissions()

    rounds = []
    logs = os.path.join(RESULTS, "jmeter.log")

    if args.warmup > 0:
        print(f"\n=== 冷启动预热轮 {args.warmup} 线程（丢弃）===")
        reset_round(r, args.show, args.stock)
        run_jmeter(args.warmup, args.ramp, args.show, "warmup", logs)
        wait_grab_drain(args.drain_timeout, "warmup")
        purge(QUEUES)
        print("  [warmup] 已丢弃")

    for n in [int(x) for x in args.threads.split(",") if x.strip()]:
        print(f"\n=== 梯度 {n} 线程 ===")
        reset_round(r, args.show, args.stock)
        jtl, html, dur = run_jmeter(n, args.ramp, args.show, str(n), logs)
        drained = wait_grab_drain(args.drain_timeout, str(n))
        m = parse_jtl(jtl)
        snap = snapshot(args.show)
        accepted = args.stock - snap["redis_stock"]
        rec = {"threads": n, "stock": args.stock, "wall_s": round(dur, 2),
               "jtl": os.path.relpath(jtl, ROOT), "html": os.path.relpath(html, ROOT),
               "drained": drained, "accepted_redis": accepted, **m, **snap,
               "oversold": snap["db_stock"] < 0 or accepted > args.stock,
               "landed_match": snap["db_orders"] == m["http_success"] == accepted}
        rounds.append(rec)
        print(f"  线程 {n}: HTTP {m['total']} / 成功 {m['http_success']} / 错误 {m['http_error']} / "
              f"最高1秒受理 {m['max_1s_success_qps']} QPS / P99 {m['p99_ms']}ms / "
              f"受理 {accepted} / 落库 {snap['db_orders']}")
        purge(("ticket.delay.queue", "ticket.timeout.queue", "ticket.dead.queue"))

    # 超卖验证轮
    print(f"\n=== 超卖验证轮 {args.oversell_stock} 票 + 1500 并发 ===")
    reset_round(r, args.show, args.oversell_stock)
    jtl, html, dur = run_jmeter(1500, args.ramp, args.show, "oversell", logs)
    wait_grab_drain(args.drain_timeout, "oversell")
    m = parse_jtl(jtl)
    snap = snapshot(args.show)
    accepted = args.oversell_stock - snap["redis_stock"]
    oversell = {
        "stock": args.oversell_stock, "threads": 1500, "wall_s": round(dur, 2),
        "jtl": os.path.relpath(jtl, ROOT), "html": os.path.relpath(html, ROOT),
        "accepted_redis": accepted, "max_1s_success_qps": m["max_1s_success_qps"],
        **snap,
        "no_oversell": snap["db_stock"] == 0 and snap["db_orders"] == args.oversell_stock
                       and accepted == args.oversell_stock,
    }
    print(f"  受理 {accepted} / 落库 {oversell['db_orders']} / DB 库存 {oversell['db_stock']} / "
          f"无超卖={oversell['no_oversell']}")
    purge(QUEUES)

    summary = {"show": args.show, "stock": args.stock, "ramp": args.ramp,
               "rounds": rounds, "oversell": oversell}
    with open(os.path.join(RESULTS, "summary.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2)
    print("\n[OK] 汇总写入", os.path.join(RESULTS, "summary.json"))


if __name__ == "__main__":
    main()