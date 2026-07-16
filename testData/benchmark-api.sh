#!/bin/bash
# ============================================================
# ZK Console 后端 API 性能压测脚本
# 测试 getChildren 接口在不同节点数量下的响应性能
# ============================================================
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:2188/api}"
ZK_HOST="${ZK_HOST:-localhost}"
ZK_PORT="${ZK_PORT:-2181}"
OUTPUT_DIR="${OUTPUT_DIR:-./benchmark-results}"
TIMESTAMP=$(date +%Y%m%d_%H%M%S)

GREEN='\033[0;32m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
CYAN='\033[0;36m'
BOLD='\033[1m'
NC='\033[0m'

log_info()  { echo -e "${GREEN}[INFO]${NC}  $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error() { echo -e "${RED}[ERROR]${NC} $*"; }
log_test()  { echo -e "${CYAN}[TEST]${NC}  $*"; }
log_result() { echo -e "${BOLD}[RESULT]${NC} $*"; }

# ============================================================
# 工具函数
# ============================================================

# 连接到 ZK 并获取 connectionId
connect_zk() {
  local resp
  resp=$(curl -s -X POST "${BASE_URL}/connections" \
    -H "Content-Type: application/json" \
    -d "{\"address\":\"${ZK_HOST}\",\"port\":${ZK_PORT},\"name\":\"perf-benchmark-${TIMESTAMP}\"}")

  local conn_id
  conn_id=$(echo "$resp" | python3 -c "import sys,json; print(json.load(sys.stdin)['data']['connectionId'])" 2>/dev/null)

  if [[ -z "$conn_id" || "$conn_id" == "null" ]]; then
    log_error "连接 ZK 失败: $resp"
    exit 1
  fi
  echo "$conn_id"
}

# 测量单次 API 调用
measure_api() {
  local conn_id="$1"
  local path="$2"
  local label="$3"

  # 先预热一次
  curl -s -o /dev/null "${BASE_URL}/connections/${conn_id}/nodes?path=${path}&recursive=false" 2>/dev/null

  # 正式测量 (3 次取平均)
  local total_time=0
  local total_size=0
  local best_time=999999

  for i in 1 2 3; do
    local tmpfile
    tmpfile=$(mktemp /tmp/zk-bench-XXXXXX)

    local start_time
    start_time=$(python3 -c "import time; print(int(time.time() * 1000))")

    local http_code
    http_code=$(curl -s -w "%{http_code}" -o "$tmpfile" \
      "${BASE_URL}/connections/${conn_id}/nodes?path=${path}&recursive=false" 2>/dev/null)

    local end_time
    end_time=$(python3 -c "import time; print(int(time.time() * 1000))")

    local elapsed=$((end_time - start_time))
    local size
    size=$(wc -c < "$tmpfile" | tr -d ' ')

    total_time=$((total_time + elapsed))
    total_size=$((total_size + size))

    if [[ $elapsed -lt $best_time ]]; then
      best_time=$elapsed
    fi

    rm -f "$tmpfile"

    if [[ "$http_code" != "200" ]]; then
      log_warn "  [$label] 第${i}次请求返回 HTTP $http_code"
    fi
  done

  local avg_time=$((total_time / 3))
  local avg_size=$((total_size / 3))

  printf "  %-35s | 平均: %6dms | 最佳: %6dms | 响应大小: %8s\n" \
    "$label" "$avg_time" "$best_time" "$(format_size $avg_size)"
}

format_size() {
  local size=$1
  if [[ $size -ge 1048576 ]]; then
    echo "$((size / 1048576)).$(( (size % 1048576) * 10 / 1048576 ))MB"
  elif [[ $size -ge 1024 ]]; then
    echo "$((size / 1024))KB"
  else
    echo "${size}B"
  fi
}

# 获取子节点数量 (用于验证)
get_child_count() {
  local conn_id="$1"
  local path="$2"
  curl -s "${BASE_URL}/connections/${conn_id}/nodes?path=${path}&recursive=false" 2>/dev/null | \
    python3 -c "import sys,json; d=json.load(sys.stdin); print(len(d.get('data',{}).get('nodes',[])))" 2>/dev/null || echo "?"
}

# ============================================================
# 主流程
# ============================================================

mkdir -p "$OUTPUT_DIR"
RESULT_FILE="${OUTPUT_DIR}/benchmark-${TIMESTAMP}.txt"

{
  echo "=========================================="
  echo "  ZK Console API 性能基准测试"
  echo "  时间: $(date '+%Y-%m-%d %H:%M:%S')"
  echo "  服务: ${BASE_URL}"
  echo "  ZK:   ${ZK_HOST}:${ZK_PORT}"
  echo "=========================================="
  echo ""

  log_info "连接到 ZK..."
  CONN_ID=$(connect_zk)
  log_info "连接 ID: ${CONN_ID:0:8}..."

  echo ""
  echo ">>> 测试 1: 根路径 /"
  echo "----------------------------------------"
  measure_api "$CONN_ID" "/" "GET / (根节点)"

  echo ""
  echo ">>> 测试 2: 宽层场景 (/perf-test/wide-*)"
  echo "----------------------------------------"
  for path in "/perf-test/wide-100" "/perf-test/wide-1k" "/perf-test/wide-5k" "/perf-test/wide-10k" "/perf-test/wide-50k" "/perf-test/wide-100k"; do
    child_count=$(get_child_count "$CONN_ID" "$path")
    if [[ "$child_count" != "?" && "$child_count" != "0" ]]; then
      measure_api "$CONN_ID" "$path" "GET $path ($child_count 子节点)"
    else
      echo "  [SKIP] $path (无数据，请先运行 generate-data.sh)"
    fi
  done

  echo ""
  echo ">>> 测试 3: 深层场景 (/perf-test/deep/level-*)"
  echo "----------------------------------------"
  for level in "01" "05" "10" "15" "20"; do
    path="/perf-test/deep"
    for l in $(seq 1 "${level#0}"); do
      path="${path}/level-$(printf '%02d' "$l")"
    done
    child_count=$(get_child_count "$CONN_ID" "$path")
    if [[ "$child_count" != "?" && "$child_count" != "0" ]]; then
      measure_api "$CONN_ID" "$path" "GET $path (深度 ${level#0}, $child_count 子节点)"
    fi
  done

  echo ""
  echo ">>> 测试 4: 综合场景 (/perf-test/combined)"
  echo "----------------------------------------"
  for path in "/perf-test/combined" "/perf-test/combined/service-01" "/perf-test/combined/service-01/instance-001"; do
    child_count=$(get_child_count "$CONN_ID" "$path")
    if [[ "$child_count" != "?" && "$child_count" != "0" ]]; then
      measure_api "$CONN_ID" "$path" "GET $path ($child_count 子节点)"
    fi
  done

  echo ""
  echo ">>> 测试 5: 并发压测 (10 并发 × 100 请求)"
  echo "----------------------------------------"
  log_info "使用 ab 进行并发测试 (如未安装请 brew install httpd)..."
  if command -v ab &>/dev/null; then
    ab -n 100 -c 10 -q "${BASE_URL}/connections/${CONN_ID}/nodes?path=/perf-test/wide-1k&recursive=false" 2>&1 | tail -20
  elif command -v wrk &>/dev/null; then
    wrk -t4 -c10 -d10s "${BASE_URL}/connections/${CONN_ID}/nodes?path=/perf-test/wide-1k&recursive=false"
  else
    log_warn "未安装 ab 或 wrk，跳过并发压测。安装方式: brew install httpd (含 ab)"
  fi

  echo ""
  echo "=========================================="
  echo "  测试完成!"
  echo "  结果保存至: ${RESULT_FILE}"
  echo "=========================================="

} 2>&1 | tee "$RESULT_FILE"

# 清理连接
if [[ -n "${CONN_ID:-}" ]]; then
  curl -s -X DELETE "${BASE_URL}/connections/${CONN_ID}" > /dev/null 2>&1 || true
fi

log_info "结果文件: $RESULT_FILE"
