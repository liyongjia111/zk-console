#!/usr/bin/env bash
# 启动临时 ZooKeeper、后端和前端，执行真实浏览器端到端测试。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
SERVER_DIR="$PROJECT_DIR/zk-console-server"
WEB_DIR="$PROJECT_DIR/zk-console-web"
TEMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/zk-console-e2e.XXXXXX")"
touch "$TEMP_DIR/.zk-console-e2e-owned"
PIDS=()

cleanup() {
  local pid
  for pid in "${PIDS[@]:-}"; do
    kill "$pid" >/dev/null 2>&1 || true
  done
  for pid in "${PIDS[@]:-}"; do
    wait "$pid" >/dev/null 2>&1 || true
  done
  if [[ -f "$TEMP_DIR/.zk-console-e2e-owned" ]]; then
    rm -rf -- "$TEMP_DIR"
  fi
}
trap cleanup EXIT INT TERM

reserve_port() {
  python3 - <<'PY'
import socket
with socket.socket() as sock:
    sock.bind(("127.0.0.1", 0))
    print(sock.getsockname()[1])
PY
}

wait_for_port() {
  local name="$1"
  local port="$2"
  local log_file="$3"
  if ! python3 - "$port" <<'PY'
import socket
import sys
import time

port = int(sys.argv[1])
deadline = time.monotonic() + 60
while time.monotonic() < deadline:
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=0.5):
            sys.exit(0)
    except OSError:
        time.sleep(0.2)
sys.exit(1)
PY
  then
    echo "[ERROR] $name 未在 60 秒内启动，日志如下：" >&2
    tail -100 "$log_file" >&2 || true
    return 1
  fi
}

ZK_PORT="$(reserve_port)"
SERVER_PORT="$(reserve_port)"
while [[ "$SERVER_PORT" == "$ZK_PORT" ]]; do SERVER_PORT="$(reserve_port)"; done
WEB_PORT="$(reserve_port)"
while [[ "$WEB_PORT" == "$ZK_PORT" || "$WEB_PORT" == "$SERVER_PORT" ]]; do WEB_PORT="$(reserve_port)"; done

CP_SEPARATOR=":"
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) CP_SEPARATOR=";" ;;
esac

read -r -a MAVEN_EXTRA_ARGS <<< "${MAVEN_ARGS:-}"
echo "[INFO] 编译后端测试环境"
(
  cd "$SERVER_DIR"
  mvn "${MAVEN_EXTRA_ARGS[@]}" -q -DskipTests test-compile \
    dependency:build-classpath \
    -DincludeScope=test \
    -Dmdep.outputFile="$TEMP_DIR/server-classpath.txt"
)
SERVER_CLASSPATH="$(cat "$TEMP_DIR/server-classpath.txt")"
FULL_TEST_CLASSPATH="$SERVER_DIR/target/test-classes${CP_SEPARATOR}$SERVER_DIR/target/classes${CP_SEPARATOR}$SERVER_CLASSPATH"
FULL_SERVER_CLASSPATH="$SERVER_DIR/target/classes${CP_SEPARATOR}$SERVER_CLASSPATH"

echo "[INFO] 启动嵌入式 ZooKeeper: 127.0.0.1:$ZK_PORT"
java -cp "$FULL_TEST_CLASSPATH" com.zkconsole.testsupport.EmbeddedZooKeeperMain "$ZK_PORT" \
  >"$TEMP_DIR/zookeeper.log" 2>&1 &
PIDS+=("$!")
wait_for_port "嵌入式 ZooKeeper" "$ZK_PORT" "$TEMP_DIR/zookeeper.log"

echo "[INFO] 启动后端: 127.0.0.1:$SERVER_PORT"
java \
  -Duser.home="$TEMP_DIR/user-home" \
  -Dserver.address=127.0.0.1 \
  -Dserver.port="$SERVER_PORT" \
  -cp "$FULL_SERVER_CLASSPATH" \
  com.zkconsole.ZkConsoleApplication \
  >"$TEMP_DIR/server.log" 2>&1 &
PIDS+=("$!")
wait_for_port "后端" "$SERVER_PORT" "$TEMP_DIR/server.log"

echo "[INFO] 启动前端: 127.0.0.1:$WEB_PORT"
(
  cd "$WEB_DIR"
  ZK_CONSOLE_BACKEND_URL="http://127.0.0.1:$SERVER_PORT" \
  ZK_CONSOLE_PROXY_ORIGIN="http://127.0.0.1:3000" \
  exec node node_modules/vite/bin/vite.js \
    --host 127.0.0.1 \
    --port "$WEB_PORT" \
    --strictPort \
    --config vite.config.ts
) >"$TEMP_DIR/web.log" 2>&1 &
PIDS+=("$!")
wait_for_port "前端" "$WEB_PORT" "$TEMP_DIR/web.log"

echo "[INFO] 执行 Playwright 系统端到端测试"
APP_URL="http://127.0.0.1:$WEB_PORT" \
ZK_HOST="127.0.0.1" \
ZK_PORT="$ZK_PORT" \
E2E_ARTIFACT_DIR="$PROJECT_DIR/test-results/e2e" \
node "$WEB_DIR/e2e/system-e2e.mjs"
