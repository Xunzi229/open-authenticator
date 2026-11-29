use reqwest::blocking::Client;
use reqwest::header::{ACCEPT, USER_AGENT};
use reqwest::redirect::Policy;
use serde_json::{json, Value};
use std::io::Read;
use url::Url;

pub const PROJECT_URL: &str = "https://github.com/Xunzi229/open-authenticator";
pub const LICENSE_URL: &str = "https://opensource.org/license/mit/";
const LATEST_API: &str = "https://api.github.com/repos/Xunzi229/open-authenticator/releases/latest";
const MAX_RESPONSE_BYTES: u64 = 256 * 1024;

pub fn current_version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}

pub fn check_latest() -> Result<Value, String> {
    let version = current_version();
    let client = Client::builder()
        .timeout(std::time::Duration::from_secs(12))
        .redirect(Policy::none())
        .build()
        .map_err(|e| e.to_string())?;
    let resp = client
        .get(LATEST_API)
        .header(ACCEPT, "application/vnd.github+json")
        .header(USER_AGENT, format!("OpenAuthenticator-Desktop/{version}"))
        .send()
        .map_err(|e| format!("网络请求失败：{e}"))?;
    let status = resp.status();
    if !status.is_success() {
        return Err(format!("GitHub 检查失败（HTTP {}）", status.as_u16()));
    }
    if let Some(len) = resp.content_length() {
        if len > MAX_RESPONSE_BYTES {
            return Err("更新信息过大".into());
        }
    }
    let mut body = Vec::new();
    resp.take(MAX_RESPONSE_BYTES + 1)
        .read_to_end(&mut body)
        .map_err(|e| format!("读取更新信息失败：{e}"))?;
    if body.len() as u64 > MAX_RESPONSE_BYTES {
        return Err("更新信息过大".into());
    }
    let text = String::from_utf8(body).map_err(|_| "更新信息编码无效")?;
    parse_release_json(version, &text, std::env::consts::OS, std::env::consts::ARCH)
}

pub fn open_external(raw_url: &str) -> Result<(), String> {
    let trimmed = raw_url.trim();
    let parsed = Url::parse(trimmed).map_err(|_| "链接格式无效")?;
    if parsed.scheme() != "https" || parsed.host_str().is_none() {
        return Err("仅支持打开 HTTPS 链接".into());
    }
    let target = parsed.as_str();
    #[cfg(target_os = "windows")]
    {
        std::process::Command::new("rundll32.exe")
            .args(["url.dll,FileProtocolHandler", target])
            .spawn()
            .map_err(|e| format!("无法打开浏览器：{e}"))?;
    }
    #[cfg(target_os = "macos")]
    {
        std::process::Command::new("open")
            .arg(target)
            .spawn()
            .map_err(|e| format!("无法打开浏览器：{e}"))?;
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        std::process::Command::new("xdg-open")
            .arg(target)
            .spawn()
            .map_err(|e| format!("无法打开浏览器：{e}"))?;
    }
    Ok(())
}

fn parse_release_json(
    current: &str,
    raw_json: &str,
    os: &str,
    arch: &str,
) -> Result<Value, String> {
    let release: Value =
        serde_json::from_str(raw_json).map_err(|_| "无法解析 GitHub Release 信息")?;
    let latest = release["tag_name"]
        .as_str()
        .filter(|s| !s.is_empty())
        .ok_or_else(|| "缺少版本号信息".to_string())?;
    let release_url = release["html_url"]
        .as_str()
        .filter(|s| is_valid_release_url(s))
        .ok_or_else(|| "Release 地址无效".to_string())?;
    let (asset_name, asset_url) = pick_asset(&release["assets"], os, arch);
    let newer = compare_versions(latest, current)? > 0;
    Ok(json!({
        "current_version": current,
        "latest_version": latest,
        "release_url": release_url,
        "asset_name": asset_name,
        "asset_url": asset_url,
        "newer": newer
    }))
}

fn is_valid_release_url(raw: &str) -> bool {
    Url::parse(raw)
        .map(|u| {
            u.scheme() == "https"
                && u.host_str() == Some("github.com")
                && u.path()
                    .starts_with("/Xunzi229/open-authenticator/releases/tag/")
        })
        .unwrap_or(false)
}

fn is_valid_download_url(raw: &str) -> bool {
    Url::parse(raw)
        .map(|u| {
            u.scheme() == "https"
                && u.host_str() == Some("github.com")
                && u.path()
                    .starts_with("/Xunzi229/open-authenticator/releases/download/")
        })
        .unwrap_or(false)
}

fn pick_asset(assets: &Value, os: &str, arch: &str) -> (String, String) {
    let Some(items) = assets.as_array() else {
        return (String::new(), String::new());
    };
    let mut best: Option<(u8, String, String)> = None;
    for item in items {
        let Some(name) = item["name"].as_str() else {
            continue;
        };
        let Some(url) = item["browser_download_url"].as_str() else {
            continue;
        };
        if !is_valid_download_url(url) {
            continue;
        }
        let lower = name.to_ascii_lowercase();
        let score = asset_priority(&lower, os, arch);
        if score == 0 {
            continue;
        }
        if best.as_ref().is_none_or(|(prev, _, _)| score > *prev) {
            best = Some((score, name.to_string(), url.to_string()));
        }
    }
    best.map(|(_, name, url)| (name, url)).unwrap_or_default()
}

