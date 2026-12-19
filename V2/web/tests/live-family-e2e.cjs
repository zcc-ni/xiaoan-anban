"use strict";

/**
 * B20 live behavior check:
 * - real V2/web/family/app.js inside a simulated DOM
 * - real Node fetch against a real Anady V2 backend process and SQLite DB
 * - real wall-clock timers (2000ms serial polling)
 *
 * This is NOT a real browser run and does not replace A-side device/browser
 * verification. It exists to make latency, disconnect recovery, and
 * reconciliation measurable without the browser tool's password-field guard.
 */

const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const fs = require("node:fs");
const net = require("node:net");
const os = require("node:os");
const path = require("node:path");
const { spawn } = require("node:child_process");
const { createLiveApp, waitFor, collectText } = require("./live-dom.cjs");

const SERVER_SCRIPT = path.resolve(__dirname, "../../backend/server.py");
const ROOT_DIR = path.resolve(__dirname, "../../..");
const REPAIR_SUMMARY = "家里可能需要修灯，方便时联系确认。";
const ALERT_SUMMARY = "老人端检测到可能的安全求助，请立即联系确认。";

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function findPython() {
  const candidates = [];
  if (process.env.ANBAN_PYTHON) {
    candidates.push(process.env.ANBAN_PYTHON);
  }
  const home = process.env.USERPROFILE || process.env.HOME;
  if (home) {
    candidates.push(
      path.join(
        home,
        ".cache",
        "acode-runtimes",
        "acode-primary-runtime",
        "dependencies",
        "python",
        "python.exe"
      ),
      path.join(
        home,
        ".cache",
        "acode-runtimes",
        "acode-primary-runtime",
        "dependencies",
        "python",
        "bin",
        "python"
      )
    );
  }
  candidates.push("python", "python3");
  for (const candidate of candidates) {
    if (candidate === "python" || candidate === "python3") {
      return candidate;
    }
    if (fs.existsSync(candidate)) {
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

function startServer(python, port, dataDir, env) {
  const child = spawn(
    python,
    [
      "-B",
      SERVER_SCRIPT,
      "--host",
      "127.0.0.1",
      "--port",
      String(port),
      "--data-dir",
      dataDir,
      "--quiet"
    ],
    {
      cwd: ROOT_DIR,
      env,
      windowsHide: true,
      stdio: ["ignore", "pipe", "pipe"]
    }
  );
  let logs = "";
  const append = (chunk) => {
    logs = (logs + chunk.toString()).slice(-4000);
  };
  child.stdout.on("data", append);
  child.stderr.on("data", append);
  return {
    child,
    getLogs: () => logs
  };
}

function stopServer(server) {
  return new Promise((resolve) => {
    if (!server || !server.child || server.child.exitCode !== null) {
      resolve();
      return;
    }
    let finished = false;
    const finish = () => {
      if (finished) {
        return;
      }
      finished = true;
      clearTimeout(timer);
      resolve();
    };
    const timer = setTimeout(() => {
      try {
        server.child.kill("SIGKILL");
      } catch (_error) {
        /* ignore */
      }
      finish();
    }, 3000);
    server.child.once("exit", finish);
    try {
      server.child.kill();
    } catch (_error) {
      finish();
    }
  });
}

async function fetchHealth(baseUrl, timeoutMs) {
  const response = await fetch(baseUrl + "/api/v1/health", {
    signal: AbortSignal.timeout(timeoutMs || 500)
  });
  const body = await response.json();
  return response.status === 200 && body && body.ok === true;
}

async function waitHealth(baseUrl, server, timeoutMs) {
  const deadline = Date.now() + (timeoutMs || 8000);
  let lastError = null;
  while (Date.now() < deadline) {
    if (server.child.exitCode !== null) {
      throw new Error("backend exited before health check: " + server.getLogs());
    }
    try {
      if (await fetchHealth(baseUrl, 400)) {
        return;
      }
    } catch (error) {
      lastError = error;
    }
    await sleep(70);
  }
  throw new Error(
    "backend health timeout: " + (lastError ? lastError.message : "not ready") + " logs=" + server.getLogs()
  );
}

async function waitDown(baseUrl, timeoutMs) {
  const deadline = Date.now() + (timeoutMs || 4000);
  while (Date.now() < deadline) {
    try {
      await fetchHealth(baseUrl, 250);
    } catch (_error) {
      return;
    }
    await sleep(50);
  }
  throw new Error("backend still reachable after stop");
}

function makeReport(eventId, options) {
  const opts = options || {};
  const intent = opts.intent || "OPEN";
  const alert = intent === "ALERT";
  const payload = {
    eventId,
    sessionId: "sess-b20-live-e2e",
    version: 1,
    source: "android_mic",
    segment: {
      startedAt: new Date().toISOString(),
      startMs: 0,
      endMs: 5600
    },
    needReminder: alert || intent === "OPEN",
    topic: alert ? "URGENT" : "REPAIR",
    intent,
    priority: alert ? "URGENT" : "NORMAL",
    summary: alert ? ALERT_SUMMARY : intent === "OPEN" ? REPAIR_SUMMARY : ""
  };
  if (intent === "RESOLVED" || intent === "DENY") {
    payload.targetReminderId = opts.target;
  }
  return payload;
}

async function api(baseUrl, method, pathname, options) {
  const opts = options || {};
  const headers = {};
  if (opts.token) {
    headers.Authorization = "Bearer " + opts.token;
  }
  let body;
  if (opts.body !== undefined) {
    headers["Content-Type"] = "application/json; charset=utf-8";
    body = JSON.stringify(opts.body);
  }
  const startedAt = performance.now();
  const response = await fetch(baseUrl + pathname, { method, headers, body });
  const responseAt = performance.now();
  let data = null;
  try {
    data = await response.json();
  } catch (_error) {
    data = null;
  }
  return {
    status: response.status,
    data,
    startedAt,
    responseAt,
    durationMs: responseAt - startedAt
  };
}

function cardIds(container) {
  return container.children.map((card) => card.dataset.reminderId);
}

function waitForCard(app, reminderId, present, timeoutMs) {
  const deadline = Date.now() + (timeoutMs || 4500);
  return (async () => {
    while (Date.now() < deadline) {
      const inPending = cardIds(app.$("pending-list")).includes(reminderId);
      const inFollowed = cardIds(app.$("followed-list")).includes(reminderId);
      if (present ? inPending || inFollowed : !inPending && !inFollowed) {
        return performance.now();
      }
      await sleep(15);
    }
    throw new Error(
      "timed out waiting for card " + reminderId + " present=" + present
    );
  })();
}

async function run(report) {
  const python = findPython();
  const port = await getFreePort();
  const baseUrl = "http://127.0.0.1:" + port;
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), "anban-b20-live-"));
  const elderToken = "elder-" + crypto.randomBytes(24).toString("base64url");
  const familyToken = "family-" + crypto.randomBytes(24).toString("base64url");
  const env = Object.assign({}, process.env, {
    ANBAN_ELDER_TOKEN: elderToken,
    ANBAN_FAMILY_TOKEN: familyToken,
    PYTHONDONTWRITEBYTECODE: "1"
  });

  let server = null;
  let app = null;

  try {
    server = startServer(python, port, dataDir, env);
    await waitHealth(baseUrl, server, 8000);
    report.assertions.push({ name: "backend_started_on_ephemeral_local_port", status: "PASS" });

    app = createLiveApp(baseUrl);
    app.submitToken(familyToken);
    await waitFor(
      () =>
        app.$("dashboard").hidden === false &&
        app.$("overall-empty").hidden === false &&
        app.$("auth-panel").hidden === true,
      { timeout: 5000, interval: 15 }
    );
    assert.equal(app.$("family-token").value, "");
    assert.equal(app.$("pending-list").children.length, 0);
    assert.equal(
      app.calls.filter((call) => call.method === "GET" && call.path === "/api/v1/inbox").length >= 1,
      true
    );
    assert.equal(app.calls.every((call) => call.hasAuthorization), true);
    report.assertions.push({
      name: "initial_load_empty_state_with_bearer_and_memory_token",
      status: "PASS"
    });

    const latencySamples = [];
    async function createAndMeasure(name, eventId, options) {
      const payload = makeReport(eventId, options);
      const requestStart = performance.now();
      const created = await api(baseUrl, "POST", "/api/v1/voice/reports", {
        token: elderToken,
        body: payload
      });
      assert.equal(created.status, 200, JSON.stringify(created.data));
      assert.equal(created.data.result, "CREATED", JSON.stringify(created.data));
      const reminderId = created.data.reminderId;
      const visibleAt = await waitForCard(app, reminderId, true, 5000);
      const sample = {
        name,
        eventId,
        reminderId,
        backendWriteMs: Number(created.durationMs.toFixed(2)),
        responseToDomMs: Number((visibleAt - created.responseAt).toFixed(2)),
        requestToDomMs: Number((visibleAt - requestStart).toFixed(2)),
        targetMaxMs: 3000
      };
      latencySamples.push(sample);
      assert.ok(
        sample.responseToDomMs <= sample.targetMaxMs,
        "latency exceeded 3000ms: " + JSON.stringify(sample)
      );
      return reminderId;
    }

    const normal1 = await createAndMeasure("normal_1", "evt-live-n1");
    const normal2 = await createAndMeasure("normal_2", "evt-live-n2");
    const urgent = await createAndMeasure("urgent_alert", "evt-live-u1", {
      intent: "ALERT"
    });
    report.latencySamples = latencySamples;
    report.assertions.push({
      name: "write_to_page_visible_under_3000ms_for_three_events",
      status: "PASS"
    });

    let pendingIds = cardIds(app.$("pending-list"));
    assert.equal(pendingIds.length, 3);
    assert.equal(pendingIds[0], urgent, "urgent card must be first");
    assert.equal(app.$("urgent-banner").hidden, false);
    assert.ok(app.$("urgent-title").textContent.includes("1 条紧急安全求助"));
    assert.equal(app.$("stat-pending").textContent, "3");
    assert.equal(app.$("stat-urgent").textContent, "1");
    assert.equal(new Set(pendingIds).size, 3);
    report.assertions.push({
      name: "two_repairs_and_urgent_coexist_with_urgent_pinned",
      status: "PASS"
    });

    // Web follow-up on normal1 (same behavior a human clicks in the page).
    const followStart = performance.now();
    const beforeFollowCalls = app.calls.length;
    const followButton = app
      .followButtons("pending-list")
      .find((button) => button.dataset.reminderId === normal1);
    assert.ok(followButton, "follow-up button for normal1 not found");
    app.$("pending-list").dispatch("click", { target: followButton });
    await waitFor(
      () =>
        cardIds(app.$("followed-list")).includes(normal1) &&
        !cardIds(app.$("pending-list")).includes(normal1),
      { timeout: 5000, interval: 20 }
    );
    const followVisibleAt = performance.now();
    await waitFor(
      () => app.$("stat-pending").textContent === "2" && app.$("stat-followed").textContent === "1",
      { timeout: 2000, interval: 15 }
    );
    assert.ok(app.$("action-feedback").textContent.includes(normal1));
    assert.equal(
      app.calls
        .slice(beforeFollowCalls)
        .some(
          (call) =>
            call.method === "POST" && call.path === "/api/v1/inbox/" + normal1 + "/follow-up"
        ),
      true
    );
    const afterFollow = await api(baseUrl, "GET", "/api/v1/inbox", { token: familyToken });
    const afterFollowById = Object.fromEntries(afterFollow.data.items.map((item) => [item.id, item]));
    assert.equal(afterFollowById[normal1].status, "FOLLOWED_UP");
    assert.equal(afterFollowById[normal2].status, "OPEN");
    assert.equal(afterFollowById[urgent].status, "OPEN");
    report.followUp = {
      reminderId: normal1,
      actionToDomMs: Number((followVisibleAt - followStart).toFixed(2)),
      pending: 2,
      followed: 1,
      status: "PASS"
    };
    report.assertions.push({
      name: "page_follow_up_marks_only_target_and_refreshes",
      status: "PASS"
    });

    // Disconnect: kill backend, next poll must fail but keep the last good list.
    const pendingBeforeDown = cardIds(app.$("pending-list"));
    const followedBeforeDown = cardIds(app.$("followed-list"));
    const stopStarted = performance.now();
    await stopServer(server);
    await waitDown(baseUrl, 4000);
    await waitFor(
      () =>
        app.$("offline-banner").hidden === false &&
        app.$("offline-title").textContent.includes("连接中断"),
      { timeout: 5500, interval: 25 }
    );
    const offlineAt = performance.now();
    assert.deepEqual(cardIds(app.$("pending-list")), pendingBeforeDown);
    assert.deepEqual(cardIds(app.$("followed-list")), followedBeforeDown);
    assert.equal(app.$("stat-pending").textContent, "2");
    assert.equal(app.$("stat-followed").textContent, "1");
    assert.equal(app.$("urgent-banner").hidden, false);
    const offlineState = {
      disconnectToOfflineDetectedMs: Number((offlineAt - stopStarted).toFixed(2)),
      retainedPendingIds: pendingBeforeDown,
      retainedFollowedIds: followedBeforeDown,
      retryButtonPresent: Boolean(app.$("offline-retry-btn")),
      retryButtonDisabled: app.$("offline-retry-btn").disabled
    };
    report.disconnect = offlineState;
    report.assertions.push({
      name: "disconnect_preserves_last_good_list_and_marks_offline",
      status: "PASS"
    });

    // Restart against the same data dir/port: persisted data + automatic reconnect.
    const restartStarted = performance.now();
    server = startServer(python, port, dataDir, env);
    await waitHealth(baseUrl, server, 8000);
    await waitFor(
      () =>
        app.$("offline-banner").hidden === true &&
        app.$("connection-label").textContent.includes("已连接"),
      { timeout: 6500, interval: 25 }
    );
    const recoveredAt = performance.now();
    assert.deepEqual(cardIds(app.$("pending-list")), pendingBeforeDown);
    assert.deepEqual(cardIds(app.$("followed-list")), followedBeforeDown);
    const allIdsAfterRecovery = cardIds(app.$("pending-list")).concat(
      cardIds(app.$("followed-list"))
    );
    assert.equal(allIdsAfterRecovery.length, 3);
    assert.equal(new Set(allIdsAfterRecovery).size, 3);
    report.recovery = {
      restartToReconnectedMs: Number((recoveredAt - restartStarted).toFixed(2)),
      retainedPendingIds: cardIds(app.$("pending-list")),
      retainedFollowedIds: cardIds(app.$("followed-list")),
      duplicates: false
    };
    report.assertions.push({
      name: "restart_auto_reconnects_and_reconciles_without_duplicates",
      status: "PASS"
    });

    // Reconcile server-side change while app is running: resolve normal2.
    const resolvePayload = makeReport("evt-live-resolve-n2", {
      intent: "RESOLVED",
      target: normal2
    });
    const resolveStart = performance.now();
    const resolved = await api(baseUrl, "POST", "/api/v1/voice/reports", {
      token: elderToken,
      body: resolvePayload
    });
    assert.equal(resolved.status, 200);
    assert.equal(resolved.data.result, "RESOLVED");
    const removedAt = await waitForCard(app, normal2, false, 4500);
    const resolveLatencyMs = Number((removedAt - resolved.responseAt).toFixed(2));
    assert.ok(resolveLatencyMs <= 3000, "resolve visibility exceeded 3000ms");
    assert.deepEqual(cardIds(app.$("pending-list")), [urgent]);
    assert.deepEqual(cardIds(app.$("followed-list")), [normal1]);
    assert.equal(app.$("stat-pending").textContent, "1");
    assert.equal(app.$("stat-followed").textContent, "1");
    assert.equal(app.$("urgent-banner").hidden, false);

    // Recreate a normal reminder and confirm it appears; then exact replay of the
    // original eventId must not add a duplicate card after a poll cycle.
    const create3 = makeReport("evt-live-n3");
    const create3At = performance.now();
    const created3 = await api(baseUrl, "POST", "/api/v1/voice/reports", {
      token: elderToken,
      body: create3
    });
    assert.equal(created3.data.result, "CREATED");
    const normal3 = created3.data.reminderId;
    const showedAt = await waitForCard(app, normal3, true, 4500);
    const create3LatencyMs = Number((showedAt - created3.responseAt).toFixed(2));
    assert.ok(create3LatencyMs <= 3000, "post-reconnect create visibility exceeded 3000ms");
    assert.equal(cardIds(app.$("pending-list"))[0], urgent);
    assert.equal(cardIds(app.$("pending-list")).length, 2);
    assert.equal(cardIds(app.$("followed-list")).length, 1);

    const replay = await api(baseUrl, "POST", "/api/v1/voice/reports", {
      token: elderToken,
      body: create3
    });
    assert.equal(replay.status, 200);
    assert.equal(replay.data.result, "DUPLICATE");
    assert.equal(replay.data.reminderId, normal3);
    await sleep(2300);
    assert.equal(cardIds(app.$("pending-list")).filter((id) => id === normal3).length, 1);
    assert.equal(cardIds(app.$("pending-list")).length, 2);
    assert.equal(cardIds(app.$("followed-list")).length, 1);

    report.reconcile = {
      resolveToDomMs: resolveLatencyMs,
      createToDomMs: create3LatencyMs,
      pendingIds: cardIds(app.$("pending-list")),
      followedIds: cardIds(app.$("followed-list")),
      duplicateReplayAddedCard: false
    };
    report.assertions.push({
      name: "post_reconnect_resolve_create_and_duplicate_replay_reconcile_by_id",
      status: "PASS"
    });

    // Disconnect button stops polling completely.
    const callsBeforeDisconnect = app.calls.length;
    app.disconnect();
    assert.equal(app.$("auth-panel").hidden, false);
    assert.equal(app.$("dashboard").hidden, true);
    assert.equal(app.$("family-token").value, "");
    await sleep(2300);
    assert.equal(app.calls.length, callsBeforeDisconnect, "polling continued after disconnect");
    report.assertions.push({
      name: "disconnect_button_stops_polling_and_clears_memory_token",
      status: "PASS"
    });
  } finally {
    if (app) {
      try {
        app.disconnect();
      } catch (_error) {
        /* ignore cleanup */
      }
    }
    await stopServer(server);
    try {
      const normalizedTemp = path.resolve(os.tmpdir());
      const normalizedDir = path.resolve(dataDir);
      if (
        normalizedDir.startsWith(normalizedTemp + path.sep) &&
        path.basename(normalizedDir).startsWith("anban-b20-live-")
      ) {
        fs.rmSync(normalizedDir, { recursive: true, force: true });
      }
    } catch (_error) {
      /* ignore cleanup */
    }
  }
}

