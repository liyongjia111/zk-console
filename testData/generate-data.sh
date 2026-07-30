#!/bin/bash
# ============================================================
# ZK Console 测试数据生成器 (使用后端 API)
# 适用场景: 每层 ≤ 5000 节点
# 海量数据 (100K) 请使用 run-generator.sh (Java Curator)
# ============================================================
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:2188/api}"
ZK_HOST="${ZK_HOST:-127.0.0.1}"
ZK_PORT="${ZK_PORT:-2181}"
ROOT="/perf-test"

GREEN='\033[0;32m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
NC='\033[0m'

log_info()  { echo -e "${GREEN}[INFO]${NC}  $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }

CONN_ID=""

api_connect() {
  local payload resp
  payload="$(python3 - "$ZK_HOST" "$ZK_PORT" <<'PY'
import json
import sys
print(json.dumps({
    "address": sys.argv[1],
    "port": int(sys.argv[2]),
    "name": "perf-test-generator",
}))
PY
)"
  resp=$(curl -sS --fail-with-body -X POST "${BASE_URL}/connections" \
    -H "Content-Type: application/json" \
    -d "$payload")
  CONN_ID=$(echo "$resp" | python3 -c "import sys,json; print(json.load(sys.stdin)['data']['connectionId'])" 2>/dev/null)
  if [[ -z "$CONN_ID" || "$CONN_ID" == "null" ]]; then
    log_error "连接 ZK 失败: $resp"
    exit 1
  fi
  log_info "连接 ZK 成功 (ID: ${CONN_ID:0:8}...)"
}

api_disconnect() {
  if [[ -n "${CONN_ID:-}" ]]; then
    curl -sS -X DELETE "${BASE_URL}/connections/${CONN_ID}" > /dev/null 2>&1 || true
    CONN_ID=""
  fi
}
trap api_disconnect EXIT INT TERM

api_create() {
  local parent="$1"
  local name="$2"
  local data="${3:-perf-test-data}"
  curl -sS --fail-with-body -X POST "${BASE_URL}/connections/${CONN_ID}/nodes?parentPath=${parent}" \
    -H "Content-Type: application/json" \
    -d "{\"name\":\"${name}\",\"data\":\"${data}\",\"mode\":\"PERSISTENT\"}" > /dev/null 2>&1
}

api_delete_recursive() {
  local path="$1"
  curl -sS --fail-with-body -X DELETE "${BASE_URL}/connections/${CONN_ID}/nodes?path=${path}&recursive=true" > /dev/null 2>&1
}

generate_wide_layer() {
  local parent="$1"
  local count="$2"
  local prefix="${3:-node}"
  log_info "生成宽层: ${parent} → ${count} 个子节点"
  local created=0 start_time=$(date +%s)
  for ((i=1; i<=count; i++)); do
    local name="${prefix}-$(printf '%06d' "$i")"
    api_create "$parent" "$name" &
    created=$((created + 1))
    if (( created % 50 == 0 )); then wait; fi
    if (( created % 500 == 0 )); then
      local e=$(($(date +%s) - start_time))
      log_info "  进度: ${created}/${count} (${e}s)"
    fi
  done
  wait
  log_info "✓ 完成: ${count} 节点, 耗时 $(($(date +%s) - start_time))s"
}

generate_deep_tree() {
  local root="$1" depth="$2" width="${3:-10}"
  log_info "生成深层树: ${root} → ${depth} 层, 每层 ${width} 节点"
  local current="$root" total=0 start_time=$(date +%s)
  for d in $(seq 1 "$depth"); do
    local level_name="level-$(printf '%02d' "$d")"
    api_create "$current" "$level_name" "layer-$d"
    for w in $(seq 1 "$width"); do
      api_create "${current}/${level_name}" "node-$(printf '%03d' "$w")" &
      total=$((total + 1))
    done
    wait
    total=$((total + 1))
    current="${current}/${level_name}"
    log_info "  第 ${d}/${depth} 层完成 (累计 ${total} 节点)"
  done
  log_info "✓ 完成: ${total} 节点, 耗时 $(($(date +%s) - start_time))s"
}

MODE="${1:-small}"
echo "=========================================="
echo "  ZK Console 测试数据生成器 (API 模式)"
echo "=========================================="
api_connect
log_info "清理旧数据..."
api_delete_recursive "$ROOT" || true
sleep 1
api_create "/" "perf-test" "perf-test-root"
TOTAL_START=$(date +%s)

case "$MODE" in
  small)  generate_wide_layer "${ROOT}/wide-100" 100 "node"
          generate_deep_tree "${ROOT}/deep" 10 5 ;;
  medium) generate_wide_layer "${ROOT}/wide-1k" 1000 "node"
          generate_deep_tree "${ROOT}/deep" 20 3 ;;
  large)  generate_wide_layer "${ROOT}/wide-5k" 5000 "node" ;;
  deep)   generate_deep_tree "${ROOT}/deep" 20 5 ;;
  *) echo "用法: $0 {small|medium|large|deep}"; api_disconnect; exit 1 ;;
esac

log_info "全部完成! 总耗时: $(($(date +%s) - TOTAL_START))s"
api_disconnect
