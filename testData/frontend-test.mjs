/**
 * ============================================================
 * ZK Console 前端树形展示性能测试
 *
 * 测试内容:
 * 1. 宽层渲染: 展开包含大量子节点的父节点，测量 DOM 渲染时间
 * 2. 深层展开: 逐层展开 20 层深度的树，测量每层加载时间
 * 3. 内存监测: 记录各阶段内存使用
 * 4. 滚动性能: 测试大量节点下的滚动流畅度
 * 5. 崩溃检测: 检查页面是否因节点过多而崩溃/卡死
 *
 * 用法:
 *   npm install playwright   # 安装 Playwright
 *   npx playwright install chromium  # 安装浏览器
 *   node frontend-test.mjs
 *
 * 环境变量:
 *   BASE_URL=http://localhost:2188  (默认)
 *   ZK_ADDR=localhost:2181          (默认)
 * ============================================================
 */

import { chromium } from 'playwright';
import { writeFileSync, mkdirSync } from 'fs';
import { join } from 'path';

// ============================================================
// 配置
// ============================================================

const CONFIG = {
  baseUrl: process.env.BASE_URL || 'http://localhost:2188',
  zkAddr: process.env.ZK_ADDR || 'localhost:2181',
  outputDir: join(process.cwd(), 'test-results'),
  screenshotDir: join(process.cwd(), 'test-results', 'screenshots'),
  timeout: 120000,
};

// 测试场景
const SCENARIOS = {
  // 宽层测试: 展开指定路径，测量性能
  wide: [
    { path: '/perf-test/wide-100',  label: '100 子节点',   expectedChildren: 100 },
    { path: '/perf-test/wide-1k',   label: '1K 子节点',    expectedChildren: 1000 },
    { path: '/perf-test/wide-5k',   label: '5K 子节点',    expectedChildren: 5000,  danger: true },
    { path: '/perf-test/wide-10k',  label: '10K 子节点',   expectedChildren: 10000, danger: true },
    { path: '/perf-test/wide-50k',  label: '50K 子节点',   expectedChildren: 50000, danger: true, skipIfSlow: true },
    { path: '/perf-test/wide-100k', label: '100K 子节点',  expectedChildren: 100000, danger: true, skipIfSlow: true },
  ],
  // 深层测试: 逐层展开深度树
  deep: { root: '/perf-test/deep', maxDepth: 20 },
};

// ============================================================
// 工具函数
// ============================================================

const GREEN = '\x1b[32m';
const YELLOW = '\x1b[33m';
const RED = '\x1b[31m';
const CYAN = '\x1b[36m';
const BOLD = '\x1b[1m';
const NC = '\x1b[0m';

function log(level, msg) {
  const colors = { info: GREEN, warn: YELLOW, error: RED, test: CYAN, result: BOLD };
  console.log(`${colors[level] || ''}[${level.toUpperCase()}]${NC} ${msg}`);
}

function formatMs(ms) { return ms < 1000 ? `${ms.toFixed(0)}ms` : `${(ms/1000).toFixed(2)}s`; }
function formatBytes(bytes) { return bytes > 1e6 ? `${(bytes/1e6).toFixed(1)}MB` : bytes > 1e3 ? `${(bytes/1e3).toFixed(0)}KB` : `${bytes}B`; }

// ============================================================
// 测试结果收集
// ============================================================

class TestResults {
  constructor() { this.results = []; this.startTime = Date.now(); }

  add(test, metric, value, unit, status = 'ok') {
    this.results.push({ test, metric, value, unit, status, timestamp: Date.now() - this.startTime });
    if (status === 'ok') log('result', `  ${metric}: ${value}${unit}`);
    else log(status === 'warn' ? 'warn' : 'error', `  ${metric}: ${value}${unit} [${status}]`);
  }

  summary() {
    console.log(`\n${BOLD}========================================`);
    console.log(`  测试结果汇总`);
    console.log(`  总耗时: ${formatMs(Date.now() - this.startTime)}`);
    console.log(`  测试项: ${this.results.length}`);
    console.log(`========================================${NC}\n`);

    this.results.forEach(r => {
      const icon = r.status === 'ok' ? '✓' : r.status === 'warn' ? '⚠' : '✗';
      console.log(`  ${icon} ${r.test} | ${r.metric}: ${r.value}${r.unit}`);
    });
  }
}

