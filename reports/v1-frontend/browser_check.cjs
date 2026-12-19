'use strict';
/* V1 前端展示验证：真实 Chrome headless + CDP，覆盖 /elder/ 与 /family/ 关键界面。 */
const fs = require('fs');
const path = require('path');

const OUT = process.argv[2] || 'D:\\old_omi\\reports\\v1-frontend';
const APP = process.argv[3] || 'http://127.0.0.1:8899';
const CDP = process.argv[4] || 'http://127.0.0.1:9333';
const ELDER_TOKEN = process.argv[5] || 'elder-demo-token';
const FAMILY_TOKEN = process.argv[6] || 'family-demo-token';
const SHOTS = path.join(OUT, 'screenshots');
fs.mkdirSync(SHOTS, { recursive: true });

const results = [];
function record(name, ok, detail) {
  results.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'} | ${name} | ${detail}`);
}

function sleep(ms) { return new Promise(r => setTimeout(r, ms)); }

class CDPClient {
  constructor(wsUrl) {
    this.wsUrl = wsUrl;
    this.nextId = 1;
    this.pending = new Map();
    this.events = [];
    this.ws = null;
  }
  connect() {
    return new Promise((resolve, reject) => {
      const ws = new WebSocket(this.wsUrl);
      this.ws = ws;
      const timer = setTimeout(() => reject(new Error('ws connect timeout')), 10000);
      ws.addEventListener('open', () => { clearTimeout(timer); resolve(); });
      ws.addEventListener('error', (e) => { clearTimeout(timer); reject(new Error('ws error ' + (e.message || ''))); });
      ws.addEventListener('message', (ev) => {
        let msg;
        try { msg = JSON.parse(ev.data); } catch { return; }
        if (msg.id && this.pending.has(msg.id)) {
          const p = this.pending.get(msg.id);
          this.pending.delete(msg.id);
          if (msg.error) p.reject(new Error(msg.error.message || JSON.stringify(msg.error)));
          else p.resolve(msg.result);
        } else if (msg.method) {
          this.events.push(msg);
        }
      });
    });
  }
  send(method, params = {}) {
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.ws.send(JSON.stringify({ id, method, params }));
    });
  }
  async evaluate(expression) {
    const r = await this.send('Runtime.evaluate', {
      expression,
      awaitPromise: true,
      returnByValue: true,
      userGesture: true,
    });
    if (r.exceptionDetails) {
      const d = r.exceptionDetails;
      throw new Error('Evaluation failed: ' + (d.exception && d.exception.description ? d.exception.description : d.text));
    }
    return r.result ? r.result.value : undefined;
  }
  async waitFor(expression, timeout = 12000, label = expression) {
    const start = Date.now();
    let last;
    while (Date.now() - start < timeout) {
      try {
        last = await this.evaluate(expression);
        if (last) return last;
      } catch (e) { last = e.message; }
      await sleep(150);
    }
    throw new Error(`waitFor timeout (${last}): ${label}`);
  }
  async screenshot(file, fullPage = true) {
    let params = { format: 'png', captureBeyondViewport: fullPage };
    if (fullPage) {
      const metrics = await this.send('Page.getLayoutMetrics');
      const size = metrics.cssContentSize || metrics.contentSize;
      params.clip = {
        x: 0,
        y: 0,
        width: Math.max(1, Math.ceil(size.width)),
        height: Math.max(1, Math.ceil(size.height)),
        scale: 1,
      };
    }
    const r = await this.send('Page.captureScreenshot', params);
    fs.writeFileSync(file, Buffer.from(r.data, 'base64'));
    return file;
  }
}

async function openTarget(url) {
  const r = await fetch(`${CDP}/json/new?${encodeURIComponent(url)}`, { method: 'PUT' });
  if (!r.ok) throw new Error('new target failed: ' + r.status + ' ' + (await r.text()));
  const info = await r.json();
  const client = new CDPClient(info.webSocketDebuggerUrl);
  await client.connect();
  await client.send('Page.enable');
  await client.send('Runtime.enable');
  await client.send('Log.enable');
  await client.send('Emulation.setDeviceMetricsOverride', {
    width: 1280, height: 1000, deviceScaleFactor: 1, mobile: false,
  });
  return { client, info };
}

