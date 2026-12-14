#!/bin/sh
# 对比度验收（P6 契约第 4 条、06 文档 §2/§6）
# 按 WCAG 2.1 相对亮度公式计算 06 §2 全部色对，逐对给出比值与阈值：
#   正文（主文本）        ≥ 7:1
#   次要文字与数字        ≥ 4.5:1（次文本；强调色与 T30/T10/T5 用于环与 64sp 大数字）
# 不达标即 RESULT: FAIL —— 不许目测放行。
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)

python - "$ROOT" <<'PY'
import sys

def srgb_to_linear(channel: float) -> float:
    if channel <= 0.03928:
        return channel / 12.92
    return ((channel + 0.055) / 1.055) ** 2.4

def luminance(hex_color: str) -> float:
    h = hex_color.lstrip('#')
    r = int(h[0:2], 16) / 255.0
    g = int(h[2:4], 16) / 255.0
    b = int(h[4:6], 16) / 255.0
    return 0.2126 * srgb_to_linear(r) + 0.7152 * srgb_to_linear(g) + 0.0722 * srgb_to_linear(b)

def ratio(fg: str, bg: str) -> float:
    l1, l2 = luminance(fg), luminance(bg)
    if l1 < l2:
        l1, l2 = l2, l1
    return (l1 + 0.05) / (l2 + 0.05)

BODY = 7.0
GRAPHIC = 4.5

pairs = [
    # (主题, 底色名, 底色, 前景名, 前景, 阈值)
    ("light", "bg", "#FAFAF8", "主文本", "#1A1A1A", BODY),
    ("light", "bg", "#FAFAF8", "次文本", "#6B6B6B", GRAPHIC),
    ("light", "bg", "#FAFAF8", "强调(环/数字)", "#2E7D5B", GRAPHIC),
    ("light", "bg", "#FAFAF8", "T30", "#B45309", GRAPHIC),
    ("light", "bg", "#FAFAF8", "T10", "#C2410C", GRAPHIC),
    ("light", "bg", "#FAFAF8", "T5", "#B3261E", GRAPHIC),
    ("light", "card", "#FFFFFF", "主文本", "#1A1A1A", BODY),
    ("light", "card", "#FFFFFF", "次文本", "#6B6B6B", GRAPHIC),
    ("light", "card", "#FFFFFF", "强调(环/数字)", "#2E7D5B", GRAPHIC),
    ("light", "card", "#FFFFFF", "T30", "#B45309", GRAPHIC),
    ("light", "card", "#FFFFFF", "T10", "#C2410C", GRAPHIC),
    ("light", "card", "#FFFFFF", "T5", "#B3261E", GRAPHIC),
    ("dark", "bg", "#0E0F10", "主文本", "#F2F2F2", BODY),
    ("dark", "bg", "#0E0F10", "次文本", "#9A9A9A", GRAPHIC),
    ("dark", "bg", "#0E0F10", "强调(环/数字)", "#63C79A", GRAPHIC),
    ("dark", "bg", "#0E0F10", "T30", "#F0B27A", GRAPHIC),
    ("dark", "bg", "#0E0F10", "T10", "#F08A5D", GRAPHIC),
    ("dark", "bg", "#0E0F10", "T5", "#FF8A80", GRAPHIC),
    ("dark", "card", "#1A1B1D", "主文本", "#F2F2F2", BODY),
    ("dark", "card", "#1A1B1D", "次文本", "#9A9A9A", GRAPHIC),
    ("dark", "card", "#1A1B1D", "强调(环/数字)", "#63C79A", GRAPHIC),
    ("dark", "card", "#1A1B1D", "T30", "#F0B27A", GRAPHIC),
    ("dark", "card", "#1A1B1D", "T10", "#F08A5D", GRAPHIC),
    ("dark", "card", "#1A1B1D", "T5", "#FF8A80", GRAPHIC),
]

header = f"{'theme':6}{'surface':8}{'fg':18}{'fg hex':9}{'bg hex':9}{'ratio':>7}  {'min':>5}  result"
print(header)
print("-" * len(header))

failures = 0
worst = (999.0, "")
for theme, surface, bg, name, fg, minimum in pairs:
    r = ratio(fg, bg)
    ok = r >= minimum
    if not ok:
        failures += 1
    if r < worst[0]:
        worst = (r, f"{theme}/{surface}/{name}")
    print(f"{theme:6}{surface:8}{name:18}{fg:9}{bg:9}{r:7.2f}  {minimum:5.1f}  {'PASS' if ok else 'FAIL'}")

print()
print(f"pairs={len(pairs)} failures={failures} worst={worst[0]:.2f}:1 ({worst[1]})")
if failures == 0:
    print("RESULT: PASS")
    sys.exit(0)
print("RESULT: FAIL")
sys.exit(1)
PY