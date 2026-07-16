#!/bin/bash
# ============================================================
# 编译并运行 Java 海量数据生成器
# 前提: 需要 Maven, zk-console-server 已编译过 (mvn compile)
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SERVER_DIR="$(cd "$SCRIPT_DIR/../zk-console-server" && pwd)"
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
NC='\033[0m'

log_info()  { echo -e "${GREEN}[INFO]${NC}  $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }

# ============================================================
# 检查环境
# ============================================================

if ! command -v mvn &>/dev/null; then
  log_error "需要 Maven, 请先安装: brew install maven"
  exit 1
fi

if ! command -v java &>/dev/null; then
  log_error "需要 Java 17+"
  exit 1
fi

# ============================================================
# 编译
# ============================================================

log_info "复制 DataGenerator.java 到 server 源码目录..."

# 创建目录结构
mkdir -p "$SERVER_DIR/src/main/java/com/zkconsole/perftest"
cp "$SCRIPT_DIR/DataGenerator.java" "$SERVER_DIR/src/main/java/com/zkconsole/perftest/"

log_info "编译项目..."
cd "$SERVER_DIR"
mvn compile -q -DskipTests 2>&1 | tail -3

# ============================================================
# 构建 classpath
# ============================================================

log_info "构建 classpath..."
CP_FILE=$(mktemp /tmp/zk-cp-XXXXXX)
mvn dependency:build-classpath -q -DincludeScope=runtime -Dmdep.outputFile="$CP_FILE" 2>/dev/null
CLASSPATH="target/classes:$(cat "$CP_FILE")"
rm -f "$CP_FILE"

# ============================================================
# 运行
# ============================================================

JVM_OPTS="${JVM_OPTS:--Xmx2g -Xms512m}"
MODE="${1:-wide}"
ARGS="${*:2}"

log_info "运行 DataGenerator (mode=$MODE, jvm=$JVM_OPTS)..."
echo ""

java $JVM_OPTS -cp "$CLASSPATH" com.zkconsole.perftest.DataGenerator "$MODE" $ARGS

log_info "完成! 数据位于 ZK 路径: /perf-test/"
