#!/bin/bash
# ============================================================
# 清理测试数据
# ============================================================
set -euo pipefail

ZK_HOST="${ZK_HOST:-localhost:2181}"
ZK_CLI="/usr/local/zookeeper/bin/zkCli.sh"
ROOT="/perf-test"

GREEN='\033[0;32m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
NC='\033[0m'

log_info()  { echo -e "${GREEN}[INFO]${NC}  $*"; }
log_warn()  { echo -e "${YELLOW}[WARN]${NC}  $*"; }

echo "=========================================="
echo "  清理 ZK Console 性能测试数据"
echo "  目标路径: ${ROOT}"
echo "=========================================="
echo ""

read -r -p "确认删除 ${ROOT} 及其所有子节点? [y/N] " response
if [[ ! "$response" =~ ^[Yy]$ ]]; then
  log_info "已取消"
  exit 0
fi

log_info "正在删除..."
echo "deleteall ${ROOT}" | "$ZK_CLI" -server "$ZK_HOST" 2>/dev/null

if echo "ls ${ROOT}" | "$ZK_CLI" -server "$ZK_HOST" 2>/dev/null | grep -q "Node does not exist"; then
  log_info "✓ 清理完成!"
else
  log_warn "清理可能未完全成功，请检查: ls ${ROOT}"
fi
