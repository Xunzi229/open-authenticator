import { $, bio, esc, ICON_GO, state } from './state.js'

let promptDismiss = null
let promptReturnFocus = null
let onModalCloseHook = null

export function setModalCloseHook(fn) {
  onModalCloseHook = fn
}

export function closePrompt() {
  const returnFocus = promptReturnFocus
  promptDismiss = null
  promptReturnFocus = null
  $('prompt').classList.add('hidden')
  $('prompt').removeAttribute('aria-labelledby')
  $('prompt-sheet').innerHTML = ''
  $('prompt').onclick = null
  if (returnFocus?.isConnected) returnFocus.focus()
}

export function dismissPrompt() {
  if (promptDismiss) {
    const dismiss = promptDismiss
    promptDismiss = null
    dismiss()
  } else {
    closePrompt()
  }
}

export function openPrompt(html, onDismiss = null) {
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

export function closeModal() {
  if ($('prompt').classList.contains('hidden')) closePrompt()
  else dismissPrompt()
  $('modal').classList.add('hidden')
  $('modal').removeAttribute('aria-labelledby')
  $('sheet').className = 'sheet'
  $('sheet').innerHTML = ''
  if (onModalCloseHook) onModalCloseHook()
  state.export = null
  if (window._pasteQr) {
    document.removeEventListener('paste', window._pasteQr)
    window._pasteQr = null
  }
}

export function openModal(html, cls = '') {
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

export function askAuth(hint, run) {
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

export function showAccountQr(svg) {
  openPrompt(`
    <h2>账号二维码</h2>
    <p class="hint">可供其他验证器扫描</p>
    <div class="qr-box">${svg}</div>
    <div class="row-btns"><button type="button" class="ghost" id="qr-done">关闭</button></div>
  `, closePrompt)
  $('qr-done').onclick = closePrompt
  $('prompt').onclick = (e) => { if (e.target.id === 'prompt') dismissPrompt() }
}

export function appDialog({ title, message, confirmLabel = '确定', cancelLabel = '', tone = 'default' }) {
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

export function field(name, label, value, extra = '', action = null) {
  const input = `<input name="${name}" value="${esc(value || '')}" ${extra} />`
  if (!action) return `<label>${label}${input}</label>`
  return `<label class="pw-field">${label}<span class="pw-wrap">${input}<button type="button" class="pw-go hidden" id="${esc(action.id)}" title="${esc(action.title)}" aria-label="${esc(action.title)}">${action.icon}</button></span></label>`
}

export function bindPwGo(input, btn, extra = [], onEnter = null) {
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