function jsErrors(client) {
  const out = [];
  for (const ev of client.events) {
    if (ev.method === 'Runtime.exceptionThrown') {
      const d = ev.params.exceptionDetails || {};
      out.push('exception: ' + (d.exception && d.exception.description ? d.exception.description : d.text));
    } else if (ev.method === 'Log.entryAdded') {
      const e = ev.params.entry || {};
      if (e.level === 'error') out.push('log: ' + e.text);
    } else if (ev.method === 'Runtime.consoleAPICalled' && ev.params.type === 'error') {
      const args = (ev.params.args || []).map(a => a.value !== undefined ? String(a.value) : (a.description || a.type));
      out.push('console.error: ' + args.join(' '));
    }
  }
  return out;
}

async function main() {
  const elder = await openTarget(`${APP}/elder/`);
  const e = elder.client;

  // 1. 老人端登录页
  await e.waitFor(`document.readyState === 'complete' && !!document.querySelector('#login-form')`, 15000, 'elder login rendered');
  await sleep(300);
  await e.screenshot(path.join(SHOTS, '01-elder-login.png'));
  record('老人端登录页渲染', true, '截图 01-elder-login.png');

  // 2. 输入令牌连接
  await e.evaluate(`(() => {
    const input = document.querySelector('#token-input');
    input.value = ${JSON.stringify(ELDER_TOKEN)};
    input.dispatchEvent(new Event('input', { bubbles: true }));
    document.querySelector('#connect-btn').click();
    return true;
  })()`);
  await e.waitFor(`!document.querySelector('#panel').hidden && document.querySelector('#settings-meta').textContent.includes('设置版本：0')`, 12000, 'elder connected');
  await sleep(300);
  await e.screenshot(path.join(SHOTS, '02-elder-connected-default-off.png'));
  const defaultState = await e.evaluate(`({
    analysis: document.querySelector('#analysis-toggle').checked,
    share: document.querySelector('#share-toggle').checked,
    shareDisabled: document.querySelector('#share-toggle').disabled,
    samplesDisabled: Array.from(document.querySelectorAll('.sample-btn')).every(b => b.disabled),
    mode: document.querySelector('#mode-badge').textContent,
    provider: document.querySelector('#provider').textContent,
    recipient: document.querySelector('#recipient').textContent,
    tokenInUrl: /token|elder-demo|family-demo/i.test(location.href),
    loginFormMethod: document.querySelector('#login-form').getAttribute('method')
  })`);
  record('连接后默认双关/样例禁用', !defaultState.analysis && !defaultState.share && defaultState.shareDisabled && defaultState.samplesDisabled, JSON.stringify(defaultState));
  record('登录令牌不进地址栏/表单防原生GET回退', !defaultState.tokenInUrl && (defaultState.loginFormMethod || '').toLowerCase() === 'post',
    JSON.stringify({ tokenInUrl: defaultState.tokenInUrl, method: defaultState.loginFormMethod, url: await e.evaluate('location.href') }));

  // 3. 开启分析（二次确认）
  await e.evaluate(`document.querySelector('#analysis-toggle').click()`);
  await e.waitFor(`!document.querySelector('#consent-box').hidden`, 5000, 'consent dialog');
  await sleep(200);
  await e.screenshot(path.join(SHOTS, '03-elder-consent-dialog.png'));
  const consentText = await e.evaluate(`document.querySelector('#consent-text').textContent`);
  record('开启分析前二次确认展示', consentText.length > 10, consentText.slice(0, 80));
  await e.evaluate(`document.querySelector('#consent-confirm').click()`);
  await e.waitFor(`document.querySelector('#analysis-toggle').checked && document.querySelector('#settings-meta').textContent.includes('设置版本：1')`, 8000, 'analysis enabled');

  // 4. 开启分享
  await e.waitFor(`!document.querySelector('#share-toggle').disabled`, 5000, 'share toggle enabled');
  await e.evaluate(`document.querySelector('#share-toggle').click()`);
  await e.waitFor(`!document.querySelector('#share-confirm-box').hidden`, 5000, 'share confirm dialog');
  await e.evaluate(`document.querySelector('#change-confirm-btn').click()`);
  await e.waitFor(`document.querySelector('#share-toggle').checked && document.querySelector('#settings-meta').textContent.includes('设置版本：2')`, 8000, 'share enabled');
  await sleep(300);
  await e.screenshot(path.join(SHOTS, '04-elder-analysis-share-on.png'));
  record('开启分析+分享并同步', true, await e.evaluate(`document.querySelector('#save-state').textContent || '已同步'`));

  // 5. 老人端提交混合隐私样例
  await e.evaluate(`(() => {
    const btn = Array.from(document.querySelectorAll('.sample-btn')).find(b => b.getAttribute('aria-label') === '演示输入：灯坏 + 隐私混合');
    btn.click();
    return !!btn;
  })()`);
  await e.waitFor(`document.querySelector('#result-label').textContent === '受理' && document.querySelector('#event-msg').textContent.length > 0`, 10000, 'mixed sample accepted');
  await sleep(300);
  await e.screenshot(path.join(SHOTS, '05-elder-created-result.png'));
  const elderResult = await e.evaluate(`({
    label: document.querySelector('#result-label').textContent,
    msg: document.querySelector('#event-msg').textContent,
    bodyHasRaw: /旧鞋|磨脚|客厅|别告诉/.test(document.body.innerText)
  })`);
  record('老人端混合样例受理且不回显隐私原话', elderResult.label === '受理' && !elderResult.bodyHasRaw, JSON.stringify(elderResult));

  // 6. 子女端页面与提醒展示
  const family = await openTarget(`${APP}/family/`);
  const f = family.client;
  await f.waitFor(`document.readyState === 'complete' && !!document.querySelector('#connect-form')`, 15000, 'family login rendered');
  await sleep(300);
  await f.screenshot(path.join(SHOTS, '06-family-login.png'));
  await f.evaluate(`(() => {
    const input = document.querySelector('#token-input');
    input.value = ${JSON.stringify(FAMILY_TOKEN)};
    input.dispatchEvent(new Event('input', { bubbles: true }));
    document.querySelector('#connect-button').click();
    return true;
  })()`);
  await f.waitFor(`!document.querySelector('#family-panel').hidden && document.querySelectorAll('#inbox-list .card').length === 1`, 10000, 'family reminder card');
  await sleep(400);
  await f.screenshot(path.join(SHOTS, '07-family-reminder.png'));
  const familyCard = await f.evaluate(`({
    summary: document.querySelector('#inbox-list .card-summary').textContent,
    status: document.querySelector('#inbox-list .status-badge').textContent,
    time: document.querySelector('#inbox-list .card-time').textContent,
    bodyHasRaw: /旧鞋|磨脚|客厅|别告诉|鞋|身体/.test(document.body.innerText),
    mode: document.querySelector('#mode-badge').textContent,
    tokenInUrl: /token|elder-demo|family-demo/i.test(location.href),
    formMethod: document.querySelector('#connect-form').getAttribute('method')
  })`);
  record('子女端展示固定摘要且无隐私原话/令牌不进地址栏', familyCard.summary === '家里可能需要修灯，方便时联系确认。' && familyCard.status === '待处理' && !familyCard.bodyHasRaw && !familyCard.tokenInUrl && (familyCard.formMethod || '').toLowerCase() === 'post', JSON.stringify(familyCard));

  // 7. 子女端点已跟进
  await f.evaluate(`document.querySelector('#inbox-list .follow-button').click()`);
  await f.waitFor(`document.querySelector('#inbox-list .status-badge').textContent === '已跟进' && document.querySelector('#inbox-list .follow-button').disabled`, 8000, 'family followed up');
  await sleep(300);
  await f.screenshot(path.join(SHOTS, '08-family-followed-up.png'));
  record('子女端“已跟进”原地更新且按钮禁用', true, '状态=已跟进，按钮 disabled');

  // 8. 老人端灯已修好 → 子女端恢复空态
  await e.evaluate(`(() => {
    const btn = Array.from(document.querySelectorAll('.sample-btn')).find(b => b.getAttribute('aria-label') === '演示输入：灯已修好');
    btn.click();
    return !!btn;
  })()`);
  await e.waitFor(`document.querySelector('#event-msg').textContent.includes('已') && document.querySelector('#event-msg').textContent.includes('修好')`, 10000, 'elder resolved result');
  await sleep(300);
  await e.screenshot(path.join(SHOTS, '09-elder-resolved-result.png'));
  await f.waitFor(`document.querySelectorAll('#inbox-list .card').length === 0 && !!document.querySelector('#empty-state') && document.querySelector('#empty-state').textContent === '暂无需要处理的事'`, 12000, 'family empty state');
  await sleep(250);
  await f.screenshot(path.join(SHOTS, '10-family-empty.png'));
  record('修好后子女端移除卡片并显示固定空态', true, '空态=暂无需要处理的事');

  // 9. 老人端明确不要分享 → 子女端保持空态
  await e.evaluate(`(() => {
    const btn = Array.from(document.querySelectorAll('.sample-btn')).find(b => b.getAttribute('aria-label') === '演示输入：明确不要分享');
    btn.click();
    return !!btn;
  })()`);
  await e.waitFor(`document.querySelector('#result-label').textContent === '受理' && /未向|不.*分享|撤回/.test(document.querySelector('#event-msg').textContent)`, 10000, 'elder revoked result');
  await sleep(400);
  await e.screenshot(path.join(SHOTS, '11-elder-revoked-result.png'));
  await sleep(2400);
  const familyEmptyAfterDeny = await f.evaluate(`document.querySelectorAll('#inbox-list .card').length === 0 && document.querySelector('#empty-state') && document.querySelector('#empty-state').textContent === '暂无需要处理的事'`);
  record('老人明确不要分享后子女端仍为空', !!familyEmptyAfterDeny, 'inbox 卡片数=0');

  // 10. 移动端 390px 视口与无横向溢出
  await e.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true });
  await sleep(500);
  const elderMobile = await e.evaluate(`({ overflow: document.documentElement.scrollWidth - window.innerWidth, width: window.innerWidth, scrollWidth: document.documentElement.scrollWidth })`);
  await e.screenshot(path.join(SHOTS, '12-elder-mobile-390.png'));
  record('老人端 390px 视口无横向溢出', elderMobile.overflow <= 1, JSON.stringify(elderMobile));

  await f.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true });
  await sleep(500);
  const familyMobile = await f.evaluate(`({ overflow: document.documentElement.scrollWidth - window.innerWidth, width: window.innerWidth, scrollWidth: document.documentElement.scrollWidth })`);
  await f.screenshot(path.join(SHOTS, '13-family-mobile-390.png'));
  record('子女端 390px 视口无横向溢出', familyMobile.overflow <= 1, JSON.stringify(familyMobile));

  // 11. 控制台/页面异常
  const errsE = jsErrors(e);
  const errsF = jsErrors(f);
  record('页面无 JS 异常/console.error', errsE.length === 0 && errsF.length === 0,
    JSON.stringify({ elder: errsE, family: errsF }));

  const failed = results.filter(r => !r.ok);
  const summary = {
    app: APP,
    browser: 'Chrome 159.0.8154.108 headless (CDP)',
    mode: 'fixture',
    passed: results.length - failed.length,
    failed: failed.length,
    total: results.length,
    results,
    screenshots: fs.readdirSync(SHOTS).sort(),
  };
  fs.writeFileSync(path.join(OUT, 'browser-check-result.json'), JSON.stringify(summary, null, 2), 'utf8');
  console.log(`\n合计：${summary.passed}/${summary.total} 通过，${summary.failed} 失败`);
  process.exit(failed.length ? 1 : 0);
}

main().catch((err) => {
  console.error('BROWSER_CHECK_ERROR', err && err.stack ? err.stack : String(err));
  process.exit(2);
});