// ============================================================
// 页面操作
// ============================================================

/**
 * 连接 ZK: 打开连接弹窗，输入地址，点击连接
 */
async function connectZK(page) {
  log('info', '连接 ZooKeeper...');

  // 点击 + 按钮打开连接弹窗
  await page.click('.conn-bar__add-btn');
  await page.waitForSelector('.conn-dialog', { timeout: 5000 });

  // 输入地址
  const addrInput = page.locator('.conn-dialog__body .form-input').first();
  await addrInput.fill(CONFIG.zkAddr);

  // 点击连接按钮
  await page.click('.conn-dialog__footer .btn--primary');

  // 等待弹窗关闭 + 连接建立
  await page.waitForSelector('.conn-dialog', { state: 'hidden', timeout: 30000 }).catch(() => {
    log('warn', '连接弹窗未自动关闭，可能连接失败');
  });
  await page.waitForTimeout(2000);

  // 检查连接是否成功（连接 tab 出现）
  const tabCount = await page.locator('.conn-tab').count();
  if (tabCount === 0) {
    throw new Error('连接失败: 未出现连接 tab');
  }
  log('info', `✓ 已连接 (${tabCount} 个连接)`);

  // 等待树加载
  await page.waitForSelector('.tree-panel__tree', { timeout: 10000 });
  await page.waitForTimeout(1000);
}

/**
 * 通过面包屑导航到指定路径
 * 格式: /perf-test/wide-1k → 逐级点击 breadcrumb
 */
async function navigateToPath(page, fullPath) {
  if (fullPath === '/') return;

  const parts = fullPath.split('/').filter(Boolean);
  let current = '';

  for (const part of parts) {
    current += '/' + part;

    // 检查面包屑中是否有该段
    const breadcrumb = page.locator(`.breadcrumb__item`).filter({ hasText: part });
    const count = await breadcrumb.count();

    if (count > 0) {
      // 点击面包屑跳转
      await breadcrumb.first().click();
      await page.waitForTimeout(500);
    } else {
      // 面包屑中没有，尝试展开父节点
      log('warn', `路径段 "${part}" 不在面包屑中，尝试展开...`);

      // 在树中查找该节点的展开按钮
      const treeNode = page.locator('.tree-item__name').filter({ hasText: part });
      if (await treeNode.count() > 0) {
        // 先点击节点选中它
        await treeNode.first().click();
        await page.waitForTimeout(500);
      }
    }

    // 等待树加载完成（loading spinner 消失）
    await page.waitForTimeout(300);
  }
}

/**
 * 展开树节点并测量用时
 */
async function expandAndMeasure(page, nodePath, tree) {
  log('test', `展开节点: ${nodePath}`);

  // 找到目标节点的展开 toggle
  // 节点名是路径最后一段
  const nodeName = nodePath.split('/').filter(Boolean).pop() || '/';

  // 定位到该 TreeItem 的 toggle 按钮
  // 策略: 找到包含该路径的 tree-item__name，在其父级 tree-item 中找 toggle
  const treeItem = page.locator('.tree-item').filter({ has: page.locator(`.tree-item__name[title="${nodePath}"]`) });

  if (await treeItem.count() === 0) {
    log('warn', `未找到节点: ${nodePath}`);
    return null;
  }

  const toggle = treeItem.locator('.tree-item__toggle').first();

  // 检查是否已展开
  const isExpanded = await treeItem.locator('.tree-item__chevron--open').count();
  if (isExpanded > 0) {
    log('info', '  节点已展开，折叠后重新展开...');
    await toggle.click();
    await page.waitForTimeout(500);
  }

  // 开始测量
  const memBefore = await page.evaluate(() => performance.memory?.usedJSHeapSize || 0);

  const startTime = Date.now();
  await toggle.click();

  // 等待子节点出现（最多等 30 秒）
  try {
    await page.waitForSelector('.tree-item__children .tree-item', { timeout: 30000 });
  } catch {
    log('warn', '  30秒内未出现子节点，可能加载失败');
  }

  const loadTime = Date.now() - startTime;

  // 等待渲染完成
  await page.waitForTimeout(500);

  const renderTime = Date.now() - startTime;
  const memAfter = await page.evaluate(() => performance.memory?.usedJSHeapSize || 0);
  const memDelta = memAfter - memBefore;

  // 统计子节点数
  const childCount = await treeItem.locator('.tree-item__children .tree-item').count();

  return { loadTime, renderTime, memDelta, childCount };
}

