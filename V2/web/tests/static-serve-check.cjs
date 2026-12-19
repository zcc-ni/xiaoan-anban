"use strict";

/**
 * B40 static serving check.
 * Starts the unchanged backend on an ephemeral local port with a temp data dir,
 * fetches /family and its same-origin assets, and verifies status headers only.
 * It does NOT create events, log in, call the model, or read any real token.
 */

const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const fs = require("node:fs");
const net = require("node:net");
const os = require("node:os");
const path = require("node:path");
const { spawn } = require("node:child_process");

const SERVER_SCRIPT = path.resolve(__dirname, "../../backend/server.py");
const ROOT_DIR = path.resolve(__dirname, "../../..");

function findPython() {
  const home = process.env.USERPROFILE || process.env.HOME || "";
  const candidates = [
    process.env.ANBAN_PYTHON,
    home ? path.join(home, ".dsh", "dsh-runtimes", "dsh-primary-runtime", "dependencies", "python", "python.exe") : null,
    home ? path.join(home, ".cache", "acode-runtimes", "acode-primary-runtime", "dependencies", "python", "python.exe") : null,
    "python"
  ].filter(Boolean);
  for (const candidate of candidates) {
    if (candidate === "python" || fs.existsSync(candidate)) {
      return candidate;
    }
  }
  return "python";
}

function getFreePort() {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.unref();
    server.on("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const port = server.address().port;
      server.close(() => resolve(port));
    });
  });
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function main() {
  const python = findPython();
  const port = await getFreePort();
  const baseUrl = "http://127.0.0.1:" + port;
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), "anban-b40-static-"));
  const env = Object.assign({}, process.env, {
    ANBAN_ELDER_TOKEN: "elder-" + crypto.randomBytes(16).toString("base64url"),
    ANBAN_FAMILY_TOKEN: "family-" + crypto.randomBytes(16).toString("base64url"),
    PYTHONDONTWRITEBYTECODE: "1"
  });
  const child = spawn(
    python,
    ["-B", SERVER_SCRIPT, "--host", "127.0.0.1", "--port", String(port), "--data-dir", dataDir, "--quiet"],
    { cwd: ROOT_DIR, env, windowsHide: true, stdio: ["ignore", "pipe", "pipe"] }
  );
  let logs = "";
  child.stdout.on("data", (chunk) => { logs = (logs + chunk).slice(-2000); });
  child.stderr.on("data", (chunk) => { logs = (logs + chunk).slice(-2000); });

  let healthy = false;
  const deadline = Date.now() + 8000;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(baseUrl + "/api/v1/health", { signal: AbortSignal.timeout(500) });
      const body = await res.json();
      if (res.status === 200 && body && body.ok === true) {
        healthy = true;
        break;
      }
    } catch (_error) {
      /* retry */
    }
    await sleep(60);
  }
  try {
    assert.equal(healthy, true, "backend did not become healthy: " + logs);

    const page = await fetch(baseUrl + "/family");
    const html = await page.text();
    assert.equal(page.status, 200);
    assert.match(page.headers.get("content-type") || "", /text\/html/);
    const csp = page.headers.get("content-security-policy") || "";
    assert.match(csp, /default-src 'self'/);
    assert.match(csp, /script-src 'self'/);
    for (const token of [
      'id="auth-panel"',
      'id="family-token"',
      '家里的事',
      'id="service-delegate"',
      'id="service-decision"',
      '请小安帮忙',
      '暂未开放',
      'id="filter-all"',
      'id="filter-open"',
      'id="filter-followed"',
      'id="reminder-list"',
      'id="empty-state"',
      'id="offline-banner"',
      'id="urgent-hint"'
    ]) {
      assert.ok(html.includes(token), "index.html missing " + token);
    }
    assert.equal(html.includes("style="), false, "no inline style attributes");
    assert.equal(/<script(?![^>]*\bsrc=)[^>]*>/i.test(html), false, "no inline scripts");

    const assets = [
      ["/family/styles.css", /text\/css/, ["#1C2A27", "#0E6B5C", "@media (max-width: 560px)", ".service-box", ".card-details"]],
      ["/family/family-core.js", /javascript/, ["shouldShowUrgentHint", "filterItems", "emptyCopy", "priorityLabel"]],
      ["/family/app.js", /javascript/, ["POLL_INTERVAL_MS = 2000", "urgent-jump-btn", "连接中断 · 保留上次列表", "toggle-card"]]
    ];
    const report = {
      version: "B-r4",
      checkedAt: new Date().toISOString(),
      healthy,
      pageStatus: page.status,
      cspHasSelfOnlyScripts: true,
      assets: []
    };
    for (const [pathname, typePattern, markers] of assets) {
      const res = await fetch(baseUrl + pathname);
      const body = await res.text();
      assert.equal(res.status, 200, pathname);
      assert.match(res.headers.get("content-type") || "", typePattern, pathname);
      for (const marker of markers) {
        assert.ok(body.includes(marker), pathname + " missing " + marker);
      }
      report.assets.push({ pathname, status: res.status, bytes: Buffer.byteLength(body) });
    }
    console.log("PASS | static serving /family + 3 same-origin assets (no events created)");
    console.log(JSON.stringify(report));
  } finally {
    try {
      child.kill();
    } catch (_error) {
      /* ignore */
    }
    try {
      fs.rmSync(dataDir, { recursive: true, force: true });
    } catch (_error) {
      /* ignore */
    }
  }
}

main().catch((error) => {
  console.error("FAIL | " + (error && error.stack ? error.stack : error));
  process.exitCode = 1;
});
