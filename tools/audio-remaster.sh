#!/bin/sh
# ChargeGuard 提示音重制（对应 05 文档 §4 资产规格）
#
# 用法：
#   sh tools/audio-remaster.sh <源音频目录> [输出目录]
#   sh tools/audio-remaster.sh --measure          # 只实测现有资产的响度与参数，不改文件
#
# 源目录需包含与 res/raw 同名的三个文件：prompt_t20、prompt_t10、prompt_t5
# （扩展名 .mp3 / .wav / .m4a / .aac 均可，脚本按扩展名识别）。
# 输出目录默认 app/src/main/res/raw —— 会**覆盖**现有资产，先备份。
#
# 依赖：ffmpeg（>= 6.0；需要 libmp3lame、loudnorm、equalizer、acompressor、alimiter）
#
# 处理链（三条完全相同，保证三档响度一致）：
#   1. 重采样 24 kHz 单声道 —— 现资产 16 kHz / 64 kbps，有效带宽只有约 8 kHz，
#      而老人最先丢的正是 4–8 kHz 的清辅音区（s/sh/x/c/q）
#   2. highpass 200 Hz —— 手机小喇叭放不出低频，留着只浪费响度
#   3. 1–4 kHz 提 3 dB（清晰度区），8 kHz 以上不动
#   4. acompressor 压平动态 —— 老人对忽大忽小敏感
#   5. loudnorm 归一到 -14 LUFS / TP -1 dBTP（现规格 -16 LUFS；老人场景建议 -14）
#   6. libmp3lame 96 kbps 单声道输出
#
# 重要：把现有 16 kHz 资产直接丢进来**不会变好**——MP3 解码后 8 kHz 以上的信息已经不存在，
# 脚本只能压低频、提亮中频、归一响度。要真正恢复高频必须重新录制（或重新合成）源音频。
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
RAW_DIR="$ROOT/app/src/main/res/raw"
NAMES="prompt_t20 prompt_t10 prompt_t5"

if ! command -v ffmpeg >/dev/null 2>&1; then
    echo "找不到 ffmpeg；请先安装（Windows: winget install Gyan.FFmpeg）" >&2
    exit 2
fi

measure_one() {
    file=$1
    echo "=== $(basename "$file") ==="
    if command -v ffprobe >/dev/null 2>&1; then
        ffprobe -v error -show_entries format=duration,size,bit_rate \
            -show_entries stream=codec_name,sample_rate,channels \
            -of default=noprint_wrappers=1 "$file" | sed 's/^/  /'
    fi
    # framelog=quiet：只留末尾 Summary，避免逐帧日志淹没结论
    ffmpeg -hide_banner -nostats -i "$file" \
        -af "ebur128=peak=true:framelog=quiet" -f null - 2>&1 |
        grep -E "Integrated loudness|^ +I:|^ +LRA:|^ +Peak:" | sed 's/^/  /'
}

if [ "${1:-}" = "--measure" ]; then
    for name in $NAMES; do
        file="$RAW_DIR/$name.mp3"
        [ -f "$file" ] || { echo "缺少 $file" >&2; continue; }
        measure_one "$file"
    done
    exit 0
fi

SRC_DIR=${1:-}
OUT_DIR=${2:-"$RAW_DIR"}
if [ -z "$SRC_DIR" ] || [ ! -d "$SRC_DIR" ]; then
    echo "用法：sh tools/audio-remaster.sh <源音频目录> [输出目录]" >&2
    echo "      sh tools/audio-remaster.sh --measure" >&2
    exit 2
fi
mkdir -p "$OUT_DIR"

FILTER='aresample=24000,highpass=f=200,equalizer=f=2000:t=q:w=1.0:g=3,acompressor=threshold=-18dB:ratio=3:attack=5:release=120,loudnorm=I=-14:TP=-1:LRA=7'

for name in $NAMES; do
    src=""
    for ext in mp3 wav m4a aac; do
        if [ -f "$SRC_DIR/$name.$ext" ]; then src="$SRC_DIR/$name.$ext"; break; fi
    done
    if [ -z "$src" ]; then
        echo "源目录缺少 $name.(mp3|wav|m4a|aac)" >&2
        exit 1
    fi
    out="$OUT_DIR/$name.mp3"
    echo "→ $src  =>  $out"
    ffmpeg -hide_banner -loglevel error -y -i "$src" \
        -af "$FILTER" -ac 1 -ar 24000 -c:a libmp3lame -b:a 96k "$out" || exit 1
    measure_one "$out"
done

echo
echo "完成。核对项：三条 Integrated loudness 都应接近 -14 LUFS，Peak 不超过 -1 dBTP。"
echo "若要替换为 10 档带数字的文案，先按 docs/ui-voice-optimization-worklog.md 的文案清单录源音频。"
