import { call } from './api.js'
import { copyCode, copyEmail, paintList, paintRing, resetListCache } from './list.js'
import { closeModal, dismissPrompt } from './modal.js'
import { openSettings } from './settings.js'
import {
  $,
  applyTheme,
  bio,
  currentTheme,
  currentWindow,
  ICON_GO,
  ICON_UNLOCK,
  state,
  updateState,
} from './state.js'
import { askDelete, openEditor, openTransfer } from './transfer.js'
import { loadUpdatePrefs, reconcileCachedUpdate, runUpdateCheck, syncUpdateBadge } from './update.js'

let timer = null
let isSetup = false
let lastActivity = 0

async function refresh() {
  const snap = await call('snapshot')
  state.accounts = snap.accounts || []
  state.codes = snap.codes || {}
  state.remains = snap.remains || {}
  state.settings = snap.settings || {}
  const alfredToggle = $('alfred-enabled')
  if (alfredToggle) alfredToggle.checked = state.settings.alfred_enabled
  if (snap.version && snap.version !== updateState.version) {
    updateState.version = String(snap.version)
    reconcileCachedUpdate()
  }
  $('btn-lock').classList.toggle('hidden', !!state.settings.passwordless)
  syncUpdateBadge()
  paintRing()
  paintList()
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
  resetListCache()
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
$('btn-add').onclick = () => openEditor(null, refresh)
$('btn-io').onclick = () => openTransfer(refresh)
$('btn-set').onclick = () => openSettings('general', refresh)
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
      openEditor(res.account, refresh)
    } catch (error) {
      if (String(error.message).includes('锁定')) await showGate()
    }
    return
  }
  if (act === 'del') {
    const acc = state.accounts.find((a) => a.id === id) || { id, name: row.querySelector('.name')?.textContent || '' }
    askDelete(acc, refresh)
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
