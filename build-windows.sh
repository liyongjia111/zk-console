#!/bin/bash
# ============================================================
# 交叉构建 Windows 分发包（在 macOS/Linux 上运行）
# 策略: 使用完整的 Windows JRE，确保启动器、模块镜像和原生库来自同一平台
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SERVER_DIR="$SCRIPT_DIR/zk-console-server"
TARGET_DIR="$SERVER_DIR/target"
CACHE_DIR="$SERVER_DIR/src/assembly/windows-jdk-cache"
RUNTIME_DIR="$TARGET_DIR/runtime"

JAVA_VERSION="25.0.4+7"
MIN_JAVA_VERSION="17"
WIN_JRE_SHA256="5b0d58f043f762fa3ee6cc12b6774b59b245cafdcb357e45ce61f822aa9a56cb"
WIN_JRE_URL="https://api.adoptium.net/v3/binary/version/jdk-25.0.4%2B7/windows/x64/jre/hotspot/normal/eclipse?project=jdk"

sha256_file() {
    if command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$1" | awk '{print $1}'
    elif command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    else
        echo "错误: 缺少 SHA-256 校验工具 (shasum/sha256sum)" >&2
        return 1
    fi
}

verify_jre_zip() {
    local archive="$1"
    local actual_sha256
    actual_sha256="$(sha256_file "$archive")" || return 1
    if [ "$actual_sha256" != "$WIN_JRE_SHA256" ]; then
        echo "错误: Windows JRE SHA-256 不匹配: $actual_sha256" >&2
        return 1
    fi
    if ! unzip -tq "$archive" >/dev/null; then
        echo "错误: Windows JRE zip 完整性校验失败: $archive" >&2
        return 1
    fi
}

echo "============================================"
echo "  ZooKeeper 管控台 - Windows 交叉构建"
echo "============================================"
echo ""

# ---------- 步骤 1: 准备 Windows JRE ----------
echo "[1/3] 准备 Windows JRE ${JAVA_VERSION}..."
mkdir -p "$CACHE_DIR"

WIN_JRE_ZIP="$CACHE_DIR/windows-jre.zip"
WIN_JRE_PART="$CACHE_DIR/windows-jre.zip.part"
WIN_JRE_DIR="$CACHE_DIR/jre"

WIN_JAVA_HOME="${WINDOWS_JAVA_HOME:-}"
if [ -n "$WIN_JAVA_HOME" ]; then
    echo "  → 使用 WINDOWS_JAVA_HOME 指定的运行时"
elif [ -d "$WIN_JRE_DIR" ]; then
    FOUND=$(find "$WIN_JRE_DIR" -mindepth 3 -maxdepth 3 -type f -path '*/bin/java.exe' -print -quit)
    if [ -n "$FOUND" ]; then
        WIN_JAVA_HOME="$(dirname "$(dirname "$FOUND")")"
        echo "  → 使用已缓存的 Windows JRE"
    fi
fi

if [ -z "$WIN_JAVA_HOME" ]; then
    if [ -f "$WIN_JRE_ZIP" ] && ! verify_jre_zip "$WIN_JRE_ZIP"; then
        echo "  → 删除损坏或版本不匹配的缓存 zip"
        rm -f "$WIN_JRE_ZIP"
    fi
    if [ ! -f "$WIN_JRE_ZIP" ]; then
        echo "  → 下载 Windows JRE (Eclipse Temurin) ..."
        rm -f "$WIN_JRE_PART"
        if ! curl -fSL -o "$WIN_JRE_PART" "$WIN_JRE_URL"; then
            rm -f "$WIN_JRE_PART"
            echo "错误: 下载失败"
            echo "URL: $WIN_JRE_URL"
            exit 1
        fi
        if ! verify_jre_zip "$WIN_JRE_PART"; then
            rm -f "$WIN_JRE_PART"
            exit 1
        fi
        mv "$WIN_JRE_PART" "$WIN_JRE_ZIP"
        echo "  → 下载完成 ($(du -sh "$WIN_JRE_ZIP" | cut -f1))"
    else
        echo "  → 使用已验证的缓存 zip 包"
    fi
    echo "  → 解压..."
    rm -rf "$WIN_JRE_DIR"
    unzip -qo "$WIN_JRE_ZIP" -d "$WIN_JRE_DIR"
    FOUND=$(find "$WIN_JRE_DIR" -mindepth 3 -maxdepth 3 -type f -path '*/bin/java.exe' -print -quit)
    if [ -n "$FOUND" ]; then
        WIN_JAVA_HOME="$(dirname "$(dirname "$FOUND")")"
    else
        echo "错误: 解压失败"
        exit 1
    fi
