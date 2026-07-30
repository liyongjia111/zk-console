#!/usr/bin/env bash
# ZK Console 后端 API 性能门禁：输出 p50/p95/p99、错误率和响应大小。
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:2188/api}"
ZK_HOST="${ZK_HOST:-localhost}"
ZK_PORT="${ZK_PORT:-2181}"
OUTPUT_DIR="${OUTPUT_DIR:-./benchmark-results}"
SAMPLES="${SAMPLES:-20}"
WARMUP_REQUESTS="${WARMUP_REQUESTS:-3}"
PAGE_LIMIT="${PAGE_LIMIT:-200}"
MAX_P95_MS="${MAX_P95_MS:-2000}"
MAX_ERROR_RATE_PERCENT="${MAX_ERROR_RATE_PERCENT:-0}"
CONCURRENT_REQUESTS="${CONCURRENT_REQUESTS:-100}"
CONCURRENCY="${CONCURRENCY:-10}"
TIMESTAMP="$(date +%Y%m%d_%H%M%S)"

GREEN='\033[0;32m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
CYAN='\033[0;36m'
BOLD='\033[1m'
NC='\033[0m'

log_info()   { echo -e "${GREEN}[INFO]${NC}  $*"; }
log_warn()   { echo -e "${YELLOW}[WARN]${NC}  $*"; }
log_error()  { echo -e "${RED}[ERROR]${NC} $*"; }
log_test()   { echo -e "${CYAN}[TEST]${NC}  $*"; }
log_result() { echo -e "${BOLD}[RESULT]${NC} $*"; }

CONN_ID=""
FAILURES=0
TEMP_FILES=()

cleanup() {
  local file
  if [[ -n "$CONN_ID" ]]; then
    curl -sS -X DELETE "${BASE_URL}/connections/${CONN_ID}" >/dev/null 2>&1 || true
  fi
  for file in "${TEMP_FILES[@]:-}"; do
    if [[ -f "$file" ]]; then
      rm -f -- "$file"
    fi
  done
}
trap cleanup EXIT INT TERM

validate_config() {
  python3 - "$SAMPLES" "$WARMUP_REQUESTS" "$PAGE_LIMIT" "$MAX_P95_MS" \
    "$MAX_ERROR_RATE_PERCENT" "$CONCURRENT_REQUESTS" "$CONCURRENCY" <<'PY'
import sys

samples, warmups, limit, p95, error_rate, requests, concurrency = sys.argv[1:]
values = {
    "SAMPLES": int(samples),
    "WARMUP_REQUESTS": int(warmups),
    "PAGE_LIMIT": int(limit),
    "CONCURRENT_REQUESTS": int(requests),
    "CONCURRENCY": int(concurrency),
}
if values["SAMPLES"] < 3:
    raise SystemExit("SAMPLES 不能小于 3")
if values["WARMUP_REQUESTS"] < 0:
    raise SystemExit("WARMUP_REQUESTS 不能小于 0")
if not 1 <= values["PAGE_LIMIT"] <= 500:
    raise SystemExit("PAGE_LIMIT 必须在 1 到 500 之间")
if values["CONCURRENT_REQUESTS"] < 1 or values["CONCURRENCY"] < 1:
    raise SystemExit("并发参数必须大于 0")
if float(p95) <= 0:
    raise SystemExit("MAX_P95_MS 必须大于 0")
if not 0 <= float(error_rate) <= 100:
    raise SystemExit("MAX_ERROR_RATE_PERCENT 必须在 0 到 100 之间")
PY
}

connect_zk() {
  local payload response
  payload="$(python3 - "$ZK_HOST" "$ZK_PORT" "$TIMESTAMP" <<'PY'
import json
import sys

print(json.dumps({
    "address": sys.argv[1],
    "port": int(sys.argv[2]),
    "name": f"perf-benchmark-{sys.argv[3]}",
}))
PY
)"
  response="$(curl -sS --fail-with-body \
    --connect-timeout 5 \
    --max-time 30 \
    -X POST "${BASE_URL}/connections" \
    -H "Content-Type: application/json" \
    -d "$payload")" || {
      log_error "连接 ZooKeeper 的 HTTP 请求失败"
      return 1
    }
  CONN_ID="$(python3 -c \
    "import json,sys; body=json.load(sys.stdin); print(body.get('data',{}).get('connectionId','') if body.get('success') else '')" \
    <<< "$response")"
  if [[ -z "$CONN_ID" ]]; then
    log_error "连接 ZooKeeper 失败: $response"
    return 1
  fi
}

