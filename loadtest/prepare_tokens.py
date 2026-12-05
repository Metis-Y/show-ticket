"""
压测数据准备：生成 N 个登录 JWT 写入 tokens.csv。

后端鉴权已改成 JWT 无状态验签（RefreshTokenInterceptor + JwtUtil），不再查 Redis 的
show-ticket:login:token:*，所以这里不再往 Redis 写登录态，而是用同一把 HS256 密钥
签 N 个 access token（每个 userId 一个），供 500/1000 并发压测「一人一票」用。

用法：
    python prepare_tokens.py --count 1000   # 生成 1000 个 JWT 到 loadtest/tokens.csv

注意：
  - SECRET 必须与 backend 的 application.yaml 里 jwt.secret 完全一致，否则后端验签不过、全员 401；
  - token 有效期默认 2 小时，压测期间不会过期。
"""
import argparse
import base64
import hashlib
import hmac
import json
import os
import time

# 与后端 application.yaml 的 jwt.secret 保持一致
SECRET = "0123456789abcdef0123456789abcdef"
TTL_SECONDS = 60 * 120  # 2 小时

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))


def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def make_jwt(user_id: int) -> str:
    header = {"alg": "HS256", "typ": "JWT"}
    payload = {"sub": str(user_id), "iat": int(time.time()), "exp": int(time.time()) + TTL_SECONDS}
    seg = (b64url(json.dumps(header, separators=(",", ":")).encode())
           + "." + b64url(json.dumps(payload, separators=(",", ":")).encode()))
    sig = b64url(hmac.new(SECRET.encode(), seg.encode(), hashlib.sha256).digest())
    return seg + "." + sig


def main():
    ap = argparse.ArgumentParser(description="生成压测用登录 JWT（access token）")
    ap.add_argument("--count", type=int, default=500, help="虚拟用户数（= tokens.csv 行数）")
    ap.add_argument("--start-id", type=int, default=1, help="起始 userId（sub），需对应 tb_user 中真实存在且绑定 USER 角色的用户")
    ap.add_argument("--csv", default="tokens.csv", help="输出 CSV 路径（相对 loadtest/ 目录）")
    args = ap.parse_args()

    csv_path = args.csv if os.path.isabs(args.csv) else os.path.join(SCRIPT_DIR, args.csv)
    with open(csv_path, "w", encoding="utf-8", newline="") as f:
        f.write("\n".join(make_jwt(args.start_id + i) for i in range(args.count)) + "\n")

    print(f"[OK] {args.count} 个 JWT 已写入 {csv_path}（HS256，密钥须与 application.yaml jwt.secret 一致）")


if __name__ == "__main__":
    main()