fi

if [ ! -f "$WIN_JAVA_HOME/bin/java.exe" ] \
        || [ ! -f "$WIN_JAVA_HOME/lib/modules" ] \
        || [ ! -f "$WIN_JAVA_HOME/release" ]; then
    echo "错误: Windows Java 运行时不完整: $WIN_JAVA_HOME"
    exit 1
fi

read_release_value() {
    local key="$1"
    awk -F= -v wanted="$key" '
        $1 == wanted {
            value = $2
            gsub(/\r/, "", value)
            gsub(/^"|"$/, "", value)
            print value
            exit
        }
    ' "$WIN_JAVA_HOME/release"
}

RUNTIME_OS_NAME="$(read_release_value "OS_NAME")"
RUNTIME_OS_ARCH="$(read_release_value "OS_ARCH")"
RUNTIME_JAVA_VERSION="$(read_release_value "JAVA_VERSION")"
RUNTIME_JAVA_MAJOR="${RUNTIME_JAVA_VERSION%%.*}"

if [ "$RUNTIME_OS_NAME" != "Windows" ]; then
    echo "错误: 指定的 Java 运行时不是 Windows 版本: $WIN_JAVA_HOME"
    exit 1
fi
case "$RUNTIME_OS_ARCH" in
    x86_64|amd64)
        ;;
    *)
        echo "错误: Windows Java 运行时架构不是 x64: ${RUNTIME_OS_ARCH:-未知}"
        exit 1
        ;;
esac
if ! [[ "$RUNTIME_JAVA_MAJOR" =~ ^[0-9]+$ ]] || [ "$RUNTIME_JAVA_MAJOR" -lt "$MIN_JAVA_VERSION" ]; then
    echo "错误: Windows Java 运行时版本必须不低于 ${MIN_JAVA_VERSION}: ${RUNTIME_JAVA_VERSION:-未知}"
    exit 1
fi
echo "  → Windows Java: $WIN_JAVA_HOME"
echo "  → 版本: ${RUNTIME_JAVA_VERSION}，架构: ${RUNTIME_OS_ARCH}"

# ---------- 步骤 2: 复制完整 Windows 运行时 ----------
echo ""
echo "[2/3] 复制完整 Windows 运行时..."
rm -rf "$RUNTIME_DIR"
mkdir -p "$RUNTIME_DIR"
cp -R "$WIN_JAVA_HOME"/. "$RUNTIME_DIR"/
echo "  → 复制完成"

# ---------- 步骤 3: 验证 ----------
echo ""
echo "[3/3] 验证 Windows 运行时..."
FAIL=0

if [ -f "$RUNTIME_DIR/bin/java.exe" ]; then
    echo "  ✓ java.exe 就绪"
else
    echo "  ✗ 未找到 java.exe!"
    FAIL=1
fi

if cmp -s "$WIN_JAVA_HOME/lib/modules" "$RUNTIME_DIR/lib/modules"; then
    echo "  ✓ 模块镜像与 Windows 运行时一致"
else
    echo "  ✗ 模块镜像复制不完整!"
    FAIL=1
fi

DLL_COUNT=$(find "$RUNTIME_DIR" -name "*.dll" 2>/dev/null | wc -l | tr -d ' ')
UNIX_LIB_COUNT=$(find "$RUNTIME_DIR" \( -name "*.dylib" -o -name "*.so" \) 2>/dev/null | wc -l | tr -d ' ')
if [ "$DLL_COUNT" -gt 0 ]; then
    echo "  ✓ ${DLL_COUNT} 个 .dll (Windows)"
else
    echo "  ✗ 无 .dll!"
    FAIL=1
fi
if [ "$UNIX_LIB_COUNT" -gt 0 ]; then
    echo "  ✗ 残留 ${UNIX_LIB_COUNT} 个 Unix 原生库!"
    FAIL=1
else
    echo "  ✓ 无 Unix 原生库残留"
fi

RUNTIME_SIZE=$(du -sh "$RUNTIME_DIR" | cut -f1)
echo "  → runtime 体积: ${RUNTIME_SIZE}"

if [ "$FAIL" -eq 1 ]; then
    echo ""
    echo "验证失败"
    exit 1
fi

echo ""
echo "Windows JRE 就绪，继续 Maven 打包..."
echo ""
