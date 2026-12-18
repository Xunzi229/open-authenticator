use rand::RngCore;
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use zeroize::Zeroize;

use crate::crypto;
use crate::qr::QrAccount;
use crate::totp;

pub const MIN_PASSWORD: usize = 8;
pub const MAX_VAULT_BYTES: u64 = 16 * 1024 * 1024;
pub const MAX_IMPORT_ACCOUNTS: usize = 10_000;
pub const MAX_AUTOLOCK_SECONDS: u64 = 31 * 24 * 60 * 60;
pub const MAX_CLIPBOARD_SECONDS: u64 = 24 * 60 * 60;
const MAX_TEXT_FIELD: usize = 4096;
const MAX_SECRET_FIELD: usize = 1024;
const PAYLOAD_VERSION: u32 = 1;
const MAX_BACKUPS: usize = 20;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MergeSummary {
    pub added: usize,
    pub updated: usize,
    pub total: usize,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Account {
    pub id: String,
    pub issuer: String,
    pub name: String,
    pub email: String,
    pub notes: String,
    pub secret: String,
    pub algorithm: String,
    pub digits: u32,
    pub period: u64,
    pub created: u64,
    pub updated: u64,
}

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AccountEdit {
    pub issuer: String,
    pub name: String,
    pub email: String,
    pub notes: String,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Settings {
    #[serde(default)]
    pub webdav_url: String,
    #[serde(default)]
    pub webdav_user: String,
    #[serde(default)]
    pub webdav_password: String,
    #[serde(default = "default_dav_path")]
    pub webdav_path: String,
    #[serde(default)]
    pub webdav_etag: String,
    #[serde(default = "default_autolock")]
    pub autolock_seconds: u64,
    #[serde(default = "default_clip")]
    pub clipboard_clear_seconds: u64,
}

fn default_dav_path() -> String {
    "/authenticator/vault.enc".into()
}
fn default_autolock() -> u64 {
    180
}
fn default_clip() -> u64 {
    30
}

impl Default for Settings {
    fn default() -> Self {
        Self {
            webdav_url: String::new(),
            webdav_user: String::new(),
            webdav_password: String::new(),
            webdav_path: default_dav_path(),
            webdav_etag: String::new(),
            autolock_seconds: default_autolock(),
            clipboard_clear_seconds: default_clip(),
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Payload {
    pub version: u32,
    pub accounts: Vec<Account>,
    #[serde(default)]
    pub settings: Settings,
}

pub struct Vault {
    path: PathBuf,
    password: Option<String>,
    payload: Option<Payload>,
    fail: u32,
    last_active: Option<Instant>,
    skip_autolock: bool,
}

impl Vault {
    pub fn new(path: PathBuf) -> Self {
        Self {
            path,
            password: None,
            payload: None,
            fail: 0,
            last_active: None,
            skip_autolock: false,
        }
    }

    pub fn set_autolock_suspended(&mut self, suspended: bool) {
        self.skip_autolock = suspended;
    }

    pub fn default_path() -> PathBuf {
        if cfg!(windows) {
            let base = std::env::var("APPDATA").unwrap_or_else(|_| {
                dirs::home_dir()
                    .unwrap_or_else(|| PathBuf::from("."))
                    .join("AppData")
                    .join("Roaming")
                    .to_string_lossy()
                    .into()
            });
            PathBuf::from(base).join("Authenticator").join("vault.enc")
        } else if cfg!(target_os = "macos") {
            dirs::home_dir()
                .unwrap_or_else(|| PathBuf::from("."))
                .join("Library/Application Support/Authenticator/vault.enc")
        } else {
            dirs::data_dir()
                .unwrap_or_else(|| PathBuf::from("."))
                .join("authenticator/vault.enc")
        }
    }

    pub fn exists(&self) -> bool {
        self.path.is_file()
            && fs::metadata(&self.path)
                .map(|m| m.len() > 0)
                .unwrap_or(false)
    }

    pub fn unlocked(&self) -> bool {
        self.payload.is_some() && self.password.is_some()
    }

    pub fn lock(&mut self) {
        if let Some(mut password) = self.password.take() {
            password.zeroize();
        }
        if let Some(mut payload) = self.payload.take() {
            zeroize_payload(&mut payload);
        }
        self.last_active = None;
    }

    fn touch(&mut self) {
        self.last_active = Some(Instant::now());
    }

    fn need(&mut self) -> Result<&mut Payload, String> {
        if self.payload.is_none() || self.password.is_none() {
            return Err("已锁定".into());
        }
        let idle = self
            .payload
            .as_ref()
            .map(|p| p.settings.autolock_seconds)
            .unwrap_or(0);
        if !self.skip_autolock && idle > 0 {
            if let Some(t) = self.last_active {
                if t.elapsed() > Duration::from_secs(idle) {
                    self.lock();
                    return Err("已自动锁定".into());
                }
            }
        }
        self.payload.as_mut().ok_or_else(|| "已锁定".into())
    }

    pub fn activity(&mut self) -> Result<(), String> {
        self.need()?;
        self.touch();
        Ok(())
    }

    pub fn check_timeout(&mut self) -> bool {
        let was_unlocked = self.unlocked();
        let _ = self.need();
        was_unlocked && !self.unlocked()
    }

    pub fn setup(&mut self, password: &str, confirm: &str) -> Result<(), String> {
        if self.exists() {
            return Err("保险库已存在".into());
        }
        if password != confirm {
            return Err("两次密码不一致".into());
        }
        if password.chars().count() < MIN_PASSWORD {
            return Err("密码至少 8 位".into());
        }
        let payload = Payload {
            version: PAYLOAD_VERSION,
            accounts: vec![],
            settings: Settings::default(),
        };
        self.write_payload(&payload, password)?;
        self.password = Some(password.to_string());
        self.payload = Some(payload);
        self.touch();
        Ok(())
    }

    pub fn unlock(&mut self, password: &str) -> Result<(), String> {
        if !self.exists() {
            return Err("还没有保险库".into());
        }
        if self.fail > 0 {
            let delay = (350u64 * 2u64.pow(self.fail.min(4))).min(4000);
            thread::sleep(Duration::from_millis(delay));
        }
        let size = fs::metadata(&self.path)
            .map_err(|_| "无法读取保险库")?
            .len();
        if size > MAX_VAULT_BYTES {
            return Err("保险库文件过大".into());
        }
        let raw = fs::read(&self.path).map_err(|_| "无法读取保险库")?;
        let mut plain = match crypto::decrypt(&raw, password) {
            Ok(p) => p,
            Err(_) => {
                self.fail += 1;
                return Err("密码错误".into());
            }
        };
        let payload = serde_json::from_slice(&plain).map_err(|_| "保险库损坏");
        plain.zeroize();
        let payload: Payload = payload?;
        validate_payload(&payload).map_err(|_| "保险库损坏")?;
        self.fail = 0;
        self.password = Some(password.to_string());
        self.payload = Some(payload);
        self.touch();
        Ok(())
    }

    fn write_payload(&self, payload: &Payload, password: &str) -> Result<(), String> {
        let mut plain = serde_json::to_vec(payload).map_err(|e| e.to_string())?;
        if plain.len() as u64 > MAX_VAULT_BYTES {
            plain.zeroize();
            return Err("保险库数据过大".into());
        }
        let blob = crypto::encrypt(&plain, password).map_err(|e| e.to_string());
        plain.zeroize();
        let blob = blob?;
        if let Some(dir) = self.path.parent() {
            fs::create_dir_all(dir).map_err(|e| e.to_string())?;
            secure_directory(dir)?;
        }
        let tmp = temporary_path(&self.path);
        let mut file = OpenOptions::new()
            .create_new(true)
            .write(true)
            .secure_mode()
            .open(&tmp)
            .map_err(|e| e.to_string())?;
        if let Err(e) = file.write_all(&blob).and_then(|_| file.sync_all()) {
            drop(file);
            let _ = fs::remove_file(&tmp);
            return Err(e.to_string());
        }
        drop(file);
        if let Err(e) = atomic_replace(&tmp, &self.path) {
            let _ = fs::remove_file(&tmp);
            return Err(e);
        }
        sync_parent(&self.path)?;
        Ok(())
    }

    fn commit_payload(&mut self, payload: Payload) -> Result<(), String> {
        let password = self.password.as_deref().ok_or("已锁定")?;
        self.write_payload(&payload, password)?;
        self.payload = Some(payload);
        self.touch();
        Ok(())
    }

    pub fn validate_password_change(
        &mut self,
        old: &str,
        new: &str,
        confirm: &str,
    ) -> Result<(), String> {
        self.need()?;
        if self.password.as_deref() != Some(old) {
            return Err("当前密码错误".into());
        }
        if new != confirm {
            return Err("两次密码不一致".into());
        }
        if new.chars().count() < MIN_PASSWORD {
            return Err("密码至少 8 位".into());
        }
        Ok(())
    }

    pub fn change_password(&mut self, old: &str, new: &str, confirm: &str) -> Result<(), String> {
        self.validate_password_change(old, new, confirm)?;
        let payload = self.payload.as_ref().ok_or("已锁定")?.clone();
        self.write_payload(&payload, new)?;
        if let Some(mut password) = self.password.replace(new.to_string()) {
            password.zeroize();
        }
        self.touch();
        Ok(())
    }

    pub fn settings(&mut self) -> Result<Settings, String> {
        Ok(self.need()?.settings.clone())
    }

    pub fn update_settings(
        &mut self,
        mut s: Settings,
        preserve_empty_password: bool,
    ) -> Result<(), String> {
        let cur = self.need()?.settings.clone();
        if preserve_empty_password && s.webdav_password.is_empty() {
            s.webdav_password = cur.webdav_password;
        }
        if s.webdav_path.is_empty() {
            s.webdav_path = default_dav_path();
        }
        if s.webdav_url != cur.webdav_url
            || s.webdav_user != cur.webdav_user
            || s.webdav_path != cur.webdav_path
        {
            s.webdav_etag.clear();
        }
        validate_settings(&s)?;
        let mut payload = self.need()?.clone();
        payload.settings = s;
        self.commit_payload(payload)
    }

    pub fn accounts(&mut self) -> Result<Vec<Account>, String> {
        Ok(self.need()?.accounts.clone())
    }

    #[cfg(target_os = "macos")]
    pub(crate) fn unlocked_payload(&mut self) -> Result<&Payload, String> {
        Ok(self.need()?)
    }

    pub fn get(&mut self, id: &str) -> Result<Account, String> {
        self.need()?
            .accounts
            .iter()
            .find(|a| a.id == id)
            .cloned()
            .ok_or_else(|| "账号不存在".into())
    }

    pub fn add(&mut self, mut a: Account) -> Result<Account, String> {
        normalize(&mut a)?;
        let mut payload = self.need()?.clone();
        if payload.accounts.len() >= MAX_IMPORT_ACCOUNTS {
            return Err("账号数量已达到上限".into());
        }
        payload.accounts.push(a.clone());
        self.commit_payload(payload)?;
        Ok(a)
    }

    pub fn add_many(&mut self, items: Vec<QrAccount>) -> Result<usize, String> {
        let mut seen: HashSet<(String, String, String, u32, u64)> =
            self.need()?.accounts.iter().map(import_dup_key).collect();
        let mut added = Vec::new();
        for it in items {
            let (issuer, name, email) = split_identity(&it.issuer, &it.name);
            let mut a = Account {
                id: String::new(),
                issuer,
                name,
                email,
                notes: String::new(),
                secret: it.secret,
                algorithm: it.algorithm,
                digits: it.digits,
                period: it.period,
                created: 0,
                updated: 0,
            };
            normalize(&mut a)?;
            if !seen.insert(import_dup_key(&a)) {
                continue;
            }
            added.push(a);
        }
        let n = added.len();
        if n == 0 {
            return Ok(0);
        }
        let mut payload = self.need()?.clone();
        if payload.accounts.len().saturating_add(added.len()) > MAX_IMPORT_ACCOUNTS {
            return Err("账号数量已达到上限".into());
        }
        payload.accounts.extend(added);
        self.commit_payload(payload)?;
        Ok(n)
    }

    pub fn update(&mut self, id: &str, patch: AccountEdit) -> Result<(), String> {
        let mut cur = self.get(id)?;
        cur.issuer = patch.issuer;
        cur.name = patch.name;
        cur.email = patch.email;
        cur.notes = patch.notes;
        normalize(&mut cur)?;
        cur.id = id.to_string();
        let mut payload = self.need()?.clone();
        if let Some(slot) = payload.accounts.iter_mut().find(|a| a.id == id) {
            *slot = cur;
        }
        self.commit_payload(payload)
    }

    pub fn delete(&mut self, id: &str) -> Result<(), String> {
        let mut payload = self.need()?.clone();
        let before = payload.accounts.len();
        payload.accounts.retain(|a| a.id != id);
        let n = before - payload.accounts.len();
        if n == 0 {
            return Err("账号不存在".into());
        }
        self.commit_payload(payload)
    }

    pub fn encrypted_bytes(&self) -> Result<Vec<u8>, String> {
        fs::read(&self.path).map_err(|_| "没有本地保险库".into())
    }

    fn decrypt_remote_payload(
        blob: &[u8],
        password: &str,
        auth_error: &str,
    ) -> Result<Payload, String> {
        if blob.len() as u64 > MAX_VAULT_BYTES {
            return Err("远程保险库过大".into());
        }
        let mut plain = crypto::decrypt(blob, password).map_err(|_| auth_error.to_string())?;
        let payload = serde_json::from_slice(&plain).map_err(|_| "远程保险库损坏");
        plain.zeroize();
        let payload: Payload = payload?;
        validate_payload(&payload).map_err(|_| "远程保险库损坏")?;
        Ok(payload)
    }

    pub fn replace_bytes(&mut self, blob: &[u8], password: &str, etag: &str) -> Result<(), String> {
        let mut payload =
            Self::decrypt_remote_payload(blob, password, "远程文件无法用当前密码解密")?;
        if let Some(local) = self.payload.as_ref() {
            payload.settings.webdav_url = local.settings.webdav_url.clone();
            payload.settings.webdav_user = local.settings.webdav_user.clone();
            payload.settings.webdav_password = local.settings.webdav_password.clone();
            payload.settings.webdav_path = local.settings.webdav_path.clone();
        }
        payload.settings.webdav_etag = etag.to_string();
        self.backup()?;
        self.write_payload(&payload, password)?;
        if let Some(mut old) = self.password.replace(password.to_string()) {
            old.zeroize();
        }
        self.payload = Some(payload);
        self.touch();
        Ok(())
    }

    pub fn merge_bytes(
        &mut self,
        blob: &[u8],
        remote_password: &str,
        etag: &str,
    ) -> Result<MergeSummary, String> {
        let mut merged = self.need()?.clone();
        let remote =
            Self::decrypt_remote_payload(blob, remote_password, "远程文件无法用提供的主密码解密")?;
        let summary = merge_account_lists(&mut merged.accounts, remote.accounts)?;
        merged.settings.webdav_etag = etag.to_string();
        self.backup()?;
        self.commit_payload(merged)?;
        Ok(summary)
    }

    pub fn set_webdav_etag(&mut self, etag: String) -> Result<(), String> {
        let mut payload = self.need()?.clone();
        payload.settings.webdav_etag = etag;
        self.commit_payload(payload)
    }

    fn backup(&self) -> Result<(), String> {
        if !self.exists() {
            return Ok(());
        }
        let parent = self
            .path
            .parent()
            .ok_or_else(|| "保险库路径无效".to_string())?;
        let dir = parent.join("backups");
        fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        secure_directory(&dir)?;
        let mut random = [0u8; 4];
        rand::thread_rng().fill_bytes(&mut random);
        let target = dir.join(format!("vault-{}-{}.enc", now(), hex::encode(random)));
        fs::copy(&self.path, &target).map_err(|e| e.to_string())?;
        secure_file(&target)?;
        prune_backups(&dir, MAX_BACKUPS);
        Ok(())
    }

    pub fn password(&self) -> Option<zeroize::Zeroizing<String>> {
        self.password.clone().map(zeroize::Zeroizing::new)
    }

    pub fn verify_password(&mut self, password: &str) -> Result<(), String> {
        if !self.unlocked() {
            return Err("已锁定".into());
        }
        if password.is_empty() {
            return Err("请输入主密码".into());
        }
        if self.fail > 0 {
            let delay = (350u64 * 2u64.pow(self.fail.min(4))).min(4000);
            thread::sleep(Duration::from_millis(delay));
        }
        if self.password.as_deref() != Some(password) {
            self.fail += 1;
            return Err("密码错误".into());
        }
        self.fail = 0;
        Ok(())
    }
}

fn parse_backup_timestamp(name: &str) -> u64 {
    let rest = match name.strip_prefix("vault-") {
        Some(rest) => rest,
        None => return 0,
    };
    let end = rest.find(['-', '.']).unwrap_or(rest.len());
    rest[..end].parse::<u64>().unwrap_or(0)
}

fn prune_backups(dir: &Path, keep: usize) {
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    let mut files = Vec::new();
    for entry in entries.flatten() {
        let path = entry.path();
        if !path.is_file() {
            continue;
        }
        let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
            continue;
        };
        if !name.starts_with("vault-") || !name.ends_with(".enc") {
            continue;
        }
        let ts = parse_backup_timestamp(name);
        let modified = entry
            .metadata()
            .and_then(|m| m.modified())
            .ok()
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        files.push((ts, modified, name.to_string(), path));
    }
    if files.len() <= keep {
        return;
    }
    files.sort_by(|a, b| {
        b.0.cmp(&a.0)
            .then_with(|| b.1.cmp(&a.1))
            .then_with(|| b.2.cmp(&a.2))
    });
    for (_, _, _, path) in files.into_iter().skip(keep) {
        let _ = fs::remove_file(path);
    }
}

fn earliest_nonzero(a: u64, b: u64) -> u64 {
    match (a, b) {
        (0, x) | (x, 0) => x,
        (x, y) => x.min(y),
    }
}

fn merge_account_lists(
    local: &mut Vec<Account>,
    remote: Vec<Account>,
) -> Result<MergeSummary, String> {
    let mut added = 0usize;
    let mut updated = 0usize;
    for r in remote {
        let matched = local.iter().position(|a| a.id == r.id).or_else(|| {
            let key = import_dup_key(&r);
            local.iter().position(|a| import_dup_key(a) == key)
        });
        if let Some(idx) = matched {
            if r.updated > local[idx].updated {
                let keep_id = local[idx].id.clone();
                let keep_created = earliest_nonzero(local[idx].created, r.created);
                let mut next = r;
                next.id = keep_id;
                next.created = keep_created;
                local[idx] = next;
                updated += 1;
            }
        } else {
            local.push(r);
            added += 1;
        }
    }
    if local.len() > MAX_IMPORT_ACCOUNTS {
        return Err("账号数量已达到上限".into());
    }
    Ok(MergeSummary {
        added,
        updated,
        total: local.len(),
    })
}

fn zeroize_payload(payload: &mut Payload) {
    for account in &mut payload.accounts {
        account.id.zeroize();
        account.issuer.zeroize();
        account.name.zeroize();
        account.email.zeroize();
        account.notes.zeroize();
        account.secret.zeroize();
        account.algorithm.zeroize();
    }
    payload.accounts.clear();
    payload.settings.webdav_url.zeroize();
    payload.settings.webdav_user.zeroize();
    payload.settings.webdav_password.zeroize();
    payload.settings.webdav_path.zeroize();
    payload.settings.webdav_etag.zeroize();
}

impl Drop for Vault {
    fn drop(&mut self) {
        self.lock();
    }
}

trait SecureOpenOptions {
    fn secure_mode(&mut self) -> &mut OpenOptions;
}

impl SecureOpenOptions for OpenOptions {
    fn secure_mode(&mut self) -> &mut OpenOptions {
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            self.mode(0o600);
        }
        self
    }
}

fn temporary_path(path: &Path) -> PathBuf {
    let mut random = [0u8; 8];
    rand::thread_rng().fill_bytes(&mut random);
    let name = path
        .file_name()
        .and_then(|x| x.to_str())
        .unwrap_or("vault.enc");
    path.with_file_name(format!(".{name}.{}.tmp", hex::encode(random)))
}

fn secure_directory(path: &Path) -> Result<(), String> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(path, fs::Permissions::from_mode(0o700)).map_err(|e| e.to_string())?;
    }
    #[cfg(not(unix))]
    let _ = path;
    Ok(())
}

fn secure_file(path: &Path) -> Result<(), String> {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(path, fs::Permissions::from_mode(0o600)).map_err(|e| e.to_string())?;
    }
    #[cfg(not(unix))]
    let _ = path;
    Ok(())
}

