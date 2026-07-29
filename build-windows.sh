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

JAVA_VERSION="25"
WIN_JRE_URL="https://api.adoptium.net/v3/binary/latest/${JAVA_VERSION}/ga/windows/x64/jre/hotspot/normal/eclipse?project=jdk"

echo "============================================"
echo "  ZooKeeper 管控台 - Windows 交叉构建"
echo "============================================"
echo ""

# ---------- 步骤 1: 准备 Windows JRE ----------
echo "[1/3] 准备 Windows JRE ${JAVA_VERSION}..."
mkdir -p "$CACHE_DIR"

WIN_JRE_ZIP="$CACHE_DIR/windows-jre.zip"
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
    if [ ! -f "$WIN_JRE_ZIP" ]; then
        echo "  → 下载 Windows JRE (Eclipse Temurin) ..."
        if ! curl -fSL -o "$WIN_JRE_ZIP" "$WIN_JRE_URL"; then
            echo "错误: 下载失败"
            echo "URL: $WIN_JRE_URL"
            exit 1
        fi
        echo "  → 下载完成 ($(du -sh "$WIN_JRE_ZIP" | cut -f1))"
    else
        echo "  → 使用缓存的 zip 包"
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

if [ ! -f "$WIN_JAVA_HOME/bin/java.exe" ] || [ ! -f "$WIN_JAVA_HOME/lib/modules" ]; then
    echo "错误: Windows Java 运行时不完整: $WIN_JAVA_HOME"
    exit 1
fi
if ! grep -q '^OS_NAME="Windows"' "$WIN_JAVA_HOME/release"; then
    echo "错误: 指定的 Java 运行时不是 Windows 版本: $WIN_JAVA_HOME"
    exit 1
fi
echo "  → Windows Java: $WIN_JAVA_HOME"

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
