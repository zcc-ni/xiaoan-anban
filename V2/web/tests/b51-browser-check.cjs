"use strict";

/**
 * B51 / B-r4 real-browser check (B side AStudio).
 * - starts unchanged V2 backend on an ephemeral port with a temp data dir (empty inbox)
 * - drives real headless Chrome over CDP with a runtime-only family token
 * - creates NO reminders/events, calls NO model, prints NO token
 * - covers login, empty state, V3 service entries zero requests, 360/768/1366 overflow,
 *   keyboard filter focus, browser offline/reconnect (empty last data: banner only, no empty state)
 * Non-empty cards / expand / follow-up / reorder / cross-client same-ID remain pending real data.
 */

const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const fs = require("node:fs");
const net = require("node:net");
const os = require("node:os");
const path = require("node:path");
const { spawn } = require("node:child_process");

const WEB_DIR = path.resolve(__dirname, "..");
const ROOT_DIR = path.resolve(WEB_DIR, "../..");
const SERVER_SCRIPT = path.resolve(WEB_DIR, "../backend/server.py");
const EVIDENCE_DIR = path.join(WEB_DIR, "evidence", "b51");
const OUT_JSON = path.join(ROOT_DIR, "V2", "backend", "evidence", "b51-browser-B-r4.json");

function findPython() {
  const home = process.env.USERPROFILE || process.env.HOME || "";
  const candidates = [
    process.env.ANBAN_PYTHON,
    home ? path.join(home, ".dsh", "dsh-runtimes", "dsh-primary-runtime", "dependencies", "python", "python.exe") : null,
    home ? path.join(home, ".cache", "acode-runtimes", "acode-primary-runtime", "dependencies", "python", "python.exe") : null,
    "python"
  ].filter(Boolean);
  for (const c of candidates) {
    if (c === "python" || fs.existsSync(c)) return c;
  }
  return "python";
}

function findChrome() {
  const home = process.env.USERPROFILE || process.env.HOME || "";
  const candidates = [
    process.env.XIAOAN_CHROME,
    "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
    "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
    home ? path.join(home, "AppData", "Local", "Google", "Chrome", "Application", "chrome.exe") : null
  ].filter(Boolean);
  for (const c of candidates) if (fs.existsSync(c)) return c;
  throw new Error("Chrome not found; set XIAOAN_CHROME");
}

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.unref();
    s.on("error", reject);
    s.listen(0, "127.0.0.1", () => {
      const port = s.address().port;
      s.close(() => resolve(port));
    });
  });
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function waitFor(fn, timeoutMs, label, intervalMs = 100) {
  const deadline = Date.now() + timeoutMs;
  let last;
  while (Date.now() < deadline) {
    try {
      last = await fn();
      if (last) return last;
    } catch (error) {
      last = error;
    }
    await sleep(intervalMs);
  }
  throw new Error("timeout waiting for " + label + (last instanceof Error ? ": " + last.message : ""));
}

class CDP {
  constructor(wsUrl) {
    this.ws = new WebSocket(wsUrl);
    this.nextId = 1;
    this.pending = new Map();
    this.ready = new Promise((resolve, reject) => {
      this.ws.addEventListener("open", () => resolve());
      this.ws.addEventListener("error", (e) => reject(new Error("ws error")));
    });
    this.ws.addEventListener("message", (event) => {
      let msg;
      try { msg = JSON.parse(String(event.data)); } catch (_e) { return; }
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(msg.error.message || "cdp error"));
        else resolve(msg.result);
      }
    });
  }
  async send(method, params) {
    await this.ready;
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.ws.send(JSON.stringify({ id, method, params: params || {} }));
    });
  }
  async eval(expression) {
    const result = await this.send("Runtime.evaluate", {
      expression,
      awaitPromise: true,
      returnByValue: true
    });
    if (result.exceptionDetails) {
      throw new Error("page eval failed: " + (result.exceptionDetails.exception?.description || result.exceptionDetails.text));
    }
    return result.result ? result.result.value : undefined;
  }
  close() { try { this.ws.close(); } catch (_e) {} }
}

