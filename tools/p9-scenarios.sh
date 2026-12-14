#!/usr/bin/env bash
# ChargeGuard P9 场景脚本（09 文档 §3 S1–S26 / §4 adb 备忘）
#
# 用法：
#   tools/p9-scenarios.sh --list
#   tools/p9-scenarios.sh s7 [--dry-run]
#   tools/p9-scenarios.sh reset
#
# 约定：
#   - 本脚本只做「能安全自动化的 adb 部分」；改系统时间/时区、开 DND、来电、开省电、
#     改阈值、关通知等必须人工在系统设置里操作，脚本打印步骤，不伪造结果。
#   - 无设备时打印 "no device attached" 并 exit 0（不报错）。
#   - --dry-run 只打印将执行的命令，不执行 adb，不产生副作用。
#   - 判定标准一律在 docs/p9-runbook.md，本脚本不内置通过/不通过逻辑。

set -uo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
PKG="com.chargeguard"
APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
DRY=0

usage() { sed -n '2,14p' "$0"; }

args=()
for a in "$@"; do
  case "$a" in
    --dry-run) DRY=1 ;;
    -h|--help) usage; exit 0 ;;
    --list) args+=("--list") ;;
    *) args+=("$a") ;;
  esac
done
[ ${#args[@]} -gt 0 ] || { usage; exit 2; }
CMD="${args[0]}"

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

require_device() {
  if [ "$DRY" = 1 ]; then return 0; fi
  if ! has_device; then
    msg "no device attached"
    exit 0
  fi
}

note() { printf '  [人工] %s\n' "$*"; }

desc() {
  case "$1" in
    s1)  echo "S1 首次触发：21%→20%，未充电非静默，≤10s 播报（AC-F01）" ;;
    s2)  echo "S2 分级切换：20% 播报后降到 9%，立即播报，间隔 15 分钟（AC-F04）" ;;
    s3)  echo "S3 充电即停：播报中插电，≤5s 止声，通知变充电中（AC-F08）" ;;
    s4)  echo "S4 拔电重判：拔电且 3%，按冷却规则播报（AC-F10）" ;;
    s5)  echo "S5 免打扰静默：22:00–08:00、3%，6 小时 0 播报（AC-F05，人工改时间）" ;;
    s6)  echo "S6 免打扰结束：08:00 仍 3%，≤2 分钟播一次（AC-F07，人工改时间）" ;;
    s7)  echo "S7 Doze 30 分钟档：force-idle、20%，实测 30–40 分钟（AC-R02）" ;;
    s8)  echo "S8 Doze 5 分钟档：force-idle、5%，实测 5–7 分钟（AC-R03）" ;;
    s9)  echo "S9 精确闹钟未授权、撤销与恢复（AC-R04 / AC-A04，人工）" ;;
    s10) echo "S10 锁屏长时：灭屏 8 小时，读数空档 ≤5 分钟（AC-R01）" ;;
    s11) echo "S11 进程被杀：am kill，≤60s 重建（AC-R05）" ;;
    s12) echo "S12 重启：adb reboot，≤90s 恢复（AC-R06）" ;;
    s13) echo "S13 升级安装：install -r，设置保留（AC-R07）" ;;
    s14) echo "S14 强停：force-stop，重开提示需手动打开（AC-R11）" ;;
    s15) echo "S15 静音可闻：静音+媒体 0，两遍可闻（AC-F13，人工）" ;;
    s16) echo "S16 DND 允许闹钟：仍出声（AC-F13，人工）" ;;
    s17) echo "S17 DND 屏蔽闹钟：无声 + UI 提示（AC-F13 例外，人工）" ;;
    s18) echo "S18 通话中到期：焦点拒绝，30s 重试（09 S18，人工来电）" ;;
    s19) echo "S19 时间回拨 2 小时：不连播，重算下次（AC-R10，人工）" ;;
    s20) echo "S20 时区变更：免打扰归属重算（AC-R10，人工）" ;;
    s21) echo "S21 低内存：后台塞满，服务优先存活（09 S21，人工）" ;;
    s22) echo "S22 省电模式：仍工作 + 降级提示（09 S22，人工）" ;;
    s23) echo "S23 电量未知：显示 --/监测异常，恢复自动回正常（09 S23）" ;;
    s24) echo "S24 阈值调严：25% 时改 30%，立即播报（AC-F02，人工改设置）" ;;
    s25) echo "S25 通知权限关闭：播报照常，状态图标红点（09 S25，人工）" ;;
    s26) echo "S26 静默边界：21:59:50 降到 20%，22:00–08:00 0 次出声（AC-F18）" ;;
    reset) echo "还原：电池/Doze/appops/待机桶恢复默认" ;;
    *) echo "unknown" ;;
  esac
}

if [ "$CMD" = "--list" ]; then
  for s in s1 s2 s3 s4 s5 s6 s7 s8 s9 s10 s11 s12 s13 s14 s15 s16 s17 s18 s19 s20 s21 s22 s23 s24 s25 s26 reset; do
    desc "$s"
  done
  exit 0
fi

require_device

