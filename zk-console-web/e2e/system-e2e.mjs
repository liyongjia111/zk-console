import { chromium } from 'playwright';
import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';

const APP_URL = process.env.APP_URL || 'http://127.0.0.1:3000';
const ZK_HOST = process.env.ZK_HOST || '127.0.0.1';
const ZK_PORT = Number(process.env.ZK_PORT || '2181');
const ARTIFACT_DIR = process.env.E2E_ARTIFACT_DIR || join(process.cwd(), 'test-results', 'e2e');

function assert(condition, message) {
  if (!condition) {
    throw new Error(message);
  }
}

async function launchBrowser() {
  const commonOptions = {
    headless: true,
    args: ['--no-sandbox', '--disable-setuid-sandbox'],
  };
  if (process.env.PLAYWRIGHT_EXECUTABLE_PATH) {
    return chromium.launch({
      ...commonOptions,
      executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH,
    });
  }
  if (process.env.PLAYWRIGHT_CHANNEL) {
    return chromium.launch({
      ...commonOptions,
      channel: process.env.PLAYWRIGHT_CHANNEL,
    });
  }
  try {
    return await chromium.launch(commonOptions);
  } catch (error) {
    if (!String(error).includes('Executable doesn')) {
      throw error;
    }
    console.log('[INFO] 未发现 Playwright Chromium，改用系统 Chrome');
    return chromium.launch({ ...commonOptions, channel: 'chrome' });
  }
}

async function apiRequest(page, method, path, body) {
  const response = await page.request.fetch(new URL(path, APP_URL).toString(), {
    method,
    data: body,
    headers: body ? { 'Content-Type': 'application/json' } : undefined,
  });
  const text = await response.text();
  assert(response.ok(), `${method} ${path} 返回 HTTP ${response.status()}: ${text}`);
  const result = JSON.parse(text);
  assert(result.success === true, `${method} ${path} 执行失败: ${text}`);
  return result;
}

async function createNode(page, connectionId, parentPath, name, data = '') {
  const query = new URLSearchParams({ parentPath });
  return apiRequest(
    page,
    'POST',
    `/api/connections/${connectionId}/nodes?${query}`,
    { name, data, mode: 'PERSISTENT' },
  );
}

async function createNodesInBatches(page, connectionId, parentPath, names) {
  const batchSize = 20;
  for (let offset = 0; offset < names.length; offset += batchSize) {
    const batch = names.slice(offset, offset + batchSize);
    await Promise.all(batch.map((name) => createNode(
      page,
      connectionId,
      parentPath,
      name,
      `data-${name}`,
    )));
  }
}

function connectionResponse(response) {
  return response.request().method() === 'POST'
    && response.url().includes('/api/connections')
    && !response.url().includes('/nodes');
}

async function connectByUi(page) {
  await page.locator('.conn-bar__add-btn').click();
  const dialog = page.locator('.conn-dialog');
  await dialog.waitFor({ state: 'visible' });
  const inputs = dialog.locator('.conn-dialog__body .form-input');
  await inputs.nth(0).fill(`${ZK_HOST}:${ZK_PORT}`);
  await inputs.nth(1).fill('系统端到端测试');

  const responsePromise = page.waitForResponse(connectionResponse);
  await dialog.locator('.conn-dialog__footer .btn--primary').click();
  const response = await responsePromise;
  const body = await response.json();
  assert(response.ok() && body.success, `通过页面连接 ZooKeeper 失败: ${JSON.stringify(body)}`);
  await dialog.waitFor({ state: 'hidden' });
  return body.data.connectionId;
}

async function reconnectByUi(page, previousConnectionId) {
  const disconnectPromise = page.waitForResponse(
    (response) => response.request().method() === 'DELETE'
      && response.url().includes(`/api/connections/${previousConnectionId}`),
  );
  const responsePromise = page.waitForResponse(connectionResponse);
  await page.locator('.tree-panel__recent-btn[data-tooltip="刷新连接"]').click();
  const disconnectResponse = await disconnectPromise;
  assert(disconnectResponse.ok(), '重连前未成功释放旧连接');
  const response = await responsePromise;
  const body = await response.json();
  assert(response.ok() && body.success, `通过页面重连 ZooKeeper 失败: ${JSON.stringify(body)}`);
  const activeConnections = await apiRequest(page, 'GET', '/api/connections');
  assert(
    activeConnections.data.length === 1
      && activeConnections.data[0].connectionId === body.data.connectionId,
    `重连后存在遗留连接: ${JSON.stringify(activeConnections.data)}`,
  );
  return body.data.connectionId;
}

function nodeName(page, path) {
  return page.locator(`.tree-item__name[title="${path}"]`).first();
}

