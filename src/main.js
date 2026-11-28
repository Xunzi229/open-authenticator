const RING = 2 * Math.PI * 15.5
const COPY = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="9" y="9" width="11" height="11" rx="2"/><path d="M5 15V5h10"/></svg>'
const OK = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M5 12l5 5L20 7"/></svg>'
const ICON_UNLOCK = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="5" y="11" width="14" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 7.9-1"/></svg>'
const ICON_GO = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M5 12l5 5L20 7"/></svg>'
const EDIT = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z"/></svg>'
const DEL = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M4 7h16"/><path d="M9 7V5h6v2"/><path d="M7 7l1 13h8l1-13"/></svg>'

let state = { accounts: [], codes: {}, remains: {}, settings: {}, shown: new Set(), q: '', export: null, qrPage: 0 }
let bio = { available: false, enabled: false }
const PROJECT_URL = 'https://github.com/Xunzi229/open-authenticator'
const LICENSE_URL = 'https://opensource.org/license/mit/'
const UPDATE_CACHE_KEY = 'oa-update-cache'
const UPDATE_MIRROR_ON_KEY = 'oa-update-mirror-on'
const UPDATE_MIRROR_PREFIX_KEY = 'oa-update-mirror-prefix'
const UPDATE_CUSTOM_MIRRORS_KEY = 'oa-update-custom-mirrors'
const BUILTIN_MIRRORS = [
  { prefix: 'https://gh-proxy.com/', label: 'GitHub 镜像 · gh-proxy.com' },
  { prefix: 'https://ghfast.top/', label: 'GitHub 镜像 · ghfast.top' },
  { prefix: 'https://ghproxy.net/', label: 'GitHub 镜像 · ghproxy.net' },
]
const DEFAULT_MIRROR = BUILTIN_MIRRORS[0].prefix
let updateState = {
  version: '',
  checking: false,
  checkedAuto: false,
  message: '',
  result: null,
  useMirror: true,
  mirrorPrefix: DEFAULT_MIRROR,
  customMirrors: [],
}
let refreshAboutCard = null
let timer = null
let clipTimer = null
let isSetup = false
let lastActivity = 0
let promptDismiss = null
let promptReturnFocus = null

function invoke(name, args) {
  return window.__TAURI__.core.invoke(name, args)
}

async function call(name, args = {}) {
  try {
    const res = await invoke(name, args)
    if (res && res.ok === false) throw new Error(res.error || '失败')
    return res || { ok: true }
  } catch (e) {
    throw new Error(String(e?.message || e).replace(/^Error:\s*/, ''))
  }
}