case "$CMD" in
  s1)
    run adb shell dumpsys battery set level 21
    run adb shell dumpsys battery set ac 0
    run sleep 2
    run adb shell dumpsys battery set level 20
    note "观察 ≤10 s 内是否开始播报；记录通知“下次提醒 HH:mm”（AC-F01）"
    note "结束执行：tools/p9-scenarios.sh reset"
    ;;
  s2)
    run adb shell dumpsys battery set level 20
    note "等首次播报完成后继续"
    run sleep 30
    run adb shell dumpsys battery set level 9
    note "应立即可播报，间隔变 15 分钟（AC-F04）"
    ;;
  s3)
    note "在播报进行中执行本命令"
    run adb shell dumpsys battery set ac 1
    note "≤5 s 止声；通知变“充电中”；dumpsys alarm 无本应用闹钟（AC-F08）"
    run adb shell dumpsys alarm | grep -i chargeguard || true
    ;;
  s4)
    run adb shell dumpsys battery set ac 0
    run adb shell dumpsys battery set level 3
    note "距上次播报 ≥5 分钟则立即播；<5 分钟按剩余冷却（AC-F10）"
    ;;
  s5)
    note "人工：设置 → 日期和时间 → 关闭自动 → 把时间改到 23:00"
    run adb shell dumpsys battery set level 3
    note "保持灭屏 6 小时，期间 0 次播报 0 次响铃（AC-F05）；与批 5 的 8 小时灭屏合并执行"
    note "结束务必把时间改回自动同步"
    ;;
  s6)
    note "人工：把系统时间改到 08:00（仍 3%、静默刚结束）"
    note "≤2 分钟内应播报一次，随后按 5 分钟档（AC-F07）"
    ;;
  s7)
    note "前置：灭屏、未充电，否则 force-idle 不生效"
    run adb shell input keyevent 26
    run adb shell dumpsys battery set ac 0
    run adb shell dumpsys deviceidle force-idle
    run adb shell dumpsys battery set level 20
    note "记录两次播报的间隔，预期 30–40 分钟（AC-R02）；结束 unforce"
    ;;
  s8)
    note "前置：灭屏、未充电"
    run adb shell input keyevent 26
    run adb shell dumpsys battery set ac 0
    run adb shell dumpsys deviceidle force-idle
    run adb shell dumpsys battery set level 5
    note "预期间隔 5–7 分钟（AC-R03，需精确闹钟权限）"
    ;;
  s9)
    note "在 Android 12+ 系统设置中保持未授权并打开应用，确认降级调度与通知"
    note "授权并确认已排精确闹钟，再从系统设置撤销。记录前后 PID 与 adb shell dumpsys alarm"
    note "返回或重开应用后 5 秒内确认服务恢复、设置保留、通知提示“提醒可能延迟”"
    note "重新授权并核对精确调度。另验证服务未运行时的授权广播启动路径"
    ;;
  s10)
    run adb shell input keyevent 26
    note "灭屏 8 小时，不充电；每小时记录一次电量，读数空档 ≤5 分钟（AC-R01）"
    ;;
  s11)
    run adb shell am kill "$PKG"
    note "≤60 s 服务重建、状态恢复、不重复播报（AC-R05）；用 dumpsys activity services 核对"
    ;;
  s12)
    note "重启前确认处于低电状态（否则只看恢复，不看 60 s 播报）"
    run adb reboot
    note "≤90 s 恢复守护；低电时 60 s 后播一次（AC-R06）"
    ;;
  s13)
    run adb install -r "$APK"
    note "服务恢复、设置保留（AC-R07）"
    ;;
  s14)
    note "优先人工：设置 → 应用 → 记得充电 → 强行停止"
    run adb shell am force-stop "$PKG"
    note "重开应用应提示“需手动打开一次”（AC-R11）"
    ;;
  s15)
    note "人工：铃声设为静音/振动，媒体音量调到 0，然后触发真实低电提醒（试听只播一遍，测两遍请用真实提醒）"
    note "预期两遍完整可闻（AC-F13）；录屏取证"
    ;;
  s16)
    note "人工：开勿扰并允许闹钟，试听；预期可闻（AC-F13）。试听每次点击换档（T30→T10→T5），录屏注明档位"
    ;;
  s17)
    note "人工：勿扰里关闭“允许闹钟”，试听；预期无声且 UI 有提示（AC-F13 例外条款）。试听每次点击换档，录屏注明档位"
    ;;
  s18)
    note "人工：用另一台手机拨打本机，在通话中触发低电到期"
    note "预期音频焦点被拒，30 s 后重试一次（09 S18）"
    ;;
  s19)
    note "人工：关闭自动时间，把时间调早 2 小时；预期不连播，重算下次（AC-R10）"
    ;;
  s20)
    note "人工：改时区；预期免打扰归属重算、无异常播报（AC-R10）"
    ;;
  s21)
    note "人工：后台打开多个大型应用占内存；服务优先存活，被杀则自恢复（09 S21）"
    ;;
  s22)
    note "人工：开启系统省电模式；仍工作，有降级提示（09 S22）"
    ;;
  s23)
    note "电量为未知态没有标准 adb 构造手段；无手段则记 blocked，不得伪造"
    ;;
  s24)
    note "人工：电量保持 25%，设置页把阈值改为 30%；预期立即播报（AC-F02）"
    ;;
  s25)
    note "人工：系统里关闭本应用通知；播报照常，状态图标红点（09 S25）"
    ;;
  s26)
    note "人工：在 21:59:50 把电量降到 20%（非静默）；22:00 静默开始"
    run adb shell dumpsys battery set level 20
    note "22:00–08:00 之间 0 次出声（AC-F18）"
    ;;
  reset)
    run adb shell dumpsys battery reset
    run adb shell dumpsys deviceidle unforce
    run adb shell cmd appops set "$PKG" SCHEDULE_EXACT_ALARM allow
    run adb shell am set-standby-bucket "$PKG" active
    note "人工：把系统时间/时区改回自动；关闭省电模式；恢复通知与 DND 设置"
    ;;
  *)
    echo "unknown scenario: $CMD（--list 查看）" >&2
    exit 2
    ;;
esac
