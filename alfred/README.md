# Authenticator for Alfred 5

## 安装与使用

需要 macOS、**Alfred 5 + Powerpack**，以及支持 Alfred 本地接口的 Authenticator（应用标识为 `app.local.authenticator`）。工作流本身不提供服务端；仅导入工作流不会给旧版 Authenticator 增加该接口。

1. 下载 [Authenticator.alfredworkflow](https://github.com/Xunzi229/open-authenticator/releases/download/v1.0.11/Authenticator.alfredworkflow)，双击后在 Alfred 中确认导入。也可以按下方步骤从源码打包。
2. 在 Authenticator 的「设置 → 常规」中打开「启用 Alfred 搜索」。开关即时生效，也可以右键点击菜单栏的验证器图标切换。两处共用同一项本机设置。
3. 呼出 Alfred，输入 `otp`、一个空格和关键字，例如 `otp github`。
4. 用方向键选中账号，按 **⌘ + 回车** 复制当前验证码。搜索框和选中行会保留，账号下方显示「✓ 已复制」约两秒。按 Esc 关闭搜索。普通回车不会复制。

主标题优先显示邮箱，其次为用户名或服务名。副标题显示服务名和不同于邮箱的用户名。GitHub、Google、OpenAI 使用工作流自带的图标，其他服务使用验证器图标。搜索时不会联网获取图标。

开启后，以当前 macOS 用户身份运行的其他本地程序也能请求接口；这不是 Alfred 专属鉴权，仅在信任本机程序时开启。验证码复制后，Authenticator 沿用应用内的剪贴板清空设置。

搜索和复制都不会自动启动 Authenticator。应用退出时，Alfred 会显示「启动 Authenticator」，选中它并按回车才会启动应用。保险库锁定时，请先在 Authenticator 解锁，再发起搜索。

## 从源码打包

在仓库根目录执行：

```sh
output_dir="$(mktemp -d)" && (
  cd alfred &&
  /usr/bin/zip -q "$output_dir/Authenticator.alfredworkflow" info.plist authenticator.sh icon.png icons/*.png
) && printf '%s\n' "$output_dir/Authenticator.alfredworkflow"
```

双击输出路径对应的文件即可导入。归档根目录必须直接包含 `info.plist`、`authenticator.sh`、`icon.png` 和 `icons/`。不要提交生成的安装包或个人 `prefs.plist`。

品牌图标来自 [GitHub](https://github.com/fluidicon.png)、[Google](https://www.google.com/s2/favicons?domain=google.com&sz=128) 和 [OpenAI Platform](https://www.google.com/s2/favicons?domain=platform.openai.com&sz=128)，相关商标归各自所有者所有。

## 本地接口

- Socket：`/usr/bin/getconf DARWIN_USER_TEMP_DIR` 返回目录下的 `open-authenticator-alfred.sock`。脚本使用系统 `/usr/bin/nc -U -w 2`，每次连接发送一行 UTF-8 请求。
- 搜索：发送 `search <关键字>` 加换行，原样转发服务端的 Script Filter JSON，包括禁用或锁定时的提示。账号结果提供 Alfred 执行动作所需的顶层 `arg`（账号 ID），默认 `valid: false`；只有 `mods.cmd` 启用复制。
- 复制：发送 `copy <账号 ID>` 加换行，应用生成验证码并直接写入系统剪贴板，只向工作流返回中文状态。工作流不读取密码、密钥或验证码，不处理剪贴板。

参考：[Script Filter JSON](https://www.alfredapp.com/help/workflows/inputs/script-filter/json/)、[修饰键动作](https://www.alfredapp.com/help/workflows/advanced/alternative-actions/)、[通知输出](https://www.alfredapp.com/help/workflows/outputs/post-notification/)。
