import { call } from './api.js'
import { appDialog, askAuth, bindPwGo, closeModal, field, openModal, showAccountQr } from './modal.js'
import { $, bio, esc, ICON_GO, state } from './state.js'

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

export function openEditor(acc, onRefresh) {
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
      await onRefresh()
    } catch (e) { $('form-err').textContent = e.message }
  }
  const del = $('btn-del')
  if (del) del.onclick = () => askDelete(acc, onRefresh)
  const showQr = $('btn-show-qr')
  if (showQr) showQr.onclick = async () => {
    const res = await askAuth(
      '查看单个账号的导出二维码需要验证主密码或指纹。',
      (password, biometric) => call('account_qr', { id: acc.id, password, biometric })
    )
    if (res) showAccountQr(res.svg)
  }
}

export function askDelete(acc, onRefresh) {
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
      await onRefresh()
    } catch (e) { $('form-err').textContent = e.message }
  }
}

function bindPaste(onRefresh) {
  if (window._pasteQr) document.removeEventListener('paste', window._pasteQr)
  window._pasteQr = (e) => {
    if ($('modal').classList.contains('hidden')) return
    const item = [...(e.clipboardData?.items || [])].find((i) => i.type.startsWith('image/'))
    if (item) {
      e.preventDefault()
      readImportFile(item.getAsFile(), onRefresh)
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

function readImportFile(file, onRefresh) {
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
        await onRefresh()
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
      await onRefresh()
      imported(res.count)
    } catch (e) { $('form-err').textContent = e.message }
  })
}

export function openTransfer(onRefresh) {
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
    if (e.dataTransfer.files[0]) readImportFile(e.dataTransfer.files[0], onRefresh)
  })
  file.onchange = () => { if (file.files[0]) readImportFile(file.files[0], onRefresh) }
  bindPaste(onRefresh)
  $('btn-uri').onclick = async () => {
    try {
      const text = $('uri').value.trim()
      const res = text.startsWith('otpauth') && !text.includes('\n') && !text.startsWith('{') && !text.startsWith('[')
        ? await call('import_uri', { uri: text })
        : await call('import_text', { text })
      closeModal()
      await onRefresh()
      imported(res.count)
    } catch (e) { $('form-err').textContent = e.message }
  }
  $('btn-json').onclick = () => saveExport('authenticator.json', state.export?.json)
  $('btn-txt').onclick = () => saveExport('authenticator-otpauth.txt', state.export?.txt)
}
