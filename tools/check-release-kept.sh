#!/usr/bin/env bash
# ChargeGuard Release R8 静态裁剪复核（P9-prep）
#
# 目的：Release 包只有 1.25 MiB，对带 Compose + DataStore 的应用偏小。
# R8 裁过头的典型症状是运行时 ClassNotFoundException / NoSuchMethodException，
# 这类问题在「不装机的静态检查」里看不见。本脚本用 mapping.txt + usage.txt +
# apkanalyzer 的 dex 类清单，逐项证明关键类**仍在包内**（可能被改名或被垂直合并），
# 并把无法解释的缺失判为失败。
#
# 判定口径（重要）：
#   - Release 默认开启混淆，类名会被改写（如 GuardState -> n1.y），因此不能只按原名
#     在 dex 里 grep。mapping.txt 是 R8 的权威账本：类若被保留（含改名）必有一条
#     `<原名> -> <新名>:`；若被整体删除，usage.txt 记一条无成员的 `<原名>`。
#   - 「垂直合并」：单一实现的类/接口会被合并进唯一实现（PureGuardEngine -> GuardEngine、
#     Composer -> ComposerImpl），mapping 里仍有成员引用，算等价保留。
#   - 「内联消除」：data object 的常量标签被内联后整体消失（PowerConnected 等），
#     usage.txt 有记录，且事件分派按 EventType 标签而非类型身份（见 03 文档设计），算等价。
#
# 用法：
#   tools/check-release-kept.sh [--apk PATH] [--mapping PATH] [--usage PATH] [--verbose]
# 退出码：0 = PASS；1 = 有 FAIL；2 = 前置条件不满足（APK/mapping/apkanalyzer 缺失）。

set -uo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
MAPPING="$ROOT/app/build/outputs/mapping/release/mapping.txt"
USAGE="$ROOT/app/build/outputs/mapping/release/usage.txt"
RULES="$ROOT/app/proguard-rules.pro"
VERBOSE=0

while [ $# -gt 0 ]; do
  case "$1" in
    --apk) APK="$2"; shift 2 ;;
    --mapping) MAPPING="$2"; shift 2 ;;
    --usage) USAGE="$2"; shift 2 ;;
    --verbose) VERBOSE=1; shift ;;
    -h|--help) sed -n '2,25p' "$0"; exit 0 ;;
    *) echo "unknown arg: $1" >&2; exit 2 ;;
  esac
done

say() { printf '%s\n' "$*"; }
fail_count=0
warn_count=0
FAILS=""
WARNS=""

record_fail() { fail_count=$((fail_count + 1)); FAILS="${FAILS}  - $1"$'\n'; }
record_warn() { warn_count=$((warn_count + 1)); WARNS="${WARNS}  - $1"$'\n'; }

# ---------------------------------------------------------------- 前置

say "== 1. 前置检查 =="

[ -f "$APK" ] || { say "[MISSING] APK: $APK"; exit 2; }
[ -f "$MAPPING" ] || { say "[MISSING] mapping.txt: $MAPPING"; exit 2; }
[ -f "$USAGE" ] || { say "[MISSING] usage.txt: $USAGE"; exit 2; }

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ] && [ -f "$ROOT/local.properties" ]; then
  SDK=$(grep -E '^sdk\.dir=' "$ROOT/local.properties" | head -1 | cut -d= -f2-)
fi
[ -n "$SDK" ] || SDK="D:/Android/sdkroot"
APKANALYZER="$SDK/cmdline-tools/latest/bin/apkanalyzer"
[ -f "$APKANALYZER" ] || APKANALYZER="$SDK/cmdline-tools/latest/bin/apkanalyzer.bat"
[ -f "$APKANALYZER" ] || { say "[MISSING] apkanalyzer under $SDK"; exit 2; }

if [ -z "${JAVA_HOME:-}" ] && [ -f "$ROOT/gradle.properties" ]; then
  jh=$(grep -E '^org\.gradle\.java\.home=' "$ROOT/gradle.properties" | cut -d= -f2-)
  [ -n "$jh" ] && export JAVA_HOME="$jh"
fi

say "APK      : $APK ($(wc -c < "$APK" | tr -d ' ') B)"
say "mapping  : $MAPPING ($(wc -l < "$MAPPING" | tr -d ' ') 行)"
say "usage    : $USAGE"
say "apkanalyzer: $APKANALYZER"

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

