#!/bin/sh
# 文案纪律检查（P6 契约第 4 条；P8 契约第 5 条加硬断言）
#   ① UI 源码里不得出现中文字符串字面量（文案只在 strings.xml）
#   ② 禁用词应为 0（智能 / 贴心 / 守护您 / 一键 / 极简 / 革命性）
#   ③ TEMP 残留必须为 0（TEMP 前缀 key + 源码 TEMP 标记），不为 0 则脚本失败
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
UI_DIR="$ROOT/app/src/main/java/com/chargeguard/ui"
STRINGS="$ROOT/app/src/main/res/values/strings.xml"
FAIL=0

echo "[1/3] UI 源码中文字符串字面量"
if [ ! -d "$UI_DIR" ]; then
    echo "  FAIL: 找不到 app/src/main/java/com/chargeguard/ui"
    FAIL=1
else
    # 只看双引号内的汉字；注释行（// 或 * 开头）不计
    HITS=$(grep -rnP '"[^"]*[\p{Han}][^"]*"' "$UI_DIR" --include='*.kt' 2>/dev/null \
        | grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|\*|/\*)' || true)
    if [ -n "$HITS" ]; then
        echo "  FAIL: 出现中文字面量（应全部走 strings.xml）"
        echo "$HITS" | sed 's/^/    /'
        FAIL=1
    else
        echo "  OK: 0 处中文字面量"
    fi
fi

echo "[2/3] 禁用词"
if [ ! -f "$STRINGS" ]; then
    echo "  FAIL: 找不到 strings.xml"
    FAIL=1
else
    HITS=$(grep -nE '智能|贴心|守护您|一键|极简|革命性' "$STRINGS" "$UI_DIR" 2>/dev/null || true)
    if [ -n "$HITS" ]; then
        echo "  FAIL: 命中禁用词"
        echo "$HITS" | sed 's/^/    /'
        FAIL=1
    else
        echo "  OK: 0 处禁用词"
    fi
fi

echo "[3/3] TEMP 残留（P8 契约第 5 条：命中数必须为 0）"
TEMP_KEYS=$(grep -oE 'name="temp_[a-z0-9_]+"' "$STRINGS" 2>/dev/null | sed 's/name="//; s/"//' | sort || true)
TEMP_HITS=$(grep -rnE 'TEMP:|TEMP_' "$ROOT/app/src/main" --include='*.kt' --include='*.xml' 2>/dev/null || true)
KEY_COUNT=0
if [ -n "$TEMP_KEYS" ]; then
    KEY_COUNT=$(printf '%s\n' "$TEMP_KEYS" | wc -l | tr -d ' ')
fi
HIT_COUNT=0
if [ -n "$TEMP_HITS" ]; then
    HIT_COUNT=$(printf '%s\n' "$TEMP_HITS" | wc -l | tr -d ' ')
fi
TOTAL=$((KEY_COUNT + HIT_COUNT))
if [ "$TOTAL" -ne 0 ]; then
    echo "  FAIL: TEMP 命中数 $TOTAL（key $KEY_COUNT + 源码 $HIT_COUNT），必须为 0"
    if [ -n "$TEMP_KEYS" ]; then printf '%s\n' "$TEMP_KEYS" | sed 's/^/    key: /'; fi
    if [ -n "$TEMP_HITS" ]; then printf '%s\n' "$TEMP_HITS" | sed 's/^/    src: /'; fi
    FAIL=1
else
    echo "  OK: TEMP 命中数 0"
fi

if [ "$FAIL" -eq 0 ]; then
    echo "RESULT: PASS"
    exit 0
fi
echo "RESULT: FAIL"
exit 1