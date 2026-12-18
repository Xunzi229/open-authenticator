use std::fs;
use std::io::{self, BufRead, BufReader, Read, Write};
use std::os::unix::fs::{FileTypeExt, PermissionsExt};
use std::os::unix::net::{UnixListener, UnixStream};
use std::path::PathBuf;
use std::process::Command;
use std::time::{Duration, Instant};

use dispatch2::{run_on_main, DispatchQueue};
use objc2::runtime::ProtocolObject;
use objc2_app_kit::{NSPasteboard, NSPasteboardItem, NSPasteboardTypeString};
use objc2_foundation::{NSArray, NSString};
use serde_json::{json, Value};
use tauri::menu::{CheckMenuItem, Menu};
use tauri::{App, AppHandle, Manager, State, Wry};
use zeroize::Zeroizing;

use crate::vault::{Account, Payload, Vault};
use crate::{bio, totp, AppState};

const ENABLED_HINT: &str = "请在验证器「设置 → 常规」中启用 Alfred 搜索";
const LOCKED_HINT: &str = "请先在验证器中解锁保险库";

struct SocketPath(PathBuf);

type LastCopy = Option<(String, Instant)>;

enum Request<'a> {
    Search(&'a str),
    Copy(&'a str),
}

pub fn setup(app: &App, menu: &Menu<Wry>) -> tauri::Result<()> {
    let item = CheckMenuItem::with_id(
        app,
        "alfred_search",
        "启用 Alfred 搜索",
        true,
        enabled(),
        None::<&str>,
    )?;
    if let Err(error) = start(app.handle()) {
        eprintln!("无法启动 Alfred 集成：{error}");
        item.set_enabled(false)?;
    }
    menu.append(&item)?;
    app.manage(item);
    Ok(())
}

pub fn toggle(app: &AppHandle) {
    if let Err(error) = set_alfred_enabled(app.state(), !enabled()) {
        eprintln!("无法保存 Alfred 设置：{error}");
    }
}

pub fn enabled() -> bool {
    preference().is_file()
}

#[tauri::command]
pub fn set_alfred_enabled(
    item: State<'_, CheckMenuItem<Wry>>,
    enabled: bool,
) -> Result<(), String> {
    if !item.is_enabled().map_err(|err| err.to_string())? {
        return Err("Alfred 接口启动失败，请重新启动验证器".into());
    }
    let path = preference();
    let result = if enabled {
        fs::create_dir_all(path.parent().expect("Alfred preference directory"))
            .and_then(|()| fs::write(&path, []))
    } else {
        fs::remove_file(&path)
    };
    item.set_checked(path.is_file())
        .map_err(|err| err.to_string())?;
    result.map_err(|err| format!("无法保存 Alfred 设置：{err}"))
}

fn preference() -> PathBuf {
    Vault::default_path().with_file_name("alfred.enabled")
}

fn start(app: &AppHandle) -> io::Result<()> {
    let output = Command::new("/usr/bin/getconf")
        .arg("DARWIN_USER_TEMP_DIR")
        .output()?;
    let directory = PathBuf::from(String::from_utf8_lossy(&output.stdout).trim());
    if !output.status.success() || !directory.is_absolute() {
        return Err(io::Error::other("无法确定 macOS 用户临时目录"));
    }
    let path = directory.join("open-authenticator-alfred.sock");
    if fs::symlink_metadata(&path).is_ok_and(|metadata| metadata.file_type().is_socket()) {
        fs::remove_file(&path)?;
    }
    let listener = UnixListener::bind(&path)?;
    if let Err(error) = fs::set_permissions(&path, fs::Permissions::from_mode(0o600)) {
        let _ = fs::remove_file(&path);
        return Err(error);
    }
    app.manage(SocketPath(path));
    let app = app.clone();
    std::thread::spawn(move || {
        let mut last_copy = None;
        for stream in listener.incoming() {
            let Ok(stream) = stream else { continue };
            let _ = serve(stream, &app, &mut last_copy);
        }
    });
    Ok(())
}

pub fn stop(app: &AppHandle) {
    if let Some(path) = app.try_state::<SocketPath>() {
        let _ = fs::remove_file(&path.0);
    }
}

fn serve(mut stream: UnixStream, app: &AppHandle, last_copy: &mut LastCopy) -> io::Result<()> {
    let timeout = Some(Duration::from_secs(1));
    stream.set_read_timeout(timeout)?;
    stream.set_write_timeout(timeout)?;
    let mut line = String::new();
    BufReader::new(&stream).take(4096).read_line(&mut line)?;
    let request = match line
        .strip_suffix('\n')
        .and_then(|line| line.split_once(' '))
    {
        Some(("search", query)) => Request::Search(query),
        Some(("copy", id)) => Request::Copy(id),
        _ => return Ok(()),
    };
    let response = run_on_main(|_| {
        let state = app.state::<AppState>();
        let Ok(mut vault) = state.vault.lock() else {
            return request.error("无法访问保险库");
        };
        respond(&mut vault, enabled(), request, last_copy)
    });
    writeln!(stream, "{response}")
}

impl Request<'_> {
    fn error(&self, message: &str) -> String {
        match self {
            Self::Search(_) => hint(message).to_string(),
            Self::Copy(_) => message.into(),
        }
    }
}

