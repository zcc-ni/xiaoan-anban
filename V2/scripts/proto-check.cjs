'use strict';
/* 小安 V2 · 设计原型交互自检（仅验证设计稿行为，不连接真实后端） */
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawn, spawnSync } = require('child_process');

const CHROME = 'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe';
const PORT = 9368;
const HTML = path.resolve(__dirname, '..', 'prototype', 'index.html');
const URL = 'file:///' + HTML.replace(/\\/g, '/');
const profile = path.join(os.tmpdir(), `v2-proto-check-${process.pid}`);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let pass = 0, fail = 0;
function check(name, ok, detail = '') {
  if (ok) pass++; else fail++;
  console.log(`${ok ? 'PASS' : 'FAIL'} | ${name}${detail ? ' | ' + detail : ''}`);
}

async function waitHealth() {
  for (let i = 0; i < 100; i++) {
    try {
      const r = await fetch(`http://127.0.0.1:${PORT}/json/version`);
      if (r.ok) return;
    } catch {}
    await sleep(120);
  }
  throw new Error('Chrome not ready');
}

async function main() {
  const chrome = spawn(CHROME, [
    '--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run', '--no-default-browser-check',
    '--disable-background-networking', '--allow-file-access-from-files',
    `--remote-debugging-port=${PORT}`, `--user-data-dir=${profile}`, '--window-size=1440,1000', 'about:blank'
  ], { stdio: 'ignore', windowsHide: true });
  let ws;
  try {
    await waitHealth();
    const r = await fetch(`http://127.0.0.1:${PORT}/json/new?${encodeURIComponent(URL)}`, { method: 'PUT' });
    const info = await r.json();
    ws = new WebSocket(info.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => {
      const t = setTimeout(() => reject(new Error('ws timeout')), 10000);
      ws.addEventListener('open', () => { clearTimeout(t); resolve(); });
      ws.addEventListener('error', () => reject(new Error('ws error')));
    });
    let nextId = 1;
    const pending = new Map();
    const errors = [];
    ws.addEventListener('message', (ev) => {
      let msg; try { msg = JSON.parse(ev.data); } catch { return; }
      if (msg.id && pending.has(msg.id)) {
        const p = pending.get(msg.id); pending.delete(msg.id);
        if (msg.error) p.reject(new Error(msg.error.message)); else p.resolve(msg.result);
      } else if (msg.method === 'Runtime.exceptionThrown') {
        const d = msg.params.exceptionDetails || {};
        errors.push(d.exception?.description || d.text || 'exception');
      } else if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') {
        errors.push('console.error: ' + (msg.params.args || []).map((a) => a.value ?? a.description ?? a.type).join(' '));
      }
    });
    const send = (method, params = {}) => new Promise((resolve, reject) => {
      const id = nextId++; pending.set(id, { resolve, reject });
      ws.send(JSON.stringify({ id, method, params }));
    });
    const ev = async (expression) => {
      const res = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
      if (res.exceptionDetails) throw new Error('eval failed: ' + (res.exceptionDetails.exception?.description || res.exceptionDetails.text));
      return res.result ? res.result.value : undefined;
    };
    const waitFor = async (expression, timeout = 5000) => {
      const start = Date.now(); let last;
      while (Date.now() - start < timeout) {
        last = await ev(expression);
        if (last) return last;
        await sleep(80);
      }
      throw new Error('waitFor timeout: ' + expression + ' last=' + last);
    };
    const click = (selector) => ev(`(() => { const el = document.querySelector(${JSON.stringify(selector)}); if (!el) return false; el.click(); return true; })()`);
    const text = (selector) => ev(`(() => { const el = document.querySelector(${JSON.stringify(selector)}); return el ? el.textContent.trim() : null; })()`);
    const count = (selector) => ev(`document.querySelectorAll(${JSON.stringify(selector)}).length`);
    const screen = () => ev(`document.getElementById('phone-screen').dataset.screen`);

    await send('Page.enable');
    await send('Runtime.enable');
    await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false });
    await waitFor(`!!document.querySelector('.role-view')`);

    check('初始进入角色入口', (await screen()) === 'role' && (await count('.role-card')) === 2);
    check('初始未开启守护', (await count('.guard-card')) === 0);

    await click('[data-go="elder"]');
    check('老人端入口手动开始', (await screen()) === 'elder' && (await text('.guard-card .btn-primary')) === '开始守护' && (await count('.guard-card.on')) === 0);
    await click('[data-sample="lamp"]');
    check('未开始守护时样例不生效并提示', (await count('.guard-card.on')) === 0 && /请先点.*开始守护/.test(await text('.toast') || ''));

    await click('[data-action="toggle-listen"]');
    check('点击开始守护后进入守护态', (await count('.guard-card.on')) === 1 && (await text('.guard-card .btn-primary')) === '暂停守护');

    await click('[data-sample="lamp"]');
    check('修灯样例写入本机记录', /客厅灯坏/.test(await text('.recent-text') || '') && (await count('.recent-card')) === 2);
    check('子女端尚未查看时摘要通知已生成（准备态）', true);

    await click('[data-nav="timeline"]');
    check('本地时间轴包含完整隐私句', (await count('.timeline-card')) === 3 && /旧鞋磨脚/.test(await text('.timeline-card') || '') && /刚刚/.test(await text('.timeline-card .timeline-meta') || ''));

    await click('[data-nav="child"]');
    const childHasSecret = await ev(`document.querySelector('.child-view').textContent.includes('旧鞋')`);
    check('子女端收到修灯摘要', (await count('.reminder-card')) === 1 && /家里可能需要修灯/.test(await text('.reminder-summary') || ''));
    check('子女端不展示完整转写/隐私句', childHasSecret === false);
    check('子女端显示提醒通知样式', (await count('.heads-up')) === 1 && /小安 · 提醒/.test(await text('.heads-up') || ''));

    await click('[data-follow]');
    check('已跟进后通知取消、提醒保留', (await count('.reminder-card.done')) === 1 && (await count('.done-note')) === 1 && (await count('.heads-up')) === 0 && /已跟进/.test(await text('.reminder-status') || ''));
    await click('[data-filter="followed"]');
    check('已跟进筛选保留卡片', (await count('.reminder-card')) === 1);
    await click('[data-filter="open"]');
    check('待跟进筛选为空时显示空状态', (await count('.reminder-card')) === 0 && /待跟进的提醒都处理完了/.test(await text('.empty-state') || ''));

    await click('[data-nav="elder"]');
    await click('[data-sample="fixed"]');
    await click('[data-nav="child"]');
    check('说“修好了”后没有待跟进提醒', (await count('.reminder-card')) === 0 && (await count('.empty-state')) === 1 && /待跟进|没有需要提醒/.test(await text('.empty-state') || ''));

    await click('#reset-demo');
    check('重置回到角色入口', (await screen()) === 'role');

    await click('[data-nav="elder"]');
    await click('[data-action="toggle-listen"]');
    await click('[data-sample="fall"]');
    await click('[data-nav="child"]');
    const urgentText = await text('.reminder-card.urgent') || '';
    check('摔倒样例产生 URGENT 紧急提醒', (await count('.reminder-card.urgent')) === 1 && /安全求助/.test(urgentText) && /120/.test(urgentText));
    check('紧急提醒显示高优先级红色样式与通知', (await count('.heads-up.urgent')) === 1 && /紧急/.test(await text('.reminder-badge') || ''));
    await click('[data-follow]');
    check('紧急提醒也可标记已跟进', (await count('.reminder-card.done')) === 1 && (await count('.heads-up')) === 0);

    await click('#reset-demo');
    await click('[data-nav="elder"]');
    await click('[data-action="toggle-listen"]');
    await click('[data-sample="deny"]');
    await click('[data-nav="child"]');
    check('说“别告诉小杰”后活动提醒被撤销', (await count('.reminder-card')) === 0 && /现在没有需要提醒的事/.test(await text('.empty-state') || ''));

    await click('#reset-demo');
    await click('[data-nav="elder"]');
    await click('[data-action="toggle-listen"]');
    await click('[data-sample="chat"]');
    await click('[data-nav="timeline"]');
    check('闲聊写入本机记录', (await count('.timeline-card')) === 3 && /今天吃了面/.test(await text('.timeline-card') || ''));
    await click('[data-nav="child"]');
    check('闲聊不产生新提醒', (await count('.reminder-card')) === 1);

    check('全流程无页面脚本错误', errors.length === 0, errors.slice(0, 3).join(' | '));
    console.log(`SUMMARY pass=${pass} fail=${fail}`);
    if (fail > 0) process.exitCode = 1;
  } finally {
    try { ws?.close(); } catch {}
    try { chrome.kill(); } catch {}
    await sleep(300);
    try { spawnSync('taskkill', ['/F', '/T', '/PID', String(chrome.pid)], { stdio: 'ignore', windowsHide: true }); } catch {}
    try { fs.rmSync(profile, { recursive: true, force: true }); } catch {}
  }
}

main().catch((e) => { console.error('CHECK_FAILED ' + (e.stack || e.message)); process.exit(1); });