fn sync_parent(path: &Path) -> Result<(), String> {
    #[cfg(unix)]
    {
        if let Some(parent) = path.parent() {
            fs::File::open(parent)
                .and_then(|dir| dir.sync_all())
                .map_err(|e| e.to_string())?;
        }
    }
    #[cfg(not(unix))]
    let _ = path;
    Ok(())
}

fn validate_settings(settings: &Settings) -> Result<(), String> {
    if settings.autolock_seconds > MAX_AUTOLOCK_SECONDS {
        return Err("自动锁定时间不能超过 31 天".into());
    }
    if settings.clipboard_clear_seconds > MAX_CLIPBOARD_SECONDS {
        return Err("剪贴板清理时间不能超过 24 小时".into());
    }
    for value in [
        &settings.webdav_url,
        &settings.webdav_user,
        &settings.webdav_password,
        &settings.webdav_path,
        &settings.webdav_etag,
    ] {
        if value.len() > MAX_TEXT_FIELD {
            return Err("设置内容过长".into());
        }
    }
    Ok(())
}

fn validate_payload(payload: &Payload) -> Result<(), String> {
    if payload.version != PAYLOAD_VERSION || payload.accounts.len() > MAX_IMPORT_ACCOUNTS {
        return Err("不支持的保险库版本或账号数量".into());
    }
    validate_settings(&payload.settings)?;
    let mut ids = HashSet::new();
    for account in &payload.accounts {
        if account.id.is_empty()
            || !ids.insert(account.id.as_str())
            || account.secret.len() > MAX_SECRET_FIELD
            || [
                &account.issuer,
                &account.name,
                &account.email,
                &account.notes,
            ]
            .into_iter()
            .any(|value| value.len() > MAX_TEXT_FIELD)
        {
            return Err("账号数据无效".into());
        }
        totp::normalize_secret(&account.secret)?;
        totp::validate_parameters(account.digits, &account.algorithm, account.period)?;
    }
    Ok(())
}