fn respond(
    vault: &mut Vault,
    enabled: bool,
    request: Request<'_>,
    last_copy: &mut LastCopy,
) -> String {
    if !enabled {
        return request.error(ENABLED_HINT);
    }
    let was_unlocked = vault.unlocked();
    let Ok(payload) = vault.unlocked_payload() else {
        if was_unlocked {
            bio::clear_cache();
        }
        return request.error(LOCKED_HINT);
    };
    match request {
        Request::Search(query) => {
            let copied_id = last_copy
                .as_ref()
                .filter(|(_, time)| time.elapsed() < Duration::from_secs(2))
                .map(|(id, _)| id.as_str());
            search(payload, query, copied_id).to_string()
        }
        Request::Copy(id) => match copy(payload, id) {
            Ok(()) => {
                *last_copy = Some((id.into(), Instant::now()));
                "验证码已复制".into()
            }
            Err(error) => error.into(),
        },
    }
}

fn hint(title: &str) -> Value {
    json!({ "items": [{ "title": title, "valid": false }] })
}

fn search(payload: &Payload, query: &str, copied_id: Option<&str>) -> Value {
    let query = query.to_lowercase();
    let items: Vec<_> = payload
        .accounts
        .iter()
        .filter(|account| {
            let searchable = [
                account.issuer.as_str(),
                account.name.as_str(),
                account.email.as_str(),
                account.notes.as_str(),
            ]
            .join(" ")
            .to_lowercase();
            query
                .split_whitespace()
                .all(|word| searchable.contains(word))
        })
        .take(50)
        .map(|account| account_item(account, copied_id == Some(account.id.as_str())))
        .collect();
    if items.is_empty() {
        hint("没有匹配的账号")
    } else {
        json!({ "items": items, "rerun": 0.4, "skipknowledge": true })
    }
}

fn account_item(account: &Account, copied: bool) -> Value {
    let issuer = account.issuer.as_str();
    let name = account.name.as_str();
    let title = [account.email.as_str(), name, issuer]
        .into_iter()
        .find(|value| !value.is_empty())
        .unwrap_or("未命名");
    let mut details = Vec::new();
    if copied {
        details.push("✓ 已复制");
    }
    if !issuer.is_empty() && issuer != title {
        details.push(issuer);
    }
    if !name.is_empty() && name != title && name != issuer {
        details.push(name);
    }
    if details.is_empty() {
        details.push("⌘↩ 复制验证码");
    }
    let icon = match issuer.to_ascii_lowercase().as_str() {
        "github" => "icons/github.png",
        "google" => "icons/google.png",
        "openai" => "icons/openai.png",
        _ => "icon.png",
    };
    let subtitle = details.join("  ·  ");
    json!({
        "uid": account.id,
        "title": title,
        "subtitle": subtitle,
        "icon": { "path": icon },
        "arg": account.id,
        "valid": false,
        "mods": { "cmd": {
            "arg": account.id,
            "subtitle": if copied { &subtitle } else { "⌘↩ 复制当前验证码" },
            "valid": true
        }}
    })
}

fn copy(payload: &Payload, id: &str) -> Result<(), &'static str> {
    let account = payload
        .accounts
        .iter()
        .find(|account| account.id == id)
        .ok_or("账号不存在，请重新搜索")?;
    let code = Zeroizing::new(
        totp::totp(
            &account.secret,
            account.digits,
            &account.algorithm,
            account.period,
        )
        .map_err(|_| "无法生成验证码")?,
    );
    let pasteboard = NSPasteboard::generalPasteboard();
    let change = write_code(&pasteboard, &code)?;
    if payload.settings.clipboard_clear_seconds > 0 {
        let delay = Duration::from_secs(payload.settings.clipboard_clear_seconds)
            .try_into()
            .map_err(|_| "无法设置剪贴板清理时间")?;
        let _ = DispatchQueue::main().after(delay, move || {
            let pasteboard = NSPasteboard::generalPasteboard();
            if pasteboard.changeCount() == change {
                pasteboard.clearContents();
            }
        });
    }
    Ok(())
}