async function expandNode(page, path) {
  const name = nodeName(page, path);
  await name.waitFor({ state: 'visible' });
  const row = name.locator('xpath=..');
  if (await row.locator('.tree-item__chevron--open').count() === 0) {
    await row.locator('.tree-item__toggle').click();
  }
  return row;
}

async function searchAndSelect(page, query) {
  const input = page.locator('.tree-panel__search-input');
  await input.fill(query);
  const result = page.locator('.tree-panel__search-item').filter({
    has: page.locator('.tree-panel__search-name', { hasText: query }),
  }).first();
  await result.waitFor({ state: 'visible', timeout: 10000 });
  await result.click();
}

async function verifyNoVirtualRowOverlap(page) {
  const rows = page.locator(
    '.tree-item__virtual-container > .tree-item__virtual-inner > .tree-item__virtual-row',
  );
  const boxes = [];
  for (let index = 0; index < await rows.count(); index += 1) {
    const box = await rows.nth(index).boundingBox();
    if (box) boxes.push(box);
  }
  boxes.sort((left, right) => left.y - right.y);
  for (let index = 1; index < boxes.length; index += 1) {
    const previousBottom = boxes[index - 1].y + boxes[index - 1].height;
    assert(
      previousBottom <= boxes[index].y + 1,
      `虚拟列表第 ${index} 行发生重叠: ${previousBottom} > ${boxes[index].y}`,
    );
  }
}

