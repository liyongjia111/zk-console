# ZK Console 性能测试

测试 ZooKeeper 控制台在海量节点场景下的前后端性能表现。

## 测试场景

| 场景 | 描述 | 目的 |
|------|------|------|
| **宽层测试** | 单层 1K / 10K / 50K / 100K 子节点 | 测试前端树渲染 + 后端 getChildren 接口 |
| **深层测试** | 20 层深度，每层 10 子节点 | 测试递归展开 + 面包屑导航 |
| **综合测试** | 5 层，宽度梯度递增 (10→100→1K→10K→100K) | 模拟真实场景混合负载 |

## 前提条件

- ZooKeeper 运行在 `localhost:2181`
- zk-console-server 运行在 `localhost:2188`
- 前端已构建到 `zk-console-web/dist/`（或 dev 模式运行）

## 文件说明

| 文件 | 用途 |
|------|------|
| `generate-data.sh` | ZK CLI 脚本 - 快速生成小规模测试数据（≤1000 节点/层） |
| `DataGenerator.java` | Curator Java 程序 - 批量生成海量测试数据（最多 100K 节点/层） |
| `run-generator.sh` | 编译并运行 Java 数据生成器 |
| `benchmark-api.sh` | curl 后端 API 性能压测脚本 |
| `frontend-test.mjs` | Playwright 前端树形渲染性能测试脚本 |
| `cleanup.sh` | 清理测试数据 |

## 快速开始

```bash
# 1. 生成测试数据（小规模，秒级完成）
bash testData/generate-data.sh small

# 2. 生成海量数据（需要 Java + Maven，分钟级完成）
bash testData/run-generator.sh wide 10000   # 单层 1 万节点
bash testData/run-generator.sh deep 20      # 20 层深度
bash testData/run-generator.sh full         # 全量场景（100K）

# 3. 后端 API 基准测试
bash testData/benchmark-api.sh

# 4. 前端性能测试（需要先安装 Playwright）
cd testData && npm install playwright && node frontend-test.mjs

# 5. 清理
bash testData/cleanup.sh
```

## 已知性能瓶颈

1. **前端 TreeItem.vue** - 无虚拟滚动，`v-for` 全量渲染，单层超 1000 节点即有明显卡顿
2. **后端 getChildren** - 无分页/limit，返回全部子节点 + 逐个 checkExists 获取 stat
3. **ZK 协议限制** - 单次 getChildren 响应最大约 1MB（默认 jute.maxbuffer），约可容纳 ~5000 子节点名
