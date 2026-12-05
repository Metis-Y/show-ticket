import { Client } from '@stomp/stompjs'
import { toast } from './toast'
import request from './api'

// 演出开售提醒的 WebSocket 客户端（STOMP over WebSocket）
// 握手时把 access token 放在 URL query 里，后端握手拦截器验签后按 userId 定向推送
let client = null
const listeners = new Set()

export function connectShowRemind() {
  if (client || !(localStorage.getItem('accessToken') || localStorage.getItem('refreshToken'))) return

  const proto = location.protocol === 'https:' ? 'wss' : 'ws'

  const connection = new Client({
    reconnectDelay: 5000,
    beforeConnect: async () => {
      try {
        await request.get('/user/me', { silentAuth: true })
      } catch {
        // 网络暂时不可用时保留重连，401 由 HTTP 客户端尝试续期。
      }
      const token = localStorage.getItem('accessToken')
      if (!token && !localStorage.getItem('refreshToken')) {
        disconnectShowRemind()
        return
      }
      connection.brokerURL = `${proto}://${location.host}/ws?token=${encodeURIComponent(token || '')}`
    },
    onConnect: () => {
      connection.subscribe('/user/queue/show-remind', (frame) => {
        try {
          const data = JSON.parse(frame.body)
          toast(`《${data.title}》${data.minutes} 分钟后开售，记得来抢票`, 'info')
        } catch (e) {
          // 消息格式异常时忽略，不影响连接
        }
      })
      // 候补派发成功：引导去支付（orderId 后端已转字符串，避免精度丢失）
      connection.subscribe('/user/queue/waitlist-result', (frame) => {
        try {
          const data = JSON.parse(frame.body)
          toast(`候补成功！订单 ${data.orderId} 已生成，请尽快支付`, 'info')
        } catch (e) {
          // 同上
        }
      })
      for (const listener of listeners) subscribe(connection, listener)
    },
    onWebSocketClose: () => {
      if (connection === client) {
        for (const listener of listeners) listener.subscription = null
      }
    }
  })
  client = connection
  connection.activate()
}

function subscribe(connection, listener) {
  listener.subscription = connection.subscribe(listener.destination, listener.invalidate)
  listener.invalidate()
}

// 每次重新订阅成功后重查 HTTP，覆盖断线期间的更新。
export function watchNotifications(destination, invalidate) {
  const listener = { destination, invalidate, subscription: null }
  listeners.add(listener)
  if (client?.connected) subscribe(client, listener)
  else connectShowRemind()
  return () => {
    if (client?.connected) listener.subscription?.unsubscribe()
    listeners.delete(listener)
  }
}

export function disconnectShowRemind() {
  if (client) {
    client.deactivate()
    client = null
    for (const listener of listeners) listener.subscription = null
  }
}
