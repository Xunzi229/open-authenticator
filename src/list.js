import { $, accountEmail, COPY, DEL, EDIT, esc, fmt, OK, RING, state } from './state.js'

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

let lastListKey = ''
let clipTimer = null

function hue(s) {
  let h = 0
  for (const c of String(s || '')) h = (h * 33 + c.charCodeAt(0)) >>> 0
  return h % 360
}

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

export function groups(accounts) {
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

function listSignature(gs) {
  if (!gs.length) return '__empty__'
  return gs.map((g) =>
    `${g.issuer}\x01` + g.items.map((a) =>
      [a.id, a.issuer, a.name, a.email, a.notes, a.digits, a.period].join('\x02')
    ).join('\x03')
  ).join('\x04')
}

function patchListInPlace(el) {
  const byId = new Map(state.accounts.map((a) => [a.id, a]))
  for (const row of el.querySelectorAll('.row')) {
    const id = row.dataset.id
    const a = byId.get(id)
    if (!a) continue
    const shown = state.shown.has(id)
    const danger = Number(state.remains[id] || a.period || 30) <= 5
    const code = shown ? fmt(state.codes[id] || '') : (a.digits === 8 ? '•••• ••••' : '••• •••')
    row.classList.toggle('shown', shown)
    row.classList.toggle('danger', danger && shown)
    const codeEl = row.querySelector('.code')
    if (codeEl && codeEl.textContent !== code) codeEl.textContent = code
  }
}

export function resetListCache() {
  lastListKey = ''
}

export function paintList() {
  const el = $('list')
  const gs = groups(state.accounts)
  const key = listSignature(gs)
  if (key === lastListKey && el.firstElementChild) {
    if (gs.length) patchListInPlace(el)
    return
  }
  lastListKey = key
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

export function paintRing() {
  const active = state.accounts
    .map((a) => ({ remain: Number(state.remains[a.id] || a.period || 30), period: Number(a.period || 30) }))
    .sort((a, b) => a.remain - b.remain)[0] || { remain: 30, period: 30 }
  const sec = active.remain
  const ring = $('ring')
  ring.className = 'ring' + (sec <= 5 ? ' danger' : sec <= 10 ? ' warn' : '')
  $('remain').textContent = String(sec)
  ring.querySelector('.prog').style.strokeDashoffset = String(RING * (1 - sec / active.period))
}

export async function copyEmail(email, btn) {
  if (!email) return
  await navigator.clipboard.writeText(email)
  if (!btn) return
  if (btn._okTimer) clearTimeout(btn._okTimer)
  btn.innerHTML = OK
  btn._okTimer = setTimeout(() => { btn.innerHTML = COPY; btn._okTimer = null }, 900)
}

export async function copyCode(id, btn) {
  const code = state.codes[id]
  if (!code || !btn) return
  await navigator.clipboard.writeText(code)
  const row = btn.closest('.row')
  if (!row) return
  if (btn._okTimer) clearTimeout(btn._okTimer)
  row.classList.add('copied')
  btn.innerHTML = OK
  btn._okTimer = setTimeout(() => { row.classList.remove('copied'); btn.innerHTML = COPY; btn._okTimer = null }, 900)
  const sec = Number(state.settings.clipboard_clear_seconds || 0)
  if (clipTimer) clearTimeout(clipTimer)
  if (sec > 0) clipTimer = setTimeout(async () => {
    try {
      if (await navigator.clipboard.readText() === code) await navigator.clipboard.writeText('')
    } catch (_) {}
  }, sec * 1000)
}