#[cfg(windows)]
fn atomic_replace(from: &Path, to: &Path) -> Result<(), String> {
    use std::os::windows::ffi::OsStrExt;
    use windows::Win32::Storage::FileSystem::{
        MoveFileExW, MOVEFILE_REPLACE_EXISTING, MOVEFILE_WRITE_THROUGH,
    };

    let from: Vec<u16> = from.as_os_str().encode_wide().chain(Some(0)).collect();
    let to: Vec<u16> = to.as_os_str().encode_wide().chain(Some(0)).collect();
    unsafe {
        MoveFileExW(
            windows::core::PCWSTR(from.as_ptr()),
            windows::core::PCWSTR(to.as_ptr()),
            MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH,
        )
    }
    .map_err(|e| e.to_string())
}

#[cfg(not(windows))]
fn atomic_replace(from: &Path, to: &Path) -> Result<(), String> {
    fs::rename(from, to).map_err(|e| e.to_string())
}

fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap()
        .as_secs()
}

fn new_id() -> String {
    let mut b = [0u8; 16];
    rand::thread_rng().fill_bytes(&mut b);
    hex::encode(b)
}

fn looks_like_email(s: &str) -> bool {
    let s = s.trim();
    match s.split_once('@') {
        Some((user, domain)) => {
            !user.is_empty()
                && !user.contains('@')
                && !s.chars().any(char::is_whitespace)
                && domain.contains('.')
                && !domain.starts_with('.')
                && !domain.ends_with('.')
        }
        None => false,
    }
}

