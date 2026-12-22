#!/bin/sh
# 不靠 Gradle 出 APK：aapt2 → javac → d8 → zipalign → apksigner。
#
# 为什么不用 ./gradlew：AGP 会从 Google Maven 拉一份 linux-x86_64 的 aapt2，
# 在 arm64 的机器（手机、PRoot 容器、Apple Silicon 的 Linux 虚拟机）上跑不了。
# 这个壳没有一条第三方依赖（不用 AndroidX，资源就几个 xml），直接把五步拼起来
# 反而更快，也能在任何 aarch64 Linux 上复现。
#
#   ANDROID_JAR=/path/android.jar ./scripts/build-apk-local.sh
#
# 需要的：
#   - JDK 17（javac、keytool）
#   - Android SDK：build-tools 的 lib/d8.jar、lib/apksigner.jar，platforms 里的 android.jar
#   - aarch64 的 aapt2 / zipalign：仓库自带 scripts/tools/aarch64/，
#     x86_64 机器上自动改用 $SDK/build-tools/<ver>/ 里那份
#
# versionCode 规则（重要，别再搞错）：versionCode = major*10000 + minor*1000 + patch。
#   1.8.36 -> 18036；1.8.68 -> 18068。
#   历史：1.8.4=184 … 1.8.36=18036 用的是旧的 1xx 规则；1.8.36 起实际用 18xxx 规则。
#   不显式传 VERSION_CODE 时，本脚本按 VERSION_NAME 自动推导；patch>999 直接报错。
#   不要修改已发布历史 tag 的 versionCode。
#
# 内置 bun 变体（BUNDLE_BUN=1）：bun 以 STORED 塞进 lib/arm64-v8a/libmagpiebun.so，产物名加 -bun。
#   targetSdk = 34（见文件顶部护栏注释），内核同样走 jniLibs/libmagpie.so。
#   **用户硬规则：没说发布内置版，就不需要发布、也不用编译内置版**——按需构建，
#   平时只出普通包（默认 BUNDLE_BUN=0）。
set -eu

# ============================================================================
# ⚠️  构建三种变体，规则写死，不要凭感觉改（2026-12-13 事故后加固）
#
# 变体            触发             targetSdk   内核打包方式
# 完整版          无              28          assets/bin/magpie.bin
# 轻量包          SKIP_KERNEL=1   28          （不带内核）
# 内置 bun 版     BUNDLE_BUN=1    34          libmagpie.so + libmagpiebun.so
#
# 硬约束：
# ---------------------------------------------------------------------------
# 二进制固定哈希校验（S17）
#
# 内核和 bun 都会被以 App 身份 exec，靠「盘上文件」信任不够：被换掉时
# 应该让构建直接失败。哈希表在 scripts/pinned-hashes.txt。
# ---------------------------------------------------------------------------
check_pinned() {
    pinned_file="$(cd "$(dirname "$0")" && pwd)/pinned-hashes.txt"
    [ -f "$pinned_file" ] || return 0
    fail=0
    while read -r want path; do
        case "$want" in ""|\#*) continue ;; esac
        if [ "$path" = "bun" ]; then
            real_path="${BUN_BIN:-/tmp/bun-1.4.5}"
        else
            real_path="$ROOT/$path"
        fi
        [ -f "$real_path" ] || continue      # 没参与本次构建就跳过
        got="$(sha256sum "$real_path" | cut -d' ' -f1)"
        if [ "$got" != "$want" ]; then
            echo "  ✗ 哈希不符：$path" >&2
            echo "      期望 $want" >&2
            echo "      实际 $got" >&2
            fail=1
        else
            echo "  ✓ 哈希一致：$(basename "$path")"
        fi
    done < "$pinned_file"
    return $fail
}

