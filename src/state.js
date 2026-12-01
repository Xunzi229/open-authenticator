export const RING = 2 * Math.PI * 15.5
export const COPY = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="9" y="9" width="11" height="11" rx="2"/><path d="M5 15V5h10"/></svg>'
export const OK = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M5 12l5 5L20 7"/></svg>'
export const ICON_UNLOCK = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="5" y="11" width="14" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 7.9-1"/></svg>'
export const ICON_GO = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M5 12l5 5L20 7"/></svg>'
export const EDIT = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z"/></svg>'
export const DEL = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M4 7h16"/><path d="M9 7V5h6v2"/><path d="M7 7l1 13h8l1-13"/></svg>'

export const PROJECT_URL = 'https://github.com/Xunzi229/open-authenticator'
export const LICENSE_URL = 'https://opensource.org/license/mit/'
export const UPDATE_CACHE_KEY = 'oa-update-cache'
export const UPDATE_MIRROR_ON_KEY = 'oa-update-mirror-on'
export const UPDATE_MIRROR_PREFIX_KEY = 'oa-update-mirror-prefix'
export const UPDATE_CUSTOM_MIRRORS_KEY = 'oa-update-custom-mirrors'
export const BUILTIN_MIRRORS = [
  { prefix: 'https://gh-proxy.com/', label: 'GitHub 镜像 · gh-proxy.com' },
  { prefix: 'https://ghfast.top/', label: 'GitHub 镜像 · ghfast.top' },
  { prefix: 'https://ghproxy.net/', label: 'GitHub 镜像 · ghproxy.net' },
]
export const DEFAULT_MIRROR = BUILTIN_MIRRORS[0].prefix
export const THEME_KEY = 'oa-theme'

export const state = { accounts: [], codes: {}, remains: {}, settings: {}, shown: new Set(), q: '', export: null, qrPage: 0 }
export const bio = { available: false, enabled: false }
export const updateState = {
  version: '',
  checking: false,
  checkedAuto: false,
  message: '',
  result: null,
  useMirror: false,
  mirrorPrefix: DEFAULT_MIRROR,
  customMirrors: [],
}

export const $ = (id) => document.getElementById(id)

export const esc = (s) => String(s || '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]))

export const fmt = (code) => {
  const s = String(code || '')
  return s.length === 6 ? `${s.slice(0, 3)} ${s.slice(3)}` : s.length === 8 ? `${s.slice(0, 4)} ${s.slice(4)}` : s
}

export function currentWindow() {
  return window.__TAURI__?.window?.getCurrentWindow?.()
}

export function currentTheme() {
  return localStorage.getItem(THEME_KEY) === 'light' ? 'light' : 'dark'
}

export function applyTheme(theme) {
  const t = theme === 'light' ? 'light' : 'dark'
  document.documentElement.dataset.theme = t
  try { localStorage.setItem(THEME_KEY, t) } catch (_) {}
  try { currentWindow()?.setTheme?.(t)?.catch?.(() => {}) } catch (_) {}
}

export function looksLikeEmail(s) {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(String(s || '').trim())
}

export function accountEmail(a) {
  const email = String(a.email || '').trim()
  if (email) return email
  const name = String(a.name || '').trim()
  return looksLikeEmail(name) ? name : ''
}
