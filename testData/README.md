# ZK Console 测试指南

仓库包含三层可执行测试：

| 层级 | 入口 | 覆盖范围 |
|---|---|---|
| 后端单元与集成 | `mvn test` | 业务边界，以及真实 HTTP → Curator → 嵌入式 ZooKeeper |
| 系统端到端 | `npm run test:e2e` | 浏览器连接、排序、分页、搜索、Base64、CRUD、虚拟列表动态行高 |
| 性能门禁 | `benchmark-api.sh`、`npm run test:performance` | API 分位数/错误率、页面加载、宽层渲染、内存与滚动 |

## 日常验证

```bash
# 后端单元测试 + 真实 ZooKeeper 集成测试
cd zk-console-server
mvn test

# 前端类型检查与生产构建
cd ../zk-console-web
npm ci
npm run build

# 完整系统端到端测试
# 自动启动临时 ZooKeeper、后端和 Vite，结束后自动清理
npm run test:e2e
```

Playwright 优先使用其自带 Chromium；本机未安装时会回退到系统 Chrome。CI 环境建议先执行：

```bash
npx playwright install chromium
```

## 性能测试场景

| 场景 | 数据规模 | 关注指标 |
|---|---:|---|
| 宽层 | 100 / 1K / 5K / 10K / 50K / 100K 子节点 | API p95、分页、虚拟滚动、内存 |
| 深层 | 最多 20 层，每层若干子节点 | 逐层展开延迟 |
| 综合 | 10 个服务 × 100 个实例 × 1000 个端点 | 混合层级压力 |

性能测试会连接指定的 ZooKeeper，并创建或删除 `/perf-test` 数据。请只对明确授权的测试环境执行。

### 生成数据

小规模数据通过后端 API 生成：

```bash
bash testData/generate-data.sh small
bash testData/generate-data.sh medium
bash testData/generate-data.sh large
bash testData/generate-data.sh deep
```

海量数据生成器只在临时目录编译，不会再污染 `src/main/java`：

```bash
# 生成 /perf-test/wide-10k
bash testData/run-generator.sh wide 10000

# 生成 /perf-test/deep
bash testData/run-generator.sh deep 20 10

# 生成 10K、50K、100K 和 20 层深树
bash testData/run-generator.sh full
```

可通过 JVM 参数指定测试 ZooKeeper：

```bash
JVM_OPTS="-Xmx2g -Xms512m -Dzk.host=127.0.0.1:2181" \
  bash testData/run-generator.sh wide 10000
```

### API 性能门禁

```bash
BASE_URL=http://127.0.0.1:2188/api \
ZK_HOST=127.0.0.1 \
ZK_PORT=2181 \
bash testData/benchmark-api.sh
```

默认每个场景预热 3 次、采样 20 次，输出平均值、p50、p95、p99、错误率和平均响应大小。任一场景超过门禁时脚本返回非零。

可调整的主要阈值：

```bash
SAMPLES=50 \
MAX_P95_MS=1500 \
MAX_ERROR_RATE_PERCENT=0 \
PAGE_LIMIT=200 \
bash testData/benchmark-api.sh
```

### 浏览器性能门禁

先启动 ZooKeeper、后端和已构建页面或 Vite，然后执行：

```bash
cd zk-console-web
BASE_URL=http://127.0.0.1:2188 \
ZK_ADDR=127.0.0.1:2181 \
npm run test:performance
```

主要阈值可通过 `PAGE_LOAD_MAX_MS`、`WIDE_LOAD_WARN_MS`、`WIDE_LOAD_MAX_MS` 和 `HEAP_GROWTH_MAX_MB` 调整。页面 JavaScript 错误、数据量不一致或超过硬阈值时返回非零。

## 文件说明

| 文件 | 用途 |
|---|---|
| `run-system-e2e.sh` | 启动隔离环境并运行完整浏览器端到端测试 |
| `generate-data.sh` | 通过后端 API 生成小规模性能数据 |
| `DataGenerator.java` | 通过 Curator 生成最多 100K 的宽层数据 |
| `run-generator.sh` | 在临时目录编译和运行 Java 数据生成器 |
| `benchmark-api.sh` | 后端 API 分位数与错误率门禁 |
| `frontend-test.mjs` | 浏览器性能测试兼容入口 |
| `cleanup.sh` | 经人工确认后删除 `/perf-test` |
