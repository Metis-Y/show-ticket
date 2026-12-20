import { Client } from '@stomp/stompjs'
import request from './api'

// 票券页和验票页按需订阅，最后一个订阅取消时断开连接。
let client = null
const listeners = new Set()

function connectNotifications() {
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
      if (connection !== client) return
      const token = localStorage.getItem('accessToken')
      if (!token && !localStorage.getItem('refreshToken')) {
        disconnectNotifications()
        return
      }
      connection.brokerURL = `${proto}://${location.host}/ws?token=${encodeURIComponent(token || '')}`
    },
    onConnect: () => {
      if (connection !== client) return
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
  else connectNotifications()
  return () => {
    if (client?.connected) listener.subscription?.unsubscribe()
    listeners.delete(listener)
    if (!listeners.size) disconnectNotifications()
  }
}

export function disconnectNotifications() {
  if (client) {
    client.deactivate()
    client = null
    for (const listener of listeners) listener.subscription = null
  }
}