const THEME_KEY = 'oa-theme'
const $ = (id) => document.getElementById(id)
function currentTheme() {
  return localStorage.getItem(THEME_KEY) === 'light' ? 'light' : 'dark'
}
function applyTheme(theme) {
  const t = theme === 'light' ? 'light' : 'dark'
  document.documentElement.dataset.theme = t
  try { localStorage.setItem(THEME_KEY, t) } catch (_) {}
  try { currentWindow()?.setTheme?.(t)?.catch?.(() => {}) } catch (_) {}
}
const esc = (s) => String(s || '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]))
const fmt = (code) => {
  const s = String(code || '')
  return s.length === 6 ? `${s.slice(0, 3)} ${s.slice(3)}` : s.length === 8 ? `${s.slice(0, 4)} ${s.slice(4)}` : s
}
function hue(s) {
  let h = 0
  for (const c of String(s || '')) h = (h * 33 + c.charCodeAt(0)) >>> 0
  return h % 360
}
const EMAIL_COLORS = [
  ['#5ac8fa', '#0369a1'],
  ['#32d74b', '#15803d'],
  ['#ffd60a', '#a16207'],
  ['#ff9f0a', '#c2410c'],
  ['#ff6482', '#be123c'],
  ['#bf5af2', '#7e22ce'],
  ['#64b5ff', '#1d4ed8'],
  ['#5eead4', '#0f766e'],
  ['#ffb340', '#b45309'],
  ['#ff6961', '#b91c1c'],
  ['#a5b4fc', '#4338ca'],
  ['#a3e635', '#3f6212'],
]
function emailTone(email) {
  let h = 0
  for (const c of String(email || '').toLowerCase()) h = (h * 33 + c.charCodeAt(0)) >>> 0
  return EMAIL_COLORS[h % EMAIL_COLORS.length]
}
function avatarStyle(name) {
  const h = hue(name)
  return `background:linear-gradient(180deg,hsl(${h} 42% 46%),hsl(${h} 48% 32%))`
}
function avatarSource(a) {
  return String(a.name || '').trim() || accountEmail(a) || String(a.issuer || '').trim() || '?'
}
function avatarInitial(a) {
  const src = avatarSource(a)
  const ch = [...src][0] || '?'
  return ch.toUpperCase()
}

function looksLikeEmail(s) {
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(String(s || '').trim())
}

function accountEmail(a) {
  const email = String(a.email || '').trim()
  if (email) return email
  const name = String(a.name || '').trim()
  return looksLikeEmail(name) ? name : ''
}

function groups(accounts) {
  const q = state.q.trim().toLowerCase()
  const out = []
  const map = new Map()
  for (const a of accounts) {
    const blob = [a.issuer, a.name, a.email, a.notes].join(' ').toLowerCase()
    if (q && !blob.includes(q)) continue
    if (!map.has(a.issuer)) {
      const g = { issuer: a.issuer || '其他', items: [] }
      map.set(a.issuer, g)
      out.push(g)
    }
    map.get(a.issuer).items.push(a)
  }
  for (const g of out) {
    g.items.sort((a, b) =>
      avatarSource(a).localeCompare(avatarSource(b), 'zh-CN', { sensitivity: 'base', numeric: true })
    )
  }
  return out
}

function paintList() {
  const el = $('list')
  const gs = groups(state.accounts)
  if (!gs.length) {
    el.innerHTML = '<div class="empty"><strong>还没有账号</strong>用右上角 + 添加，或从导入导出里扫入 Google 验证器二维码。</div>'
    return
  }
  el.innerHTML = gs.map((g) => `
    <div class="group">
      <div class="label">${esc(g.issuer)}</div>
      <div class="card-list">
      ${g.items.map((a) => {
        const shown = state.shown.has(a.id)
        const danger = Number(state.remains[a.id] || a.period || 30) <= 5
        const code = shown ? fmt(state.codes[a.id] || '') : (a.digits === 8 ? '•••• ••••' : '••• •••')
        const email = accountEmail(a)
        const rawName = String(a.name || '').trim()
        const title = (email && rawName === email) ? (a.issuer || rawName) : (rawName || a.issuer || '未命名')
        const showEmailRow = !!email
        const showTitle = title && title !== email
        const notes = String(a.notes || '').trim()
        const [emailDark, emailLight] = showEmailRow ? emailTone(email) : ['', '']
        return `<div class="row ${shown ? 'shown' : ''} ${danger && shown ? 'danger' : ''} ${showEmailRow ? 'has-email' : ''} ${showEmailRow && notes ? 'has-notes' : ''}" data-id="${a.id}" data-email="${esc(email)}">
          <div class="avatar" style="${avatarStyle(avatarSource(a))}">${esc(avatarInitial(a))}</div>
          <div class="meta">
            ${showTitle || !showEmailRow ? `<div class="name">${esc(showTitle ? title : (title || '未命名'))}</div>` : ''}
            ${notes && !showEmailRow ? `<div class="note">${esc(notes)}</div>` : ''}
          </div>
          <div class="code-wrap" data-act="toggle"><div class="code">${code}</div></div>
          <button class="copy" type="button" data-act="copy" title="复制验证码">${COPY}</button>
          <button class="edit" type="button" data-act="edit">${EDIT}</button>
          <button class="del" type="button" data-act="del">${DEL}</button>
          ${showEmailRow ? `<div class="email-line" data-act="copy-email">
            <span class="email" style="--ed:${emailDark};--el:${emailLight}">${esc(email)}</span>
            <button class="copy-email" type="button" data-act="copy-email" title="复制邮箱">${COPY}</button>
          </div>` : ''}
          ${showEmailRow && notes ? `<div class="note-line">${esc(notes)}</div>` : ''}
        </div>`
      }).join('')}
      </div>
    </div>`).join('')
}

function paintRing() {
  const active = state.accounts
    .map((a) => ({ remain: Number(state.remains[a.id] || a.period || 30), period: Number(a.period || 30) }))
    .sort((a, b) => a.remain - b.remain)[0] || { remain: 30, period: 30 }
  const sec = active.remain
  const ring = $('ring')
  ring.className = 'ring' + (sec <= 5 ? ' danger' : sec <= 10 ? ' warn' : '')
  $('remain').textContent = String(sec)
  ring.querySelector('.prog').style.strokeDashoffset = String(RING * (1 - sec / active.period))
}

async function refresh() {
  const snap = await call('snapshot')
  state.accounts = snap.accounts || []
  state.codes = snap.codes || {}
  state.remains = snap.remains || {}
  state.settings = snap.settings || {}
  if (snap.version && snap.version !== updateState.version) {
    updateState.version = String(snap.version)
    reconcileCachedUpdate()
  }
  $('btn-lock').classList.toggle('hidden', !!state.settings.passwordless)
  syncUpdateBadge()
  paintRing()
  paintList()
}

async function copyEmail(email, btn) {
  if (!email) return
  await navigator.clipboard.writeText(email)
  if (!btn) return
  const prev = btn.innerHTML
  btn.innerHTML = OK
  setTimeout(() => { btn.innerHTML = prev }, 900)
}

async function copyCode(id, btn) {
  const code = state.codes[id]
  if (!code || !btn) return
  await navigator.clipboard.writeText(code)
  const row = btn.closest('.row')
  if (!row) return
  row.classList.add('copied')
  btn.innerHTML = OK
  setTimeout(() => { row.classList.remove('copied'); btn.innerHTML = COPY }, 900)
  const sec = Number(state.settings.clipboard_clear_seconds || 0)
  if (clipTimer) clearTimeout(clipTimer)
  if (sec > 0) clipTimer = setTimeout(async () => {
    try {
      if (await navigator.clipboard.readText() === code) await navigator.clipboard.writeText('')
    } catch (_) {}
  }, sec * 1000)
}

function closePrompt() {
  const returnFocus = promptReturnFocus
  promptDismiss = null
  promptReturnFocus = null
  $('prompt').classList.add('hidden')
  $('prompt').removeAttribute('aria-labelledby')
  $('prompt-sheet').innerHTML = ''
  $('prompt').onclick = null
  if (returnFocus?.isConnected) returnFocus.focus()
}
function dismissPrompt() {
  if (promptDismiss) {
    const dismiss = promptDismiss
    promptDismiss = null
    dismiss()
  } else {
    closePrompt()
  }
}
function openPrompt(html, onDismiss = null) {
  promptReturnFocus = document.activeElement
  promptDismiss = onDismiss
  $('prompt-sheet').innerHTML = html
  const heading = $('prompt-sheet').querySelector('h2')
  if (heading) {
    heading.id = 'prompt-title'
    $('prompt').setAttribute('aria-labelledby', heading.id)
  }
  $('prompt').classList.remove('hidden')
  requestAnimationFrame(() => {
    $('prompt-sheet').querySelector('[autofocus], button, input, textarea, select')?.focus()
  })
}
function closeModal() {
  if ($('prompt').classList.contains('hidden')) closePrompt()
  else dismissPrompt()
  $('modal').classList.add('hidden')
  $('modal').removeAttribute('aria-labelledby')
  $('sheet').className = 'sheet'
  $('sheet').innerHTML = ''
  refreshAboutCard = null
  state.export = null
  if (window._pasteQr) {
    document.removeEventListener('paste', window._pasteQr)
    window._pasteQr = null
  }
}
function openModal(html, cls = '') {
  closePrompt()
  $('sheet').className = cls ? `sheet ${cls}` : 'sheet'
  $('sheet').innerHTML = html
  const heading = $('sheet').querySelector('h2')
  if (heading) {
    heading.id = 'modal-title'
    $('modal').setAttribute('aria-labelledby', heading.id)
  }
  $('modal').classList.remove('hidden')
}
function askAuth(hint, run) {
  return new Promise((resolve) => {
    let done = false
    const finish = (value) => {
      if (done) return
      done = true
      closePrompt()
      resolve(value)
    }
    openPrompt(`
      <h2>验证身份</h2>
      <p class="hint">${esc(hint)}</p>
      ${field('auth-pw', '主密码', '', 'type="password" autocomplete="current-password"', { id: 'auth-ok', title: '验证', icon: ICON_GO })}
      <p class="err" id="auth-err"></p>
      <div class="row-btns">
        <button type="button" class="ghost" id="auth-cancel">取消</button>
        ${bio.enabled ? '<button type="button" class="ghost" id="auth-bio">指纹验证</button>' : ''}
      </div>
    `, () => finish(null))
    $('auth-cancel').onclick = () => finish(null)
    $('prompt').onclick = (e) => { if (e.target.id === 'prompt') dismissPrompt() }
    const go = async (biometric) => {
      if (done) return
      const pw = biometric ? '' : ($('prompt-sheet').querySelector('[name="auth-pw"]')?.value || '')
      if (!biometric && !pw) {
        $('auth-err').textContent = '请输入主密码'
        return
      }
      $('auth-err').textContent = ''
      try {
        finish(await run(pw, biometric))
      } catch (e) {
        const err = $('auth-err')
        if (err) err.textContent = e.message
      }
    }
    $('auth-ok').onclick = () => go(false)
    const bioBtn = $('auth-bio')
    if (bioBtn) bioBtn.onclick = () => go(true)
    const input = $('prompt-sheet').querySelector('[name="auth-pw"]')
    bindPwGo(input, $('auth-ok'), [], () => go(false))
    input?.focus()
  })
}
function showAccountQr(svg) {
  openPrompt(`
    <h2>账号二维码</h2>
    <p class="hint">可供其他验证器扫描</p>
    <div class="qr-box">${svg}</div>
    <div class="row-btns"><button type="button" class="ghost" id="qr-done">关闭</button></div>
  `, closePrompt)
  $('qr-done').onclick = closePrompt
  $('prompt').onclick = (e) => { if (e.target.id === 'prompt') dismissPrompt() }
}

function appDialog({ title, message, confirmLabel = '确定', cancelLabel = '', tone = 'default' }) {
  return new Promise((resolve) => {
    let done = false
    const finish = (value) => {
      if (done) return
      done = true
      closePrompt()
      resolve(value)
    }
    const icon = tone === 'warning'
      ? '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 9v4m0 4h.01M10.3 4.2 2.6 17.5A2 2 0 0 0 4.3 20h15.4a2 2 0 0 0 1.7-2.5L13.7 4.2a2 2 0 0 0-3.4 0Z"/></svg>'
      : '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 4 4L19 6"/></svg>'
    openPrompt(`
      <div class="dialog-head">
        <div class="dialog-icon ${tone}">${icon}</div>
        <div class="dialog-copy">
          <h2>${esc(title)}</h2>
          <p>${esc(message)}</p>
        </div>
      </div>
      <div class="row-btns dialog-actions">
        ${cancelLabel ? `<button type="button" class="ghost" id="dialog-cancel">${esc(cancelLabel)}</button>` : ''}
        <button type="button" class="${tone === 'warning' ? 'danger-solid' : 'primary'}" id="dialog-confirm" autofocus>${esc(confirmLabel)}</button>
      </div>
    `, () => finish(false))
    const cancel = $('dialog-cancel')
    if (cancel) cancel.onclick = () => finish(false)
    $('dialog-confirm').onclick = () => finish(true)
    $('prompt').onclick = (e) => { if (e.target.id === 'prompt') dismissPrompt() }
  })
}
function field(name, label, value, extra = '', action = null) {
  const input = `<input name="${name}" value="${esc(value || '')}" ${extra} />`
  if (!action) return `<label>${label}${input}</label>`
  return `<label class="pw-field">${label}<span class="pw-wrap">${input}<button type="button" class="pw-go hidden" id="${esc(action.id)}" title="${esc(action.title)}" aria-label="${esc(action.title)}">${action.icon}</button></span></label>`
}
function bindPwGo(input, btn, extra = [], onEnter = null) {
  if (!input || !btn) return
  const sync = () => {
    const ready = [input, ...extra].every((el) => String(el?.value || '').length > 0)
    btn.classList.toggle('hidden', !ready)
  }
  for (const el of [input, ...extra]) {
    el.addEventListener('input', sync)
    el.addEventListener('change', sync)
    if (onEnter) {
      el.addEventListener('keydown', (e) => {
        if (e.key !== 'Enter') return
        e.preventDefault()
        if (!btn.classList.contains('hidden')) onEnter()
      })
    }
  }
  sync()
}
function download(name, text, type) {
  const a = document.createElement('a')
  a.href = URL.createObjectURL(new Blob([text], { type }))
  a.download = name
  a.click()
  setTimeout(() => URL.revokeObjectURL(a.href), 1000)
}

async function saveExport(name, content) {
  const el = $('export-err')
  el.classList.remove('ok')
  if (!content) {
    el.textContent = '请先验证主密码'
    return
  }
  try {
    if (!window.__TAURI__) {
      download(name, content, name.endsWith('.json') ? 'application/json' : 'text/plain')
      el.classList.add('ok')
      el.textContent = '已开始下载 ' + name
      return
    }
    const res = await call('save_text', { name, content })
    el.classList.add('ok')
    el.textContent = '已保存到 ' + res.path
  } catch (e) {
    el.textContent = e.message
  }
}

function openEditor(acc) {
  const a = acc || { issuer: '', name: '', email: '', notes: '', secret: '', algorithm: 'SHA1', digits: 6, period: 30 }
  openModal(`
    <h2>${acc ? '编辑账号' : '添加账号'}</h2>
    ${field('issuer', '发行方', a.issuer)}
    ${field('name', '用户名', a.name)}
    ${field('email', '邮箱', a.email)}
    <label>备注<textarea name="notes">${esc(a.notes)}</textarea></label>
    ${acc ? '' : `
    ${field('secret', '密钥', a.secret, 'spellcheck="false" autocomplete="off"')}
    <label>算法<select name="algorithm">
      <option ${a.algorithm === 'SHA1' ? 'selected' : ''}>SHA1</option>
      <option ${a.algorithm === 'SHA256' ? 'selected' : ''}>SHA256</option>
      <option ${a.algorithm === 'SHA512' ? 'selected' : ''}>SHA512</option>
    </select></label>
    <div class="grid-2">
      ${field('digits', '位数', a.digits, 'type="number" min="6" max="8" step="2"')}
      ${field('period', '周期（秒）', a.period || 30, 'type="number" min="1" max="86400"')}
    </div>`}
    ${acc ? '<button type="button" class="link-btn" id="btn-show-qr">显示二维码</button>' : ''}
    <p class="err" id="form-err"></p>
    <div class="row-btns">
      <button type="button" class="ghost" data-close>取消</button>
      <button type="button" class="primary" id="btn-save">保存</button>
    </div>
    ${acc ? '<div class="row-btns"><button type="button" class="danger-btn" id="btn-del">删除账号</button></div>' : ''}
  `)
  $('sheet').querySelector('[data-close]').onclick = closeModal
  $('btn-save').onclick = async () => {
    const data = Object.fromEntries([...$('sheet').querySelectorAll('input,textarea,select')].map((n) => [n.name, ['digits', 'period'].includes(n.name) ? Number(n.value) : n.value]))
    try {
      if (acc) {
        await call('update_account', { id: acc.id, data })
      } else {
        await call('add_account', { data })
      }
      closeModal()
      await refresh()
    } catch (e) { $('form-err').textContent = e.message }
  }
  const del = $('btn-del')
  if (del) del.onclick = () => askDelete(acc)
  const showQr = $('btn-show-qr')
  if (showQr) showQr.onclick = async () => {
    try {
      const res = await call('account_qr', { id: acc.id })
      showAccountQr(res.svg)
    } catch (e) { $('form-err').textContent = e.message }
  }
}

function askDelete(acc) {
  const name = acc.name || acc.issuer || '这个账号'
  openModal(`
    <h2>删除账号</h2>
    <p class="hint">确定删除「${esc(name)}」？删除后无法恢复。</p>
    <p class="err" id="form-err"></p>
    <div class="row-btns">
      <button type="button" class="ghost" data-close>取消</button>
      <button type="button" class="danger-btn" id="btn-del-ok">删除</button>
    </div>
  `)
  $('sheet').querySelector('[data-close]').onclick = closeModal
  $('btn-del-ok').onclick = async () => {
    try {
      await call('delete_account', { id: acc.id })
      state.shown.delete(acc.id)
      closeModal()
      await refresh()
    } catch (e) { $('form-err').textContent = e.message }
  }
}

function bindPaste() {
  if (window._pasteQr) document.removeEventListener('paste', window._pasteQr)
  window._pasteQr = (e) => {
    if ($('modal').classList.contains('hidden')) return
    const item = [...(e.clipboardData?.items || [])].find((i) => i.type.startsWith('image/'))
    if (item) {
      e.preventDefault()
      readImportFile(item.getAsFile())
    }
  }
  document.addEventListener('paste', window._pasteQr)
}

function paintExport() {
  const data = state.export
  const box = $('export-qr')
  if (!box) return
  if (!data || !data.qrs || !data.qrs.length) {
    box.innerHTML = `${data?.migration_warning ? `<p class="err">${esc(data.migration_warning)}</p>` : ''}<p class="hint">没有可生成 Google 转移二维码的标准 30 秒账号，可下载 JSON 或链接备份。</p>`
    return
  }
  const n = data.qrs.length
  if (state.qrPage >= n) state.qrPage = 0
  const cur = data.qrs[state.qrPage]
  box.innerHTML = `
    ${data.migration_warning ? `<p class="err">${esc(data.migration_warning)}</p>` : ''}
    <div class="qr-box">${cur.svg}</div>
    <div class="qr-cap">第 ${state.qrPage + 1}/${n} 张 · ${cur.count} 个账号<br>用 Google 验证器「转移账号」扫描</div>
    ${n > 1 ? `<div class="row-btns">
      <button type="button" class="ghost" id="qr-prev">上一张</button>
      <button type="button" class="ghost" id="qr-next">下一张</button>
    </div>` : ''}`
  const prev = $('qr-prev')
  const next = $('qr-next')
  if (prev) prev.onclick = () => { state.qrPage = (state.qrPage + n - 1) % n; paintExport() }
  if (next) next.onclick = () => { state.qrPage = (state.qrPage + 1) % n; paintExport() }
}

function showExportGate() {
  state.export = null
  const box = $('export-qr')
  const err = $('export-err')
  if (err) {
    err.classList.remove('ok')
    err.textContent = ''
  }
  if (!box) return
  box.innerHTML = `
    <p class="hint">查看导出二维码或下载备份，需要再次验证身份。</p>
    ${field('export-pw', '主密码', '', 'type="password" autocomplete="current-password"', { id: 'btn-export-auth', title: '验证', icon: ICON_GO })}
    ${bio.enabled ? '<div class="row-btns tight"><button type="button" class="ghost" id="btn-export-bio">使用指纹验证</button></div>' : ''}`
  const runExport = async (biometric) => {
    const pw = biometric ? '' : ($('sheet').querySelector('[name="export-pw"]')?.value || '')
    err.classList.remove('ok')
    try {
      state.export = await call('export_data', { password: pw, biometric })
      state.qrPage = 0
      paintExport()
    } catch (e) { err.textContent = e.message }
  }
  $('btn-export-auth').onclick = () => runExport(false)
  bindPwGo($('sheet').querySelector('[name="export-pw"]'), $('btn-export-auth'), [], () => runExport(false))
  const expBio = $('btn-export-bio')
  if (expBio) expBio.onclick = () => runExport(true)
}

function showPane(name) {
  $('pane-in').classList.toggle('on', name === 'in')
  $('pane-out').classList.toggle('on', name === 'out')
  $('tab-in').classList.toggle('on', name === 'in')
  $('tab-out').classList.toggle('on', name === 'out')
}

function imported(count) {
  return appDialog({
    title: count ? '导入完成' : '没有新增账号',
    message: count ? `已安全导入 ${count} 个账号。` : '导入内容中的账号均已存在，重复项已跳过。',
    confirmLabel: '完成',
    tone: 'success',
  })
}

function openTransfer() {
  openModal(`
    <h2>导入导出</h2>
    <div class="seg">
      <button type="button" class="on" id="tab-in">导入</button>
      <button type="button" id="tab-out">导出</button>
    </div>
    <div class="pane on" id="pane-in">
      <p class="hint">支持 Google 验证器转移二维码、otpauth 链接，以及 JSON / 文本备份。</p>
      <div class="drop" id="drop">把二维码、JSON 或 txt 拖到这里<br>也可点击选择或粘贴截图</div>
      <input id="file" type="file" accept="image/*,.json,.txt,.otpauth" hidden />
      <label>粘贴链接或 JSON<textarea id="uri" spellcheck="false" placeholder="otpauth-migration:// 或 otpauth://totp/..."></textarea></label>
      <p class="err" id="form-err"></p>
      <div class="row-btns">
        <button type="button" class="ghost" data-close>取消</button>
        <button type="button" class="primary" id="btn-uri">导入</button>
      </div>
    </div>
    <div class="pane" id="pane-out">
      <div id="export-qr"></div>
      <p class="err" id="export-err"></p>
      <div class="row-btns">
        <button type="button" class="ghost" id="btn-json">下载 JSON</button>
        <button type="button" class="ghost" id="btn-txt">下载链接</button>
      </div>
      <div class="row-btns"><button type="button" class="ghost" data-close>完成</button></div>
    </div>`)
  $('sheet').querySelectorAll('[data-close]').forEach((b) => { b.onclick = closeModal })
  $('tab-in').onclick = () => {
    state.export = null
    showPane('in')
  }
  $('tab-out').onclick = () => {
    showPane('out')
    showExportGate()
  }
  const drop = $('drop')
  const file = $('file')
  drop.onclick = () => file.click()
  drop.addEventListener('dragover', (e) => { e.preventDefault(); drop.classList.add('over') })
  drop.addEventListener('dragleave', () => drop.classList.remove('over'))
  drop.addEventListener('drop', (e) => {
    e.preventDefault()
    drop.classList.remove('over')
    if (e.dataTransfer.files[0]) readImportFile(e.dataTransfer.files[0])
  })
  file.onchange = () => { if (file.files[0]) readImportFile(file.files[0]) }
  bindPaste()
  $('btn-uri').onclick = async () => {
    try {
      const text = $('uri').value.trim()
      const res = text.startsWith('otpauth') && !text.includes('\n') && !text.startsWith('{') && !text.startsWith('[')
        ? await call('import_uri', { uri: text })
        : await call('import_text', { text })
      closeModal()
      await refresh()
      imported(res.count)
    } catch (e) { $('form-err').textContent = e.message }
  }
  $('btn-json').onclick = () => saveExport('authenticator.json', state.export?.json)
  $('btn-txt').onclick = () => saveExport('authenticator-otpauth.txt', state.export?.txt)
}

function readImportFile(file) {
  if (file.size > 10 * 1024 * 1024) {
    $('form-err').textContent = '导入文件不能超过 10 MiB'
    return
  }
  const name = file.name || ''
  const isImg = (file.type || '').startsWith('image/') || /\.(png|jpe?g|gif|webp|bmp)$/i.test(name)
  if (isImg) {
    const reader = new FileReader()
    reader.onload = async () => {
      try {
        const res = await call('import_qr', { imageB64: reader.result })
        closeModal()
        await refresh()
        imported(res.count)
      } catch (e) { $('form-err').textContent = e.message }
    }
    reader.readAsDataURL(file)
    return
  }
  file.text().then(async (text) => {
    try {
      const res = await call('import_text', { text })
      closeModal()
      await refresh()
      imported(res.count)
    } catch (e) { $('form-err').textContent = e.message }
  })
}

function parseSemver(raw) {
  const m = String(raw || '').trim().match(/^[vV]?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+.*)?$/)
  if (!m) return null
  return { major: Number(m[1]), minor: Number(m[2]), patch: Number(m[3]), pre: !!m[4] }
}

