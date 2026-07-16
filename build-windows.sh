#!/bin/bash
# ============================================================
# 交叉构建 Windows 分发包（在 macOS/Linux 上运行）
# 策略: Mac JDK 25 jmods 做 jlink(体积小) + 换 Windows 原生文件
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SERVER_DIR="$SCRIPT_DIR/zk-console-server"
TARGET_DIR="$SERVER_DIR/target"
CACHE_DIR="$SERVER_DIR/src/assembly/windows-jdk-cache"
RUNTIME_DIR="$TARGET_DIR/runtime"

JAVA_VERSION="25"
WIN_JDK_URL="https://api.adoptium.net/v3/binary/latest/${JAVA_VERSION}/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk"

JLINK_MODULES="java.base,java.logging,java.management,java.naming,java.sql,java.instrument,java.desktop,jdk.unsupported"

echo "============================================"
echo "  ZooKeeper 管控台 - Windows 交叉构建"
echo "============================================"
echo ""

# ---------- 步骤 1: 定位 Mac JDK 25 ----------
echo "[1/4] 定位 Mac JDK ${JAVA_VERSION}..."
MAC_JAVA_HOME=""
if command -v /usr/libexec/java_home &>/dev/null; then
    MAC_JAVA_HOME=$(/usr/libexec/java_home -v "${JAVA_VERSION}" 2>/dev/null) || true
fi
if [ -z "$MAC_JAVA_HOME" ]; then
    for d in /Library/Java/JavaVirtualMachines/jdk-${JAVA_VERSION}*/Contents/Home; do
        if [ -d "$d/jmods" ]; then MAC_JAVA_HOME="$d"; break; fi
    done
fi
if [ -z "$MAC_JAVA_HOME" ] || [ ! -d "$MAC_JAVA_HOME/jmods" ]; then
    echo "错误: 未找到含 jmods 的 Mac JDK ${JAVA_VERSION}"
    exit 1
fi
echo "  → Mac JDK: $MAC_JAVA_HOME"

# ---------- 步骤 2: 缓存 Windows JDK ----------
echo ""
echo "[2/4] 准备 Windows JDK ${JAVA_VERSION}..."
mkdir -p "$CACHE_DIR"

WIN_JDK_ZIP="$CACHE_DIR/windows-jdk.zip"
WIN_JDK_DIR="$CACHE_DIR/jdk"

WIN_JDK_HOME=""
if [ -d "$WIN_JDK_DIR" ]; then
    FOUND=$(ls -d "$WIN_JDK_DIR"/*/bin/java.exe 2>/dev/null | head -1) || true
    if [ -n "$FOUND" ]; then
        WIN_JDK_HOME="$(dirname "$(dirname "$FOUND")")"
        echo "  → 使用已缓存的 Windows JDK"
    fi
fi

if [ -z "$WIN_JDK_HOME" ]; then
    if [ ! -f "$WIN_JDK_ZIP" ]; then
        echo "  → 下载 Windows JDK (Eclipse Temurin) ..."
        if ! curl -fSL -o "$WIN_JDK_ZIP" "$WIN_JDK_URL"; then
            echo "错误: 下载失败"
            echo "URL: $WIN_JDK_URL"
            exit 1
        fi
        echo "  → 下载完成 ($(du -sh "$WIN_JDK_ZIP" | cut -f1))"
    else
        echo "  → 使用缓存的 zip 包"
    fi
    echo "  → 解压..."
    rm -rf "$WIN_JDK_DIR"
    unzip -qo "$WIN_JDK_ZIP" -d "$WIN_JDK_DIR"
    WIN_JDK_HOME=$(ls -d "$WIN_JDK_DIR"/*/ 2>/dev/null | head -1)
    WIN_JDK_HOME="${WIN_JDK_HOME%/}"
    if [ -z "$WIN_JDK_HOME" ]; then
        echo "错误: 解压失败"
        exit 1
    fi
fi
echo "  → Windows JDK: $WIN_JDK_HOME"

# ---------- 步骤 3: jlink(Mac jmods) + 换 Windows 原生文件 ----------
echo ""
echo "[3/4] jlink(Mac jmods) + 换 Windows 原生文件..."
rm -rf "$RUNTIME_DIR"

"$MAC_JAVA_HOME/bin/jlink" \
    --module-path "$MAC_JAVA_HOME/jmods" \
    --add-modules "$JLINK_MODULES" \
    --output "$RUNTIME_DIR" \
    --no-header-files \
    --no-man-pages \
    --strip-debug \
    --compress=2

echo "  → jlink 完成，替换 Windows 原生文件..."

rm -rf "$RUNTIME_DIR/bin"
cp -R "$WIN_JDK_HOME/bin" "$RUNTIME_DIR/bin"
find "$RUNTIME_DIR/lib" -name "*.dylib" -delete 2>/dev/null || true
find "$WIN_JDK_HOME/lib" -name "*.dll" -exec cp {} "$RUNTIME_DIR/lib/" \; 2>/dev/null || true

echo "  → 替换完成"

# ---------- 步骤 4: 验证 ----------
echo ""
echo "[4/4] 验证 Windows JRE..."
FAIL=0

if [ -f "$RUNTIME_DIR/bin/java.exe" ]; then
    echo "  ✓ java.exe 就绪"
else
    echo "  ✗ 未找到 java.exe!"
    FAIL=1
fi

DLL_COUNT=$(find "$RUNTIME_DIR" -name "*.dll" 2>/dev/null | wc -l | tr -d ' ')
DYLIB_COUNT=$(find "$RUNTIME_DIR" -name "*.dylib" 2>/dev/null | wc -l | tr -d ' ')

if [ "$DLL_COUNT" -gt 0 ]; then
    echo "  ✓ ${DLL_COUNT} 个 .dll (Windows)"
else
    echo "  ✗ 无 .dll!"
    FAIL=1
fi
if [ "$DYLIB_COUNT" -gt 0 ]; then
    echo "  ✗ 残留 ${DYLIB_COUNT} 个 .dylib (macOS)!"
    FAIL=1
else
    echo "  ✓ 无 .dylib 残留"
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
