import { post, get } from './http'
import type { AuthResult, PermissionView, SmsCodeResult } from './types'

export function login(username: string, password: string): Promise<AuthResult> {
  return post<AuthResult>('/auth/login', { username, password })
}

export function register(username: string, password: string, nickname?: string): Promise<AuthResult> {
  return post<AuthResult>('/auth/register', { username, password, nickname })
}

/** 发送短信验证码（演示模式：响应直接带验证码，前端顶部通知展示） */
export function sendSmsCode(phone: string): Promise<SmsCodeResult> {
  return post<SmsCodeResult>('/auth/sms-code', { phone })
}

/** 手机号 + 验证码登录；未注册手机号会自动创建顾客账号 */
export function smsLogin(phone: string, code: string): Promise<AuthResult> {
  return post<AuthResult>('/auth/sms-login', { phone, code })
}

/** 当前管理员的子角色与权限码（非管理员返回空） */
export function fetchPermissions(): Promise<PermissionView> {
  return get<PermissionView>('/auth/permissions', undefined, 10000)
}