fn asset_priority(lower_name: &str, os: &str, arch: &str) -> u8 {
    match os {
        "windows" => {
            if lower_name.ends_with("-setup.exe") {
                3
            } else if lower_name.ends_with(".msi") {
                2
            } else if lower_name.ends_with("portable.zip") {
                1
            } else {
                0
            }
        }
        "macos" => {
            let want_arm = arch == "aarch64";
            let is_arm = lower_name.contains("aarch64") || lower_name.contains("arm64");
            let is_x64 = lower_name.contains("x64") || lower_name.contains("x86_64");
            if lower_name.ends_with(".dmg") {
                if (want_arm && is_arm) || (!want_arm && is_x64) {
                    3
                } else {
                    0
                }
            } else if lower_name.ends_with(".app.tar.gz")
                && ((want_arm && is_arm) || (!want_arm && is_x64))
            {
                1
            } else {
                0
            }
        }
        "linux" => {
            if lower_name.ends_with(".appimage") {
                3
            } else if lower_name.ends_with(".deb") {
                2
            } else if lower_name.ends_with(".rpm") {
                1
            } else {
                0
            }
        }
        _ => 0,
    }
}

fn parse_version(raw: &str) -> Result<(u64, u64, u64, bool), String> {
    let trimmed = raw.trim();
    let stripped = trimmed
        .strip_prefix('v')
        .or_else(|| trimmed.strip_prefix('V'))
        .unwrap_or(trimmed);
    let no_build = stripped.split('+').next().unwrap_or(stripped);
    let (core, pre) = match no_build.split_once('-') {
        Some((left, right)) => (left, !right.is_empty()),
        None => (no_build, false),
    };
    let mut parts = core.split('.');
    let major = parts
        .next()
        .and_then(|v| v.parse::<u64>().ok())
        .ok_or_else(|| format!("版本号格式无效：{raw}"))?;
    let minor = parts
        .next()
        .and_then(|v| v.parse::<u64>().ok())
        .ok_or_else(|| format!("版本号格式无效：{raw}"))?;
    let patch = parts
        .next()
        .and_then(|v| v.parse::<u64>().ok())
        .ok_or_else(|| format!("版本号格式无效：{raw}"))?;
    if parts.next().is_some() {
        return Err(format!("版本号格式无效：{raw}"));
    }
    Ok((major, minor, patch, pre))
}

pub fn compare_versions(first: &str, second: &str) -> Result<i8, String> {
    let (a1, a2, a3, a_pre) = parse_version(first)?;
    let (b1, b2, b3, b_pre) = parse_version(second)?;
    match (a1, a2, a3).cmp(&(b1, b2, b3)) {
        std::cmp::Ordering::Greater => return Ok(1),
        std::cmp::Ordering::Less => return Ok(-1),
        std::cmp::Ordering::Equal => {}
    }
    if a_pre != b_pre {
        return Ok(if a_pre { -1 } else { 1 });
    }
    Ok(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compares_versions_and_prereleases() {
        assert_eq!(compare_versions("v1.0.10", "1.0.9").unwrap(), 1);
        assert_eq!(compare_versions("v1.0.10", "1.0.10").unwrap(), 0);
        assert_eq!(compare_versions("v1.0.10", "1.0.10-1").unwrap(), 1);
        assert_eq!(compare_versions("1.0.10-1", "v1.0.10").unwrap(), -1);
        assert_eq!(compare_versions("v1.0.9", "1.0.10").unwrap(), -1);
    }

    #[test]
    fn picks_matching_desktop_asset() {
        let sample = r#"{
            "tag_name": "v1.0.11",
            "html_url": "https://github.com/Xunzi229/open-authenticator/releases/tag/v1.0.11",
            "assets": [
                {"name": "Authenticator_1.0.11_android.apk", "browser_download_url": "https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.11/Authenticator_1.0.11_android.apk"},
                {"name": "Authenticator_1.0.11_windows_x64.msi", "browser_download_url": "https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.11/Authenticator_1.0.11_windows_x64.msi"},
                {"name": "Authenticator_1.0.11_windows_x64-setup.exe", "browser_download_url": "https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.11/Authenticator_1.0.11_windows_x64-setup.exe"},
                {"name": "Authenticator_1.0.11_darwin_aarch64.dmg", "browser_download_url": "https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.11/Authenticator_1.0.11_darwin_aarch64.dmg"},
                {"name": "Authenticator_1.0.11_linux_amd64.AppImage", "browser_download_url": "https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.11/Authenticator_1.0.11_linux_amd64.AppImage"}
            ]
        }"#;
        let win = parse_release_json("1.0.10", sample, "windows", "x86_64").unwrap();
        assert_eq!(win["newer"], true);
        assert_eq!(
            win["asset_name"],
            "Authenticator_1.0.11_windows_x64-setup.exe"
        );
        let mac = parse_release_json("1.0.10", sample, "macos", "aarch64").unwrap();
        assert_eq!(mac["asset_name"], "Authenticator_1.0.11_darwin_aarch64.dmg");
        let linux = parse_release_json("1.0.10", sample, "linux", "x86_64").unwrap();
        assert_eq!(
            linux["asset_name"],
            "Authenticator_1.0.11_linux_amd64.AppImage"
        );
    }
}