# 类账本：原名 -> R8 名（类行以非空白、非 # 开头）
awk '/^[^ #]/ && / -> / { o=$1; b=$3; sub(/:$/, "", b); print o"\t"b }' "$MAPPING" > "$TMP/map.tsv"
# dex 里真实存在的类名（混淆后）
"$APKANALYZER" dex packages --defined-only "$APK" 2>/dev/null | awk '$1=="C"{print $NF}' | sort -u > "$TMP/dex.txt"
if [ ! -s "$TMP/dex.txt" ]; then
  say "[ERROR] apkanalyzer 未返回 dex 类清单（检查 JAVA_HOME / apkanalyzer）"
  exit 2
fi
# mapping / usage 中出现过的 com.chargeguard 名字（用于判定「合并」还是「真删」）
grep -oE 'com\.chargeguard[A-Za-z0-9_.$]*' "$MAPPING" | sort -u > "$TMP/refs.txt"
awk '/^com\.chargeguard/ && $0 !~ /:$/ {print $1}' "$USAGE" | sort -u > "$TMP/usage_removed.txt"

say "dex 类总数: $(wc -l < "$TMP/dex.txt" | tr -d ' ')"
say ""

# ---------------------------------------------------------------- keep 清单

say "== 2. proguard-rules.pro keep 清单（逐条理由）=="
say ""

keep_rule() {
  local needle="$1" reason="$2"
  if [ -f "$RULES" ] && grep -qF -- "$needle" "$RULES"; then
    say "  [规则存在] $needle"
  else
    say "  [规则缺失] $needle"
    record_fail "proguard 规则缺失: $needle"
  fi
  say "      为什么留: $reason"
  say ""
}

keep_rule '-keep class com.chargeguard.data.** { *; }' \
  'DataStore Preferences 的 codec、EventLog、音量恢复日志按类名走泛型/序列化路径；R8 无法证明其不被反射访问'
keep_rule '-keep class androidx.datastore.preferences.protobuf.** { *; }' \
  'DataStore 依赖的 protobuf-lite 生成类由 Proto 描述符按名解析；裁掉会在读设置时 NoClassDefFoundError'
keep_rule '-keepclassmembers enum * {' \
  'AlarmKind 由 AlarmReceiver 用字符串 action 解析（valueOf），R8 常误删枚举合成方法 values()/valueOf()'
keep_rule '-keep class com.chargeguard.app.** { *; }' \
  'Application 与 AppGraph 是系统/代码按名启动的入口，且持有全部运行时装配'
keep_rule '-keep class com.chargeguard.service.** { *; }' \
  '四大组件与运行时协调器由 Manifest/系统按类名实例化，改名即无法启动'
keep_rule '-dontwarn kotlinx.coroutines.**' \
  '协程内部可选引用（非必需类）只抑制告警，不参与裁剪判定'

# ---------------------------------------------------------------- 关键类

say "== 3. 关键类存在性 =="
say "状态标记: OK=原名保留 / OK-RENAMED=R8 改名但类在 / MERGED=垂直合并进实现 / INLINED=内联消除（usage 有记录）/ FAIL"
say ""

# 形态：原名|判定方式|等价宿主（仅 equiv 用）
PRESENT=(
  "com.chargeguard.ui.MainActivity"
  "com.chargeguard.app.ChargeGuardApp"
  "com.chargeguard.service.GuardService"
  "com.chargeguard.service.GuardRuntime"
  "com.chargeguard.service.BootReceiver"
  "com.chargeguard.service.AlarmReceiver"
  "com.chargeguard.service.SystemChangeReceiver"
  "com.chargeguard.domain.GuardEngine"
  "com.chargeguard.domain.model.GuardState"
  "com.chargeguard.domain.model.Tier"
  "com.chargeguard.domain.model.GuardEffect"
  "com.chargeguard.platform.AndroidAudioAnnouncer"
  "com.chargeguard.platform.AndroidAlarmScheduler"
  "com.chargeguard.platform.AndroidBatterySource"
  "com.chargeguard.data.SettingsRepository"
  "com.chargeguard.data.SettingsCodec"
  "com.chargeguard.domain.model.GuardEvent"
  "com.chargeguard.domain.model.GuardEvent\$AlarmDue"
  "com.chargeguard.domain.model.GuardEvent\$BatteryChanged"
  "com.chargeguard.domain.model.AlarmKind"
  "com.chargeguard.domain.model.Phase"
  "com.chargeguard.domain.model.EventType"
  "androidx.compose.runtime.Recomposer"
  "androidx.compose.runtime.ComposerImpl"
  "androidx.datastore.core.DataStore"
  "androidx.datastore.preferences.core.Preferences"
  "kotlinx.coroutines.CoroutineScope"
)

lookup() { awk -v n="$1" -F'\t' '$1==n{print $2; exit}' "$TMP/map.tsv"; }