fn write_code(pasteboard: &NSPasteboard, code: &str) -> Result<isize, &'static str> {
    let item = NSPasteboardItem::new();
    let empty = NSString::from_str("");
    if !item.setString_forType(&NSString::from_str(code), unsafe { NSPasteboardTypeString })
        || !item.setString_forType(
            &empty,
            &NSString::from_str("org.nspasteboard.ConcealedType"),
        )
        || !item.setString_forType(
            &empty,
            &NSString::from_str("org.nspasteboard.TransientType"),
        )
    {
        return Err("无法复制验证码");
    }
    pasteboard.clearContents();
    let item = ProtocolObject::from_retained(item);
    pasteboard
        .writeObjects(&NSArray::from_retained_slice(&[item]))
        .then(|| pasteboard.changeCount())
        .ok_or("无法复制验证码")
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::qr;

    #[test]
    fn search_and_copy_respect_opt_in_and_lock() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        let mut last_copy = None;
        vault.setup("demo-passphrase", "demo-passphrase").unwrap();
        vault
            .add_many(
                qr::parse_text("otpauth://totp/GitHub:demo%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=GitHub")
                    .unwrap(),
            )
            .unwrap();
        assert_eq!(
            respond(&mut vault, false, Request::Search("github"), &mut last_copy),
            hint(ENABLED_HINT).to_string()
        );
        let result = respond(
            &mut vault,
            true,
            Request::Search("EXAMPLE github"),
            &mut last_copy,
        );
        let json: Value = serde_json::from_str(&result).unwrap();
        let item = &json["items"][0];
        assert_eq!(item["title"], "demo@example.com");
        assert_eq!(item["subtitle"], "GitHub");
        assert_eq!(item["icon"]["path"], "icons/github.png");
        assert_eq!(item["valid"], false);
        assert_eq!(item["mods"]["cmd"]["valid"], true);
        let account_id = item["uid"].as_str().unwrap();
        assert_eq!(item["arg"], account_id);
        assert_eq!(item["mods"]["cmd"]["arg"], account_id);
        assert!(!result.contains("JBSWY3DPEHPK3PXP"));
        assert_eq!(
            respond(&mut vault, false, Request::Copy(account_id), &mut last_copy),
            ENABLED_HINT
        );
        assert_eq!(
            respond(&mut vault, true, Request::Copy("missing"), &mut last_copy),
            "账号不存在，请重新搜索"
        );
        assert!(last_copy.is_none());
        vault.lock();
        assert_eq!(
            respond(&mut vault, true, Request::Search("github"), &mut last_copy),
            hint(LOCKED_HINT).to_string()
        );
        assert_eq!(
            respond(&mut vault, true, Request::Copy(account_id), &mut last_copy),
            LOCKED_HINT
        );
    }

    #[test]
    fn copy_feedback_only_marks_the_selected_account_until_it_expires() {
        let dir = tempfile::tempdir().unwrap();
        let mut vault = Vault::new(dir.path().join("vault.enc"));
        vault.setup("demo-passphrase", "demo-passphrase").unwrap();
        vault
            .add_many(
                qr::parse_text(
                    r#"[
            {"issuer":"Google","name":"personal","secret":"JBSWY3DPEHPK3PXP"},
            {"issuer":"Google","name":"work@example.com","secret":"MFRGGZDFMZTWQ2LK"}
        ]"#,
                )
                .unwrap(),
            )
            .unwrap();
        let selected = vault.unlocked_payload().unwrap().accounts[1].id.clone();
        let mut results = |time| {
            let mut last_copy = Some((selected.clone(), time));
            let reply = respond(&mut vault, true, Request::Search("google"), &mut last_copy);
            serde_json::from_str::<Value>(&reply).unwrap()
        };
        let active = results(Instant::now());
        assert_eq!(active["items"][0]["title"], "personal");
        assert_eq!(active["items"][0]["subtitle"], "Google");
        assert_eq!(active["items"][1]["title"], "work@example.com");
        assert_eq!(active["items"][1]["subtitle"], "✓ 已复制  ·  Google");
        let expired = results(Instant::now() - Duration::from_secs(3));
        assert_eq!(expired["items"][1]["uid"], selected);
        assert_eq!(expired["items"][1]["subtitle"], "Google");
    }

    #[test]
    fn clipboard_write_marks_code_and_tracks_ownership() {
        let pasteboard = NSPasteboard::pasteboardWithUniqueName();
        let change = write_code(&pasteboard, "123456").unwrap();
        assert_eq!(pasteboard.changeCount(), change);
        let text = unsafe { NSPasteboardTypeString };
        assert_eq!(
            pasteboard.stringForType(text).unwrap().to_string(),
            "123456"
        );
        for name in [
            "org.nspasteboard.ConcealedType",
            "org.nspasteboard.TransientType",
        ] {
            assert!(pasteboard
                .stringForType(&NSString::from_str(name))
                .is_some());
        }
        pasteboard.clearContents();
        assert_ne!(pasteboard.changeCount(), change);
    }
}
