'use strict';
/**
 * 小安 V2 · 文档/原型截图脚本
 * 仅用于把本地 HTML 设计稿渲染成 PNG；不参与产品演示，也不依赖模拟器。
 *
 * 用法：
 *   node capture.cjs <html路径> <输出png> [--width 1600] [--height 1000] [--full 1] [--wait 500] [--scale 1]
 * 输出末尾打印一行 METRICS JSON，便于检查有没有内容被裁切。
 */
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawn, spawnSync } = require('child_process');

function arg(name, fallback) {
  const i = process.argv.indexOf(`--${name}`);
  return i >= 0 && process.argv[i + 1] !== undefined ? process.argv[i + 1] : fallback;
}
const htmlPath = process.argv[2];
const outPath = process.argv[3];
if (!htmlPath || !outPath) {
  console.error('usage: node capture.cjs <html> <png> [--width N] [--height N] [--full 1] [--wait ms] [--scale n]');
  process.exit(2);
}
const WIDTH = Number(arg('width', '1600'));
const HEIGHT = Number(arg('height', '1000'));
const FULL = arg('full', '1') !== '0';
const WAIT = Number(arg('wait', '650'));
const SCALE = Number(arg('scale', '1'));
const PROBE = arg('probe', '');
const QUERY = arg('query', '');
const PORT = Number(arg('port', '9367'));
const CHROME = arg('chrome', 'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe');
const URL = 'file:///' + path.resolve(htmlPath).replace(/\\/g, '/') + (QUERY ? '?' + QUERY : '');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const profile = path.join(os.tmpdir(), `v2-capture-profile-${process.pid}`);

async function waitJsonList() {
  for (let i = 0; i < 120; i++) {
    try {
      const r = await fetch(`http://127.0.0.1:${PORT}/json/list`);
      if (r.ok) return await r.json();
    } catch {}
    await sleep(120);
  }
  throw new Error('Chrome DevTools endpoint not ready');
}

async function openTarget(url) {
  const r = await fetch(`http://127.0.0.1:${PORT}/json/new?${encodeURIComponent(url)}`, { method: 'PUT' });
  if (!r.ok) throw new Error('new target failed: ' + r.status + ' ' + (await r.text()));
  const info = await r.json();
  const ws = new WebSocket(info.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('ws timeout')), 10000);
    ws.addEventListener('open', () => { clearTimeout(t); resolve(); });
    ws.addEventListener('error', (e) => { clearTimeout(t); reject(new Error('ws error')); });
  });
  let nextId = 1;
  const pending = new Map();
  const errors = [];
  ws.addEventListener('message', (ev) => {
    let msg;
    try { msg = JSON.parse(ev.data); } catch { return; }
    if (msg.id && pending.has(msg.id)) {
      const p = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) p.reject(new Error(msg.error.message || JSON.stringify(msg.error)));
      else p.resolve(msg.result);
      return;
    }
    if (msg.method === 'Runtime.exceptionThrown') {
      const d = msg.params.exceptionDetails || {};
      errors.push(d.exception?.description || d.text || 'exception');
    } else if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') {
      errors.push('console.error: ' + (msg.params.args || []).map((a) => a.value ?? a.description ?? a.type).join(' '));
    }
  });
  const send = (method, params = {}) => new Promise((resolve, reject) => {
    const id = nextId++;
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
  const evaluate = async (expression) => {
    const r = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) {
      const d = r.exceptionDetails;
      throw new Error('evaluation failed: ' + (d.exception?.description || d.text));
    }
    return r.result ? r.result.value : undefined;
  };
  return { info, ws, send, evaluate, errors };
}

async function main() {
  fs.mkdirSync(path.dirname(path.resolve(outPath)), { recursive: true });
  const chrome = spawn(CHROME, [
    '--headless=new',
    '--disable-gpu',
    '--hide-scrollbars',
    '--no-first-run',
    '--no-default-browser-check',
    '--disable-background-networking',
    '--disable-features=TranslateUI',
    '--allow-file-access-from-files',
    `--remote-debugging-port=${PORT}`,
    `--user-data-dir=${profile}`,
    '--window-size=1600,1000',
    'about:blank',
  ], { stdio: 'ignore', windowsHide: true });

  let client;
  try {
    await waitJsonList();
    client = await openTarget(URL);
    await client.send('Page.enable');
    await client.send('Runtime.enable');
    await client.send('Emulation.setDeviceMetricsOverride', {
      width: WIDTH, height: HEIGHT, deviceScaleFactor: SCALE, mobile: false,
    });
    await client.evaluate(`new Promise((resolve) => {
      const done = () => setTimeout(resolve, ${WAIT});
      if (document.readyState === 'complete') done();
      else window.addEventListener('load', done, { once: true });
    })`);
    await client.evaluate(`document.fonts && document.fonts.ready ? document.fonts.ready.then(() => true) : true`);
    // 两帧后再测量/截图，等待字体与布局稳定
    await client.evaluate(`new Promise(r => requestAnimationFrame(() => requestAnimationFrame(() => r(true))))`);
    const metrics = await client.evaluate(`(() => {
      const root = document.documentElement;
      const body = document.body;
      return {
        title: document.title,
        innerWidth: window.innerWidth,
        innerHeight: window.innerHeight,
        docScrollWidth: root.scrollWidth,
        docScrollHeight: root.scrollHeight,
        bodyScrollWidth: body.scrollWidth,
        bodyScrollHeight: body.scrollHeight,
        clientWidth: root.clientWidth,
        clientHeight: root.clientHeight,
      };
    })()`);
    let params = { format: 'png' };
    if (FULL) {
      const lm = await client.send('Page.getLayoutMetrics');
      const size = lm.cssContentSize || lm.contentSize;
      params.clip = { x: 0, y: 0, width: Math.max(1, Math.ceil(size.width)), height: Math.max(1, Math.ceil(size.height)), scale: 1 };
      params.captureBeyondViewport = true;
    }
    const shot = await client.send('Page.captureScreenshot', params);
    fs.writeFileSync(outPath, Buffer.from(shot.data, 'base64'));
    const stat = fs.statSync(outPath);
    console.log(`CAPTURED ${outPath} ${stat.size} bytes ${metrics.docScrollWidth}x${metrics.docScrollHeight}`);
    console.log('METRICS ' + JSON.stringify(metrics));
    if (PROBE) {
      const expr = fs.readFileSync(PROBE, 'utf8');
      const probeResult = await client.evaluate(expr);
      console.log('PROBE ' + JSON.stringify(probeResult));
    }
    if (client.errors.length) console.log('PAGE_ERRORS ' + JSON.stringify(client.errors));
  } finally {
    try { client?.ws?.close(); } catch {}
    try { chrome.kill(); } catch {}
    await sleep(300);
    // Windows 下 Chrome 可能留有子进程；按 profile 目录进程结束
    try { spawnSync('taskkill', ['/F', '/T', '/PID', String(chrome.pid)], { stdio: 'ignore', windowsHide: true }); } catch {}
    try { fs.rmSync(profile, { recursive: true, force: true }); } catch {}
  }
}

main().catch((e) => { console.error('CAPTURE_FAILED ' + (e.stack || e.message)); process.exit(1); });