fn split_identity(issuer: &str, name: &str) -> (String, String, String) {
    let mut issuer = issuer.trim().to_string();
    let mut name = name.trim().to_string();
    if let Some((left, right)) = name.split_once(':') {
        let left = left.trim();
        let right = right.trim();
        if !left.is_empty()
            && !right.is_empty()
            && !left.contains('@')
            && (issuer.is_empty() || issuer.eq_ignore_ascii_case(left))
        {
            if issuer.is_empty() {
                issuer = left.to_string();
            }
            name = right.to_string();
        }
    }
    let email = if looks_like_email(&name) {
        name.clone()
    } else {
        String::new()
    };
    (issuer, name, email)
}

fn import_dup_key(a: &Account) -> (String, String, String, u32, u64) {
    (
        a.issuer.to_lowercase(),
        a.secret.clone(),
        a.algorithm.clone(),
        a.digits,
        a.period,
    )
}

fn normalize(a: &mut Account) -> Result<(), String> {
    if a.secret.len() > MAX_SECRET_FIELD
        || [&a.issuer, &a.name, &a.email, &a.notes]
            .into_iter()
            .any(|value| value.len() > MAX_TEXT_FIELD)
    {
        return Err("账号内容过长".into());
    }
    a.secret = totp::normalize_secret(&a.secret)?;
    a.issuer = a.issuer.trim().to_string();
    a.name = a.name.trim().to_string();
    a.email = a.email.trim().to_string();
    a.notes = a.notes.trim().to_string();
    if a.name.is_empty() && a.issuer.is_empty() {
        return Err("请填写名称或发行方".into());
    }
    a.algorithm = totp::validate_parameters(a.digits, &a.algorithm, a.period)?;
    let t = now();
    if a.id.is_empty() {
        a.id = new_id();
    }
    if a.created == 0 {
        a.created = t;
    }
    a.updated = t;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn account(secret: &str) -> Account {
        Account {
            id: String::new(),
            issuer: "Example".into(),
            name: "user".into(),
            email: String::new(),
            notes: String::new(),
            secret: secret.into(),
            algorithm: "SHA1".into(),
            digits: 6,
            period: 30,
            created: 0,
            updated: 0,
        }
    }

    #[test]
    fn saves_over_existing_vault_and_reopens_it() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("vault.enc");
        let mut vault = Vault::new(path.clone());
        vault.setup("correct horse", "correct horse").unwrap();
        vault.add(account("JBSWY3DPEHPK3PXP")).unwrap();

        let mut reopened = Vault::new(path);
        reopened.unlock("correct horse").unwrap();
        assert_eq!(reopened.accounts().unwrap().len(), 1);
    }

    #[test]
    fn rejects_invalid_otp_data_before_saving() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("correct horse", "correct horse").unwrap();

        assert!(vault.add(account("not-a-base32-secret-0189")).is_err());
        let mut invalid_digits = account("JBSWY3DPEHPK3PXP");
        invalid_digits.digits = 7;
        assert!(vault.add(invalid_digits).is_err());
        assert!(vault.accounts().unwrap().is_empty());
    }

    #[test]
    fn editing_account_changes_only_descriptive_fields() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("correct horse", "correct horse").unwrap();
        let mut original = account("JBSWY3DPEHPK3PXP");
        original.algorithm = "SHA256".into();
        original.digits = 8;
        original.period = 45;
        let saved = vault.add(original).unwrap();

        let patch: AccountEdit = serde_json::from_value(serde_json::json!({
            "issuer": "Renamed", "name": "new user", "email": "user@example.com", "notes": "memo"
        }))
        .unwrap();
        vault.update(&saved.id, patch).unwrap();
        let edited = vault.get(&saved.id).unwrap();
        assert_eq!(edited.issuer, "Renamed");
        assert_eq!(edited.name, "new user");
        assert_eq!(edited.email, "user@example.com");
        assert_eq!(edited.notes, "memo");
        assert_eq!(edited.secret, saved.secret);
        assert_eq!(edited.algorithm, saved.algorithm);
        assert_eq!(edited.digits, saved.digits);
        assert_eq!(edited.period, saved.period);
        assert!(serde_json::from_value::<AccountEdit>(serde_json::json!({
            "issuer": "Renamed", "name": "new user", "email": "", "notes": "",
            "secret": "JBSWY3DPEHPK3PXP"
        }))
        .is_err());
    }

    #[test]
    fn polling_reads_do_not_reset_auto_lock() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("correct horse", "correct horse").unwrap();
        let mut settings = vault.settings().unwrap();
        settings.autolock_seconds = 10;
        vault.update_settings(settings, true).unwrap();

        let previous = Instant::now() - Duration::from_secs(9);
        vault.last_active = Some(previous);
        assert!(vault.accounts().is_ok());
        assert_eq!(vault.last_active, Some(previous));

        vault.last_active = Some(Instant::now() - Duration::from_secs(11));
        assert!(vault.accounts().is_err());
        assert!(!vault.unlocked());
    }

    #[test]
    fn suspended_auto_lock_keeps_vault_open() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("correct horse", "correct horse").unwrap();
        let mut settings = vault.settings().unwrap();
        settings.autolock_seconds = 10;
        vault.update_settings(settings, true).unwrap();
        vault.set_autolock_suspended(true);
        vault.last_active = Some(Instant::now() - Duration::from_secs(11));
        assert!(vault.accounts().is_ok());
        assert!(vault.unlocked());
    }

    #[test]
    fn failed_save_does_not_commit_candidate_state_in_memory() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("vault.enc");
        let mut vault = Vault::new(path);
        vault.setup("correct horse", "correct horse").unwrap();
        vault.path = dir.path().to_path_buf();

        assert!(vault.add(account("JBSWY3DPEHPK3PXP")).is_err());
        assert!(vault.accounts().unwrap().is_empty());
    }

    #[test]
    fn password_minimum_counts_characters_not_utf8_bytes() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        assert!(vault.setup("密码密码", "密码密码").is_err());
    }

    fn qr_account(issuer: &str, name: &str, secret: &str) -> QrAccount {
        QrAccount {
            issuer: issuer.into(),
            name: name.into(),
            secret: secret.into(),
            algorithm: "SHA1".into(),
            digits: 6,
            period: 30,
        }
    }

    #[test]
    fn import_keeps_same_email_with_different_issuers() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("correct horse", "correct horse").unwrap();
        let n = vault
            .add_many(vec![
                qr_account("Google", "user@example.com", "JBSWY3DPEHPK3PXP"),
                qr_account("OpenAI", "user@example.com", "JBSWY3DPEHPK3PXP"),
            ])
            .unwrap();
        assert_eq!(n, 2);
        let accounts = vault.accounts().unwrap();
        assert_eq!(accounts.len(), 2);
        assert_eq!(accounts[0].email, "user@example.com");
        assert_eq!(accounts[1].email, "user@example.com");
        let mut issuers: Vec<_> = accounts.iter().map(|a| a.issuer.as_str()).collect();
        issuers.sort();
        assert_eq!(issuers, ["Google", "OpenAI"]);
    }

    #[test]
    fn import_skips_duplicate_issuer_and_secret() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("correct horse", "correct horse").unwrap();
        vault
            .add_many(vec![qr_account(
                "Google",
                "user@example.com",
                "JBSWY3DPEHPK3PXP",
            )])
            .unwrap();
        let n = vault
            .add_many(vec![qr_account(
                "Google",
                "user@example.com",
                "JBSWY3DPEHPK3PXP",
            )])
            .unwrap();
        assert_eq!(n, 0);
        assert_eq!(vault.accounts().unwrap().len(), 1);
    }

    #[test]
    fn import_splits_issuer_prefix_and_fills_email() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("correct horse", "correct horse").unwrap();
        vault
            .add_many(vec![qr_account(
                "",
                "OpenAI:user@example.com",
                "JBSWY3DPEHPK3PXP",
            )])
            .unwrap();
        let a = &vault.accounts().unwrap()[0];
        assert_eq!(a.issuer, "OpenAI");
        assert_eq!(a.name, "user@example.com");
        assert_eq!(a.email, "user@example.com");
    }

    #[test]
    fn validate_password_change_checks_old_confirm_and_length() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("correct horse", "correct horse").unwrap();

        assert!(vault
            .validate_password_change("wrong pass", "new password", "new password")
            .is_err());
        assert!(vault
            .validate_password_change("correct horse", "new password", "other password")
            .is_err());
        assert!(vault
            .validate_password_change("correct horse", "short", "short")
            .is_err());
        assert!(vault
            .validate_password_change("correct horse", "new password", "new password")
            .is_ok());
    }

    #[test]
    fn zeroize_payload_clears_secrets_and_webdav_password() {
        let mut payload = Payload {
            version: PAYLOAD_VERSION,
            accounts: vec![account("JBSWY3DPEHPK3PXP")],
            settings: Settings {
                webdav_url: "https://dav.example.com".into(),
                webdav_user: "alice".into(),
                webdav_password: "secret-dav-password".into(),
                ..Settings::default()
            },
        };
        zeroize_payload(&mut payload);
        assert!(payload.accounts.is_empty());
        assert!(payload.settings.webdav_password.is_empty());
        assert!(payload.settings.webdav_user.is_empty());
    }

    #[test]
    fn backup_prunes_oldest_files_beyond_limit() {
        let dir = tempfile::tempdir().unwrap();
        for ts in 1..=25u64 {
            let p = dir.path().join(format!("vault-{ts:04}-00000000.enc"));
            fs::write(p, b"enc").unwrap();
        }
        fs::write(dir.path().join("keep.txt"), b"keep").unwrap();

        prune_backups(dir.path(), 20);

        let mut remaining: Vec<String> = fs::read_dir(dir.path())
            .unwrap()
            .filter_map(|e| e.ok())
            .map(|e| e.file_name().to_string_lossy().into_owned())
            .collect();
        remaining.sort();
        assert!(remaining.contains(&"keep.txt".to_string()));
        let enc_files: Vec<&String> = remaining.iter().filter(|n| n.ends_with(".enc")).collect();
        assert_eq!(enc_files.len(), 20);
        assert_eq!(enc_files[0], "vault-0006-00000000.enc");
        assert_eq!(enc_files[19], "vault-0025-00000000.enc");
    }

    #[test]
    fn merge_bytes_combines_distinct_accounts_and_picks_newer_edits() {
        let dir = tempfile::tempdir().unwrap();
        let mut remote_vault = Vault::new(dir.path().join("remote.enc"));
        remote_vault.setup("remote pass", "remote pass").unwrap();
        let mut shared_newer_remote = account("JBSWY3DPEHPK3PXP");
        shared_newer_remote.id = "shared-1".into();
        shared_newer_remote.issuer = "GitHub".into();
        shared_newer_remote.name = "remote-newer".into();
        shared_newer_remote.created = 100;
        shared_newer_remote.updated = 200;
        let mut shared_older_remote = account("KRSXG5CTMVRXEZLU");
        shared_older_remote.id = "shared-2".into();
        shared_older_remote.issuer = "Google".into();
        shared_older_remote.name = "remote-older".into();
        shared_older_remote.created = 100;
        shared_older_remote.updated = 120;
        let mut remote_only = account("MFRGGZDFMZTWQ2LK");
        remote_only.id = "remote-only".into();
        remote_only.issuer = "Cloudflare".into();
        remote_only.name = "cf-user".into();
        remote_only.created = 150;
        remote_only.updated = 150;
        let mut dedup_by_key = account("NB2W45DFOIZA====");
        dedup_by_key.id = "different-id-same-key".into();
        dedup_by_key.issuer = "AWS".into();
        dedup_by_key.name = "aws-old".into();
        dedup_by_key.created = 90;
        dedup_by_key.updated = 90;

        let remote_payload = Payload {
            version: PAYLOAD_VERSION,
            accounts: vec![
                shared_newer_remote,
                shared_older_remote,
                remote_only,
                dedup_by_key,
            ],
            settings: Settings {
                webdav_url: "https://other.example.com".into(),
                autolock_seconds: 999,
                ..Settings::default()
            },
        };
        let remote_blob =
            crypto::encrypt(&serde_json::to_vec(&remote_payload).unwrap(), "remote pass").unwrap();

        let mut local_vault = Vault::new(dir.path().join("local.enc"));
        local_vault.setup("local pass", "local pass").unwrap();
        let mut local_settings = local_vault.settings().unwrap();
        local_settings.webdav_url = "https://dav.example.com".into();
        local_settings.autolock_seconds = 60;
        local_vault.update_settings(local_settings, true).unwrap();

        let mut local_shared_1 = account("JBSWY3DPEHPK3PXP");
        local_shared_1.id = "shared-1".into();
        local_shared_1.issuer = "GitHub".into();
        local_shared_1.name = "local-older".into();
        local_shared_1.created = 80;
        local_shared_1.updated = 150;
        let mut local_shared_2 = account("KRSXG5CTMVRXEZLU");
        local_shared_2.id = "shared-2".into();
        local_shared_2.issuer = "Google".into();
        local_shared_2.name = "local-newer".into();
        local_shared_2.created = 100;
        local_shared_2.updated = 300;
        let mut local_only = account("ONSWG4TFOQ======");
        local_only.id = "local-only".into();
        local_only.issuer = "LocalApp".into();
        local_only.name = "local-user".into();
        local_only.created = 110;
        local_only.updated = 110;
        let mut local_aws = account("NB2W45DFOIZA====");
        local_aws.id = "local-aws-id".into();
        local_aws.issuer = "AWS".into();
        local_aws.name = "aws-local".into();
        local_aws.created = 120;
        local_aws.updated = 200;

        let mut p = local_vault.payload.clone().unwrap();
        p.accounts = vec![local_shared_1, local_shared_2, local_only, local_aws];
        local_vault.commit_payload(p).unwrap();

        let summary = local_vault
            .merge_bytes(&remote_blob, "remote pass", "\"etag-2\"")
            .unwrap();
        assert_eq!(
            summary,
            MergeSummary {
                added: 1,
                updated: 1,
                total: 5
            }
        );

        let merged = local_vault.accounts().unwrap();
        assert_eq!(merged.len(), 5);
        assert_eq!(
            merged.iter().find(|a| a.id == "shared-1").unwrap().name,
            "remote-newer"
        );
        assert_eq!(
            merged.iter().find(|a| a.id == "shared-1").unwrap().created,
            80
        );
        assert_eq!(
            merged.iter().find(|a| a.id == "shared-2").unwrap().name,
            "local-newer"
        );
        assert!(merged.iter().any(|a| a.id == "local-only"));
        assert!(merged.iter().any(|a| a.id == "remote-only"));
        assert_eq!(
            merged.iter().find(|a| a.id == "local-aws-id").unwrap().name,
            "aws-local"
        );
        let s = local_vault.settings().unwrap();
        assert_eq!(s.webdav_url, "https://dav.example.com");
        assert_eq!(s.autolock_seconds, 60);
        assert_eq!(s.webdav_etag, "\"etag-2\"");
        assert!(local_vault.verify_password("local pass").is_ok());
    }
}
