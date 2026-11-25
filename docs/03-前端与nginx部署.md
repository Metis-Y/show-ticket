# 03 前端与 nginx 部署（nginx 用法）

> 这份只讲 nginx 在本项目怎么用：同源反代、静态托管、WebSocket 代理。前端页面细节不展开。

## 1. 为什么用 nginx 反代而不是后端开 CORS

| 方案 | 问题 |
| --- | --- |
| 后端 `@CrossOrigin` / CORS 配置 | 预检请求增加延迟；带凭证时 `Allow-Origin` 不能为 `*`；生产通常不允许任意来源 |
| nginx 同源反代（选用） | 前端请求 `/api/**`，nginx 转发到 8081，浏览器看来同源、无跨域；和生产部署形态一致 |

## 2. nginx.conf 三件事

```nginx
# ① 静态托管：/ 指向构建产物，try_files 支持 history 路由刷新不 404
location / {
    root "D:/quan_zhan/show-ticket/frontend/dist";
    try_files $uri $uri/ /index.html;
}

# ② 接口反代：末尾斜杠会剥掉 /api 前缀（最容易踩的坑）
location /api/ {
    proxy_pass http://127.0.0.1:8081/;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
}

# ③ WebSocket 反代：必须带 Upgrade / Connection 头和 HTTP 1.1，否则握手失败
location /ws {
    proxy_pass http://127.0.0.1:8081/ws;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_set_header Host $host;
    proxy_read_timeout 3600s;
}
```

## 3. 开发 vs 生产

- 开发：`npm run dev`，vite 自带 `/api`（剥前缀）、`/ws`（`ws: true`）代理到 8081。
- 生产：`npm run build` → `frontend/nginx/start.bat`（nginx 以项目目录为 prefix 启动，不动系统 nginx 的配置）。

## 4. 部署拓扑

```
浏览器 → nginx:8080 ─┬─ /      → frontend/dist
                     ├─ /api   → backend:8081
                     └─ /ws    → backend:8081（Upgrade）
backend:8081 → MySQL 本机 / Redis 虚拟机 / RabbitMQ 虚拟机(docker, vhost show-ticket)
```

## 5. 面试追问

- history 路由刷新 404 怎么解决？→ `try_files $uri $uri/ /index.html;`
- WebSocket 反代忘了 Upgrade 会怎样？→ 握手被拒、连接建不起来，前端表现为反复重连失败
- 为什么不用后端 CORS？→ 同源反代免预检、形态与生产一致、不向任意来源开放