for cls in "${PRESENT[@]}"; do
  obf=$(lookup "$cls")
  if [ -z "$obf" ]; then
    say "  [FAIL] $cls -> mapping 无条目"
    record_fail "关键类缺失: $cls"
    continue
  fi
  case "$obf" in
    *'R8$$REMOVED$$CLASS'*)
      say "  [FAIL] $cls -> $obf（整体删除）"
      record_fail "关键类被整体删除: $cls"
      ;;
    *)
      if grep -qxF "$obf" "$TMP/dex.txt"; then
        if [ "$obf" = "$cls" ]; then
          say "  [OK] $cls"
        else
          say "  [OK-RENAMED] $cls -> $obf"
        fi
      else
        say "  [FAIL] $cls -> $obf（mapping 有、dex 无）"
        record_fail "类在 mapping 但 dex 不存在: $cls -> $obf"
      fi
      ;;
  esac
done

say ""
say "-- 允许等价的条目（合并/内联，需给出宿主与证据）--"
say ""

# 等价判定：orig|host|说明
EQUIV=(
  "com.chargeguard.domain.PureGuardEngine|com.chargeguard.domain.GuardEngine|单一实现被垂直合并进接口"
  "androidx.compose.runtime.Composer|androidx.compose.runtime.ComposerImpl|单实现接口被垂直合并，调用点全部去虚化"
)

