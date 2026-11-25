import { Client } from '@stomp/stompjs'
import { toast } from './toast'

// 演出开售提醒的 WebSocket 客户端（STOMP over WebSocket）
// 握手时把 access token 放在 URL query 里，后端握手拦截器验签后按 userId 定向推送
let client = null

export function connectShowRemind() {
  if (client || !localStorage.getItem('accessToken')) return

  const proto = location.protocol === 'https:' ? 'wss' : 'ws'
  const token = localStorage.getItem('accessToken')

  client = new Client({
    // 走同源 /ws：开发由 vite 代理，生产由 nginx 代理（带 Upgrade 头）
    brokerURL: `${proto}://${location.host}/ws?token=${token}`,
    reconnectDelay: 5000,
    onConnect: () => {
      client.subscribe('/user/queue/show-remind', (frame) => {
        try {
          const data = JSON.parse(frame.body)
          toast(`《${data.title}》${data.minutes} 分钟后开售，记得来抢票`, 'info')
        } catch (e) {
          // 消息格式异常时忽略，不影响连接
        }
      })
    }
  })
  client.activate()
}

export function disconnectShowRemind() {
  if (client) {
    client.deactivate()
    client = null
  }
}