request_url() {
  local connection_id="$1"
  echo "${BASE_URL}/connections/${connection_id}/nodes"
}

get_child_count() {
  local connection_id="$1"
  local path="$2"
  curl -sS --fail-with-body \
    --connect-timeout 5 \
    --max-time 30 \
    --get "$(request_url "$connection_id")" \
    --data-urlencode "path=$path" \
    --data-urlencode "recursive=false" \
    --data-urlencode "limit=1" 2>/dev/null \
    | python3 -c \
      "import json,sys; body=json.load(sys.stdin); print(body.get('data',{}).get('total','?') if body.get('success') else '?')" \
    || echo "?"
}

measure_api() {
  local connection_id="$1"
  local path="$2"
  local label="$3"
  local timings_file
  timings_file="$(mktemp "${TMPDIR:-/tmp}/zk-api-timings.XXXXXX")"
  TEMP_FILES+=("$timings_file")

  local warmup_index
  for ((warmup_index = 0; warmup_index < WARMUP_REQUESTS; warmup_index++)); do
    curl -sS \
      --connect-timeout 5 \
      --max-time 30 \
      --get "$(request_url "$connection_id")" \
      --data-urlencode "path=$path" \
      --data-urlencode "recursive=false" \
      --data-urlencode "limit=$PAGE_LIMIT" \
      -o /dev/null >/dev/null 2>&1 || true
  done

  local errors=0
  local sample_index metrics http_code elapsed_seconds response_size
  for ((sample_index = 1; sample_index <= SAMPLES; sample_index++)); do
    if metrics="$(curl -sS \
      --connect-timeout 5 \
      --max-time 30 \
      --get "$(request_url "$connection_id")" \
      --data-urlencode "path=$path" \
      --data-urlencode "recursive=false" \
      --data-urlencode "limit=$PAGE_LIMIT" \
      -o /dev/null \
      -w "%{http_code}\t%{time_total}\t%{size_download}")"; then
      IFS=$'\t' read -r http_code elapsed_seconds response_size <<< "$metrics"
      if [[ "$http_code" == "200" ]]; then
        printf '%s\t%s\n' "$elapsed_seconds" "$response_size" >> "$timings_file"
      else
        errors=$((errors + 1))
        log_warn "  [$label] 第 ${sample_index} 次请求返回 HTTP $http_code"
      fi
    else
      errors=$((errors + 1))
      log_warn "  [$label] 第 ${sample_index} 次请求失败"
    fi
  done

  local stats
  stats="$(python3 - "$timings_file" "$errors" "$SAMPLES" <<'PY'
import math
import pathlib
import sys

rows = []
for line in pathlib.Path(sys.argv[1]).read_text().splitlines():
    seconds, size = line.split("\t")
    rows.append((float(seconds) * 1000, int(float(size))))
errors = int(sys.argv[2])
samples = int(sys.argv[3])
if not rows:
    print("0\t0\t0\t0\t0\t100.00")
    raise SystemExit
times = sorted(row[0] for row in rows)
sizes = [row[1] for row in rows]
def percentile(percent):
    return times[max(0, math.ceil(len(times) * percent) - 1)]
print(
    f"{sum(times) / len(times):.2f}\t"
    f"{percentile(0.50):.2f}\t"
    f"{percentile(0.95):.2f}\t"
    f"{percentile(0.99):.2f}\t"
    f"{sum(sizes) / len(sizes):.0f}\t"
    f"{errors * 100 / samples:.2f}"
)
PY
)"

  local average_ms p50_ms p95_ms p99_ms average_size error_rate
  IFS=$'\t' read -r average_ms p50_ms p95_ms p99_ms average_size error_rate <<< "$stats"
  log_result "$label | 平均 ${average_ms}ms | p50 ${p50_ms}ms | p95 ${p95_ms}ms | p99 ${p99_ms}ms | 错误率 ${error_rate}% | 平均响应 ${average_size}B"

  if ! python3 - "$p95_ms" "$MAX_P95_MS" "$error_rate" "$MAX_ERROR_RATE_PERCENT" <<'PY'