for spec in "${EQUIV[@]}"; do
  cls=${spec%%|*}; rest=${spec#*|}; host=${rest%%|*}; why=${rest#*|}
  obf=$(lookup "$cls")
  host_obf=$(lookup "$host")
  if [ -n "$obf" ]; then
    if grep -qxF "$obf" "$TMP/dex.txt"; then
      say "  [OK-RENAMED] $cls -> $obf（独立类仍在，未发生合并）"
    else
      say "  [FAIL] $cls -> $obf（mapping 有、dex 无）"
      record_fail "类在 mapping 但 dex 不存在: $cls"
    fi
    continue
  fi
  if [ -z "$host_obf" ] || ! grep -qxF "$host_obf" "$TMP/dex.txt"; then
    say "  [FAIL] $cls 无独立类，且宿主 $host 不在 dex"
    record_fail "$cls 合并判定失败：宿主 $host 缺失"
    continue
  fi
  if grep -qF -- "$cls" "$MAPPING"; then
    say "  [MERGED] $cls -> $host（$why；mapping 成员引用可证）"
  else
    say "  [FAIL] $cls 无独立类，mapping 亦无成员引用"
    record_fail "$cls 既无独立类也无合并证据"
  fi
done

# 4 个无载荷 data object：标签内联后整体消失；事件分派按 EventType 标签（03 文档设计）
for cls in \
  "com.chargeguard.domain.model.GuardEvent\$PowerConnected" \
  "com.chargeguard.domain.model.GuardEvent\$PowerDisconnected" \
  "com.chargeguard.domain.model.GuardEvent\$UserDisable" \
  "com.chargeguard.domain.model.GuardEvent\$UserEnable"; do
  if [ -n "$(lookup "$cls")" ]; then
    obf=$(lookup "$cls")
    if grep -qxF "$obf" "$TMP/dex.txt"; then
      say "  [OK-RENAMED] $cls -> $obf"
    else
      say "  [FAIL] $cls -> $obf（mapping 有、dex 无）"
      record_fail "类在 mapping 但 dex 不存在: $cls"
    fi
  elif grep -qxF "$cls" "$TMP/usage_removed.txt"; then
    say "  [INLINED] $cls（无载荷 data object，标签常量内联；分派按 EventType，非类型身份）"
  else
    say "  [FAIL] $cls 无独立类、无 usage 记录"
    record_fail "$cls 消失且无记录"
  fi
done

say ""

# ---------------------------------------------------------------- 枚举合成方法

say "== 4. 枚举合成方法（values()/valueOf）可达 =="
say ""

has_member() {
  # 用字面量包含判断，避免 awk 正则里的 [] 与 () 转义问题
  local cls="$1" needle="$2"
  awk -v cls="$cls" -v needle="$needle" '
    index($0, cls " -> ") == 1 { inside=1; next }
    inside && /^[^ #]/ { inside=0 }
    inside && index($0, needle) > 0 { found=1 }
    END { exit(found ? 0 : 1) }
  ' "$MAPPING"
}

for e in EventType AlarmKind Phase Tier; do
  cls="com.chargeguard.domain.model.$e"
  v=0; vo=0
  has_member "$cls" "[] values()" && v=1
  has_member "$cls" "valueOf(java.lang.String)" && vo=1
  if [ "$v" = 1 ] && [ "$vo" = 1 ]; then
    say "  [OK] $e.values() / $e.valueOf(String)"
  else
    say "  [FAIL] $e values=$v valueOf=$vo"
    record_fail "$e 枚举合成方法缺失（values=$v, valueOf=$vo）"
  fi
done

say ""

# ---------------------------------------------------------------- 类数量对账

say "== 5. com.chargeguard.* 类数量对账 =="
say ""

SRC_DIR="$ROOT/app/build/tmp/kotlin-classes/debug/com/chargeguard"
if [ -d "$SRC_DIR" ]; then
  find "$SRC_DIR" -name '*.class' | sed "s#^$ROOT/app/build/tmp/kotlin-classes/debug/##; s#/#.#g; s#\.class\$##" | sort > "$TMP/src.txt"
  # 只保留 com.chargeguard 命名空间（防止误收 test 输出；正常只有 main）
  grep '^com\.chargeguard' "$TMP/src.txt" > "$TMP/src2.txt" && mv "$TMP/src2.txt" "$TMP/src.txt"

  awk -F'\t' '{print $1}' "$TMP/map.tsv" | grep '^com\.chargeguard' | sort -u > "$TMP/map_cg.txt"

  comm -23 "$TMP/src.txt" "$TMP/map_cg.txt" > "$TMP/src_missing.txt"
  comm -13 "$TMP/src.txt" "$TMP/map_cg.txt" > "$TMP/map_extra.txt"

  merged=0; inlined=0; synth=0; unexplained=0
  : > "$TMP/unexplained.txt"
  while IFS= read -r c; do
    [ -z "$c" ] && continue
    if grep -qF -- "$c" "$MAPPING"; then
      merged=$((merged + 1)); [ "$VERBOSE" = 1 ] && say "  [MERGED] $c"
    elif grep -qxF "$c" "$TMP/usage_removed.txt"; then
      inlined=$((inlined + 1)); [ "$VERBOSE" = 1 ] && say "  [REMOVED] $c（usage 有记录）"
    elif printf '%s' "$c" | grep -qE '(WhenMappings|Companion|lambda|\$\$inlined|\$[0-9]|Kt)$'; then
      synth=$((synth + 1)); [ "$VERBOSE" = 1 ] && say "  [SYNTH] $c"
    else
      unexplained=$((unexplained + 1)); echo "$c" >> "$TMP/unexplained.txt"
      say "  [FAIL] 未解释的缺失类: $c"
      record_fail "未解释的类缺失: $c"
    fi
  done < "$TMP/src_missing.txt"

  say "Kotlin 编译器输出类（debug kotlin-classes，R8 输入基线）: $(wc -l < "$TMP/src.txt" | tr -d ' ')"
  say "mapping 中 com.chargeguard.* 条目（R8 保留的输出类）    : $(wc -l < "$TMP/map_cg.txt" | tr -d ' ')"
  say "  其中：输入类与 mapping 一一对应                         : $(comm -12 "$TMP/src.txt" "$TMP/map_cg.txt" | wc -l | tr -d ' ')"
  say "  输入类汇总：垂直合并(有成员引用) $merged / usage 记录消除 $inlined / 合成类 $synth / 未解释 $unexplained"
  say "R8 额外合成（lambda/内联/desugar，输入基线之外）        : $(wc -l < "$TMP/map_extra.txt" | tr -d ' ')"
  say ""
  say "说明：Release 开启混淆，dex 里以 com.chargeguard.* 原名存在的类只剩 keep 的 4 个包"
  say "      （$(grep -cE '^com\.chargeguard\.' "$TMP/dex.txt" | tr -d ' ') 个）；domain/platform/ui 被改名到短包（如 n1.*、l1.*、D.*），"
  say "      因此「dex 原名类数 vs 源码类数」不能直接对账，须以 mapping 为账本（上表）。"
  say "      （$(grep -cE '^com\.chargeguard\.' "$TMP/dex.txt" | tr -d ' ') 个 dex 原名类 = app/data/service keep 包 + MainActivity + 合成 a/b/c）"
else
  say "[WARN] 未找到 $SRC_DIR（debug 未构建），跳过类数量对账"
  record_warn "缺少 debug kotlin-classes，跳过类数量对账"
fi

say ""
say "== 6. 结论 =="
say ""
if [ "$fail_count" -gt 0 ]; then
  say "FAIL 明细："
  printf '%s' "$FAILS"
fi
if [ "$warn_count" -gt 0 ]; then
  say "WARN 明细："
  printf '%s' "$WARNS"
fi
if [ "$fail_count" -eq 0 ]; then
  say "RESULT: PASS（关键类全部有等价证据；0 FAIL）"
  exit 0
else
  say "RESULT: FAIL（$fail_count 项）"
  exit 1
fi