function compareSemver(a, b) {
  const pa = parseSemver(a)
  const pb = parseSemver(b)
  if (!pa || !pb) return 0
  if (pa.major !== pb.major) return pa.major > pb.major ? 1 : -1
  if (pa.minor !== pb.minor) return pa.minor > pb.minor ? 1 : -1
  if (pa.patch !== pb.patch) return pa.patch > pb.patch ? 1 : -1
  if (pa.pre !== pb.pre) return pa.pre ? -1 : 1
  return 0
}

function hasAvailableUpdate() {
  return !!(updateState.result && updateState.result.newer)
}

function normalizeMirrorPrefix(raw) {
  const trimmed = String(raw || '').trim()
  if (!trimmed) return ''
  const testUrl = trimmed.includes('{url}') ? trimmed.replace('{url}', 'https://github.com/') : trimmed
  let parsed
  try { parsed = new URL(testUrl) } catch (_) { throw new Error('镜像地址格式无效') }
  if (parsed.protocol !== 'https:' || !parsed.hostname) throw new Error('镜像地址需以 https:// 开头')
  if (trimmed.includes('{url}')) return trimmed
  return trimmed.endsWith('/') ? trimmed : trimmed + '/'
}

function isBuiltinMirror(prefix) {
  return BUILTIN_MIRRORS.some((m) => m.prefix === prefix)
}

