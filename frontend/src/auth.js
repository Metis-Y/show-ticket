import { shallowRef } from 'vue'
import request from './api'

const permissions = shallowRef(new Set())

export function hasPermission(permission) {
  return permissions.value.has(permission)
}

export function hasSession() {
  return Boolean(localStorage.getItem('accessToken') || localStorage.getItem('refreshToken'))
}

export async function loadPermissions() {
  permissions.value = new Set()
  if (hasSession()) {
    const codes = await request.get('/user/permissions', { silentAuth: true })
    permissions.value = new Set(codes)
  }
}
