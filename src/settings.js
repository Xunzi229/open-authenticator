import { call, openExternalUrl } from './api.js'
import { appDialog, bindPwGo, closeModal, field, openModal, setModalCloseHook } from './modal.js'
import {
  $,
  applyTheme,
  bio,
  BUILTIN_MIRRORS,
  currentTheme,
  esc,
  ICON_GO,
  LICENSE_URL,
  PROJECT_URL,
  state,
  updateState,
} from './state.js'
import {
  buildUpdateDownloadUrl,
  hasAvailableUpdate,
  mirrorDisplayName,
  openAddMirrorPrompt,
  reconcileCachedUpdate,
  runUpdateCheck,
  saveUpdateMirrorPrefs,
  setAboutCardRefresher,
  syncUpdateBadge,
} from './update.js'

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

function renderSettings(s, initialTab = 'general', onRefresh) {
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

        ${s.alfred_enabled == null ? '' : `
          <p class="sec-title">快捷搜索</p>
          <section class="block block-tight">
            <label class="switch-row">
              <span class="set-row-copy">
                <span class="set-row-title">启用 Alfred 搜索</span>
                <span class="set-row-desc">解锁后可用 otp 搜索账号，按 ⌘↩ 复制验证码。仅在本机生效。</span>
              </span>
              <span class="switch">
                <input type="checkbox" id="alfred-enabled"${s.alfred_enabled ? ' checked' : ''} />
                <span class="switch-track" aria-hidden="true"></span>
              </span>
            </label>
          </section>`}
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
            <button type="button" class="ghost" id="btn-merge">合并云端</button>
            <button type="button" class="ghost" id="btn-up">上传到云端</button>
          </div>
          <div class="row-btns tight">
            <button type="button" class="ghost" id="btn-down">从云端拉取覆盖</button>
          </div>
          <p class="hint">拉取、合并或上传前会自动保存上方 WebDAV 配置。多设备同时新增时建议先「合并云端」再上传。</p>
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
              <div class="set-row-desc" id="about-ver">${updateState.version ? `当前版本 v${esc(updateState.version)}` : '当前版本加载中…'}</div>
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
  $('alfred-enabled')?.addEventListener('change', async (event) => {
    const toggle = event.target
    try {
      await call('set_alfred_enabled', { enabled: toggle.checked })
      state.settings.alfred_enabled = toggle.checked
      setFootMsg('')
    } catch (error) {
      toggle.checked = state.settings.alfred_enabled
      setFootMsg(error.message)
    }
  })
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
    await onRefresh()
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
      const res = await work()
      setInlineMsg('dav-err', typeof done === 'function' ? done(res) : done, 'ok')
    } catch (e) {
      setInlineMsg('dav-err', String(e.message || e).replace(/^Error:\s*/, ''), 'err')
    } finally {
      btn.disabled = false
    }
  }
  $('btn-merge').onclick = () => runDav($('btn-merge'), '正在合并…', async () => {
    const res = await call('webdav_merge', { password: val('remote_vault_password') })
    await onRefresh()
    return res
  }, (res) => (res.added > 0 || res.updated > 0)
    ? `已合并云端：新增 ${res.added} 个、更新 ${res.updated} 个（共 ${res.total} 个），请点击上传同步给其他设备`
    : `云端与本地账号一致（共 ${res.total} 个），已同步版本标记`)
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
      await onRefresh()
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
        <span>使用 GitHub 镜像加速下载安装包</span>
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
  setAboutCardRefresher(renderAboutUpdateCard)
  setModalCloseHook(() => setAboutCardRefresher(null))
  renderAboutUpdateCard()
  $('btn-open-repo').onclick = () => openExternalUrl(PROJECT_URL, $('update-err'))
  $('btn-open-license').onclick = () => openExternalUrl(LICENSE_URL, $('update-err'))
}

export function openSettings(initialTab = 'general', onRefresh) {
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
  ]).finally(() => renderSettings(s, tab, onRefresh))
}