#  1) 只有 BUNDLE_BUN=1 可以是 targetSdk 34。targetSdk>=30 时系统禁止从 app
#     私有目录 exec ELF，轻量包只能用已装内核（在私有目录），升到 34 就启动不了
#     —— 表现为后台白屏（2026-12-13 犯过，1.8.302 紧急回滚）。
#  2) 内核位置按变体分流：完整版放 assets/bin（首启释放到私有目录，
#     targetSdk 28 允许从私有目录 exec）；只有内置 bun 版放 jniLibs
#     （它 targetSdk 34，Android 10+ 只能从 nativeLibraryDir exec）。
#  3) App 侧内核优先级按包类型分流，见 GatewayService.ensureBinary()：完整版/轻量包
#     「已安装内核优先」，只有内置 bun 版强制用包内 lib。
# ============================================================================


ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

SDK="${ANDROID_SDK:-${ANDROID_HOME:-/opt/android-sdk}}"
SDK="${SDK%/}"
BT_VER="${BUILD_TOOLS_VERSION:-}"
OUT_DIR="${OUT_DIR:-$ROOT/dist}"
VERSION_NAME="${VERSION_NAME:-1.0}"
# 目标 SDK：默认 34（Android 14）。改成 28 可退回老行为（不需要声明前台服务类型）。
# 目标 SDK 按变体区分（用户 2026-12-13 定的规则）：
#   · 内置 bun 版 → 34（Android 14）：高版本安卓对声明了前台服务类型的应用后台更宽松
#   · 完整版 / 轻量包 → 28（Android 9）：保持旧行为，内核仍可从 app 私有目录 exec
#     。这不是保守，是必须：targetSdk 34 起系统拒绝从私有目录执行 ELF，
#       而轻量包（SKIP_KERNEL=1）本身不带 libmagpie.so，只能靠私有目录里的已装内核。
if [ "${BUNDLE_BUN:-0}" = "1" ]; then
    TARGET_SDK="${TARGET_SDK:-34}"
else
    TARGET_SDK="${TARGET_SDK:-28}"
fi

# 平台 jar：按 TARGET_SDK 挑。34 才认 foregroundServiceType="specialUse"，
# 28 必须用旧的 android-30 平台，否则 aapt2 会因不认识的属性直接报错。
if [ -z "${ANDROID_JAR:-}" ]; then
    if [ "$TARGET_SDK" -ge 34 ] && [ -f "$SDK/platforms/android-34/android.jar" ]; then
        ANDROID_JAR="$SDK/platforms/android-34/android.jar"
    elif [ -f "$SDK/platforms/android-30/android.jar" ]; then
        ANDROID_JAR="$SDK/platforms/android-30/android.jar"
    else
        ANDROID_JAR="$SDK/platforms/android-$TARGET_SDK/android.jar"
    fi
fi
APP_ID="com.magpie.android"

die() { echo "错误：$*" >&2; exit 1; }

# --- versionCode 推导（重要）---------------------------------------
# 实测真实规则：1.8.36 的 APK versionCode = 18036 = major*10000 + minor*1000 + patch。
#   历史：1.8.4=184 … 1.8.36=18036（旧的 1xx 规则已废弃）；1.8.36 起实际用 18xxx 规则。
#   不要修改已发布历史 tag 的 versionCode。
# 未显式传 VERSION_CODE 时，一律由 VERSION_NAME 推导；patch>999 直接报错（会与 minor 进位号码冲突）。
if [ -z "${VERSION_CODE:-}" ]; then
    VERSION_CODE="$(printf '%s' "$VERSION_NAME" | awk -F. '
        {
            maj=$1; sub(/^[vV]/, "", maj);
            min=$2;
            pat=$3; if (pat == "") pat = "0";
            if (maj !~ /^[0-9]+$/ || min !~ /^[0-9]+$/ || pat !~ /^[0-9]+$/) { print "ERRPARSE"; exit }
            if (pat + 0 > 999) { print "ERRPATCH"; exit }
            printf "%d", (maj + 0) * 10000 + (min + 0) * 1000 + (pat + 0)
        }')"
    case "$VERSION_CODE" in
        ERRPARSE) die "无法从 VERSION_NAME 推导 versionCode：'$VERSION_NAME'（需 major.minor.patch 纯数字）" ;;
        ERRPATCH) die "VERSION_NAME '$VERSION_NAME' 的 patch 超过 999，无法推导 versionCode" ;;
    esac
    echo "→ versionCode 由 VERSION_NAME 推导：$VERSION_NAME -> $VERSION_CODE"
