import { call } from './api.js'
import { closePrompt, dismissPrompt, field, openPrompt } from './modal.js'
import {
  $,
  BUILTIN_MIRRORS,
  DEFAULT_MIRROR,
  UPDATE_CACHE_KEY,
  UPDATE_CUSTOM_MIRRORS_KEY,
  UPDATE_MIRROR_ON_KEY,
  UPDATE_MIRROR_PREFIX_KEY,
  updateState,
} from './state.js'

let refreshAboutCard = null

export function setAboutCardRefresher(fn) {
  refreshAboutCard = fn
}

export function parseSemver(raw) {
  const m = String(raw || '').trim().match(/^[vV]?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+.*)?$/)
  if (!m) return null
  return { major: Number(m[1]), minor: Number(m[2]), patch: Number(m[3]), pre: !!m[4] }
}

export function compareSemver(a, b) {
  const pa = parseSemver(a)
  const pb = parseSemver(b)
  if (!pa || !pb) return 0
  if (pa.major !== pb.major) return pa.major > pb.major ? 1 : -1
  if (pa.minor !== pb.minor) return pa.minor > pb.minor ? 1 : -1
  if (pa.patch !== pb.patch) return pa.patch > pb.patch ? 1 : -1
  if (pa.pre !== pb.pre) return pa.pre ? -1 : 1
  return 0
}

export function hasAvailableUpdate() {
  return !!(updateState.result && updateState.result.newer)
}

export function normalizeMirrorPrefix(raw) {
  const trimmed = String(raw || '').trim()
  if (!trimmed) return ''
  const testUrl = trimmed.includes('{url}') ? trimmed.replace('{url}', 'https://github.com/') : trimmed
  let parsed
  try { parsed = new URL(testUrl) } catch (_) { throw new Error('镜像地址格式无效') }
  if (parsed.protocol !== 'https:' || !parsed.hostname) throw new Error('镜像地址需以 https:// 开头')
  if (trimmed.includes('{url}')) return trimmed
  return trimmed.endsWith('/') ? trimmed : trimmed + '/'
}

export function isBuiltinMirror(prefix) {
  return BUILTIN_MIRRORS.some((m) => m.prefix === prefix)
}

export function mirrorDisplayName(prefix) {
  if (!prefix) return 'GitHub 官方源'
  const builtin = BUILTIN_MIRRORS.find((m) => m.prefix === prefix)
  if (builtin) return builtin.label
  try {
    const host = new URL(prefix.replace('{url}', 'https://github.com/')).hostname
    if (host) return '自定义镜像 · ' + host
  } catch (_) {}
  return prefix
}

export function buildUpdateDownloadUrl(assetUrl) {
  if (!assetUrl) return ''
  if (!updateState.useMirror || !updateState.mirrorPrefix) return assetUrl
  const prefix = normalizeMirrorPrefix(updateState.mirrorPrefix)
  if (!prefix) return assetUrl
  return prefix.includes('{url}') ? prefix.replace('{url}', assetUrl) : prefix + assetUrl
}

export function loadUpdatePrefs() {
  try {
    const on = localStorage.getItem(UPDATE_MIRROR_ON_KEY)
    updateState.useMirror = on === '1'
    const savedPrefix = localStorage.getItem(UPDATE_MIRROR_PREFIX_KEY)
    if (savedPrefix) {
      try { updateState.mirrorPrefix = normalizeMirrorPrefix(savedPrefix) || DEFAULT_MIRROR }
      catch (_) { updateState.mirrorPrefix = DEFAULT_MIRROR }
    }
    const rawCustom = localStorage.getItem(UPDATE_CUSTOM_MIRRORS_KEY) || ''
    updateState.customMirrors = []
    for (const line of rawCustom.split('\n')) {
      try {
        const norm = normalizeMirrorPrefix(line)
        if (norm && !isBuiltinMirror(norm) && !updateState.customMirrors.includes(norm)) {
          updateState.customMirrors.push(norm)
        }
      } catch (_) {}
    }
    const rawCache = localStorage.getItem(UPDATE_CACHE_KEY)
    if (rawCache) {
      const cached = JSON.parse(rawCache)
      if (cached && cached.latest_version && cached.release_url) {
        updateState.result = { ...cached, newer: true }
        updateState.message = `发现新版本 ${cached.latest_version}`
      }
    }
  } catch (_) {}
}

