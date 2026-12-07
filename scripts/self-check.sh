#!/usr/bin/env bash
# 公开仓提交前自查：两条「不能进公开仓」的 grep。
#
# 第一条刻意写成 "mg4-[a-z-]+" 而不是逐个列仓名：列名字的写法会把私有仓名本身
# 留在公开仓里。同理，本文件里也不写出本仓自己的完整名字——它在产品文案、预览页、
# settings.gradle.kts 里本来就有，写在这里就会命中第一条正则，那就只能把本文件
# 排除出扫描范围，等于给自己留一块永远扫不到的地方。名字在下面用两段拼出来。
#
# 站点特定的值（设备序列号、用户名、私有主机名）不写在这里，放
# scripts/leak-patterns.local：该文件被 gitignore，只在本机存在，存在就并入第二条
# 正则，不存在就只跑通用类别。公开仓与 CI 里因此没有任何私有值，本地 hook 仍是全的。
#
# 被 just audit / .githooks/pre-commit / .githooks/pre-push 共用，是唯一实现。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 1

fail=0

# 本仓自己的名字（运行时拼出来，源码里不出现完整串）。
own=$(printf '%s-%s' mg4 sentry-keeper)

# 第一条：私有仓线索（仓名 / 相对路径 / 文档名）。
leak=$(git -c core.quotepath=false grep --untracked -nE "mg4-[a-z-]+" -- . || true)
if [ -n "$leak" ]; then
    hit=0
    while IFS= read -r line; do
        # 先抹掉本仓自己的名字再看：同一行里混着真泄漏仍然抓得到。
        if printf '%s\n' "$line" | sed "s/$own//g" | grep -qE 'mg4-[a-z-]+'; then
            printf '%s\n' "$line"
            hit=1
        fi
    done <<< "$leak"
    if [ "$hit" -eq 1 ]; then
        echo "✗ 命中私有仓线索（路径 / 仓名 / 文档名）" >&2
        fail=1
    fi
fi

# 第二条：通用类别 + 本机补充。
# 通用：IPv4 / MAC / 本机绝对路径（盘符:\Users\<用户名>）。
secret_re='([0-9]{1,3}\.){3}[0-9]{1,3}|([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}|[A-Za-z]:[\\/]Users[\\/]'
local_patterns='scripts/leak-patterns.local'
if [ -r "$local_patterns" ]; then
    extra=$(grep -vE '^[[:space:]]*(#|$)' "$local_patterns" | paste -sd'|' -)
    if [ -n "$extra" ]; then
        secret_re="$secret_re|$extra"
    fi
fi

secret=$(git -c core.quotepath=false grep --untracked -nE "$secret_re" -- . || true)
if [ -n "$secret" ]; then
    printf '%s\n' "$secret"
    echo "✗ 命中 IP / MAC / 本机路径 / 序列号 / 用户名 / 私有主机" >&2
    fail=1
fi

[ "$fail" -eq 0 ] || exit 1
echo "✓ 自查为空（两条 grep 均无命中）"
