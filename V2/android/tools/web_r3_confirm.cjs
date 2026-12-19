'use strict';
/**
 * A20/2 + A40 本机浏览器确认（B-r3，真实 Chrome + CDP；不造事件/不调用模型/不切换 K40）。
 * 覆盖 QA 11:01/11:49：/family 登录、连接成功、空态、360/768/1366 宽度与无横向溢出、键盘焦点/筛选切换、
 * 浏览器离线/恢复；仅用真实后端 B-r2 + B-r3 Web，当前真实 inbox 为空（不注入事件）。
 * Token 从 env XIAOAN_FAMILY_TOKEN 读取（缺省演示占位 family-demo-token），不打印/不写日志/不截图。
 * 用法: node web_r3_confirm.cjs --debug-port 19222 --app-url http://127.0.0.1:8000/family --out-dir <dir> --log <file>
 */
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
function arg(name, fallback) {
  const i = process.argv.indexOf(`--${name}`);
  return i >= 0 && process.argv[i + 1] !== undefined ? process.argv[i + 1] : fallback;
}
const PORT = Number(arg('debug-port', '19222'));
const APP_URL = arg('app-url', 'http://127.0.0.1:8000/family');
const OUT_DIR = arg('out-dir', path.join(__dirname, '..', 'evidence', 'a40', 'web-b-r3'));
const LOG_PATH = arg('log', path.join(__dirname, '..', 'evidence', 'a40-web-b-r3.log'));
const TOKEN = process.env.XIAOAN_FAMILY_TOKEN || 'family-demo-token';
const EXPECT_VERSION = arg('expect-version', '安伴 V2 · B-r3');
const checks = [];
let logLines = [];
function log(line) { logLines.push(line); console.log(line); }
function check(name, ok, detail = '') {
  checks.push({ name, ok: !!ok, detail });
  log(`${ok ? 'PASS' : 'FAIL'} | ${name}${detail ? ' | ' + detail : ''}`);
}
async function findTarget() {
  for (let i = 0; i < 100; i++) {
    try {
      const r = await fetch(`http://127.0.0.1:${PORT}/json/list`);
      if (r.ok) {
        const list = await r.json();
        const pages = list.filter((t) => t.type === 'page' && t.webSocketDebuggerUrl);
        const p = pages.find((t) => (t.url || '').includes('/family')) || pages[0];
        if (p) return p;
      }
    } catch {}
    await sleep(150);
  }
  throw new Error('CDP page target not found');
}
async function main() {
  fs.mkdirSync(OUT_DIR, { recursive: true });
  const target = await findTarget();
  const ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('ws connect timeout')), 8000);
    ws.addEventListener('open', () => { clearTimeout(t); resolve(); });
    ws.addEventListener('error', () => { clearTimeout(t); reject(new Error('ws error')); });
  });
  let nextId = 1;
  const pending = new Map();
  ws.addEventListener('message', (ev) => {
    let msg; try { msg = JSON.parse(ev.data); } catch { return; }
    if (msg.id && pending.has(msg.id)) {
      const p = pending.get(msg.id); pending.delete(msg.id);
      if (msg.error) p.reject(new Error(msg.error.message || 'cdp error')); else p.resolve(msg.result);
    }
  });
  const send = (method, params = {}) => new Promise((resolve, reject) => {
    const id = nextId++; pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
  const evaluate = async (expression) => {
    const r = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
    if (r.exceptionDetails) throw new Error('page eval failed: ' + (r.exceptionDetails.exception?.description || r.exceptionDetails.text || 'unknown'));
    return r.result ? r.result.value : undefined;
  };
  await send('Page.enable'); await send('Runtime.enable'); await send('Network.enable');

  const state = () => evaluate(`(() => {
    const q = (s) => document.querySelector(s);
    const shown = (s) => { const e = q(s); if (!e) return null; const r = e.getBoundingClientRect(); const cs = getComputedStyle(e); return !e.hidden && cs.display !== 'none' && cs.visibility !== 'hidden' && r.width > 0 && r.height > 0; };
    const txt = (s) => { const e = q(s); return e ? (e.innerText || e.textContent || '').replace(/\\s+/g, ' ').trim() : ''; };
    const overflowEls = [...document.querySelectorAll('body *')].filter((e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.right > window.innerWidth + 1 && getComputedStyle(e).position !== 'fixed'; }).slice(0, 4).map((e) => (e.id || e.tagName) + ':' + Math.round(e.getBoundingClientRect().right));
    return {
      url: location.href, title: document.title, innerWidth: window.innerWidth,
      scrollWidth: document.documentElement.scrollWidth, bodyScrollWidth: document.body.scrollWidth,
      overflowEls,
      version: txt('.version-note'), authShown: shown('#auth-panel'), dashboardShown: shown('#dashboard'),
      connection: txt('#connection-label'), lastSuccess: txt('#last-success'),
      offlineShown: shown('#offline-banner'), offlineTitle: txt('#offline-title'), offlineDetail: txt('#offline-detail'),
      emptyShown: shown('#empty-state'), emptyTitle: txt('#empty-title'), emptyDesc: txt('#empty-desc'),
      listShown: shown('#reminder-list'), itemCount: document.querySelectorAll('#reminder-list [data-reminder-id]').length,
      activeFilter: [...document.querySelectorAll('.filter-btn')].filter((b) => b.classList.contains('active')).map((b) => b.id),
      authError: txt('#auth-error'), tokenFilled: !!q('#family-token') && !!q('#family-token').value,
      activeElement: document.activeElement ? (document.activeElement.id || document.activeElement.tagName) : null,
      filterOutlines: [...document.querySelectorAll('.filter-btn')].map((b) => ({ id: b.id, outlineStyle: getComputedStyle(b).outlineStyle, outlineWidth: getComputedStyle(b).outlineWidth, boxShadow: getComputedStyle(b).boxShadow })),
      bodyText: (document.body.innerText || '').replace(/\\s+/g, ' ').slice(0, 1200),
    };
  })()`);

  const waitFor = async (fn, timeoutMs = 15000, label = '') => {
    const deadline = Date.now() + timeoutMs;
    let last;
    while (Date.now() < deadline) {
      try { last = await fn(); if (last) return last; } catch {}
      await sleep(250);
    }
    log('TIMEOUT | ' + label + ' | last=' + JSON.stringify(last).slice(0, 240));
    return null;
  };
  const setWidth = async (w, h) => {
    await send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: 1, mobile: false });
    await sleep(500);
  };
  const shot = async (name) => {
    const r = await send('Page.captureScreenshot', { format: 'png', fromSurface: true });
    fs.writeFileSync(path.join(OUT_DIR, name), Buffer.from(r.data, 'base64'));
    log(`INFO | screenshot ${name}`);
  };
  const key = async (k, code, vk) => {
    await send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: k, code, windowsVirtualKeyCode: vk, nativeVirtualKeyCode: vk });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: k, code, windowsVirtualKeyCode: vk, nativeVirtualKeyCode: vk });
    await sleep(350);
  };
  const hashes = {};
  for (const f of ['index.html', 'styles.css', 'family-core.js', 'app.js']) {
    const p = path.resolve(__dirname, '..', '..', 'web', 'family', f);
    hashes[f] = crypto.createHash('sha256').update(fs.readFileSync(p)).digest('hex');
  }
  log('INFO | Web files served source hashes: ' + JSON.stringify(hashes));
  log('INFO | backend health/inbox not injected; real event count expected 0; token not printed');

  try {
    // If a previous run left the dashboard connected, use B-r3's own disconnect for a clean login check.
    const pre = await state();
    if (pre.dashboardShown) {
      await evaluate(`document.getElementById('disconnect-btn').click()`);
      await waitFor(async () => { const s = await state(); return s.authShown && !s.dashboardShown ? s : null; }, 8000, 'disconnect to login');
    }
    // initial login screen
    const loginReady = await waitFor(async () => {
      const s = await state();
      return s.authShown && s.version.includes('B-r3') ? s : null;
    }, 20000, 'login screen');
    check('B-r3 /family login screen loads (real Chrome, no token printed)',
      !!loginReady && loginReady.authShown && loginReady.version === EXPECT_VERSION,
      loginReady ? `version="${loginReady.version}", url=${loginReady.url}` : 'not ready');
    if (loginReady) {
      await setWidth(1366, 900);
      await shot('web-r3-login-1366.png');
      await setWidth(360, 800);
      const login360 = await waitFor(async () => { const x = await state(); return x.authShown && x.innerWidth === 360 ? x : null; }, 5000, 'login 360');
      check('360px: login screen renders and has no horizontal overflow',
        !!login360 && login360.authShown && login360.scrollWidth <= 361,
        login360 ? `scrollWidth=${login360.scrollWidth}, overflowEls=${JSON.stringify(login360.overflowEls)}` : 'not rendered');
      if (login360) await shot('web-r3-login-360.png');
      await setWidth(1366, 900);
    }

    // login (token filled via DOM value; never logged)
    await evaluate(`(() => {
      const input = document.getElementById('family-token');
      const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
      setter.call(input, ${JSON.stringify(TOKEN)});
      input.dispatchEvent(new Event('input', { bubbles: true }));
      input.dispatchEvent(new Event('change', { bubbles: true }));
      document.getElementById('connect-btn').click();
    })()`);
    const logged = await waitFor(async () => {
      const s = await state();
      return s.dashboardShown && s.connection.includes('实时连接中') ? s : null;
    }, 20000, 'login connected');
    check('B-r3 /family login succeeds and shows connected',
      !!logged && logged.connection.includes('实时连接中') && logged.authShown === false,
      logged ? `connection="${logged.connection}", version="${logged.version}"` : 'not connected');
    check('B-r3 /family empty state visible (real inbox empty; no fabricated events)',
      !!logged && logged.emptyShown && logged.emptyTitle === '现在没有需要提醒的事' && logged.itemCount === 0 && logged.listShown === false,
      logged ? `empty="${logged.emptyTitle}", items=${logged.itemCount}` : '');
    check('login token is not left visible in page body (password field hidden after login)',
      !!logged && logged.authShown === false && !logged.bodyText.includes(TOKEN), 'token not in body text');
    if (logged) await shot('web-r3-1366-empty.png');

    // responsive widths 360 / 768 / 1366
    for (const [w, h, name] of [[360, 800, 'web-r3-360-empty.png'], [768, 900, 'web-r3-768-empty.png'], [1366, 900, 'web-r3-1366-empty.png']]) {
      await setWidth(w, h);
      const s = await waitFor(async () => { const x = await state(); return x.dashboardShown && x.emptyShown && x.innerWidth === w ? x : null; }, 6000, `width ${w}`);
      const noOverflow = !!s && s.scrollWidth <= w + 1 && s.overflowEls.length === 0;
      check(`${w}px: B-r3 dashboard renders empty state, filter tabs, no horizontal overflow`,
        !!s && noOverflow && s.emptyShown && s.activeFilter.join(',') === 'filter-all',
        s ? `scrollWidth=${s.scrollWidth}, overflowEls=${JSON.stringify(s.overflowEls)}, filters=${s.activeFilter.join(',')}` : 'not rendered');
      if (s) await shot(name);
    }

    // keyboard focus + arrow key filter switching (focus visible)
    await setWidth(360, 800);
    await evaluate(`document.getElementById('filter-all').focus()`);
    await sleep(250);
    await key('ArrowRight', 'ArrowRight', 39);
    const f1 = await state();
    const kbd1 = f1.activeFilter.join(',') === 'filter-open' && f1.activeElement === 'filter-open';
    await key('ArrowLeft', 'ArrowLeft', 37);
    const f2 = await state();
    const kbd2 = f2.activeFilter.join(',') === 'filter-all' && f2.activeElement === 'filter-all';
    const activeOutline = (f2.filterOutlines || []).find((x) => x.id === 'filter-all') || {};
    check('keyboard focus: ArrowRight/ArrowLeft switches all/open filter tabs, focus follows tab (no pointer)',
      kbd1 && kbd2, `afterRight=${f1.activeElement}/${f1.activeFilter.join(',')}; afterLeft=${f2.activeElement}/${f2.activeFilter.join(',')}`);
    check('keyboard focus: focus indicator visible on filtered tab',
      (activeOutline.outlineStyle && activeOutline.outlineStyle !== 'none') || activeOutline.boxShadow !== 'none',
      `outlineStyle=${activeOutline.outlineStyle}, outlineWidth=${activeOutline.outlineWidth}, boxShadow=${activeOutline.boxShadow}`);
    await shot('web-r3-360-focus.png');

    // offline / recovery via browser network emulation (real backend remains up; no app data change)
    await send('Network.emulateNetworkConditions', { offline: true, latency: 0, downloadThroughput: 0, uploadThroughput: 0 });
    const off = await waitFor(async () => { const s = await state(); return s.offlineShown ? s : null; }, 14000, 'offline banner');
    check('browser offline: B-r3 shows offline banner and preserves empty state/last data',
      !!off && off.offlineShown && off.emptyShown && off.connection.includes('离线'),
      off ? `connection="${off.connection}", offline="${off.offlineTitle}", emptyShown=${off.emptyShown}` : 'no offline UI');
    if (off) await shot('web-r3-offline-360.png');
    await send('Network.emulateNetworkConditions', { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: -1 });
    const rec = await waitFor(async () => { const s = await state(); return s.connection.includes('实时连接中') && s.offlineShown === false ? s : null; }, 16000, 'reconnect');
    check('browser network restored: B-r3 reconnects, offline banner clears, empty state remains, no duplicates',
      !!rec && rec.itemCount === 0 && rec.emptyShown && rec.activeFilter.join(',') === 'filter-all',
      rec ? `connection="${rec.connection}", items=${rec.itemCount}, offlineShown=${rec.offlineShown}` : 'not reconnected');
    if (rec) await shot('web-r3-reconnected-360.png');

    // restore desktop width and leave page connected (no test data injected)
    await setWidth(1366, 900);
    await send('Emulation.clearDeviceMetricsOverride');
    await sleep(600);
    const fin = await state();
    check('final state: B-r3 logged in/connected, empty inbox, ready for real speech event (no events created)',
      fin.dashboardShown && fin.connection.includes('实时连接中') && fin.emptyShown && fin.itemCount === 0,
      `connection="${fin.connection}", items=${fin.itemCount}, activeFilter=${fin.activeFilter.join(',')}`);
    await shot('web-r3-ready-1366.png');
    log('READY | B-r3 browser logged in and connected; K40 untouched; waiting real speech');
  } catch (e) {
    check('web confirmation completed without exception', false, String(e && e.message || e).slice(0, 220));
  }
  const pass = checks.filter((c) => c.ok).length;
  const fail = checks.length - pass;
  log(`SUMMARY pass=${pass} fail=${fail}`);
  log('INFO | web-side checks used real B-r3 files and real backend; no model calls; no synthetic reminders; token not printed');
  fs.writeFileSync(LOG_PATH, logLines.join('\n') + '\n', 'utf8');
  try { ws.close(); } catch {}
  return fail === 0 ? 0 : 1;
}
main().then((code) => process.exit(code)).catch((e) => { console.error('FATAL', e && e.message || e); process.exit(2); });
