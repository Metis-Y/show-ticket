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

// 并发 401 共用一次刷新。
let refreshing

async function refreshAccessToken() {
  const refreshToken = localStorage.getItem('refreshToken')
  if (!refreshToken) return null
  // 用原生 axios 直调，避免再走本实例的 401 拦截器造成死循环
  const resp = await axios.post('/api/user/refresh', null, { params: { refreshToken } })
  const body = resp.data
  return body.success ? body.data : null
}

request.interceptors.response.use(
  (resp) => {
    const body = resp.data
    if (resp.config.rawResult) return body
    if (body.success) return resp.config.withTotal ? body : body.data
    toast(body.errorMsg || '请求失败，请稍后重试', 'err')
    return Promise.reject(new Error(body.errorMsg))
  },
  async (err) => {
    const { response, config } = err
    if (response?.status === 401) {
      if (!config._retried && localStorage.getItem('refreshToken')) {
        config._retried = true
        if (!refreshing) {
          refreshing = refreshAccessToken().then((token) => {
            if (token) localStorage.setItem('accessToken', token)
            return token
          }).finally(() => { refreshing = undefined })
        }
        let token
        try {
          token = await refreshing
        } catch (refreshError) {
          if (!refreshError.response || refreshError.response.status >= 500) {
            toast('登录状态暂时无法刷新，请稍后重试', 'err')
            return Promise.reject(refreshError)
          }
        }
        if (token) return request(config)
      }
      localStorage.removeItem('accessToken')
      localStorage.removeItem('refreshToken')
      if (!config.silentAuth) window.location.href = '/login'
      return Promise.reject(err)
    }
    if (!config?.silentAuth) {
      toast(response?.data?.errorMsg || '网络异常，请检查后端服务是否已启动', 'err')
    }
    return Promise.reject(err)
  }
)

export default request