fi

# --- 工具 -----------------------------------------------------------

arch="$(uname -m)"
AAPT2="${AAPT2:-}"
ZIPALIGN="${ZIPALIGN:-}"
if [ "$arch" = "aarch64" ] || [ "$arch" = "arm64" ]; then
    [ -x "$ROOT/scripts/tools/aarch64/aapt2" ] && AAPT2="$ROOT/scripts/tools/aarch64/aapt2"
    [ -x "$ROOT/scripts/tools/aarch64/zipalign" ] && ZIPALIGN="$ROOT/scripts/tools/aarch64/zipalign"
fi

# build-tools 目录：容器里可能叫 android-15 之类，按有没有 aapt2 认
bt_dir() {
    for d in "$SDK"/build-tools/* "$SDK"/android-*; do
        [ -d "$d" ] || continue
        [ -f "$d/lib/d8.jar" ] && echo "$d" && return 0
    done
    return 1
}

BT="$(bt_dir || true)"
[ -n "$BT" ] || die "找不到 build-tools（要有 lib/d8.jar）。设 ANDROID_SDK 指向 SDK 根目录。"

[ -n "$AAPT2" ] || AAPT2="$BT/aapt2"
[ -n "$ZIPALIGN" ] || ZIPALIGN="$BT/zipalign"
[ -x "$AAPT2" ] || die "找不到可执行的 aapt2（$AAPT2）。arm64 上请保留 scripts/tools/aarch64/aapt2。"
[ -x "$ZIPALIGN" ] || die "找不到可执行的 zipalign（$ZIPALIGN）"

ANDROID_JAR="${ANDROID_JAR:-}"
if [ -z "$ANDROID_JAR" ]; then
    # 需要一份带 resources.arsc 的 android.jar；API 30 那份能被 build-tools 33 的
    # aapt2 读，API 35 那份不行（arsc 版本太新）。
    for f in "$SDK"/platforms/*/android.jar "$SDK"/android-*/android.jar; do
        [ -f "$f" ] || continue
        ANDROID_JAR="$f"
        case "$f" in
            *android-30/*|*android-11/*) break ;;
        esac
    done
fi
[ -f "$ANDROID_JAR" ] || die "找不到 android.jar，设 ANDROID_JAR 指一个带 resources.arsc 的（API ≤ 30 最好）"

LAMBDA_STUBS="$BT/core-lambda-stubs.jar"
[ -f "$LAMBDA_STUBS" ] || LAMBDA_STUBS=""

command -v javac >/dev/null 2>&1 || die "找不到 javac（要 JDK 17）"
JAVA="${JAVA:-java}"

echo "aapt2     : $AAPT2"
echo "android.jar: $ANDROID_JAR"
echo "build-tools: $BT"

# --- 二进制 ---------------------------------------------------------
# SKIP_KERNEL=1：打「壳子包」（不含 98MB 内核）。手机上已有内核
# （files/magpie/magpie 存在，ensureBinary 绝不覆盖）时直接覆盖装壳包即可，
# 内核保持不变——日常 UI 迭代用这个，不用每次传 99MB。
# 正式发布不带此变量（合内核整包）。
if [ "${SKIP_KERNEL:-0}" = "1" ]; then
    echo "→ SKIP_KERNEL=1：打壳子包（不含内核），产物名加 -shell 后缀"
    OUT_SUFFIX="-shell"
else
    if [ "${BUNDLE_BUN:-0}" = "1" ]; then
        if [ ! -f app/src/main/assets/bin/magpie-bun.bin ]; then
            echo "bun 版内核缺失：app/src/main/assets/bin/magpie-bun.bin" >&2
            echo "（bun 版内核单独存放，不要和完整版的 magpie.bin 混用）" >&2
            die "缺 app/src/main/assets/bin/magpie-bun.bin"
        fi
    else
        if [ ! -f app/src/main/assets/bin/magpie.bin ]; then
            echo "assets 里没有二进制，先跑 scripts/build-magpie.sh + scripts/sync-binary.sh" >&2
            echo "（或 SKIP_KERNEL=1 打轻量包）" >&2
            die "缺 app/src/main/assets/bin/magpie.bin"
        fi
    fi
    OUT_SUFFIX=""
fi

# BUNDLE_BUN=1：打「内置 bun」版——把 bun 以 STORED 塞进 lib/arm64-v8a/libmagpiebun.so，
# 首次装完即可装插件（不用运行时从 GitHub 下 108M bun，国内常 403）。产物名加 -bun。
# 依赖：bun 官方 android-aarch64 构建（ET_DYN），默认 /tmp/bun-1.4.5，可用 BUN_BIN 指定；
#       也可从设备 /data/data/com.magpie.android/files/magpie/data/cache/bun/1.4.5/magpie-bun 导出。
# 用户硬规则：没说发布内置版，就不需要发布也不用编译内置版——按需构建，平时只出普通包。
BUN_BIN="${BUN_BIN:-/tmp/bun-1.4.5}"
if [ "${BUNDLE_BUN:-0}" = "1" ]; then
    if [ "${SKIP_KERNEL:-0}" = "1" ]; then
        die "BUNDLE_BUN=1 与 SKIP_KERNEL=1 互斥（内置版必须是含内核整包）"
    fi
    if [ ! -f "$BUN_BIN" ]; then
        die "BUNDLE_BUN=1 但找不到 bun：$BUN_BIN（用 BUN_BIN 指定，或从设备 cache/bun/1.4.5/magpie-bun 导出）"
    fi
    export BUN_BIN
    OUT_SUFFIX="-bun"
    echo "→ BUNDLE_BUN=1：内置 bun（$BUN_BIN），产物名加 -bun 后缀"
fi

# --- 资源 -----------------------------------------------------------

BUILD="$ROOT/build-local"
rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$OUT_DIR"

# AGP 8 不允许 AndroidManifest 里写 package（用 namespace），但 aapt2 要；
# 构建时复制一份补上，源文件保持干净。
if [ "${BUNDLE_BUN:-0}" = "1" ]; then
    # 内置 bun 需要 extractNativeLibs=true，安装时系统才会把 .so 解到 nativeLibraryDir
    sed "s|<manifest |<manifest package=\"$APP_ID\" |" app/src/main/AndroidManifest.xml \
        | sed 's|<application|<application android:extractNativeLibs="true"|' \
        > "$BUILD/AndroidManifest.xml"
else
    # 非内置版 targetSdk 28：把 specialUse 前台服务类型摘掉。
    # 该属性只在 targetSdk>=34 时才被系统要求；留着会在部分 ROM 上引发告警。
    sed "s|<manifest |<manifest package=\"$APP_ID\" |" \
        app/src/main/AndroidManifest.xml \
        | sed 's|android:foregroundServiceType="specialUse"||' \
        | perl -0pe 's|<property\s+android:name="android\.app\.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"\s+android:value="[^"]*"\s*/>||g' \
        > "$BUILD/AndroidManifest.xml"
fi

echo "→ aapt2 compile"
"$AAPT2" compile --dir app/src/main/res -o "$BUILD/res.zip"

echo "→ aapt2 link"
"$AAPT2" link -I "$ANDROID_JAR" \
    --manifest "$BUILD/AndroidManifest.xml" \
    -o "$BUILD/base.apk" \
    --java "$BUILD/gen" \
    -R "$BUILD/res.zip" \
    --min-sdk-version 24 \
    --target-sdk-version "$TARGET_SDK" \
    --version-code "$VERSION_CODE" \
    --version-name "$VERSION_NAME" \
    --auto-add-overlay

# --- Java -----------------------------------------------------------

echo "→ javac"
BOOTCP="$ANDROID_JAR"
[ -n "$LAMBDA_STUBS" ] && BOOTCP="$ANDROID_JAR:$LAMBDA_STUBS"
# 第三方 jar（Shizuku API）：只在 classpath 里，不打进 bootclasspath
LIBS_CP=""
if [ -d app/libs ]; then
    for j in app/libs/*.jar; do
        [ -f "$j" ] || continue
        LIBS_CP="$LIBS_CP:$j"
    done
fi
javac -nowarn -Xlint:-options -source 8 -target 8 \
    -bootclasspath "$BOOTCP" \
    -classpath "${LIBS_CP#:}" \
    -d "$BUILD/classes" \
    "$BUILD/gen/$(echo "$APP_ID" | tr '.' '/')/R.java" \
    app/src/main/java/$(echo "$APP_ID" | tr '.' '/')/*.java

echo "→ d8"
# shellcheck disable=SC2046
"$JAVA" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
    --release --min-api 24 --lib "$ANDROID_JAR" \
    --output "$BUILD/dex" \
    $(find "$BUILD/classes" -name '*.class') \
    $(ls app/libs/*.jar 2>/dev/null)

# --- 组装 -----------------------------------------------------------

echo "→ 打包"
python3 - "$BUILD" "$ROOT" <<'PY'
import os, sys, zipfile, shutil

build, root = sys.argv[1], sys.argv[2]
base = os.path.join(build, 'base.apk')
out = os.path.join(build, 'unsigned.apk')
if os.path.exists(out):
    os.remove(out)

with zipfile.ZipFile(base) as zin, zipfile.ZipFile(out, 'w') as zout:
    for info in zin.infolist():
        zi = zipfile.ZipInfo(info.filename, date_time=(2026, 1, 1, 0, 0, 0))
        zi.compress_type = info.compress_type
        zi.external_attr = info.external_attr
        zout.writestr(zi, zin.read(info.filename))
    # 代码
    with open(os.path.join(build, 'dex', 'classes.dex'), 'rb') as f:
        zout.writestr(zipfile.ZipInfo('classes.dex', (2026, 1, 1, 0, 0, 0)), f.read(), zipfile.ZIP_DEFLATED)
    # 随 APK 保留上游 magpie 的 MIT 版权与许可声明。
    with open(os.path.join(root, 'app/src/main/assets/MAGPIE_LICENSE.txt'), 'rb') as f:
        zout.writestr(zipfile.ZipInfo('assets/MAGPIE_LICENSE.txt', (2026, 1, 1, 0, 0, 0)), f.read(), zipfile.ZIP_DEFLATED)
    # 图标许可（Lucide / ISC）—— 再分发时保留版权声明是许可要求
    icons_lic = os.path.join(root, 'app/src/main/assets/ICONS_LICENSE.txt')
    if os.path.exists(icons_lic):
        with open(icons_lic, 'rb') as f:
            zout.writestr(zipfile.ZipInfo('assets/ICONS_LICENSE.txt', (2026, 1, 1, 0, 0, 0)), f.read(), zipfile.ZIP_DEFLATED)
    # 二进制：不压缩，首启是拷贝而不是解压（aaptOptions noCompress "bin" 同义）
    # SKIP_KERNEL=1（壳子包）时不写内核——手机上已装的内核不会被覆盖
    skip_kernel = os.environ.get('SKIP_KERNEL', '0') == '1'
    if skip_kernel:
        print('    （轻量包：不含内核）')
    else:
        # 内核打包位置按变体分流（2026-12-15 定，修「完整版数据跑到 B 目录」）：
        #
        #   · 内置 bun 版 → lib/arm64-v8a/libmagpie.so（必须）
        #     它 targetSdk 34，Android 10+ 禁止从 app 私有目录 exec ELF，
        #     只能靠 nativeLibraryDir。代价是内核旁边没有 .portable 标记，
        #     数据会落到 files/home/.config/magpie，靠 DataDirMigration 软链接回。
        #
        #   · 完整版 → assets/bin/magpie.bin（回归 1.8.267 老做法）
        #     App 首启把它释放到 files/magpie/magpie，那里有 .portable，
        #     内核对 appdir.Resolve 判定「便携模式」，数据稳定在 files/magpie/data。
        #     完整版 targetSdk 28，从私有目录 exec 合法，不需要 jniLibs。
        #
        # 历史教训：1.8.302 把完整版也改成 jniLibs，首启内核留在 nativeLibraryDir，
        # 于是数据写到另一个目录；用户手动更新内核后目录又切回来，表现为
        # 「账号与用量全没了」。完整版必须走 assets。
        #
        # 内核文件也按变体分开，防止把 bun 版补丁内核误打进完整版：
        #   · 完整版 → app/src/main/assets/bin/magpie.bin
        #   · 内置 bun 版 → app/src/main/assets/bin/magpie-bun.bin
        bundled_bun = os.environ.get('BUNDLE_BUN', '0') == '1'
        kernel_rel = 'app/src/main/assets/bin/magpie-bun.bin' if bundled_bun else 'app/src/main/assets/bin/magpie.bin'
        src_bin = os.path.join(root, kernel_rel)
        if not os.path.exists(src_bin):
            raise SystemExit('缺内核文件: ' + kernel_rel)
        if bundled_bun:
            zi = zipfile.ZipInfo('lib/arm64-v8a/libmagpie.so', date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_STORED
            zi.external_attr = 0o644 << 16
            zi.file_size = os.path.getsize(src_bin)
            with open(src_bin, 'rb') as f, zout.open(zi, 'w') as dst:
                shutil.copyfileobj(f, dst, 1 << 20)
            print('    lib/arm64-v8a/libmagpie.so', zi.file_size, 'bytes (bundled, bun variant)')
        else:
            zi = zipfile.ZipInfo('assets/bin/magpie.bin', date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_STORED
            zi.external_attr = 0o644 << 16
            zi.file_size = os.path.getsize(src_bin)
            with open(src_bin, 'rb') as f, zout.open(zi, 'w') as dst:
                shutil.copyfileobj(f, dst, 1 << 20)
            print('    assets/bin/magpie.bin', zi.file_size, 'bytes (bundled, full variant)')
    # 内置 bun 变体：bun 以 STORED 放进 lib/arm64-v8a/libmagpiebun.so
    # （配合提取 extractNativeLibs=true 安装时解到 nativeLibraryDir，运行期 MAGPIE_BUN 指过去）
    if os.environ.get('BUNDLE_BUN', '0') == '1':
        bun = os.environ.get('BUN_BIN', '')
        if not bun or not os.path.exists(bun):
            raise SystemExit('BUNDLE_BUN=1 但 BUN_BIN 不存在: ' + repr(bun))
        zi = zipfile.ZipInfo('lib/arm64-v8a/libmagpiebun.so', date_time=(2026, 1, 1, 0, 0, 0))
        zi.compress_type = zipfile.ZIP_STORED
        zi.external_attr = 0o644 << 16
        zi.file_size = os.path.getsize(bun)
        with open(bun, 'rb') as f, zout.open(zi, 'w') as dst:
            shutil.copyfileobj(f, dst, 1 << 20)
        print('    lib/arm64-v8a/libmagpiebun.so', os.path.getsize(bun), 'bytes (bundled)')
print('   ', out, os.path.getsize(out), 'bytes')
PY

echo "→ zipalign"
"$ZIPALIGN" -p -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

# --- 签名 -----------------------------------------------------------

# 签名口令/别名一律优先从环境变量注入：KS_PASS / KEY_ALIAS（KEYSTORE 也可覆盖）。
# 发布时务必显式传真实发布 keystore 与口令：KEYSTORE=... KS_PASS=... KEY_ALIAS=...；
# 未设置时回退到仓库内的调试默认值并打印警告（仅限本地调试，切勿用于对外发布）。
# 注意：密钥轮换不可擅自做（换发布钥会让已发布版本的更新签名不一致、无法覆盖升级）。
# 预期发布钥的证书指纹（SHA-256）。发布构建必须断言一致。
# 本 fork 使用自己的发布钥（CN=XunE，RSA4096，2054 到期），
# 与上游发布钥不同 —— 覆盖安装必须同签名，所以这里断言的是 fork 的钥。
EXPECTED_CERT_SHA256="29220ffc8832cdf9fb333519e866194b2cfc56ca0de0260bc9f103459b1fa3cc"

KEYSTORE="${KEYSTORE:-$ROOT/scripts/debug.keystore}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"

# RELEASE=1 时为发布构建：缺任何一项就 fail-closed，绝不静默回退。
# 回退到调试钥发出去的包，用户无法覆盖升级，可能被迫卸载丢数据 ——
# 这个错误发生过一次就得让整批用户重装，所以宁可当场失败。
if [ "${RELEASE:-0}" = "1" ]; then
    if [ -z "${KS_PASS:-}" ]; then
        echo "错误：RELEASE=1 但没有设置 KS_PASS。发布构建必须显式注入口令。" >&2
        echo "      （不允许回退到调试默认值：签名不一致会导致用户无法覆盖升级）" >&2
        exit 1
    fi
    if [ "${KEYSTORE}" = "$ROOT/scripts/debug.keystore" ] && [ -z "${KEYSTORE:-}" ]; then
        echo "错误：RELEASE=1 但 KEYSTORE 仍指向仓库内的调试 keystore。" >&2
        exit 1
    fi
fi

if [ -z "${KS_PASS:-}" ]; then
    KS_PASS="android"
    echo "警告：未设置 KS_PASS，回退到调试默认口令（仅限本地调试；发布前必须用环境变量注入真实口令）" >&2
fi
if [ ! -f "$KEYSTORE" ]; then
    echo "→ 生成调试签名（$KEYSTORE）"
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 \
        -storepass "$KS_PASS" -keypass "$KS_PASS" -alias "$KEY_ALIAS" \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

APK="$OUT_DIR/magpie-android-$VERSION_NAME${OUT_SUFFIX}.apk"
echo "→ apksigner"
"$JAVA" -jar "$BT/lib/apksigner.jar" sign \
    --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
    --ks-key-alias "$KEY_ALIAS" \
    --min-sdk-version 24 --v1-signing-enabled true --v2-signing-enabled true \
    --out "$APK" "$BUILD/aligned.apk"

# 签名结果断言：证书指纹必须等于预期发布钥。
# 不校验的话，口令/别名指错也能签出一张「有效但错误」的包，
# 发出去用户覆盖安装就会失败（签名冲突，只能卸载重装、数据全丢）。
ACTUAL=$(keytool -printcert -jarfile "$APK" 2>/dev/null \
    | grep -oE "SHA256: [0-9A-F:]+" | head -1 | sed 's/SHA256: //' \
    | tr -d ':' | tr 'A-F' 'a-f')
if [ -z "$ACTUAL" ]; then
    echo "错误：读不到签名证书指纹，无法断言。" >&2
    rm -f "$APK"
    exit 1
fi
if [ "$ACTUAL" != "$EXPECTED_CERT_SHA256" ]; then
    echo "错误：签名证书指纹不符。" >&2
    echo "  期望 $EXPECTED_CERT_SHA256" >&2
    echo "  实际 $ACTUAL" >&2
    echo "  已删除该 APK，避免错误签名的包流出。" >&2
    rm -f "$APK"
    exit 1
fi
echo "  ✓ 签名指纹一致（发布钥）"

rm -f "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

# --- 变体自检（强制）------------------------------------------------
# 事故来源（2026-12-15）：我改 bun 版的内核位置时，顺手把完整版一起改了，
# 因为构建脚本里那段代码两个变体共用。改错后照样能编、能装、能跑，
# 要等用户用几天才发现「账号和用量不见了」。所以在出包这一刻就断言。
#
# 规则（对不上直接失败，不产出可疑包）：
#   完整版   必须有 assets/bin/magpie.bin，且【不能】有 libmagpie.so
#   轻量包   两个都不能有（它靠手机上已装的内核）
#   bun 版   必须有 libmagpie.so + libmagpiebun.so，且【不能】有 assets/bin/magpie.bin
echo "→ 二进制哈希"
if ! check_pinned; then
    echo "✗ 二进制哈希和 scripts/pinned-hashes.txt 不一致，停止构建。" >&2
    echo "  确认来源可信后更新哈希表并一起提交。" >&2
    exit 1
fi
echo "→ 变体自检"
python3 - "$APK" "${BUNDLE_BUN:-0}" "${SKIP_KERNEL:-0}" <<'PYCHK'
import sys, zipfile
apk, bun, skip = sys.argv[1], sys.argv[2] == '1', sys.argv[3] == '1'
names = set(zipfile.ZipFile(apk).namelist())
has_asset = 'assets/bin/magpie.bin' in names
has_lib   = 'lib/arm64-v8a/libmagpie.so' in names
has_bun   = 'lib/arm64-v8a/libmagpiebun.so' in names

if skip:
    want = '轻量包'
    ok = (not has_asset) and (not has_lib) and (not has_bun)
    detail = f'assets={has_asset} lib={has_lib} bun={has_bun}'
elif bun:
    want = '内置 bun 版'
    ok = has_lib and has_bun and (not has_asset)
    detail = f'assets={has_asset} lib={has_lib} bun={has_bun}'
else:
    want = '完整版'
    ok = has_asset and (not has_lib) and (not has_bun)
    detail = f'assets={has_asset} lib={has_lib} bun={has_bun}'

if not ok:
    print(f'  ✗ {want} 内核位置不对：{detail}', file=sys.stderr)
    print('  完整版必须 assets/bin/magpie.bin；bun 版必须 lib/；轻量包不能带内核。', file=sys.stderr)
    sys.exit(1)
print(f'  ✓ {want}：{detail}')
PYCHK

# --- 版本清单（version.json）----------------------------------------
# 仅作仓库元数据（记录最近一次构建的版本号与时间）。
# App 的更新检查只认 GitHub Release（已发布的版本），不再读取 version.json：
# 本地开发构建也会更新这个文件，如果 main 先于 Release 推送，旧版 App 会把
# 未发布版本当成更新提示（2026-12 的 1.8.418 事故）。
MANIFEST="$ROOT/version.json"
python3 - "$MANIFEST" "$VERSION_NAME" <<'PYMAN'
import sys, json, datetime
path, ver = sys.argv[1], sys.argv[2]
tag = 'v' + ver
doc = {
    "version": ver,
    "tag": tag,
    "page": f"https://github.com/wzcawzc123/magpie-android/releases/tag/{tag}",
    "updated": datetime.datetime.now().strftime('%Y-%m-%dT%H:%M:%S%z') or
               datetime.datetime.now().isoformat(timespec='seconds'),
}
open(path, 'w', encoding='utf-8').write(json.dumps(doc, ensure_ascii=False, indent=2) + chr(10))
print(f'  ✓ 版本清单已更新: version.json → {ver}')
PYMAN

echo
echo "APK: $APK（$(du -h "$APK" | cut -f1)）"
