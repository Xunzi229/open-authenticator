#!/bin/bash

request() {
    printf '%s %s\n' "$1" "$2" | /usr/bin/nc -U -w 2 "$socket" 2>/dev/null
}

search_hint() {
    printf '{"items":[{"title":"%s","valid":false}]}\n' "$1"
}

search() {
    local reply
    # 末尾标记避免命令替换吞掉服务端 JSON 的尾部换行。
    if ! reply=$(request search "$1" && printf '.'); then
        printf '%s\n' '{"items":[{"title":"启动 Authenticator","subtitle":"按回车手动启动 Authenticator","arg":"launch-authenticator","valid":true,"mods":{"cmd":{"valid":false}}}]}'
    elif [[ $reply == . ]]; then
        search_hint 'Authenticator 未返回搜索结果，请稍后重试。'
    else
        printf '%s' "${reply%.}"
    fi
}

copy() {
    local status
    if status=$(request copy "$1") && [[ -n $status ]]; then
        if [[ $status == '验证码已复制' ]]; then return; fi
        printf '%s\n' "$status"
    else
        printf '%s\n' '未收到复制确认，请检查 Authenticator 后重新搜索。'
    fi
}

case $1 in
    search|copy) ;;
    *) printf '%s\n' '用法：authenticator.sh search <关键字> 或 copy <账号 ID>' >&2; exit 2 ;;
esac

if [[ $# -ne 2 || -z $2 || $2 == *$'\n'* || $2 == *$'\r'* ]]; then
    if [[ $1 == search ]]; then
        search_hint '请输入单行搜索关键字。'
    else
        printf '%s\n' '账号标识无效，请重新搜索。'
    fi
    exit 0
fi

socket=$(/usr/bin/getconf DARWIN_USER_TEMP_DIR) || exit 1
socket="${socket%/}/open-authenticator-alfred.sock"
"$1" "$2"