function mirrorDisplayName(prefix) {
  if (!prefix) return 'GitHub 官方源'
  const builtin = BUILTIN_MIRRORS.find((m) => m.prefix === prefix)
  if (builtin) return builtin.label
  try {
    const host = new URL(prefix.replace('{url}', 'https://github.com/')).hostname
    if (host) return '自定义镜像 · ' + host
  } catch (_) {}
  return prefix
}

function buildUpdateDownloadUrl(assetUrl) {
  if (!assetUrl) return ''
  if (!updateState.useMirror || !updateState.mirrorPrefix) return assetUrl
  const prefix = normalizeMirrorPrefix(updateState.mirrorPrefix)
  if (!prefix) return assetUrl
  return prefix.includes('{url}') ? prefix.replace('{url}', assetUrl) : prefix + assetUrl
}

function loadUpdatePrefs() {
  try {
    const on = localStorage.getItem(UPDATE_MIRROR_ON_KEY)
    updateState.useMirror = on === null ? true : on === '1'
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

function reconcileCachedUpdate() {
  if (!updateState.version || !updateState.result) return
  if (compareSemver(updateState.result.latest_version, updateState.version) <= 0) {
    updateState.result = null
    updateState.message = ''
    try { localStorage.removeItem(UPDATE_CACHE_KEY) } catch (_) {}
  }
  syncUpdateBadge()
}

function saveUpdateMirrorPrefs() {
  try {
    localStorage.setItem(UPDATE_MIRROR_ON_KEY, updateState.useMirror ? '1' : '0')
    localStorage.setItem(UPDATE_MIRROR_PREFIX_KEY, updateState.mirrorPrefix)
    localStorage.setItem(UPDATE_CUSTOM_MIRRORS_KEY, updateState.customMirrors.join('\n'))
  } catch (_) {}
}

function cacheUpdateResult(res) {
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

function syncUpdateBadge() {
  const has = hasAvailableUpdate()
  const btn = $('btn-set')
  if (btn) {
    btn.classList.toggle('has-badge', has)
    btn.title = has ? `设置（发现新版本 ${updateState.result.latest_version}）` : '设置'
  }
  $('sheet')?.querySelector('.settings-tabs [data-tab="about"]')?.classList.toggle('alert', has)
}

async function openExternalUrl(url, errEl = null) {
  try {
    await call('open_external', { url })
  } catch (e) {
    if (errEl) {
      errEl.classList.remove('ok')
      errEl.textContent = e.message
    }
  }
}

async function runUpdateCheck(silent = false) {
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

function openAddMirrorPrompt() {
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

function openSettings(initialTab = 'general') {
  const tab = typeof initialTab === 'string' ? initialTab : 'general'
  const s = state.settings || {}
  Promise.allSettled([
    call('bio_status').then((b) => {
      bio.available = !!b.available
      bio.enabled = !!b.enabled
    }),
    updateState.version ? Promise.resolve() : call('app_info').then((info) => {
      if (info.version) {
        updateState.version = String(info.version)
        reconcileCachedUpdate()
      }
    }),
  ]).finally(() => renderSettings(s, tab))
}

function bindThemeSeg() {
  const theme = currentTheme()
  $('sheet')?.querySelectorAll('#theme-seg [data-theme]').forEach((btn) => {
    btn.classList.toggle('on', btn.dataset.theme === theme)
    btn.onclick = () => {
      applyTheme(btn.dataset.theme)
      bindThemeSeg()
    }
  })
}

function renderSettings(s, initialTab = 'general') {
  openModal(`
    <div class="sheet-head">
      <div class="sheet-head-top">
        <h2>设置</h2>
        <button type="button" class="sheet-close" data-close title="关闭" aria-label="关闭">
          <svg width="14" height="14" viewBox="0 0 14 14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M3 3l8 8M11 3l-8 8"/></svg>
        </button>
      </div>
      <div class="seg settings-tabs" role="tablist" aria-label="设置分组">
        <button type="button" role="tab" data-tab="general" aria-selected="true" class="on">常规<span class="tab-dot" aria-hidden="true"></span></button>
        <button type="button" role="tab" data-tab="sync" aria-selected="false">WebDAV<span class="tab-dot" aria-hidden="true"></span></button>
        <button type="button" role="tab" data-tab="security" aria-selected="false">安全<span class="tab-dot" aria-hidden="true"></span></button>
        <button type="button" role="tab" data-tab="about" aria-selected="false"${hasAvailableUpdate() ? ' class="alert"' : ''}>关于<span class="tab-dot" aria-hidden="true"></span></button>
      </div>
    </div>
    <div class="sheet-body">
      <div class="pane on" data-pane="general" role="tabpanel">
        <p class="sec-title">外观</p>
        <section class="block block-tight">
          <div class="set-row">
            <div class="set-row-copy">
              <div class="set-row-title">界面主题</div>
              <div class="set-row-desc">切换深色或浅色外观，即时生效</div>
            </div>
            <div class="seg seg-inline" id="theme-seg">
              <button type="button" data-theme="dark"${currentTheme() === 'dark' ? ' class="on"' : ''}>深色</button>
              <button type="button" data-theme="light"${currentTheme() === 'light' ? ' class="on"' : ''}>浅色</button>
            </div>
          </div>
        </section>

        <p class="sec-title">锁定与剪贴板</p>
        <section class="block">
          <div class="grid-2">
            ${field('autolock_seconds', '自动锁定（秒）', String(s.autolock_seconds ?? 0), 'type="number" min="0" max="2678400"')}
            ${field('clipboard_clear_seconds', '清空剪贴板（秒）', String(s.clipboard_clear_seconds ?? 0), 'type="number" min="0" max="86400"')}
          </div>
          <p class="hint">填 0 表示关闭对应计时。</p>
          <div class="block-divider"></div>
          <label class="switch-row">
            <span class="set-row-copy">
              <span class="set-row-title">无需密码进入</span>
              <span class="set-row-desc">启动后直接进入并暂停自动锁定，主密码仍用于加密</span>
            </span>
            <span class="switch">
              <input type="checkbox" name="passwordless"${s.passwordless ? ' checked' : ''} />
              <span class="switch-track" aria-hidden="true"></span>
            </span>
          </label>
        </section>
      </div>

      <div class="pane" data-pane="sync" role="tabpanel">
        <p class="sec-title">服务器配置</p>
        <section class="block">
          ${field('webdav_url', '服务器地址', s.webdav_url, 'placeholder="https://dav.example.com/"')}
          <div class="grid-2">
            ${field('webdav_user', '用户名', s.webdav_user, 'autocomplete="username"')}
            ${field('webdav_password', '密码', '', 'type="password" autocomplete="new-password" placeholder="' + (s.webdav_has_password ? '已保存，留空不改' : '未设置') + '"')}
          </div>
          ${field('webdav_path', '远程文件', s.webdav_path || '/authenticator/vault.enc')}
          <label class="check clear-dav-row${s.webdav_has_password ? '' : ' hidden'}" id="clear-dav-wrap">
            <input type="checkbox" name="clear_webdav_password" />
            <span>清除已保存的 WebDAV 密码</span>
          </label>
        </section>

        <p class="sec-title">云端同步</p>
        <section class="block">
          <div class="row-btns tight">
            <button type="button" class="ghost" id="btn-down">从云端拉取</button>
            <button type="button" class="ghost" id="btn-up">上传到云端</button>
          </div>
          <p class="hint">拉取或上传前会自动保存上方 WebDAV 配置。</p>
          <details class="adv-details">
            <summary>高级：远程保险库主密码不同</summary>
            <div class="adv-body">
              ${field('remote_vault_password', '远程保险库主密码', '', 'type="password" autocomplete="off" placeholder="仅在与本地主密码不同时填写"')}
            </div>
          </details>
          <p class="err inline-msg" id="dav-err"></p>
        </section>
      </div>

      <div class="pane" data-pane="security" role="tabpanel">
        <p class="sec-title">系统解锁</p>
        <section class="block" id="bio-block"></section>

        <p class="sec-title">修改主密码</p>
        <section class="block">
          ${field('old', '当前密码', '', 'type="password" autocomplete="current-password"')}
          <div class="grid-2">
            ${field('newpw', '新密码', '', 'type="password" autocomplete="new-password" placeholder="至少 8 位"')}
            ${field('new2', '确认新密码', '', 'type="password" autocomplete="new-password" placeholder="再次输入"')}
          </div>
          <div class="row-btns tight">
            <button type="button" class="ghost" id="btn-pw">更新主密码</button>
          </div>
          <p class="err inline-msg" id="pw-err"></p>
        </section>
      </div>

      <div class="pane" data-pane="about" role="tabpanel">
        <p class="sec-title">应用信息</p>
        <section class="block block-tight">
          <div class="about-app-row">
            <div class="about-mark">验</div>
            <div class="set-row-copy">
              <div class="set-row-title">验证器</div>
              <div class="set-row-desc" id="about-ver">当前版本 v${esc(updateState.version || '1.0.10')}</div>
            </div>
          </div>
        </section>

        <p class="sec-title">更新</p>
        <section class="block" id="about-update-card"></section>

        <p class="sec-title">项目与许可</p>
        <section class="block block-tight">
          <div class="set-row">
            <div class="set-row-copy">
              <div class="set-row-title">开源项目</div>
              <div class="set-row-desc about-url">${esc(PROJECT_URL)}</div>
            </div>
            <button type="button" class="ghost btn-sm" id="btn-open-repo">打开</button>
          </div>
          <div class="block-divider"></div>
          <div class="set-row">
            <div class="set-row-copy">
              <div class="set-row-title">MIT License</div>
              <div class="set-row-desc">Copyright © 2026 Xunzi229</div>
            </div>
            <button type="button" class="ghost btn-sm" id="btn-open-license">许可</button>
          </div>
        </section>
      </div>
    </div>
    <div class="sheet-foot">
      <p class="err foot-msg" id="form-err"></p>
      <div class="row-btns sheet-actions">
        <button type="button" class="ghost" data-close>关闭</button>
        <button type="button" class="primary" id="btn-save-set">保存设置</button>
      </div>
    </div>`, 'sheet-settings')

  const sheet = $('sheet')
  sheet.querySelectorAll('[data-close]').forEach((b) => { b.onclick = closeModal })
  bindThemeSeg()

  const showTab = (name) => {
    sheet.querySelectorAll('.settings-tabs [data-tab]').forEach((btn) => {
      const on = btn.dataset.tab === name
      btn.classList.toggle('on', on)
      btn.setAttribute('aria-selected', on ? 'true' : 'false')
    })
    sheet.querySelectorAll('.sheet-body [data-pane]').forEach((pane) => {
      pane.classList.toggle('on', pane.dataset.pane === name)
    })
    const body = sheet.querySelector('.sheet-body')
    if (body) body.scrollTop = 0
  }
  sheet.querySelectorAll('.settings-tabs [data-tab]').forEach((btn) => {
    btn.onclick = () => showTab(btn.dataset.tab)
  })
  showTab(initialTab)

  const val = (name) => sheet.querySelector('[name="' + name + '"]')?.value || ''
  const checked = (name) => !!sheet.querySelector('[name="' + name + '"]')?.checked
  const setFootMsg = (text, ok = false) => {
    const el = $('form-err')
    if (!el) return
    el.classList.toggle('ok', ok)
    el.textContent = text || ''
  }
  const setInlineMsg = (id, text, kind = 'err') => {
    const el = $(id)
    if (!el) return
    el.className = kind === 'ok' ? 'err inline-msg ok' : kind === 'busy' ? 'hint inline-msg' : 'err inline-msg'
    el.textContent = text || ''
  }

  let savedBaseline = {
    autolock_seconds: Number(s.autolock_seconds || 0),
    clipboard_clear_seconds: Number(s.clipboard_clear_seconds || 0),
    passwordless: !!s.passwordless,
    webdav_url: String(s.webdav_url || ''),
    webdav_user: String(s.webdav_user || ''),
    webdav_path: String(s.webdav_path || '/authenticator/vault.enc'),
  }
  const syncDirty = () => {
    const generalDirty =
      Number(val('autolock_seconds') || 0) !== savedBaseline.autolock_seconds ||
      Number(val('clipboard_clear_seconds') || 0) !== savedBaseline.clipboard_clear_seconds ||
      checked('passwordless') !== savedBaseline.passwordless
    const syncDirtyFlag =
      val('webdav_url') !== savedBaseline.webdav_url ||
      val('webdav_user') !== savedBaseline.webdav_user ||
      val('webdav_path') !== savedBaseline.webdav_path ||
      val('webdav_password').length > 0 ||
      checked('clear_webdav_password')
    const secDirty = ['old', 'newpw', 'new2'].some((n) => val(n).length > 0)
    sheet.querySelector('[data-tab="general"]')?.classList.toggle('dirty', generalDirty)
    sheet.querySelector('[data-tab="sync"]')?.classList.toggle('dirty', syncDirtyFlag)
    sheet.querySelector('[data-tab="security"]')?.classList.toggle('dirty', secDirty)
    const anyDirty = generalDirty || syncDirtyFlag || secDirty
    $('btn-save-set')?.classList.toggle('has-changes', anyDirty)
  }
  sheet.querySelector('.sheet-body')?.addEventListener('input', (e) => {
    if (e.target?.name === 'webdav_password' && e.target.value.length > 0) {
      const clearEl = sheet.querySelector('[name="clear_webdav_password"]')
      if (clearEl) clearEl.checked = false
    }
    syncDirty()
  })
  sheet.querySelector('.sheet-body')?.addEventListener('change', (e) => {
    if (e.target?.name === 'clear_webdav_password' && e.target.checked) {
      const pwEl = sheet.querySelector('[name="webdav_password"]')
      if (pwEl) pwEl.value = ''
    }
    syncDirty()
  })

  const syncWebdavPasswordUI = () => {
    const hasPw = !!state.settings?.webdav_has_password
    const pwEl = sheet.querySelector('[name="webdav_password"]')
    const clearEl = sheet.querySelector('[name="clear_webdav_password"]')
    if (pwEl) {
      pwEl.value = ''
      pwEl.placeholder = hasPw ? '已保存，留空不改' : '未设置'
    }
    if (clearEl) clearEl.checked = false
    $('clear-dav-wrap')?.classList.toggle('hidden', !hasPw)
  }

  const updateBaseline = () => {
    savedBaseline = {
      autolock_seconds: Number(val('autolock_seconds') || 0),
      clipboard_clear_seconds: Number(val('clipboard_clear_seconds') || 0),
      passwordless: checked('passwordless'),
      webdav_url: val('webdav_url'),
      webdav_user: val('webdav_user'),
      webdav_path: val('webdav_path'),
    }
    syncDirty()
  }

  const saveSet = async () => {
    await call('save_settings', { data: {
      webdav_url: val('webdav_url'),
      webdav_user: val('webdav_user'),
      webdav_password: val('webdav_password'),
      webdav_path: val('webdav_path'),
      autolock_seconds: Number(val('autolock_seconds') || 0),
      clipboard_clear_seconds: Number(val('clipboard_clear_seconds') || 0),
      clear_webdav_password: checked('clear_webdav_password'),
      passwordless: checked('passwordless'),
    }})
    await refresh()
    syncWebdavPasswordUI()
    updateBaseline()
  }

  const passwordFields = () => ['old', 'newpw', 'new2'].map((name) => sheet.querySelector('[name="' + name + '"]'))
  const clearPasswordFields = () => {
    for (const el of passwordFields()) {
      if (!el) continue
      el.value = ''
      el.dispatchEvent(new Event('input', { bubbles: true }))
    }
  }

  const renderBioBlock = (msg = '', msgKind = 'ok') => {
    const box = $('bio-block')
    if (!box) return
    box.innerHTML = bio.available ? `
      ${bio.enabled ? `
        <div class="set-row">
          <div class="set-row-copy">
            <div class="bio-status on">
              <span class="bio-dot" aria-hidden="true"></span>
              <strong>已开启</strong>
            </div>
            <div class="set-row-desc">锁定后可用指纹解锁，导出二维码和二次验证也支持指纹。</div>
          </div>
          <button type="button" class="ghost btn-sm" id="btn-bio-off">关闭</button>
        </div>
      ` : `
        <div class="bio-status off">
          <span class="bio-dot" aria-hidden="true"></span>
          <strong>未开启</strong>
        </div>
        <p class="hint">开启后可用 Touch ID 或 Windows Hello 解锁及二次验证。</p>
        ${field('bio-pw', '输入主密码以开启', '', 'type="password" autocomplete="current-password"', { id: 'btn-bio-on', title: '开启指纹解锁', icon: ICON_GO })}
      `}
      <p class="err inline-msg" id="bio-err"></p>
    ` : `
      <div class="bio-status off">
        <span class="bio-dot" aria-hidden="true"></span>
        <strong>当前设备不可用</strong>
      </div>
      <p class="hint">未检测到可用的指纹、Touch ID 或 Windows Hello。</p>
    `
    if (msg) setInlineMsg('bio-err', msg, msgKind)
    const bioOn = $('btn-bio-on')
    if (bioOn) {
      const enableBio = async () => {
        setInlineMsg('bio-err', '')
        try {
          await call('bio_enable', { password: val('bio-pw') })
          const b = await call('bio_status')
          bio.available = !!b.available
          bio.enabled = !!b.enabled
          if (!bio.enabled) throw new Error('指纹凭据未能保存')
          renderBioBlock('已开启指纹解锁', 'ok')
        } catch (e) { setInlineMsg('bio-err', e.message, 'err') }
      }
      bioOn.onclick = enableBio
      bindPwGo(sheet.querySelector('[name="bio-pw"]'), bioOn, [], enableBio)
    }
    const bioOff = $('btn-bio-off')
    if (bioOff) bioOff.onclick = async () => {
      setInlineMsg('bio-err', '')
      try {
        await call('bio_disable')
        const b = await call('bio_status')
        bio.available = !!b.available
        bio.enabled = !!b.enabled
        renderBioBlock('已关闭指纹解锁', 'ok')
      } catch (e) { setInlineMsg('bio-err', e.message, 'err') }
    }
  }
  renderBioBlock()

  $('btn-save-set').onclick = async () => {
    setFootMsg('')
    setInlineMsg('pw-err', '')
    const [oldEl, newEl, confirmEl] = passwordFields()
    const changing = [oldEl, newEl, confirmEl].some((el) => el && el.value.length > 0)
    try {
      if (changing) {
        await call('change_password', { old: oldEl.value, newPassword: newEl.value, confirm: confirmEl.value })
      }
      await saveSet()
      if (changing) clearPasswordFields()
      setFootMsg(changing ? '设置和主密码已保存' : '设置已保存', true)
    } catch (e) {
      setFootMsg(e.message, false)
    }
  }

  const runDav = async (btn, doing, work, done) => {
    setInlineMsg('dav-err', doing, 'busy')
    btn.disabled = true
    try {
      await saveSet()
      await work()
      setInlineMsg('dav-err', done, 'ok')
    } catch (e) {
      setInlineMsg('dav-err', String(e.message || e).replace(/^Error:\s*/, ''), 'err')
    } finally {
      btn.disabled = false
    }
  }
  $('btn-up').onclick = () => runDav($('btn-up'), '正在上传…', () => call('webdav_upload'), '已上传加密保险库')
  $('btn-down').onclick = async () => {
    const confirmed = await appDialog({
      title: '使用远程保险库？',
      message: '远程数据将替换当前本地数据。替换前会自动创建一份本地加密备份。',
      confirmLabel: '拉取并替换',
      cancelLabel: '取消',
      tone: 'warning',
    })
    if (!confirmed) return
    await runDav($('btn-down'), '正在拉取…', async () => {
      await call('webdav_download', { password: val('remote_vault_password') })
      await refresh()
    }, '已从远程覆盖本地')
  }

  const updatePassword = async () => {
    setInlineMsg('pw-err', '')
    setFootMsg('')
    const oldVal = val('old')
    const newVal = val('newpw')
    const confirmVal = val('new2')
    if (!oldVal || !newVal || !confirmVal) {
      setInlineMsg('pw-err', '请完整填写当前密码、新密码和确认密码', 'err')
      return
    }
    try {
      await call('change_password', { old: oldVal, newPassword: newVal, confirm: confirmVal })
      clearPasswordFields()
      setInlineMsg('pw-err', '主密码已更新', 'ok')
    } catch (e) {
      setInlineMsg('pw-err', e.message, 'err')
    }
  }
  $('btn-pw').onclick = updatePassword
  sheet.querySelector('[name="new2"]')?.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault()
      updatePassword()
    }
  })

  const renderAboutUpdateCard = () => {
    const card = $('about-update-card')
    if (!card) return
    const verEl = $('about-ver')
    if (verEl && updateState.version) verEl.textContent = `当前版本 v${updateState.version}`
    const hasUpdate = hasAvailableUpdate()
    const res = updateState.result
    const allMirrors = [
      { prefix: '', label: 'GitHub 官方源' },
      ...BUILTIN_MIRRORS,
      ...updateState.customMirrors.map((p) => ({ prefix: p, label: mirrorDisplayName(p) })),
    ]
    const currentValue = updateState.useMirror ? updateState.mirrorPrefix : ''
    const hasAsset = !!(res && res.asset_url)
    const dlLabel = (updateState.useMirror ? '镜像下载 ' : '官方源下载 ') + (res?.latest_version || '') + ' 安装包'
    card.innerHTML = `
      <div class="set-row">
        <div class="set-row-copy">
          <div class="set-row-title">检查更新</div>
        </div>
        ${hasUpdate ? `<span class="update-pill">新版本 ${esc(res.latest_version)}</span>` : ''}
      </div>
      <p class="hint${hasUpdate ? ' update-alert-text' : ''}">${esc(updateState.message || '启动时自动检查 GitHub 最新正式版本')}</p>
      ${hasUpdate ? `
        <div class="row-btns tight">
          <button type="button" class="primary" id="btn-update-dl">${esc(hasAsset ? dlLabel : `查看 ${res.latest_version} Release`)}</button>
        </div>
        <div class="row-btns tight">
          <button type="button" class="ghost" id="btn-update-check"${updateState.checking ? ' disabled' : ''}>${updateState.checking ? '正在检查…' : '重新检查'}</button>
          ${hasAsset ? '<button type="button" class="ghost" id="btn-update-release">查看 Release</button>' : ''}
        </div>
      ` : `
        <div class="row-btns tight">
          <button type="button" class="ghost" id="btn-update-check"${updateState.checking ? ' disabled' : ''}>${updateState.checking ? '正在检查…' : '检查更新'}</button>
        </div>
      `}
      <div class="block-divider"></div>
      <label class="check update-mirror-check">
        <input type="checkbox" id="chk-update-mirror"${updateState.useMirror ? ' checked' : ''} />
        <span>默认使用 GitHub 镜像下载安装包</span>
      </label>
      <div class="mirror-row">
        <select id="sel-update-mirror" aria-label="选择下载源">
          ${allMirrors.map((m) => `<option value="${esc(m.prefix)}"${m.prefix === currentValue ? ' selected' : ''}>${esc(m.label)}</option>`).join('')}
        </select>
        <button type="button" class="ghost btn-sm" id="btn-add-mirror">自定义源</button>
      </div>
      <p class="hint">${esc(updateState.useMirror
        ? `当前将通过 ${updateState.mirrorPrefix} 加速，点击后跳转浏览器下载。`
        : '当前将直接通过 GitHub 官方地址跳转浏览器下载。')}</p>
      <p class="err inline-msg" id="update-err"></p>
    `
    $('btn-update-check').onclick = () => runUpdateCheck(false)
    const dlBtn = $('btn-update-dl')
    if (dlBtn) {
      dlBtn.onclick = () => {
        const errEl = $('update-err')
        if (errEl) errEl.textContent = ''
        if (!hasAsset) {
          openExternalUrl(res.release_url, errEl)
          return
        }
        try {
          openExternalUrl(buildUpdateDownloadUrl(res.asset_url), errEl)
        } catch (e) {
          if (errEl) errEl.textContent = e.message
        }
      }
    }
    const relBtn = $('btn-update-release')
    if (relBtn) relBtn.onclick = () => openExternalUrl(res.release_url, $('update-err'))
    $('chk-update-mirror').onchange = (e) => {
      updateState.useMirror = !!e.target.checked
      saveUpdateMirrorPrefs()
      renderAboutUpdateCard()
    }
    $('sel-update-mirror').onchange = (e) => {
      const chosen = e.target.value
      if (!chosen) {
        updateState.useMirror = false
      } else {
        updateState.useMirror = true
        updateState.mirrorPrefix = chosen
      }
      saveUpdateMirrorPrefs()
      renderAboutUpdateCard()
    }
    $('btn-add-mirror').onclick = openAddMirrorPrompt
    syncUpdateBadge()
  }
  refreshAboutCard = renderAboutUpdateCard
  renderAboutUpdateCard()
  $('btn-open-repo').onclick = () => openExternalUrl(PROJECT_URL, $('update-err'))
  $('btn-open-license').onclick = () => openExternalUrl(LICENSE_URL, $('update-err'))
}

async function showApp() {
  $('gate').classList.add('hidden')
  $('app').classList.remove('hidden')
  await refresh()
  if (!updateState.checkedAuto) {
    updateState.checkedAuto = true
    runUpdateCheck(true)
  }
  if (timer) clearInterval(timer)
  timer = setInterval(async () => {
    try { await refresh() }
    catch (e) {
      if (String(e.message).includes('锁定')) { clearInterval(timer); await showGate() }
    }
  }, 1000)
}

async function showGate() {
  if (timer) clearInterval(timer)
  const st = await call('status')
  isSetup = !st.exists
  bio.available = !!st.bio_available
  bio.enabled = !!st.bio_enabled
  let openError = ''
  if (!isSetup && st.passwordless) {
    try {
      await call('unlock_passwordless')
      await showApp()
      return
    } catch (e) {
      openError = e.message
    }
  }
  $('app').classList.add('hidden')
  $('gate').classList.remove('hidden')
  closeModal()
  state.accounts = []
  state.codes = {}
  state.remains = {}
  state.shown.clear()
  state.export = null
  $('list').replaceChildren()
  $('gate-sub').textContent = isSetup ? '首次使用，请设置主密码（至少 8 位）' : (bio.enabled ? '指纹或主密码解锁' : '输入主密码解锁')
  const gateTitle = isSetup ? '创建保险库' : '解锁'
  $('gate-btn').title = gateTitle
  $('gate-btn').setAttribute('aria-label', gateTitle)
  $('gate-btn').innerHTML = isSetup ? ICON_GO : ICON_UNLOCK
  document.querySelector('.setup-only').classList.toggle('hidden', !isSetup)
  $('btn-bio').classList.toggle('hidden', isSetup || !bio.available || !bio.enabled)
  $('pw1').value = ''
  $('pw2').value = ''
  $('gate-err').textContent = openError
  syncGateAction()
}

function syncGateAction() {
  const ready = isSetup
    ? ($('pw1').value.length > 0 && $('pw2').value.length > 0)
    : $('pw2').value.length > 0
  $('gate-btn').classList.toggle('hidden', !ready)
}

async function tryBioUnlock() {
  $('gate-err').textContent = ''
  try {
    await call('unlock_bio')
    await showApp()
  } catch (e) { $('gate-err').textContent = e.message }
}

$('gate-form').addEventListener('submit', async (e) => {
  e.preventDefault()
  if ($('gate-btn').classList.contains('hidden')) return
  $('gate-err').textContent = ''
  try {
    if (isSetup) await call('setup', { password: $('pw1').value, confirm: $('pw2').value })
    else await call('unlock', { password: $('pw2').value })
    await showApp()
  } catch (err) { $('gate-err').textContent = err.message }
})

$('pw1').addEventListener('input', syncGateAction)
$('pw1').addEventListener('change', syncGateAction)
$('pw2').addEventListener('input', syncGateAction)
$('pw2').addEventListener('change', syncGateAction)
$('btn-lock').onclick = async () => {
  try {
    await call('lock')
  } catch (e) {
    $('gate-err').textContent = e.message
  }
  await showGate()
}
$('btn-bio').onclick = () => tryBioUnlock()
$('btn-add').onclick = () => openEditor(null)
$('btn-io').onclick = openTransfer
$('btn-set').onclick = openSettings
$('q').addEventListener('input', () => { state.q = $('q').value; paintList() })

async function reportActivity() {
  if ($('app').classList.contains('hidden')) return
  const now = Date.now()
  if (now - lastActivity < 1000) return
  lastActivity = now
  try {
    await call('activity')
  } catch (e) {
    if (String(e.message).includes('锁定')) await showGate()
  }
}
document.addEventListener('pointerdown', reportActivity, { passive: true })
document.addEventListener('keydown', reportActivity)
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    if (!$('prompt').classList.contains('hidden')) {
      e.preventDefault()
      dismissPrompt()
    } else if (!$('modal').classList.contains('hidden')) {
      e.preventDefault()
      closeModal()
    }
    return
  }
  if (e.key !== 'Tab' || $('prompt').classList.contains('hidden')) return
  const focusable = [...$('prompt-sheet').querySelectorAll('button:not(:disabled), input:not(:disabled), textarea:not(:disabled), select:not(:disabled), [tabindex]:not([tabindex="-1"])')]
  if (!focusable.length) return
  const first = focusable[0]
  const last = focusable[focusable.length - 1]
  if (e.shiftKey && document.activeElement === first) {
    e.preventDefault()
    last.focus()
  } else if (!e.shiftKey && document.activeElement === last) {
    e.preventDefault()
    first.focus()
  }
})
document.addEventListener('wheel', reportActivity, { passive: true })
document.addEventListener('touchmove', reportActivity, { passive: true })
$('modal').addEventListener('click', (e) => {
  if (e.target.id === 'modal' && $('prompt').classList.contains('hidden')) closeModal()
})
function currentWindow() {
  return window.__TAURI__?.window?.getCurrentWindow?.()
}
$('win-min').onclick = () => currentWindow()?.minimize()
$('win-close').onclick = () => currentWindow()?.close()
$('list').addEventListener('click', async (e) => {
  const row = e.target.closest('.row')
  if (!row) return
  const id = row.dataset.id
  const act = e.target.closest('[data-act]')?.dataset.act
  if (act === 'toggle') {
    if (state.shown.has(id)) state.shown.delete(id)
    else state.shown.add(id)
    paintList()
    return
  }
  if (act === 'edit') {
    try {
      const res = await call('get_account', { id })
      openEditor(res.account)
    } catch (error) {
      if (String(error.message).includes('锁定')) await showGate()
    }
    return
  }
  if (act === 'del') {
    const acc = state.accounts.find((a) => a.id === id) || { id, name: row.querySelector('.name')?.textContent || '' }
    askDelete(acc)
    return
  }
  if (act === 'copy-email') {
    try {
      await copyEmail(row.dataset.email || '', e.target.closest('button') || row.querySelector('.copy-email'))
    } catch (_) {}
    return
  }
  try {
    await copyCode(id, e.target.closest('button.copy') || row.querySelector('.copy'))
  } catch (_) {}
})

window.addEventListener('DOMContentLoaded', () => {
  applyTheme(currentTheme())
  loadUpdatePrefs()
  syncUpdateBadge()
  const boot = () => showGate().catch((e) => { $('gate-err').textContent = e.message })
  if (window.__TAURI__) boot()
  else setTimeout(boot, 80)
})