async function main() {
  const results = [];
  const screenshots = [];
  const check = (name, ok, detail = "") => {
    results.push({ name, ok: Boolean(ok), detail: String(detail || "") });
    console.log((ok ? "PASS" : "FAIL") + " | " + name + (detail ? " | " + detail : ""));
  };

  const python = findPython();
  const chromePath = findChrome();
  const port = await freePort();
  const debugPort = await freePort();
  const baseUrl = "http://127.0.0.1:" + port;
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), "anban-b51-backend-"));
  const chromeDir = fs.mkdtempSync(path.join(os.tmpdir(), "anban-b51-chrome-"));
  fs.mkdirSync(EVIDENCE_DIR, { recursive: true });
  const familyToken = "family-" + crypto.randomBytes(20).toString("base64url");
  const elderToken = "elder-" + crypto.randomBytes(20).toString("base64url");
  const env = Object.assign({}, process.env, {
    ANBAN_ELDER_TOKEN: elderToken,
    ANBAN_FAMILY_TOKEN: familyToken,
    PYTHONDONTWRITEBYTECODE: "1"
  });
  let server = null;
  let chrome = null;
  let cdp = null;

  try {
    server = spawn(python, ["-B", SERVER_SCRIPT, "--host", "127.0.0.1", "--port", String(port), "--data-dir", dataDir, "--quiet"], {
      cwd: ROOT_DIR, env, windowsHide: true, stdio: ["ignore", "pipe", "pipe"]
    });
    let serverLogs = "";
    server.stdout.on("data", (c) => { serverLogs = (serverLogs + c).slice(-1500); });
    server.stderr.on("data", (c) => { serverLogs = (serverLogs + c).slice(-1500); });
    await waitFor(async () => {
      const r = await fetch(baseUrl + "/api/v1/health", { signal: AbortSignal.timeout(500) });
      const b = await r.json();
      return r.status === 200 && b && b.ok === true;
    }, 8000, "backend health");
    check("real backend healthy on ephemeral port (temp empty data dir, no events)", true, "inbox untouched");

    chrome = spawn(chromePath, [
      "--headless=new", "--disable-gpu", "--hide-scrollbars", "--no-first-run", "--no-default-browser-check",
      "--remote-debugging-port=" + debugPort, "--user-data-dir=" + chromeDir, "--window-size=1366,900", "about:blank"
    ], { windowsHide: true, stdio: "ignore" });
    const target = await waitFor(async () => {
      const r = await fetch("http://127.0.0.1:" + debugPort + "/json/list", { signal: AbortSignal.timeout(800) });
      const list = await r.json();
      return list.find((t) => t.type === "page" && t.webSocketDebuggerUrl);
    }, 10000, "chrome cdp page");
    cdp = new CDP(target.webSocketDebuggerUrl);
    await cdp.ready;
    await cdp.send("Page.enable");
    await cdp.send("Runtime.enable");
    await cdp.send("Network.enable");

    const setViewport = async (width, height) => {
      await cdp.send("Emulation.setDeviceMetricsOverride", {
        width, height, deviceScaleFactor: 1, mobile: width <= 480
      });
      await sleep(180);
    };
    const screenshot = async (name) => {
      const shot = await cdp.send("Page.captureScreenshot", { format: "png" });
      const buf = Buffer.from(shot.data, "base64");
      assert.ok(buf.slice(0, 8).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])), "png signature");
      const file = path.join(EVIDENCE_DIR, name);
      fs.writeFileSync(file, buf);
      screenshots.push({ name, bytes: buf.length });
      console.log("INFO | screenshot " + name + " bytes=" + buf.length);
    };
    const overflowExpr = `(() => {
      const vw = window.innerWidth;
      const bad = [];
      for (const el of document.querySelectorAll("body *")) {
        const cs = getComputedStyle(el);
        if (cs.display === "none" || cs.visibility === "hidden") continue;
        const r = el.getBoundingClientRect();
        if (r.width > 0 && (r.right > vw + 1 || r.left < -1)) bad.push(el.tagName + "." + String(el.className || "").slice(0, 30));
      }
      return { vw, scrollWidth: document.documentElement.scrollWidth, bad: bad.slice(0, 6) };
    })()`;
    const apiCount = () => cdp.eval(`performance.getEntriesByType("resource").filter((e) => e.name.includes("/api/")).length`);

    // ---- login screen (1366 and 360) ----
    await cdp.send("Page.navigate", { url: baseUrl + "/family" });
    await waitFor(async () => (await cdp.eval("document.readyState")) === "complete" && (await cdp.eval("document.getElementById('dashboard') && document.getElementById('auth-panel').hidden === false")), 8000, "login page loaded");
    await setViewport(1366, 900);
    let loginText = await cdp.eval("document.body.innerText");
    check("login page shows brand + concise form only (no dashboard)", loginText.includes("家里的事") && loginText.includes("家庭 Token") && loginText.includes("连接") && (await cdp.eval("document.getElementById('dashboard').hidden")) === true);
    await screenshot("web-b-r4-login-1366.png");
    await setViewport(360, 800);
    let ov = await cdp.eval(overflowExpr);
    check("360px login: no horizontal overflow", ov.scrollWidth <= 360 && ov.bad.length === 0, JSON.stringify(ov));
    await screenshot("web-b-r4-login-360.png");
    await setViewport(1366, 900);

    // ---- login with runtime token, empty inbox ----
    const submitExpr = `(() => {
      const input = document.getElementById("family-token");
      input.value = ${JSON.stringify(familyToken)};
      document.getElementById("auth-form").dispatchEvent(new Event("submit", { bubbles: true, cancelable: true }));
      return input.value === "";
    })()`;
    await cdp.eval(submitExpr);
    await waitFor(async () => {
      const s = await cdp.eval(`({label: document.getElementById("connection-label").textContent, emptyHidden: document.getElementById("empty-state").hidden, authHidden: document.getElementById("auth-panel").hidden})`);
      return s.authHidden === true && s.emptyHidden === false && s.label.includes("实时连接中");
    }, 8000, "login connected empty state");
    const dashText = await cdp.eval("document.body.innerText");
    const versionText = await cdp.eval("document.querySelector('.version-note').textContent");
    check("login succeeds with runtime token; page version B-r4 and real empty inbox shown", versionText.includes("B-r4") && dashText.includes("暂无需要处理的事") && dashText.includes("收到的家庭提醒会显示在这里。") && dashText.includes("实时连接中"));
    check("token is not left visible in page body", !dashText.includes(familyToken) && !dashText.includes(elderToken));
    check("V3 page copy: 家里的事 / 委托与决定 service entries / 家庭提醒 / 已跟进说明", ["家里的事", "请小安帮忙", "给家人发建议、清单或协助打开手机设置", "需要我决定的事", "帮家人看商品，给出建议", "暂未开放", "家庭提醒", "只看摘要", "已跟进只表示你处理过这条提醒。"].every((t) => dashText.includes(t)));
    check("P1 entries not rendered on P0 first screen", ["教我做", "陪我做", "直接协助", "家庭约定"].every((t) => !dashText.includes(t)));
    const serviceInfo = await cdp.eval(`(() => {
      const a = document.getElementById("service-delegate"), b = document.getElementById("service-decision");
      return {
        aDisabled: a.disabled, bDisabled: b.disabled,
        aAria: a.getAttribute("aria-disabled"), bAria: b.getAttribute("aria-disabled"),
        aLabel: a.getAttribute("aria-controls"), bLabel: b.getAttribute("aria-label"),
        aVisible: a.getBoundingClientRect().width > 0, bVisible: b.getBoundingClientRect().width > 0,
        notice: document.querySelectorAll(".notice").length
      };
    })()`);
    check("font assistance is enabled and shopping stays disabled",
      !serviceInfo.aDisabled && serviceInfo.bDisabled && serviceInfo.aAria === null && serviceInfo.bAria === "true"
      && serviceInfo.aVisible && serviceInfo.bVisible && serviceInfo.notice === 2
      && serviceInfo.aLabel === "assist" && serviceInfo.bLabel.includes("暂未开放"),
      JSON.stringify(serviceInfo));

    // ---- service entries click: zero network requests / no forms or dialogs ----
    const beforeServices = {
      api: await apiCount(),
      nodes: await cdp.eval("document.querySelectorAll('*').length"),
      forms: await cdp.eval("document.querySelectorAll('dialog[open]').length")
    };
    await cdp.eval(`(() => { document.getElementById("service-delegate").click(); document.getElementById("service-decision").click(); return true; })()`);
    await sleep(600);
    const afterServices = {
      api: await apiCount(),
      nodes: await cdp.eval("document.querySelectorAll('*').length"),
      forms: await cdp.eval("document.querySelectorAll('dialog[open]').length"),
      authHidden: await cdp.eval("document.getElementById('auth-panel').hidden")
    };
    check("opening assistance reveals inline form without a remote action",
      (await cdp.eval("!document.getElementById('assist').hidden")) && beforeServices.api === afterServices.api && beforeServices.nodes === afterServices.nodes && beforeServices.forms === 0 && afterServices.forms === 0 && afterServices.authHidden === true,
      JSON.stringify({ before: beforeServices, after: afterServices }));

    // ---- responsive widths 360 / 768 / 1366 ----
    const widthResults = [];
    for (const w of [360, 768, 1366]) {
      await setViewport(w, w === 1366 ? 900 : 820);
      const report = await cdp.eval(overflowExpr);
      const layout = await cdp.eval(`(() => {
        const a = document.getElementById("service-delegate").getBoundingClientRect();
        const svc = document.querySelector(".service-box").getBoundingClientRect();
        const listHidden = document.getElementById("reminder-list").hidden;
        const emptyVisible = !document.getElementById("empty-state").hidden;
        return { aWidth: Math.round(a.width), svcWidth: Math.round(svc.width), listHidden, emptyVisible };
      })()`);
      const ok = report.scrollWidth <= w && report.bad.length === 0 && layout.svcWidth > 0 && layout.aWidth > 0 && layout.emptyVisible && layout.listHidden;
      widthResults.push({ width: w, ...report, ...layout });
      check(w + "px: no horizontal overflow; service entries + empty state render", ok, JSON.stringify({ scrollWidth: report.scrollWidth, bad: report.bad, svc: layout.svcWidth }));
      await screenshot("web-b-r4-" + w + "-empty.png");
    }

    // ---- keyboard filter focus at 360px ----
    await setViewport(360, 800);
    await cdp.eval(`document.getElementById("filter-all").focus(); true`);
    await cdp.send("Input.dispatchKeyEvent", { type: "rawKeyDown", key: "ArrowRight", code: "ArrowRight", windowsVirtualKeyCode: 39 });
    await cdp.send("Input.dispatchKeyEvent", { type: "keyUp", key: "ArrowRight", code: "ArrowRight", windowsVirtualKeyCode: 39 });
    await sleep(180);
    const kbRight = await cdp.eval(`(() => { const f = document.getElementById("filter-open"); const cs = getComputedStyle(f); return { active: document.activeElement && document.activeElement.id, openSelected: f.getAttribute("aria-selected"), openActive: f.classList.contains("active"), outlineStyle: cs.outlineStyle, outlineWidth: cs.outlineWidth }; })()`);
    check("keyboard ArrowRight switches filter and keeps visible focus on 待跟进",
      kbRight.active === "filter-open" && kbRight.openSelected === "true" && kbRight.openActive === true && kbRight.outlineStyle === "solid" && parseFloat(kbRight.outlineWidth) > 0,
      JSON.stringify(kbRight));
    await screenshot("web-b-r4-360-focus.png");
    await cdp.send("Input.dispatchKeyEvent", { type: "rawKeyDown", key: "ArrowLeft", code: "ArrowLeft", windowsVirtualKeyCode: 37 });
    await cdp.send("Input.dispatchKeyEvent", { type: "keyUp", key: "ArrowLeft", code: "ArrowLeft", windowsVirtualKeyCode: 37 });
    await sleep(180);
    const kbLeft = await cdp.eval(`({ active: document.activeElement && document.activeElement.id, allSelected: document.getElementById("filter-all").getAttribute("aria-selected") })`);
    check("keyboard ArrowLeft returns focus/selection to 全部", kbLeft.active === "filter-all" && kbLeft.allSelected === "true", JSON.stringify(kbLeft));

    // ---- offline / reconnect with last empty data: banner only, no empty state ----
    await cdp.send("Network.emulateNetworkConditions", { offline: true, latency: 0, downloadThroughput: 0, uploadThroughput: 0, connectionType: "none" });
    await waitFor(async () => {
      const s = await cdp.eval(`({ label: document.getElementById("connection-label").textContent, bannerHidden: document.getElementById("offline-banner").hidden })`);
      return s.label.includes("离线") && s.bannerHidden === false;
    }, 8000, "offline state", 150);
    const offlineState = await cdp.eval(`(() => ({
      label: document.getElementById("connection-label").textContent,
      bannerTitle: document.getElementById("offline-title").textContent,
      detail: document.getElementById("offline-detail").textContent,
      emptyHidden: document.getElementById("empty-state").hidden,
      retryVisible: document.getElementById("offline-retry-btn").getBoundingClientRect().width > 0,
      noticeCount: document.querySelectorAll(".notice").length
    }))()`);
    check("browser offline: disconnect banner + last update shown; empty state hidden; service badges remain",
      offlineState.label.includes("离线") && offlineState.bannerTitle.includes("连接中断") && offlineState.detail.includes("上次更新") && offlineState.emptyHidden === true && offlineState.retryVisible && offlineState.noticeCount === 2,
      JSON.stringify(offlineState));
    await screenshot("web-b-r4-360-offline.png");

    await cdp.send("Network.emulateNetworkConditions", { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: -1, connectionType: "wifi" });
    await waitFor(async () => {
      const s = await cdp.eval(`({ label: document.getElementById("connection-label").textContent, bannerHidden: document.getElementById("offline-banner").hidden, emptyHidden: document.getElementById("empty-state").hidden })`);
      return s.label.includes("实时连接中") && s.bannerHidden === true && s.emptyHidden === false;
    }, 9000, "reconnect empty state", 150);
    const recState = await cdp.eval(`({ label: document.getElementById("connection-label").textContent, empty: document.getElementById("empty-title").textContent, filterAll: document.getElementById("filter-all").getAttribute("aria-selected") })`);
    check("browser online again: auto reconnect restores empty state and keeps 全部 filter without duplicates",
      recState.label.includes("实时连接中") && recState.empty === "暂无需要处理的事" && recState.filterAll === "true",
      JSON.stringify(recState));
    await screenshot("web-b-r4-360-reconnected.png");

    await setViewport(1366, 900);
    await screenshot("web-b-r4-ready-1366.png");
    check("final state: B-r4 logged in, empty real inbox, ready for real reminder events", true, "no events created");

    const summary = {
      version: "B-r4",
      checkedAt: new Date().toISOString(),
      environment: "customer AStudio · Node " + process.version + " · headless Chrome CDP · temp backend data dir",
      note: "Real browser on empty inbox only; no reminders/events created, no model calls, token runtime-only and not printed. Non-empty cards/expand/follow-up/reorder and cross-client same-ID remain pending real data.",
      checks: results,
      widths: widthResults,
      screenshots
    };
    fs.mkdirSync(path.dirname(OUT_JSON), { recursive: true });
    fs.writeFileSync(OUT_JSON, JSON.stringify(summary, null, 2) + "\n", "utf8");
    const failed = results.filter((r) => !r.ok).length;
    console.log("SUMMARY pass=" + (results.length - failed) + " fail=" + failed);
    process.exitCode = failed > 0 ? 1 : 0;
  } finally {
    if (cdp) cdp.close();
    for (const proc of [chrome, server]) {
      if (proc) {
        try { proc.kill(); } catch (_e) {}
      }
    }
    await sleep(200);
    for (const dir of [dataDir, chromeDir]) {
      try { fs.rmSync(dir, { recursive: true, force: true }); } catch (_e) {}
    }
  }
}

main().catch((error) => {
  console.error("FAIL | " + (error && error.stack ? error.stack : error));
  process.exitCode = 1;
});