async function main() {
  await mkdir(ARTIFACT_DIR, { recursive: true });
  const browser = await launchBrowser();
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  const pageErrors = [];
  page.on('pageerror', (error) => pageErrors.push(error.message));

  try {
    await page.goto(APP_URL, { waitUntil: 'networkidle' });
    await page.locator('.conn-bar').waitFor({ state: 'visible' });
    let connectionId = await connectByUi(page);

    await createNode(page, connectionId, '/', 'e2e-root', 'root');
    const directChildren = [
      'alpha',
      'b',
      'B',
      'binary',
      'Bravo',
      'group',
      ...Array.from({ length: 199 }, (_, index) => `node-${String(index).padStart(3, '0')}`),
    ];
    await createNodesInBatches(page, connectionId, '/e2e-root', directChildren);
    await createNode(page, connectionId, '/e2e-root/group', 'nested-child', 'nested');
    await apiRequest(
      page,
      'PUT',
      `/api/connections/${connectionId}/nodes/data?${new URLSearchParams({ path: '/e2e-root/binary' })}`,
      { data: 'AP8B', format: 'base64' },
    );

    connectionId = await reconnectByUi(page, connectionId);
    const rootName = nodeName(page, '/e2e-root');
    await rootName.waitFor({ state: 'visible', timeout: 15000 });
    const rootRow = await expandNode(page, '/e2e-root');
    await rootRow.locator('.tree-item__count').waitFor({ state: 'visible' });
    assert(
      (await rootRow.locator('.tree-item__count').textContent()).trim() === '205',
      '宽层节点总数不是 205',
    );

    const visibleNames = await page.locator(
      '.tree-item__virtual-container > .tree-item__virtual-inner '
      + '> .tree-item__virtual-row > .tree-item-wrapper > .tree-item > .tree-item__name',
    ).allTextContents();
    const lowerIndex = visibleNames.indexOf('b');
    assert(lowerIndex >= 0 && visibleNames[lowerIndex + 1] === 'B', '节点排序未保持 b、B 相邻且小写在前');

    const paginatedLocateRequests = [];
    const metadataLocateRequests = [];
    const trackLocateRequests = (request) => {
      if (request.method() !== 'GET') return;
      const url = new URL(request.url());
      if (url.pathname.endsWith('/nodes/metadata')) {
        metadataLocateRequests.push(url.toString());
      } else if (url.pathname.endsWith('/nodes') && url.searchParams.has('after')) {
        paginatedLocateRequests.push(url.toString());
      }
    };
    page.on('request', trackLocateRequests);
    const metadataResponsePromise = page.waitForResponse(
      (response) => response.request().method() === 'GET'
        && response.url().includes('/nodes/metadata'),
      { timeout: 10000 },
    );
    await searchAndSelect(page, 'node-198');
    await page.locator('.detail-panel__node-path code').filter({ hasText: '/e2e-root/node-198' })
      .waitFor({ state: 'visible' });
    const metadataResponse = await metadataResponsePromise;
    assert(metadataResponse.ok(), '单节点元数据接口返回失败');
    await page.waitForTimeout(200);
    page.off('request', trackLocateRequests);
    assert(metadataLocateRequests.length > 0, '搜索定位未使用单节点元数据接口');
    assert(
      paginatedLocateRequests.length === 0,
      `搜索定位仍逐页扫描兄弟节点: ${paginatedLocateRequests.join(', ')}`,
    );

    const virtualContainer = page.locator('.tree-item__virtual-container').first();
    await virtualContainer.evaluate((element) => {
      element.scrollTop = 0;
    });
    await nodeName(page, '/e2e-root/binary').waitFor({ state: 'visible' });
    await nodeName(page, '/e2e-root/binary').click();
    await page.locator('.detail-panel__format').filter({ hasText: 'base64' })
      .waitFor({ state: 'visible' });
    assert(
      (await page.locator('.detail-panel__readonly-data code').textContent()).trim() === 'AP8B',
      '二进制节点未按 Base64 正确展示',
    );

    const groupRow = await expandNode(page, '/e2e-root/group');
    await groupRow.locator('xpath=..').locator('.tree-item__name[title="/e2e-root/group/nested-child"]')
      .waitFor({ state: 'visible' });
    await page.waitForTimeout(200);
    await verifyNoVirtualRowOverlap(page);

    const nextPagePromise = page.waitForResponse(
      (response) => response.url().includes('/nodes?')
        && response.url().includes('after=')
        && response.request().method() === 'GET',
      { timeout: 10000 },
    );
    await virtualContainer.evaluate((element) => {
      element.scrollTop = element.scrollHeight;
    });
    await nextPagePromise;
    await virtualContainer.evaluate((element) => {
      element.scrollTop = element.scrollHeight;
    });
    await nodeName(page, '/e2e-root/node-198').waitFor({ state: 'visible', timeout: 10000 });

    await rootName.click();
    await page.locator('.detail-panel__node-path code').filter({ hasText: '/e2e-root' })
      .waitFor({ state: 'visible' });
    await page.locator('.detail-panel__action-btn[data-tooltip="新建子节点"]').click();
    const createForm = page.locator('.create-form');
    await createForm.locator('input:not([disabled])').fill('ui-crud');
    await createForm.locator('textarea').fill('created-via-ui');
    const createResponse = page.waitForResponse(
      (response) => response.request().method() === 'POST' && response.url().includes('/nodes?'),
    );
    await createForm.locator('.btn--primary').click();
    assert((await createResponse).ok(), '通过页面创建节点失败');

    await searchAndSelect(page, 'ui-crud');
    await page.locator('.detail-panel__readonly-data code').filter({ hasText: 'created-via-ui' })
      .waitFor({ state: 'visible' });
    await page.locator('.detail-panel__action-btn[data-tooltip="编辑"]').click();
    const editor = page.locator('.cm-content');
    await editor.waitFor({ state: 'visible' });
    await editor.fill('updated-via-ui');
    const updateResponse = page.waitForResponse(
      (response) => response.request().method() === 'PUT' && response.url().includes('/nodes/data?'),
    );
    await page.locator('.detail-panel__editor-footer .btn--primary').click();
    assert((await updateResponse).ok(), '通过页面更新节点失败');
    await page.locator('.detail-panel__readonly-data code').filter({ hasText: 'updated-via-ui' })
      .waitFor({ state: 'visible' });

    await page.locator('.detail-panel__action-btn[data-tooltip="删除节点"]').click();
    const deleteResponse = page.waitForResponse(
      (response) => response.request().method() === 'DELETE' && response.url().includes('/nodes?'),
    );
    await page.locator('.confirm-dialog .btn--danger').click();
    assert((await deleteResponse).ok(), '通过页面删除节点失败');

    const children = await apiRequest(
      page,
      'GET',
      `/api/connections/${connectionId}/nodes?${new URLSearchParams({
        path: '/e2e-root',
        limit: '500',
      })}`,
    );
    assert(
      !children.data.nodes.some((node) => node.name === 'ui-crud'),
      '页面删除后节点仍然存在',
    );
    assert(pageErrors.length === 0, `页面出现 JavaScript 错误: ${pageErrors.join('; ')}`);

    console.log('[PASS] 系统端到端测试通过：连接、排序、分页、搜索、Base64、CRUD、虚拟列表均正常');
  } catch (error) {
    await page.screenshot({ path: join(ARTIFACT_DIR, 'failure.png'), fullPage: true }).catch(() => {});
    await writeFile(
      join(ARTIFACT_DIR, 'failure.txt'),
      `${error.stack || error}\n页面错误:\n${pageErrors.join('\n')}\n`,
      'utf8',
    );
    throw error;
  } finally {
    await browser.close();
  }
}

main().catch((error) => {
  console.error('[FAIL] 系统端到端测试失败');
  console.error(error);
  process.exit(1);
});