// ============================================================
// 测试用例
// ============================================================

/**
 * 测试 1: 页面加载 + 连接 ZK
 */
async function testPageLoad(page, results) {
  log('test', '===== 测试 1: 页面加载 =====');

  const startTime = Date.now();
  await page.goto(CONFIG.baseUrl, { waitUntil: 'networkidle' });
  const loadTime = Date.now() - startTime;

  results.add('页面加载', '首屏时间', loadTime, 'ms');
  results.add('页面加载', 'URL', CONFIG.baseUrl, '');

  // 检查关键元素
  await page.waitForSelector('.conn-bar', { timeout: 10000 });
  await page.waitForSelector('.tree-panel', { timeout: 10000 });
  await page.waitForSelector('.main-panel__detail', { timeout: 10000 });

  log('info', `✓ 页面加载完成 (${formatMs(loadTime)})`);
}

/**
 * 测试 2: 宽层渲染 - 展开不同规模的子节点列表
 */
async function testWideLayer(page, results) {
  log('test', '===== 测试 2: 宽层渲染 =====');

  for (const scenario of SCENARIOS.wide) {
    log('test', `--- ${scenario.label} (${scenario.path}) ---`);

    // 导航到父节点路径
    const parentPath = scenario.path.substring(0, scenario.path.lastIndexOf('/')) || '/';
    await navigateToPath(page, parentPath);

    // 展开节点并测量
    const metrics = await expandAndMeasure(page, scenario.path);

    if (!metrics || metrics.childCount === 0) {
      results.add(`宽层: ${scenario.label}`, '状态', '无数据', '', 'warn');
      log('warn', `  跳过: 无测试数据，请先运行 generate-data.sh`);
      continue;
    }

    results.add(`宽层: ${scenario.label}`, '加载时间', metrics.loadTime, 'ms');
    results.add(`宽层: ${scenario.label}`, '渲染时间', metrics.renderTime, 'ms');
    results.add(`宽层: ${scenario.label}`, '子节点数', metrics.childCount, '个');
    results.add(`宽层: ${scenario.label}`, '内存增长', formatBytes(metrics.memDelta), '');

    // 评估
    if (metrics.loadTime > 10000) {
      results.add(`宽层: ${scenario.label}`, '性能评估', '加载超过 10 秒', '', 'warn');
    } else if (metrics.loadTime > 30000) {
      results.add(`宽层: ${scenario.label}`, '性能评估', '加载超过 30 秒', '', 'error');
    }

    if (metrics.childCount > 5000 && metrics.renderTime > 3000) {
      results.add(`宽层: ${scenario.label}`, '渲染评估', '大量节点渲染缓慢', '', 'warn');
    }

    // 截图
    try {
      await page.screenshot({
        path: join(CONFIG.screenshotDir, `wide-${scenario.label.replace(/\s/g, '-')}.png`),
        fullPage: false,
      });
    } catch (e) {
      log('warn', `  截图失败: ${e.message}`);
    }

    // 折叠节点以释放内存
    const toggle = page.locator('.tree-item__chevron--open').first();
    if (await toggle.count() > 0) {
      await toggle.click();
      await page.waitForTimeout(500);
    }
  }
}

/**
 * 测试 3: 深层展开 - 逐层展开测量
 */