async function main() {
  const reportIndex = process.argv.indexOf("--report");
  const reportPath = reportIndex >= 0 ? process.argv[reportIndex + 1] : null;
  const startedAt = new Date().toISOString();
  const clock = performance.now();
  const report = {
    suite: "B20 live app.js + real backend latency/recovery",
    version: "B-r2",
    startedAt,
    status: "FAIL",
    classification: {
      appCode: "real V2/web/family/app.js in simulated DOM (live-dom.cjs)",
      network: "real HTTP fetch to real local Python backend",
      database: "real temp SQLite DB",
      timers: "real wall-clock timers, 2000ms serial polling",
      realBrowser: false,
      realAndroid: false,
      limitation:
        "AStudio built-in browser blocks automated input into password fields; this run does not replace real browser login or A-side real-phone checks."
    },
    latencySamples: [],
    assertions: []
  };

  try {
    await run(report);
    report.status = "PASS";
  } catch (error) {
    report.status = "FAIL";
    report.error = String(error && error.stack ? error.stack : error).slice(0, 2000);
    console.error(error && error.stack ? error.stack : error);
    process.exitCode = 1;
  } finally {
    report.durationSeconds = Number(((performance.now() - clock) / 1000).toFixed(3));
  }

  if (reportPath) {
    fs.mkdirSync(path.dirname(reportPath), { recursive: true });
    fs.writeFileSync(reportPath, JSON.stringify(report, null, 2) + "\n", "utf8");
  }
  console.log(
    JSON.stringify({
      suite: report.suite,
      version: report.version,
      status: report.status,
      durationSeconds: report.durationSeconds,
      latencySamples: report.latencySamples,
      assertions: report.assertions.length
    })
  );
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
