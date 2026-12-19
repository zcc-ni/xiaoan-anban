'use strict';
/**
 * A10 real-browser helper: attach to an already running headless Chrome via CDP,
 * drive the B-side /family page (real browser, real app.js, real HTTP/2s polling).
 * Token comes from env XIAOAN_FAMILY_TOKEN and is never printed.
 *
 * usage:
 *   node web_cdp.cjs --debug-port 9222 --app-url http://127.0.0.1:8000/family \
 *     --action connect|state|wait-pending|followup|wait-followed [--id r-1] [--timeout 10000]
 * stdout: one JSON object.
 */
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const fs = require('fs');
function arg(name, fallback) {
  const i = process.argv.indexOf(`--${name}`);
  return i >= 0 && process.argv[i + 1] !== undefined ? process.argv[i + 1] : fallback;
}
const DEBUG_PORT = Number(arg('debug-port', '9222'));
const APP_URL = arg('app-url', 'http://127.0.0.1:8000/family');
const ACTION = arg('action', 'state');
const REMINDER_ID = arg('id', '');
const SUMMARY = arg('summary', '');
const OUT = arg('out', '');
const TIMEOUT = Number(arg('timeout', '10000'));
const TOKEN = process.env.XIAOAN_FAMILY_TOKEN || '';

async function getPageTarget() {
  for (let i = 0; i < 80; i++) {
    try {
      const r = await fetch(`http://127.0.0.1:${DEBUG_PORT}/json/list`);
      if (r.ok) {
        const list = await r.json();
        const page = list.find((t) => t.type === 'page' && t.webSocketDebuggerUrl);
        if (page) return page;
      }
    } catch {}
    await sleep(120);
  }
  throw new Error('Chrome DevTools page target not found');
}