async function testDeepTree(page, results) {
  log('test', '===== 测试 3: 深层展开 =====');

  const { root, maxDepth } = SCENARIOS.deep;
  await navigateToPath(page, root);

  // 先展开根节点
  let currentPath = root;
  const expandResult = await expandAndMeasure(page, currentPath);
  if (!expandResult || expandResult.childCount === 0) {
    results.add('深层展开', '状态', '无数据', '', 'warn');
    log('warn', '  跳过: 无深层测试数据');
    return;
  }

  // 逐层展开
  for (let d = 1; d <= maxDepth; d++) {
    currentPath = `${root}/level-${String(d).padStart(2, '0')}`;
    log('test', `--- 第 ${d}/${maxDepth} 层: ${currentPath} ---`);

    const metrics = await expandAndMeasure(page, currentPath);

    if (!metrics || metrics.childCount === 0) {
      results.add(`深层: 第${d}层`, '状态', '无子节点', '', 'info');
      break;
    }

    results.add(`深层: 第${d}层`, '加载时间', metrics.loadTime, 'ms', metrics.loadTime > 2000 ? 'warn' : 'ok');
    results.add(`深层: 第${d}层`, '子节点数', metrics.childCount, '个');
  }

  // 截图深度树
  try {
    await page.screenshot({
      path: join(CONFIG.screenshotDir, 'deep-tree.png'),
      fullPage: false,
    });
  } catch (e) { /* ignore */ }
}

/**
 * 测试 4: 内存压力测试
 */
async function testMemoryPressure(page, results) {
  log('test', '===== 测试 4: 内存压力 =====');

  const getMem = () => page.evaluate(() => ({
    jsHeapSize: performance.memory?.usedJSHeapSize || 0,
    jsHeapLimit: performance.memory?.jsHeapSizeLimit || 0,
    totalHeap: performance.memory?.totalJSHeapSize || 0,
  }));

  const memBefore = await getMem();
  results.add('内存压力', '测试前 JS 堆', formatBytes(memBefore.jsHeapSize), '');

  // 依次展开多个宽层节点
  let totalExpanded = 0;
  for (const scenario of SCENARIOS.wide) {
    if (scenario.skipIfSlow && totalExpanded > 0) {
      log('info', `  跳过 ${scenario.label} (已展开足够数据)`);
      continue;
    }

    await navigateToPage(page, scenario.path.substring(0, scenario.path.lastIndexOf('/')) || '/');
    const metrics = await expandAndMeasure(page, scenario.path);

    if (metrics && metrics.childCount > 0) {
      totalExpanded += metrics.childCount;
    }

    // 如果已展开超过 5000 节点，检查内存
    if (totalExpanded > 5000) {
      const memCurrent = await getMem();
      log('info', `  当前内存: ${formatBytes(memCurrent.jsHeapSize)} (已展开 ${totalExpanded} 节点)`);
    }
  }

  const memAfter = await getMem();
  results.add('内存压力', '测试后 JS 堆', formatBytes(memAfter.jsHeapSize), '');

  // 内存增长评估
  const memGrowth = memAfter.jsHeapSize - memBefore.jsHeapSize;
  results.add('内存压力', '内存增长', formatBytes(memGrowth), '');

  if (memGrowth > 500 * 1024 * 1024) {
    results.add('内存压力', '内存评估', '内存增长 >500MB，需优化', '', 'error');
  } else if (memGrowth > 200 * 1024 * 1024) {
    results.add('内存压力', '内存评估', '内存增长 >200MB', '', 'warn');
  }

  // 检查页面是否还活着
  const isAlive = await page.evaluate(() => document.querySelector('.tree-item') !== null);
  results.add('内存压力', '页面状态', isAlive ? '正常' : '卡死/崩溃', '', isAlive ? 'ok' : 'error');
}

/**
 * 测试 5: 滚动性能
 */
