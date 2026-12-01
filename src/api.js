export function invoke(name, args) {
  return window.__TAURI__.core.invoke(name, args)
}

export async function call(name, args = {}) {
  try {
    const res = await invoke(name, args)
    if (res && res.ok === false) throw new Error(res.error || '失败')
    return res || { ok: true }
  } catch (e) {
    throw new Error(String(e?.message || e).replace(/^Error:\s*/, ''))
  }
}

export async function openExternalUrl(url, errEl = null) {
  try {
    await call('open_external', { url })
  } catch (e) {
    if (errEl) {
      errEl.classList.remove('ok')
      errEl.textContent = e.message
    }
  }
}