export function reconcileCachedUpdate() {
  if (!updateState.version || !updateState.result) return
  if (compareSemver(updateState.result.latest_version, updateState.version) <= 0) {
    updateState.result = null
    updateState.message = ''
    try { localStorage.removeItem(UPDATE_CACHE_KEY) } catch (_) {}
  }
  syncUpdateBadge()
}

export function saveUpdateMirrorPrefs() {
  try {
    localStorage.setItem(UPDATE_MIRROR_ON_KEY, updateState.useMirror ? '1' : '0')
    localStorage.setItem(UPDATE_MIRROR_PREFIX_KEY, updateState.mirrorPrefix)
    localStorage.setItem(UPDATE_CUSTOM_MIRRORS_KEY, updateState.customMirrors.join('\n'))
  } catch (_) {}
}

export function cacheUpdateResult(res) {
  try {
    if (res && res.newer) {
      localStorage.setItem(UPDATE_CACHE_KEY, JSON.stringify({
        latest_version: res.latest_version,
        release_url: res.release_url,
        asset_name: res.asset_name || '',
        asset_url: res.asset_url || '',
      }))
    } else {
      localStorage.removeItem(UPDATE_CACHE_KEY)
    }
  } catch (_) {}
}

export function syncUpdateBadge() {
  const has = hasAvailableUpdate()
  const btn = $('btn-set')
  if (btn) {
    btn.classList.toggle('has-badge', has)
    btn.title = has ? `设置（发现新版本 ${updateState.result.latest_version}）` : '设置'
  }
  $('sheet')?.querySelector('.settings-tabs [data-tab="about"]')?.classList.toggle('alert', has)
}

export async function runUpdateCheck(silent = false) {
  if (updateState.checking) return
  updateState.checking = true
  if (!silent) {
    updateState.message = '正在联系 GitHub…'
    if (refreshAboutCard) refreshAboutCard()
  }
  try {
    const res = await call('check_update')
    if (res.current_version) updateState.version = String(res.current_version)
    updateState.result = {
      latest_version: res.latest_version || '',
      release_url: res.release_url || '',
      asset_name: res.asset_name || '',
      asset_url: res.asset_url || '',
      newer: !!res.newer,
    }
    cacheUpdateResult(updateState.result)
    updateState.message = updateState.result.newer
      ? `发现新版本 ${updateState.result.latest_version}`
      : `已是最新版本（${updateState.result.latest_version}）`
  } catch (e) {
    if (!silent) {
      updateState.message = `检查失败：${e.message || '请检查网络'}`
    }
  } finally {
    updateState.checking = false
    syncUpdateBadge()
    if (refreshAboutCard) refreshAboutCard()
  }
}

export function openAddMirrorPrompt() {
  openPrompt(`
    <h2>添加自定义镜像源</h2>
    <p class="hint">输入以 https:// 开头的镜像前缀（将自动拼接完整 GitHub 下载地址），也支持 {url} 占位符。</p>
    ${field('custom-mirror', '镜像地址', '', 'placeholder="https://gh-proxy.com/" spellcheck="false" autocomplete="off" autofocus')}
    <p class="err" id="mirror-err"></p>
    <div class="row-btns">
      <button type="button" class="ghost" id="mirror-cancel">取消</button>
      <button type="button" class="primary" id="mirror-ok">添加并使用</button>
    </div>
  `, closePrompt)
  $('mirror-cancel').onclick = closePrompt
  $('prompt').onclick = (e) => { if (e.target.id === 'prompt') dismissPrompt() }
  const submit = () => {
    const raw = $('prompt-sheet').querySelector('[name="custom-mirror"]')?.value || ''
    if (!raw.trim()) {
      $('mirror-err').textContent = '请输入镜像地址'
      return
    }
    try {
      const norm = normalizeMirrorPrefix(raw)
      if (!isBuiltinMirror(norm) && !updateState.customMirrors.includes(norm)) {
        updateState.customMirrors.push(norm)
      }
      updateState.mirrorPrefix = norm
      updateState.useMirror = true
      saveUpdateMirrorPrefs()
      closePrompt()
      if (refreshAboutCard) refreshAboutCard()
    } catch (e) {
      $('mirror-err').textContent = e.message
    }
  }
  $('mirror-ok').onclick = submit
  $('prompt-sheet').querySelector('[name="custom-mirror"]')?.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { e.preventDefault(); submit() }
  })
}