async function testScrollPerformance(page, results) {
  log('test', '===== 测试 5: 滚动性能 =====');

  // 先尝试展开一个有足够节点的路径
  const testPath = '/perf-test/wide-1k';
  const parentPath = testPath.substring(0, testPath.lastIndexOf('/')) || '/';

  await navigateToPage(page, parentPath);

  // 检查数据是否存在
  const nodeExists = await page.locator(`.tree-item__name[title="${testPath}"]`).count();
  if (nodeExists === 0) {
    results.add('滚动性能', '状态', '无测试数据', '', 'warn');
    return;
  }

  const metrics = await expandAndMeasure(page, testPath);
  if (!metrics || metrics.childCount === 0) {
    results.add('滚动性能', '状态', '无子节点', '', 'warn');
    return;
  }

  // 获取树内容区域
  const treeContent = page.locator('.tree-panel__content');

  // 测量滚动 5 次的时间
  const scrollStart = Date.now();
  for (let i = 0; i < 5; i++) {
    await treeContent.evaluate(el => {
      el.scrollTop += 200;
    });
    await page.waitForTimeout(16); // 等待一帧 (~60fps)
  }
  const scrollTime = Date.now() - scrollStart;

  results.add('滚动性能', '5次滚动耗时', scrollTime, 'ms');
  results.add('滚动性能', '单次滚动平均', (scrollTime / 5).toFixed(0), 'ms');

  if (scrollTime / 5 > 100) {
    results.add('滚动性能', '性能评估', '滚动卡顿 (>100ms/次)', '', 'error');
  } else if (scrollTime / 5 > 33) {
    results.add('滚动性能', '性能评估', '滚动略慢 (>33ms/次)', '', 'warn');
  }
}

// ============================================================
// 主流程
// ============================================================

async function main() {
  console.log(`${BOLD}========================================`);
  console.log(`  ZK Console 前端性能测试`);
  console.log(`  目标: ${CONFIG.baseUrl}`);
  console.log(`  ZK:   ${CONFIG.zkAddr}`);
  console.log(`========================================${NC}\n`);

  // 创建输出目录
  mkdirSync(CONFIG.outputDir, { recursive: true });
  mkdirSync(CONFIG.screenshotDir, { recursive: true });

  const results = new TestResults();

  // 启动浏览器
  log('info', '启动 Chromium...');
  const browser = await chromium.launch({
    headless: true,
    args: ['--no-sandbox', '--disable-setuid-sandbox', '--enable-precise-memory-info'],
  });

  const context = await browser.newContext({
    viewport: { width: 1920, height: 1080 },
    deviceScaleFactor: 1,
  });

  const page = await context.newPage();

  // 监听页面错误
  page.on('pageerror', err => {
    log('error', `页面 JS 错误: ${err.message}`);
    results.add('错误监控', 'JS 错误', err.message.substring(0, 80), '', 'error');
  });

  page.on('console', msg => {
    if (msg.type() === 'error') {
      log('warn', `控制台错误: ${msg.text().substring(0, 100)}`);
    }
  });

  try {
    // 测试 1: 页面加载
    await testPageLoad(page, results);

    // 连接 ZK
    await connectZK(page);

    // 检查是否有测试数据
    const hasTestData = await page.locator('.tree-item').count() > 0;
    if (!hasTestData) {
      log('warn', '未检测到 /perf-test 测试数据，测试可能不完整');
      log('warn', '请先运行: bash testData/generate-data.sh small');
      results.add('数据检查', '/perf-test 存在', '否 - 部分测试将跳过', '', 'warn');
    }

    // 测试 2: 宽层渲染
    await testWideLayer(page, results);

    // 测试 3: 深层展开
    await testDeepTree(page, results);

    // 测试 4: 内存压力
    await testMemoryPressure(page, results);

    // 测试 5: 滚动性能
    await testScrollPerformance(page, results);

  } catch (err) {
    log('error', `测试异常: ${err.message}`);
    console.error(err);
  } finally {
    // 最终截图
    try {
      await page.screenshot({
        path: join(CONFIG.screenshotDir, 'final-state.png'),
        fullPage: true,
      });
    } catch (e) { /* ignore */ }

    await browser.close();
  }

  // 输出结果
  results.summary();

  // 保存 JSON 结果
  const resultFile = join(CONFIG.outputDir, `frontend-test-${Date.now()}.json`);
  writeFileSync(resultFile, JSON.stringify(results.results, null, 2));
  log('info', `详细结果已保存: ${resultFile}`);
  log('info', `截图已保存: ${CONFIG.screenshotDir}/`);
}

main().catch(err => {
  console.error('测试脚本异常:', err);
  process.exit(1);
});
