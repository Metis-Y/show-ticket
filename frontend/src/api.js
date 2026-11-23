import axios from 'axios'
import { toast } from './toast'

// 统一请求出口：
// - 自动带上 access token（后端读 authorization 头验签）
// - 401 时用 refresh token 无感刷新后重试一次
// - 后端返回体 { success, data, errorMsg }，这里直接拆出 data
const request = axios.create({ baseURL: '/api', timeout: 10000 })

request.interceptors.request.use((config) => {
  const accessToken = localStorage.getItem('accessToken')
  if (accessToken) config.headers.authorization = accessToken
  return config
})

// 单飞刷新：并发多个 401 时只触发一次刷新，其余请求排队等新 token
let isRefreshing = false
let pendingRequests = []

async function refreshAccessToken() {
  const refreshToken = localStorage.getItem('refreshToken')
  if (!refreshToken) return null
  // 用原生 axios 直调，避免再走本实例的 401 拦截器造成死循环
  const resp = await axios.post('/api/user/refresh', null, { params: { refreshToken } })
  const body = resp.data
  return body.success ? body.data : null
}

function flush(newAccess) {
  pendingRequests.forEach((cb) => cb(newAccess))
  pendingRequests = []
}

request.interceptors.response.use(
  (resp) => {
    const body = resp.data
    if (body.success) return body.data
    toast(body.errorMsg || '请求失败，请稍后重试', 'err')
    return Promise.reject(new Error(body.errorMsg))
  },
  async (err) => {
    const { response, config } = err
    const needAuth = response && response.status === 401 && !config._retried && localStorage.getItem('refreshToken')
    if (needAuth) {
      if (isRefreshing) {
        // 已有请求在刷新：排队，刷新完拿新 token 重试
        return new Promise((resolve, reject) => {
          pendingRequests.push((newAccess) => {
            if (!newAccess) return reject(err)
            config.headers.authorization = newAccess
            resolve(request(config))
          })
        })
      }
      config._retried = true
      isRefreshing = true
      const newAccess = await refreshAccessToken()
      isRefreshing = false
      if (newAccess) {
        localStorage.setItem('accessToken', newAccess)
        flush(newAccess)
        config.headers.authorization = newAccess
        return request(config)
      }
      flush(null)
      localStorage.removeItem('accessToken')
      localStorage.removeItem('refreshToken')
      window.location.href = '/login'
      return Promise.reject(err)
    }
    toast('网络异常，请检查后端服务是否已启动', 'err')
    return Promise.reject(err)
  }
)

export default request