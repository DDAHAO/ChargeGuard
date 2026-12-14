#!/bin/sh
# ChargeGuard domain 纯度检查（P1 起生效，对应 02 文档 §7「纯逻辑可测」）
# domain/** 只允许纯 Kotlin + java.time：
#   不得引用 android.*、不得访问系统时钟/默认时区、不得使用 kotlinx.datetime
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
DOMAIN_DIR="$ROOT/app/src/main/java/com/chargeguard/domain"
FAIL=0

check() {
    label=$1
    pattern=$2
    if [ ! -d "$DOMAIN_DIR" ]; then
        echo "  FAIL: 找不到 domain 目录"
        FAIL=1
        return
    fi
    # 注释行（//、*）不算违规
    HITS=$(grep -rnE "$pattern" "$DOMAIN_DIR" --include='*.kt' 2>/dev/null | grep -vE ':[0-9]+: *(\*|//)' || true)
    if [ -n "$HITS" ]; then
        echo "  FAIL: 命中 $label"
        echo "$HITS" | sed 's/^/    /'
        FAIL=1
    else
        echo "  OK: 无 $label"
    fi
}

echo "[1/6] android.*"
check 'android.*' '(^|[^a-zA-Z0-9_.])android\.'

echo "[2/6] System.currentTimeMillis"
check 'System.currentTimeMillis' 'currentTimeMillis'

echo "[3/6] Instant.now"
check 'Instant.now' 'Instant\.now'

echo "[4/6] TimeZone.getDefault"
check 'TimeZone.getDefault' 'TimeZone\.getDefault'

echo "[5/6] Clock.systemDefaultZone"
check 'Clock.systemDefaultZone' 'Clock\.systemDefaultZone'

echo "[6/6] kotlinx.datetime"
check 'kotlinx.datetime' 'kotlinx\.datetime'

echo "[附加] domain 引用的外部依赖（应只有 java.time / kotlin）"
if [ -d "$DOMAIN_DIR" ]; then
    grep -rhE '^import ' "$DOMAIN_DIR" --include='*.kt' 2>/dev/null | sed 's/^import //' | cut -d. -f1-2 | sort -u | sed 's/^/    /'
fi

if [ "$FAIL" -eq 0 ]; then
    echo "RESULT: PASS"
    exit 0
fi
echo "RESULT: FAIL"
exit 1