async function main() {
  const target = await getPageTarget();
  const ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('ws connect timeout')), 8000);
    ws.addEventListener('open', () => { clearTimeout(t); resolve(); });
    ws.addEventListener('error', () => { clearTimeout(t); reject(new Error('ws error')); });
  });
  let nextId = 1;
  const pending = new Map();
  ws.addEventListener('message', (ev) => {
    let msg;
    try { msg = JSON.parse(ev.data); } catch { return; }
    if (msg.id && pending.has(msg.id)) {
      const p = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) p.reject(new Error(msg.error.message || 'cdp error'));
      else p.resolve(msg.result);
    }
  });
  const send = (method, params = {}) => new Promise((resolve, reject) => {
    const id = nextId++;
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
  const evaluate = async (expression) => {
    const r = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
    if (r.exceptionDetails) {
      throw new Error('page eval failed: ' + (r.exceptionDetails.exception?.description || r.exceptionDetails.text || 'unknown'));
    }
    return r.result ? r.result.value : undefined;
  };

  await send('Page.enable');
  await send('Runtime.enable');

  const snapshot = () => evaluate(`(() => {
    const txt = (sel) => { const el = document.querySelector(sel); return el ? (el.innerText || el.textContent || '').replace(/\\s+/g, ' ').trim() : ''; };
    const hidden = (sel) => { const el = document.querySelector(sel); return el ? !!el.hidden : null; };
    const cards = (sel) => Array.from(document.querySelectorAll(sel)).map((card) => ({
      id: card.dataset.reminderId || '',
      cls: String(card.className || ''),
      text: (card.innerText || '').replace(/\\s+/g, ' ').trim(),
      buttons: Array.from(card.querySelectorAll('button')).map((b) => ({
        text: (b.innerText || '').trim(), action: b.dataset.action || '', disabled: !!b.disabled
      }))
    }));
    const authErrEl = document.querySelector('#auth-error');
    return {
      href: location.href,
      title: document.title,
      ready: document.readyState,
      authVisible: document.querySelector('#auth-panel') ? !document.querySelector('#auth-panel').hidden : null,
      authError: authErrEl && !authErrEl.hidden ? (authErrEl.textContent || '').trim() : '',
      dashboardHidden: document.querySelector('#dashboard') ? document.querySelector('#dashboard').hidden : null,
      connection: txt('#connection-label'),
      lastSuccess: txt('#last-success'),
      stats: { pending: txt('#stat-pending'), followed: txt('#stat-followed'), urgent: txt('#stat-urgent') },
      pending: cards('#pending-list .reminder-card'),
      followed: cards('#followed-list .reminder-card'),
      urgentBannerHidden: hidden('#urgent-banner'),
      offlineBannerHidden: hidden('#offline-banner'),
      feedback: txt('#action-feedback'),
      overallEmptyVisible: document.querySelector('#overall-empty') ? !document.querySelector('#overall-empty').hidden : null,
      bodyText: (document.body.innerText || '').replace(/\\s+/g, ' ').trim()
    };
  })()`);

  async function waitFor(predicate, timeoutMs) {
    const start = Date.now();
    let last;
    while (Date.now() - start < timeoutMs) {
      last = await snapshot();
      if (predicate(last)) return { ok: true, elapsedMs: Date.now() - start, seenAtMs: Date.now(), state: last };
      await sleep(120);
    }
    return { ok: false, elapsedMs: Date.now() - start, seenAtMs: Date.now(), state: last || null };
  }

  async function ensurePage() {
    let href = '';
    try { href = await evaluate('location.href'); } catch {}
    if (!href.startsWith(APP_URL)) {
      await send('Page.navigate', { url: APP_URL });
    }
    const ready = await waitFor(
      (s) => s.ready === 'complete' && s.authVisible !== null && s.dashboardHidden !== null,
      Math.min(TIMEOUT, 12000)
    );
    if (!ready.ok) throw new Error('family page did not load: ' + JSON.stringify(ready.state));
    await sleep(180);
  }

  async function connect() {
    await ensurePage();
    let before = await snapshot();
    if (before.dashboardHidden === false && /已连接/.test(before.connection || '')) {
      return { ok: true, alreadyConnected: true, state: before };
    }
    if (!TOKEN) return { ok: false, error: 'XIAOAN_FAMILY_TOKEN not set' };
    await evaluate(`document.querySelector('#family-token').focus()`);
    await send('Input.insertText', { text: TOKEN });
    const len = await evaluate(`document.querySelector('#family-token').value.length`);
    if (len !== TOKEN.length) {
      await evaluate(`(() => {
        const i = document.querySelector('#family-token');
        i.value = ${JSON.stringify(TOKEN)};
        i.dispatchEvent(new Event('input', { bubbles: true }));
        return i.value.length;
      })()`);
    }
    const typedLen = await evaluate(`document.querySelector('#family-token').value.length`);
    if (typedLen !== TOKEN.length) return { ok: false, error: 'token was not entered into the real browser field' };
    await evaluate(`document.querySelector('#connect-btn').click()`);
    const res = await waitFor((s) => s.dashboardHidden === false && /已连接/.test(s.connection || ''), Math.max(TIMEOUT, 8000));
    if (!res.ok) {
      return { ok: false, error: 'connect did not reach online state', elapsedMs: res.elapsedMs, state: res.state };
    }
    return { ok: true, elapsedMs: res.elapsedMs, tokenEnteredViaRealBrowserInput: true, state: res.state };
  }

  let result;
  if (ACTION === 'connect') {
    result = await connect();
  } else if (ACTION === 'state') {
    await ensurePage();
    result = { ok: true, state: await snapshot() };
  } else if (ACTION === 'wait-pending') {
    await ensurePage();
    const res = await waitFor((s) => s.pending.some((c) => c.id === REMINDER_ID), TIMEOUT);
    result = { ok: res.ok, elapsedMs: res.elapsedMs, id: REMINDER_ID, state: res.state };
  } else if (ACTION === 'followup') {
    await ensurePage();
    const clicked = await evaluate(`(() => {
      const id = ${JSON.stringify(REMINDER_ID)};
      const card = Array.from(document.querySelectorAll('#pending-list .reminder-card')).find((c) => c.dataset.reminderId === id);
      if (!card) return { clicked: false, reason: 'card_not_in_pending' };
      const btn = card.querySelector('button[data-action="follow-up"]');
      if (!btn) return { clicked: false, reason: 'button_missing' };
      if (btn.disabled) return { clicked: false, reason: 'button_disabled' };
      btn.click();
      return { clicked: true };
    })()`);
    if (!clicked || !clicked.clicked) {
      result = { ok: false, id: REMINDER_ID, error: clicked ? clicked.reason : 'click_failed', state: await snapshot() };
    } else {
      const res = await waitFor((s) => s.followed.some((c) => c.id === REMINDER_ID) && !s.pending.some((c) => c.id === REMINDER_ID), TIMEOUT);
      result = { ok: res.ok, elapsedMs: res.elapsedMs, id: REMINDER_ID, clicked: true, state: res.state };
    }
  } else if (ACTION === 'wait-followed') {
    await ensurePage();
    const res = await waitFor((s) => s.followed.some((c) => c.id === REMINDER_ID), TIMEOUT);
    result = { ok: res.ok, elapsedMs: res.elapsedMs, id: REMINDER_ID, state: res.state };
  } else if (ACTION === 'watch-summary') {
    await ensurePage();
    if (!SUMMARY) {
      result = { ok: false, error: '--summary is required for watch-summary' };
    } else {
      const start = Date.now();
      let found = null;
      let lastState = null;
      while (Date.now() - start < TIMEOUT) {
        lastState = await snapshot();
        const card = (lastState.pending || []).find((c) => (c.text || '').includes(SUMMARY));
        if (card) {
          const now = Date.now();
          found = { ok: true, marker: SUMMARY, id: card.id, seenAtMs: now, elapsedMs: now - start, state: lastState };
          break;
        }
        await sleep(50);
      }
      result = found || { ok: false, marker: SUMMARY, seenAtMs: Date.now(), elapsedMs: Date.now() - start, state: lastState };
    }
  } else if (ACTION === 'wait-offline') {
    await ensurePage();
    const res = await waitFor((s) => s.offlineBannerHidden === false || /离线/.test(s.connection || ''), TIMEOUT);
    result = { ok: res.ok, elapsedMs: res.elapsedMs, seenAtMs: res.seenAtMs, state: res.state };
  } else if (ACTION === 'wait-online') {
    await ensurePage();
    const res = await waitFor((s) => s.dashboardHidden === false && /已连接/.test(s.connection || '')
      && s.offlineBannerHidden !== false, TIMEOUT);
    result = { ok: res.ok, elapsedMs: res.elapsedMs, seenAtMs: res.seenAtMs, state: res.state };
  } else if (ACTION === 'screenshot') {
    await ensurePage();
    if (!OUT) {
      result = { ok: false, error: '--out is required for screenshot' };
    } else {
      const shot = await send('Page.captureScreenshot', { format: 'png' });
      fs.mkdirSync(require('path').dirname(OUT), { recursive: true });
      fs.writeFileSync(OUT, Buffer.from(shot.data, 'base64'));
      result = { ok: true, path: OUT, bytes: fs.statSync(OUT).size };
    }
  } else {
    result = { ok: false, error: 'unknown action: ' + ACTION };
  }

  console.log(JSON.stringify(result));
  try { ws.close(); } catch {}
  process.exit(0);
}

main().catch((e) => {
  console.log(JSON.stringify({ ok: false, error: String(e && e.message ? e.message : e) }));
  process.exit(0);
});