import sys
raise SystemExit(
    0 if float(sys.argv[1]) <= float(sys.argv[2])
    and float(sys.argv[3]) <= float(sys.argv[4])
    else 1
)
PY
  then
    log_error "$label 未达到门禁：p95≤${MAX_P95_MS}ms，错误率≤${MAX_ERROR_RATE_PERCENT}%"
    FAILURES=$((FAILURES + 1))
  fi
}

run_if_present() {
  local connection_id="$1"
  local path="$2"
  local count
  count="$(get_child_count "$connection_id" "$path")"
  if [[ "$count" == "?" || "$count" == "0" ]]; then
    log_warn "跳过 ${path}：无测试数据"
    return
  fi
  measure_api "$connection_id" "$path" "GET ${path}（${count} 个子节点）"
}

run_concurrent_test() {
  local target="${BASE_URL}/connections/${CONN_ID}/nodes?path=/perf-test/wide-1k&recursive=false&limit=${PAGE_LIMIT}"
  local child_count
  child_count="$(get_child_count "$CONN_ID" "/perf-test/wide-1k")"
  if [[ "$child_count" == "?" || "$child_count" == "0" ]]; then
    log_warn "跳过并发压测：/perf-test/wide-1k 无测试数据"
    return
  fi
  if command -v ab >/dev/null 2>&1; then
    if ! ab -n "$CONCURRENT_REQUESTS" -c "$CONCURRENCY" -q "$target"; then
      log_error "ab 并发压测失败"
      FAILURES=$((FAILURES + 1))
    fi
  elif command -v wrk >/dev/null 2>&1; then
    if ! wrk -t4 -c"$CONCURRENCY" -d10s "$target"; then
      log_error "wrk 并发压测失败"
      FAILURES=$((FAILURES + 1))
    fi
  else
    log_warn "未安装 ab 或 wrk，跳过并发压测；基础 p95 门禁仍已执行"
  fi
}

validate_config
mkdir -p "$OUTPUT_DIR"
RESULT_FILE="${OUTPUT_DIR}/benchmark-${TIMESTAMP}.txt"
exec > >(tee "$RESULT_FILE") 2>&1

echo "=========================================="
  echo "  ZK Console API 性能基准测试"
  echo "  时间: $(date '+%Y-%m-%d %H:%M:%S')"
  echo "  样本: ${SAMPLES} 次，预热 ${WARMUP_REQUESTS} 次"
  echo "  门禁: p95≤${MAX_P95_MS}ms，错误率≤${MAX_ERROR_RATE_PERCENT}%"
  echo "=========================================="

  log_info "连接 ZooKeeper..."
  connect_zk
  log_info "连接 ID: ${CONN_ID:0:8}..."

  log_test "根路径"
  measure_api "$CONN_ID" "/" "GET /"

  log_test "宽层场景"
  for path in \
    "/perf-test/wide-100" \
    "/perf-test/wide-1k" \
    "/perf-test/wide-5k" \
    "/perf-test/wide-10k" \
    "/perf-test/wide-50k" \
    "/perf-test/wide-100k"; do
    run_if_present "$CONN_ID" "$path"
  done

  log_test "深层场景"
  for level in 1 5 10 15 20; do
    path="/perf-test/deep"
    for ((depth = 1; depth <= level; depth++)); do
      path="${path}/level-$(printf '%02d' "$depth")"
    done
    run_if_present "$CONN_ID" "$path"
  done

  log_test "综合场景"
  for path in \
    "/perf-test/combined" \
    "/perf-test/combined/service-01" \
    "/perf-test/combined/service-01/instance-001"; do
    run_if_present "$CONN_ID" "$path"
  done

  log_test "并发场景"
  run_concurrent_test

if ((FAILURES > 0)); then
  log_error "性能门禁失败：${FAILURES} 个场景未达标"
else
  log_info "性能门禁通过"
fi

log_info "结果文件: $RESULT_FILE"
exit "$FAILURES"
