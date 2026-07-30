#!/usr/bin/env bash
# 在临时目录编译并运行海量数据生成器，不向生产源码目录复制文件。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SERVER_DIR="$(cd "$SCRIPT_DIR/../zk-console-server" && pwd)"
BUILD_DIR="$(mktemp -d "${TMPDIR:-/tmp}/zk-generator.XXXXXX")"
touch "$BUILD_DIR/.zk-generator-owned"

GREEN='\033[0;32m'
RED='\033[0;31m'
NC='\033[0m'

log_info()  { echo -e "${GREEN}[INFO]${NC}  $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }

cleanup() {
  if [[ -f "$BUILD_DIR/.zk-generator-owned" ]]; then
    rm -rf -- "$BUILD_DIR"
  fi
}
trap cleanup EXIT INT TERM

for command_name in mvn java javac; do
  if ! command -v "$command_name" >/dev/null 2>&1; then
    log_error "缺少命令: ${command_name}，请安装 Java 17+ 和 Maven"
    exit 1
  fi
done

mkdir -p "$BUILD_DIR/classes"
read -r -a MAVEN_EXTRA_ARGS <<< "${MAVEN_ARGS:-}"

log_info "构建运行时 classpath..."
(
  cd "$SERVER_DIR"
  mvn "${MAVEN_EXTRA_ARGS[@]}" -q \
    dependency:build-classpath \
    -DincludeScope=runtime \
    -Dmdep.outputFile="$BUILD_DIR/classpath.txt"
)
RUNTIME_CLASSPATH="$(cat "$BUILD_DIR/classpath.txt")"
CP_SEPARATOR=":"
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) CP_SEPARATOR=";" ;;
esac

log_info "在临时目录编译 DataGenerator.java..."
javac \
  -encoding UTF-8 \
  -cp "$RUNTIME_CLASSPATH" \
  -d "$BUILD_DIR/classes" \
  "$SCRIPT_DIR/DataGenerator.java"

MODE="${1:-wide}"
GENERATOR_ARGS=("${@:2}")
read -r -a JVM_ARGS <<< "${JVM_OPTS:--Xmx2g -Xms512m}"

log_info "运行 DataGenerator（mode=${MODE}）..."
java \
  "${JVM_ARGS[@]}" \
  -cp "$BUILD_DIR/classes${CP_SEPARATOR}$RUNTIME_CLASSPATH" \
  com.zkconsole.perftest.DataGenerator \
  "$MODE" \
  "${GENERATOR_ARGS[@]}"

log_info "完成，数据位于 ZooKeeper 路径: /perf-test/"
