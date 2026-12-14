#!/usr/bin/env bash
# ChargeGuard 耗电对比实验（09 文档 §7 / 11 AC-P01、AC-P02）
#
# 两段各 8 小时：
#   off：关闭守护（guardEnabled=false），静置 8h，记 ΔA —— 基线
#   on ：开启守护、阈值设为最小 5%（满电 8h 不会触发播报，排除音频干扰），静置 8h，记 ΔB
#   额外耗电 = (ΔB − ΔA) × 3（折合 24h），通过标准 ≤1%/24h（AC-P01）。
#
# 用法：
#   tools/battery-baseline.sh --segment off [--dry-run]
#   tools/battery-baseline.sh --segment on  [--dry-run]
#   tools/battery-baseline.sh --report
#
# 说明：
#   - 无设备时打印 "no device attached" 并 exit 0（与 p9-scenarios.sh 一致）。
#   - --dry-run 只打印将执行的命令，不执行 adb、不 sleep、不写文件。
#   - 观测期间保持：满电或同一起点、灭屏锁屏、不充电、不开省电、正常插卡待机（09 §6）。
#   - 两段必须同机型、同起点电量区间、同温度/信号条件，否则结果不可比，需重测（不得改口径）。

set -uo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT="$ROOT/docs/p9-evidence/$(date +%Y%m%d)-battery-baseline"
DRY=0
SEG=""
DO_REPORT=0
WAIT_SECONDS=${WAIT_SECONDS:-28800}   # 8 小时；仅测试脚本时可用环境变量缩短

usage() { sed -n '2,20p' "$0"; }

while [ $# -gt 0 ]; do
  case "$1" in
    --segment) SEG="$2"; shift 2 ;;
    --report) DO_REPORT=1; shift ;;
    --out) OUT="$2"; shift 2 ;;
    --dry-run) DRY=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown arg: $1" >&2; exit 2 ;;
  esac
done

msg() { printf '%s\n' "$*"; }

has_device() {
  command -v adb >/dev/null 2>&1 || return 1
  [ "$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device"{n++} END{print n+0}')" -ge 1 ]
}

run() {
  if [ "$DRY" = 1 ]; then
    printf '  $ %s\n' "$*"
    return 0
  fi
  "$@"
}

now() { date '+%Y-%m-%d %H:%M:%S'; }

read_level() {
  adb shell dumpsys battery 2>/dev/null | tr -d '\r' | awk -F': ' '/^  level:/{print $2; exit}'
}

read_model() {
  adb shell getprop ro.product.model 2>/dev/null | tr -d '\r'
}

write_segment() { # dir suffix(start|end) level
  local suffix="$1" lvl="$2"
  {
    echo "ts=$(now)"
    echo "level=$lvl"
    echo "model=$(read_model)"
    echo "--- dumpsys battery ---"
    adb shell dumpsys battery 2>/dev/null | tr -d '\r'
  } > "$OUT/segment-${SEG}-${suffix}.txt"
}

segment() {
  msg "== 耗电实验：segment=$SEG（${WAIT_SECONDS}s）=="
  if [ "$DRY" = 1 ]; then
    msg "[dry-run] 输出目录: $OUT"
    msg "[dry-run] 将执行："
    run mkdir -p "$OUT"
    msg "  \$ adb shell dumpsys battery"
    msg "  \$ (记录起点电量与时间) > $OUT/segment-${SEG}-start.txt"
    msg "  \$ sleep $WAIT_SECONDS"
    msg "  \$ adb shell dumpsys battery"
    msg "  \$ (记录终点电量与时间) > $OUT/segment-${SEG}-end.txt"
    msg "  \$ adb shell dumpsys batterystats --charged com.chargeguard | head -80 > $OUT/batterystats-${SEG}.txt"
    msg ""
    msg "前置确认（人工）："
    if [ "$SEG" = "off" ]; then
      msg "  - 守护已关闭（设置页开关为关，二次确认已完成）"
    else
      msg "  - 守护已开启，阈值=5%（最小值），当前电量高于 5% 且 8h 内不会跌破"
    fi
    msg "  - 灭屏锁屏、不充电、不开省电模式、正常插卡待机"
    return 0
  fi

  if ! has_device; then
    msg "no device attached"
    exit 0
  fi

  mkdir -p "$OUT"
  local start end
  start=$(read_level)
  [ -n "$start" ] || { msg "[ERROR] 读不到电量（dumpsys battery 无 level）"; exit 2; }
  msg "起点电量: ${start}%  时间: $(now)"
  write_segment start "$start"

  msg "静置 ${WAIT_SECONDS}s（保持灭屏、不充电、不开省电）..."
  sleep "$WAIT_SECONDS"

  end=$(read_level)
  [ -n "$end" ] || { msg "[ERROR] 终点电量读取失败"; exit 2; }
  msg "终点电量: ${end}%  时间: $(now)"
  write_segment end "$end"

  adb shell dumpsys batterystats --charged com.chargeguard 2>/dev/null | tr -d '\r' | head -120 > "$OUT/batterystats-${SEG}.txt"
  msg "已写入: $OUT/segment-${SEG}-start.txt / -end.txt / batterystats-${SEG}.txt"
  msg "起点 ${start}% → 终点 ${end}%，Δ=$((${start} - ${end}))%"
  msg "另一段完成后运行: tools/battery-baseline.sh --report"
}

parse_level() { # file
  [ -f "$1" ] || return 1
  awk -F= '/^level=/{print $2; exit}' "$1"
}

report() {
  msg "== 耗电对比报告（09 §7）=="
  msg "目录: $OUT"
  local a0 a1 b0 b1
  a0=$(parse_level "$OUT/segment-off-start.txt") || true
  a1=$(parse_level "$OUT/segment-off-end.txt") || true
  b0=$(parse_level "$OUT/segment-on-start.txt") || true
  b1=$(parse_level "$OUT/segment-on-end.txt") || true

  if [ -z "${a0:-}" ] || [ -z "${a1:-}" ] || [ -z "${b0:-}" ] || [ -z "${b1:-}" ]; then
    msg "[待补] 缺少数据：需要 segment-off-start/end 与 segment-on-start/end 四份记录。"
    msg "先跑 --segment off 与 --segment on（各 8 小时）。"
    return 0
  fi

  awk -v a0="$a0" -v a1="$a1" -v b0="$b0" -v b1="$b1" '
    BEGIN {
      da = a0 - a1; db = b0 - b1; extra8 = db - da; extra24 = extra8 * 3;
      printf "| 段 | 起点 | 终点 | Δ(8h) | 折合 24h |\n";
      printf "| --- | --- | --- | --- | --- |\n";
      printf "| 关（基线） | %d%% | %d%% | %d%% | %d%% |\n", a0, a1, da, da*3;
      printf "| 开（实验） | %d%% | %d%% | %d%% | %d%% |\n", b0, b1, db, db*3;
      printf "| 额外 | — | — | %d%% | %.1f%% |\n", extra8, extra24;
      printf "\nAC-P01 判定：额外耗电 %.1f%%/24h，标准 ≤1%%/24h → %s\n", extra24, (extra24 <= 1.0 ? "通过" : "不通过");
      printf "（若两段起点不同或温差/信号差异大，结果不可比，需重测；不得放宽口径）\n");
    }' 
}

if [ "$DO_REPORT" = 1 ]; then
  report
  exit 0
fi

if [ -z "$SEG" ]; then
  usage
  exit 2
fi

case "$SEG" in
  off|on) segment ;;
  *) echo "segment must be off|on" >&2; exit 2 ;;
esac