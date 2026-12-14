#!/bin/sh
# ChargeGuard 无网络检查（P0 起生效，对应 02 文档 §7 与 AC-F14）
# 校验三项：
#   1) AndroidManifest 不得声明任何网络权限
#   2) Kotlin 源码不得出现网络 API / URL（构建期依赖下载不算运行时联网）
#   3) app/build.gradle.kts 的依赖必须落在 02 文档 §6 运行时白名单内
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
BUILD_FILE="$ROOT/app/build.gradle.kts"
SOURCE_DIR="$ROOT/app/src/main/java"
FAIL=0

echo "[1/3] Manifest 权限"
if [ ! -f "$MANIFEST" ]; then
    echo "  FAIL: 找不到 app/src/main/AndroidManifest.xml"
    FAIL=1
elif grep -Eq 'android\.permission\.(INTERNET|ACCESS_NETWORK_STATE|ACCESS_WIFI_STATE|CHANGE_NETWORK_STATE)' "$MANIFEST"; then
    echo "  FAIL: Manifest 出现网络权限声明"
    FAIL=1
else
    echo "  OK: 无网络权限声明"
fi

echo "[2/3] 源码网络引用"
if [ -d "$SOURCE_DIR" ]; then
    HITS=$(grep -rInE 'https?://|OkHttp|okhttp|Retrofit|retrofit|java\.net\.|HttpURLConnection|ServerSocket|WebView' "$SOURCE_DIR" --include='*.kt' 2>/dev/null | grep -vE ':[0-9]+: *//' || true)
    if [ -n "$HITS" ]; then
        echo "  FAIL: 命中网络引用"
        echo "$HITS" | sed 's/^/    /'
        FAIL=1
    else
        echo "  OK: 无网络 API 与 URL 引用"
    fi
else
    echo "  FAIL: 找不到 app/src/main/java"
    FAIL=1
fi

echo "[3/3] 依赖白名单（运行时 / 测试侧分开校验，口径见 02 文档 §6）"
ALLOW="androidx.compose:compose-bom androidx.compose.material3:material3 androidx.activity:activity-compose androidx.lifecycle:lifecycle-viewmodel-compose androidx.datastore:datastore-preferences org.jetbrains.kotlinx:kotlinx-serialization-json org.jetbrains.kotlinx:kotlinx-coroutines-android androidx.core:core-ktx"
# 测试侧白名单只在 testImplementation 行生效，不进 APK
ALLOW_TEST="junit:junit org.jetbrains.kotlinx:kotlinx-coroutines-test androidx.compose.ui:ui-test-junit4 org.robolectric:robolectric io.github.takahirom.roborazzi:roborazzi io.github.takahirom.roborazzi:roborazzi-compose androidx.compose.ui:ui-test-manifest"
if [ ! -f "$BUILD_FILE" ]; then
    echo "  FAIL: 找不到 app/build.gradle.kts"
    FAIL=1
else
    OUTSIDE=""
    while IFS= read -r line; do
        case "$line" in
            *testImplementation*) allowed_list="$ALLOW_TEST" ;;
            *) allowed_list="$ALLOW" ;;
        esac
        for gav in $(printf '%s' "$line" | grep -oE '"[a-zA-Z0-9._-]+:[a-zA-Z0-9._-]+:[^"]+"' | tr -d '"'); do
            ga=$(echo "$gav" | cut -d: -f1-2)
            found=0
            for allowed in $allowed_list; do
                if [ "$allowed" = "$ga" ]; then
                    found=1
                fi
            done
            if [ "$found" -eq 0 ]; then
                OUTSIDE="$OUTSIDE $gav"
            fi
        done
    done < "$BUILD_FILE"
    if [ -n "$OUTSIDE" ]; then
        echo "  FAIL: 白名单外依赖:$OUTSIDE"
        FAIL=1
    else
        echo "  OK: 依赖均在白名单内"
    fi
fi

if [ "$FAIL" -eq 0 ]; then
    echo "RESULT: PASS"
    exit 0
fi
echo "RESULT: FAIL"
exit 1