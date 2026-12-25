"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const core = require("../family/family-core.js");

const WEB_DIR = path.resolve(__dirname, "..");
const FAMILY_DIR = path.join(WEB_DIR, "family");
const INDEX_HTML = fs.readFileSync(path.join(FAMILY_DIR, "index.html"), "utf8");
const APP_JS = fs.readFileSync(path.join(FAMILY_DIR, "app.js"), "utf8");
const STYLES_CSS = fs.readFileSync(path.join(FAMILY_DIR, "styles.css"), "utf8");
const CORE_JS = fs.readFileSync(path.join(FAMILY_DIR, "family-core.js"), "utf8");

function item(id, overrides) {
  return Object.assign(
    {
      id,
      category: "REPAIR",
      summary: "家里可能需要修灯，方便时联系确认。",
      status: "OPEN",
      createdAt: "2026-12-18T12:00:00Z",
      priority: "NORMAL"
    },
    overrides || {}
  );
}

function makeResponse(status, body) {
  const text =
    body === undefined
      ? ""
      : typeof body === "string"
        ? body
        : JSON.stringify(body);
  return {
    ok: status >= 200 && status < 300,
    status,
    text: () => Promise.resolve(text)
  };
}

function createDeferred() {
  let resolvePromise;
  let rejectPromise;
  const promise = new Promise((resolve, reject) => {
    resolvePromise = resolve;
    rejectPromise = reject;
  });
  return {
    promise,
    respond(status, body) {
      resolvePromise(makeResponse(status, body));
    },
    fail(error) {
      rejectPromise(error);
    }
  };
}

class FakeElement {
  constructor(tagName, id) {
    this.tagName = String(tagName || "div").toUpperCase();
    this.id = id || "";
    this.children = [];
    this.parentNode = null;
    this.attributes = {};
    this.className = "";
    this.textContent = "";
    this.value = "";
    this.hidden = false;
    this.disabled = false;
    this.listeners = {};
    this.scrolledIntoView = false;
    this.focused = false;
    const self = this;
    this.dataset = new Proxy(
      {},
      {
        set(target, prop, value) {
          target[prop] = String(value);
          const attr = "data-" + String(prop).replace(/[A-Z]/g, (m) => "-" + m.toLowerCase());
          self.attributes[attr] = String(value);
          return true;
        }
      }
    );
  }

  get classList() {
    const self = this;
    return {
      add(...names) {
        const set = new Set(self.className.split(/\s+/).filter(Boolean));
        names.forEach((name) => set.add(name));
        self.className = Array.from(set).join(" ");
      },
      remove(...names) {
        const set = new Set(self.className.split(/\s+/).filter(Boolean));
        names.forEach((name) => set.delete(name));
        self.className = Array.from(set).join(" ");
      },
      contains(name) {
        return self.className.split(/\s+/).includes(name);
      }
    };
  }

  setAttribute(name, value) {
    this.attributes[name] = String(value);
  }

  getAttribute(name) {
    return Object.prototype.hasOwnProperty.call(this.attributes, name)
      ? this.attributes[name]
      : null;
  }

  append(...nodes) {
    for (const node of nodes) {
      if (!node || typeof node !== "object") {
        continue;
      }
      node.parentNode = this;
      this.children.push(node);
    }
  }

  replaceChildren(...nodes) {
    this.children.forEach((child) => {
      child.parentNode = null;
    });
    this.children = [];
    this.append(...nodes);
  }

  addEventListener(type, handler) {
    if (!this.listeners[type]) {
      this.listeners[type] = [];
    }
    this.listeners[type].push(handler);
  }

  dispatch(type, extra) {
    const event = Object.assign(
      {
        defaultPrevented: false,
        preventDefault() {
          this.defaultPrevented = true;
        }
      },
      extra || {}
    );
    for (const handler of this.listeners[type] || []) {
      handler(event);
    }
  }

  contains(node) {
    let current = node;
    while (current) {
      if (current === this) {
        return true;
      }
      current = current.parentNode;
    }
    return false;
  }

  closest(selector) {
    const m = /^button\[data-action='([^']+)'\]$/.exec(String(selector || ""));
    if (m && this.tagName === "BUTTON" && this.dataset.action === m[1]) {
      return this;
    }
    return null;
  }

  focus() {
    this.focused = true;
    if (activeDocument) {
      activeDocument.activeElement = this;
    }
  }

  scrollIntoView() {
    this.scrolledIntoView = true;
  }
}

let activeDocument = null;

function collectText(node) {
  let text = node.textContent || "";
  for (const child of node.children || []) {
    text += " " + collectText(child);
  }
  return text.replace(/\s+/g, " ").trim();
}

function isVisible(node) {
  let current = node;
  while (current) {
    if (current.hidden) {
      return false;
    }
    current = current.parentNode;
  }
  return true;
}

// 只收集未隐藏子树中的可见文本；hidden 的展开详情不进入收起态文本。
function visibleText(node) {
  if (!node || node.hidden) {
    return "";
  }
  let text = node.textContent || "";
  for (const child of node.children || []) {
    if (!child.hidden) {
      text += " " + visibleText(child);
    }
  }
  return text.replace(/\s+/g, " ").trim();
}

function findAll(node, predicate, out) {
  const results = out || [];
  if (predicate(node)) {
    results.push(node);
  }
  for (const child of node.children || []) {
    findAll(child, predicate, results);
  }
  return results;
}

function createApp() {
  const elements = new Map();
  const tagPattern = /<([a-z0-9-]+)([^>]*\bid="([^"]+)"[^>]*)>/gi;
  let match;
  while ((match = tagPattern.exec(INDEX_HTML)) !== null) {
    const tagName = match[1];
    const attrs = match[2];
    const id = match[3];
    const element = new FakeElement(tagName, id);
    const attrPattern = /([a-zA-Z0-9:_-]+)(?:="([^"]*)")?/g;
    let attrMatch;
    while ((attrMatch = attrPattern.exec(attrs)) !== null) {
      const attrName = attrMatch[1];
      if (attrName === "id") {
        continue;
      }
      const attrValue = attrMatch[2] === undefined ? "" : attrMatch[2];
      element.attributes[attrName] = attrValue;
      if (attrName === "hidden") {
        element.hidden = true;
      }
      if (attrName === "disabled") {
        element.disabled = true;
      }
    }
    elements.set(id, element);
  }

  const documentListeners = {};
  const document = {
    hidden: false,
    activeElement: null,
    getElementById(id) {
      if (!elements.has(id)) {
        throw new Error("Missing element in HTML: " + id);
      }
      return elements.get(id);
    },
    createElement(tagName) {
      return new FakeElement(tagName);
    },
    createElementNS(_ns, tagName) {
      return new FakeElement(tagName);
    },
    addEventListener(type, handler) {
      if (!documentListeners[type]) {
        documentListeners[type] = [];
      }
      documentListeners[type].push(handler);
    },
    dispatch(type) {
      for (const handler of documentListeners[type] || []) {
        handler({});
      }
    }
  };
  activeDocument = document;

  let clock = 0;
  let nextTimerId = 1;
  const timers = new Map();
  function fakeSetTimeout(fn, delay) {
    const id = nextTimerId++;
    timers.set(id, { at: clock + (Number(delay) || 0), fn });
    return id;
  }
  function fakeClearTimeout(id) {
    timers.delete(id);
  }

  const calls = [];
  const scrollCalls = [];
  let fetchPlan = () => ({ status: 200, body: { items: [] } });

  function fakeFetch(resource, options) {
    const opts = options || {};
    const call = {
      path: resource,
      method: opts.method || "GET",
      headers: Object.assign({}, opts.headers || {}),
      body: opts.body,
      at: clock,
      signal: opts.signal
    };
    calls.push(call);
    const planned = fetchPlan(call, calls.length - 1);
    if (planned && typeof planned.then === "function") {
      return planned;
    }
    if (planned && planned.reject) {
      return Promise.reject(planned.reject);
    }
    return Promise.resolve(
      makeResponse(planned.status === undefined ? 200 : planned.status, planned.body)
    );
  }

  const windowObject = {
    AnbanFamilyCore: core,
    setTimeout: fakeSetTimeout,
    clearTimeout: fakeClearTimeout,
    scrollY: 0,
    scrollX: 0,
    scrollTo(x, y) {
      windowObject.scrollY = y;
      scrollCalls.push(y);
    }
  };
  const sandbox = {
    window: windowObject,
    document,
    fetch: fakeFetch,
    AbortController,
    console,
    Set,
    Promise,
    Object,
    Date,
    JSON,
    Error,
    Number,
    String,
    Boolean,
    Array
  };
  vm.runInNewContext(APP_JS, sandbox, { filename: "app.js" });

  async function flush() {
    for (let i = 0; i < 24; i += 1) {
      await Promise.resolve();
    }
  }

  async function advance(ms) {
    const target = clock + ms;
    let guard = 0;
    while (true) {
      await flush();
      let chosenId = null;
      let chosen = null;
      for (const [id, timer] of timers) {
        if (timer.at > target) {
          continue;
        }
        if (chosen === null || timer.at < chosen.at || (timer.at === chosen.at && id < chosenId)) {
          chosen = timer;
          chosenId = id;
        }
      }
      if (chosen === null) {
        break;
      }
      timers.delete(chosenId);
      clock = chosen.at;
      chosen.fn();
      await flush();
      guard += 1;
      if (guard > 240) {
        throw new Error("timer loop guard exceeded");
      }
    }
    clock = target;
    await flush();
  }

  function setPlan(planner) {
    fetchPlan = planner;
  }

  function get(id) {
    return elements.get(id);
  }

  function submitToken(token) {
    get("family-token").value = token;
    get("auth-form").dispatch("submit");
  }

  function clickFilter(filter) {
    get("filter-" + filter).dispatch("click");
  }

  function pressFilterKey(key) {
    let prevented = false;
    get("filter-row").dispatch("keydown", {
      key,
      preventDefault() {
        prevented = true;
      }
    });
    return prevented;
  }

  function cards() {
    return get("reminder-list").children.slice();
  }

  function followButtons() {
    return findAll(
      get("reminder-list"),
      (node) =>
        node.tagName === "BUTTON" &&
        node.dataset.action === "follow-up" &&
        isVisible(node)
    );
  }

  function followButton(id) {
    return followButtons().find((button) => button.dataset.reminderId === id) || null;
  }

  function clickFollow(id) {
    const button = followButton(id);
    if (!button) {
      throw new Error("follow button not found for " + id);
    }
    get("reminder-list").dispatch("click", { target: button });
  }

  function toggleButton(id) {
    return findAll(
      get("reminder-list"),
      (node) =>
        node.tagName === "BUTTON" &&
        node.dataset.action === "toggle-card" &&
        node.dataset.reminderId === id
    )[0] || null;
  }

  function toggleCard(id) {
    const button = toggleButton(id);
    if (!button) {
      throw new Error("toggle button not found for " + id);
    }
    // 真实浏览器点击按钮会先聚焦，再触发 click；模拟同样顺序以验证焦点保持。
    button.focus();
    get("reminder-list").dispatch("click", { target: button });
  }

  function cardById(id) {
    return cards().find((card) => card.dataset.reminderId === id) || null;
  }

  return {
    $: get,
    window: windowObject,
    calls,
    scrollCalls,
    timers,
    document,
    setPlan,
    deferred: createDeferred,
    flush,
    advance,
    submitToken,
    clickFilter,
    pressFilterKey,
    cards,
    cardById,
    followButtons,
    followButton,
    clickFollow,
    toggleButton,
    toggleCard,
    text: (node) => visibleText(node),
    rawText: (node) => collectText(node),
    get clock() {
      return clock;
    }
  };
}

const tests = [];
function test(name, fn) {
  tests.push({ name, fn });
}

const URGENT_TIP = "可能的安全求助，请立即联系确认；情况紧急请拨打 120。小安不做医疗诊断。";
const FOLLOW_DONE = "已跟进 · 提醒仍保留";
const FOLLOW_NOTE = "只标记你已跟进，不会关闭家人的事项。";

function urgentItem(id, overrides) {
  return item(id, Object.assign({
    category: "URGENT",
    priority: "URGENT",
    summary: "老人端检测到可能的安全求助，请立即联系确认。"
  }, overrides || {}));
}

test("core: validates payload, pins open urgent, filters, V3 empty copy, priority and time", () => {
  const parsed = core.parseInboxPayload({
    items: [
      item("r-1", { createdAt: "2026-12-18T12:30:00Z" }),
      urgentItem("r-2", { createdAt: "2026-12-18T12:20:00Z" }),
      item("r-3", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:10:00Z" }),
      urgentItem("r-4", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:40:00Z" })
    ]
  });
  assert.equal(parsed.length, 4);
  assert.deepEqual(core.filterItems(parsed, "all").map((x) => x.id), ["r-2", "r-4", "r-1", "r-3"]);
  assert.deepEqual(core.filterItems(parsed, "open").map((x) => x.id), ["r-2", "r-1"]);
  assert.deepEqual(core.filterItems(parsed, "followed").map((x) => x.id), ["r-4", "r-3"]);
  assert.deepEqual(core.summarizeItems(parsed), { total: 4, pending: 2, followed: 2, urgentOpen: 1, urgentTotal: 2 });
  assert.equal(core.shouldShowUrgentHint("all", parsed), true);
  assert.equal(core.shouldShowUrgentHint("open", parsed), true);
  assert.equal(core.shouldShowUrgentHint("followed", parsed), true);
  assert.equal(core.shouldShowUrgentHint("all", [item("x")]), false);
  assert.equal(core.shouldShowUrgentHint("followed", [urgentItem("u", { status: "FOLLOWED_UP" })]), false);
  assert.deepEqual(core.emptyCopy("all", 0), { title: "暂无需要处理的事", desc: "收到的家庭提醒会显示在这里。" });
  assert.deepEqual(core.emptyCopy("open", 0), { title: "暂无需要处理的事", desc: "收到的家庭提醒会显示在这里。" });
  assert.deepEqual(core.emptyCopy("followed", 0), { title: "暂无需要处理的事", desc: "收到的家庭提醒会显示在这里。" });
  assert.deepEqual(core.emptyCopy("open", 2), { title: "待跟进的提醒都处理完了", desc: "已跟进的提醒仍保留在“已跟进”里。" });
  assert.deepEqual(core.emptyCopy("followed", 2), { title: "还没有已跟进的提醒", desc: "点击提醒卡片上的“已跟进”后会出现在这里。" });
  assert.equal(core.priorityLabel(urgentItem("u")), "紧急");
  assert.equal(core.priorityLabel(item("n")), "普通");
  assert.equal(core.buildFollowUpUrl("r-1/测试"), "/api/v1/inbox/r-1%2F%E6%B5%8B%E8%AF%95/follow-up");
  assert.throws(() => core.parseInboxPayload({ items: "bad" }), /格式/);
  assert.throws(() => core.parseInboxPayload({ items: [Object.assign(item("r-x"), { status: "CLOSED" })] }), /状态/);
  assert.throws(() => core.parseInboxPayload({ items: [Object.assign(item("r-x"), { createdAt: "not-a-date" })] }), /时间/);
  const now = new Date(2026, 11, 18, 20, 0, 0);
  assert.equal(core.formatLocalTime(new Date(2026, 11, 18, 9, 5, 7), now), "今天 09:05");
  assert.equal(core.formatLocalTime(new Date(2026, 11, 17, 23, 59, 1), now), "2026-12-17 23:59");
  assert.equal(core.formatClock(new Date(2026, 11, 18, 9, 5, 7)), "09:05:07");
  assert.equal(core.badgeLabel(item("a")), "修灯提醒");
  assert.equal(core.badgeLabel(urgentItem("u")), "紧急 · 安全求助");
  assert.equal(core.badgeLabel(item("o", { category: "OTHER" })), "其他提醒");
  assert.equal(core.categoryText("URGENT"), "安全求助");
  assert.equal(core.categoryText("REPAIR"), "修灯");
  assert.equal(core.categoryText("OTHER"), "其他");
  assert.match(core.metaText(item("a"), now), /^修灯 · .+ · 来自老人端$/);
});

test("static: self-contained CSP page, memory token, V3 structure, disabled entries and responsive rules", () => {
  assert.match(INDEX_HTML, /href="\/family\/styles\.css"/);
  assert.match(INDEX_HTML, /src="\/family\/family-core\.js"/);
  assert.match(INDEX_HTML, /src="\/family\/app\.js"/);
  assert.match(INDEX_HTML, /name="viewport"/);
  assert.doesNotMatch(INDEX_HTML, /<script(?![^>]*\bsrc=)[^>]*>/i);
  assert.doesNotMatch(INDEX_HTML, /\sstyle="/i);
  assert.doesNotMatch(INDEX_HTML, /\son[a-z]+="/i);
  assert.doesNotMatch(APP_JS + CORE_JS, /localStorage|sessionStorage|document\.cookie|indexedDB/);
  assert.doesNotMatch(APP_JS, /token\s*[=:].*location|URLSearchParams/i);
  assert.doesNotMatch(APP_JS, /service-decision/);
  assert.doesNotMatch(APP_JS + INDEX_HTML, /geolocation|getUserMedia|Notification\.requestPermission|requestPermission/);
  assert.match(STYLES_CSS, /\[hidden\]\s*\{\s*display:\s*none\s*!important;/);
  assert.match(APP_JS, /POLL_INTERVAL_MS\s*=\s*2000/);
  for (const token of ["#1C2A27", "#0E6B5C", "#E2F0EB", "#B42318", "#FFFDF8"]) {
    assert.ok(STYLES_CSS.includes(token), "missing palette token " + token);
  }
  assert.match(STYLES_CSS, /:focus-visible\s*\{/);
  assert.match(STYLES_CSS, /\.card-toggle:focus-visible\s*\{/);
  assert.match(STYLES_CSS, /\.service-box\s*\{/);
  assert.match(STYLES_CSS, /\.notice\s*\{/);
  assert.match(STYLES_CSS, /\.card-details\s*\{/);
  assert.match(STYLES_CSS, /\.page-shell\s*\{\s*width:\s*min\(100% - 32px, 840px\)/);
  assert.match(STYLES_CSS, /@media \(max-width: 560px\)/);
  for (const label of [
    "家里的事", "请小安帮忙", "给家人发建议、清单或协助打开手机设置", "需要我决定的事", "帮家人看商品，给出建议",
    "暂未开放", "家庭提醒", "只看摘要", "已跟进只表示你处理过这条提醒。", "小安只提供摘要 · 完整对话留在老人手机",
    "安伴 V2 · B-r4"
  ]) {
    assert.ok(INDEX_HTML.includes(label), "missing visible copy " + label);
  }
  assert.match(INDEX_HTML, /id="service-delegate".*aria-controls="assist"/);
  assert.match(INDEX_HTML, /<button id="service-decision"[^>]*\bdisabled\b[^>]*aria-disabled="true"[^>]*aria-label="需要我决定的事：[^"]*暂未开放"/);
  for (const p1 of ["教我做", "陪我做", "直接协助", "家庭约定"]) {
    assert.equal(INDEX_HTML.includes(p1), false, "P1 entry must stay out of P0 first screen: " + p1);
  }
  for (const bogus of ["未读数", "家庭绑定", "设备在线", "已授权"]) {
    assert.equal(INDEX_HTML.includes(bogus), false, "unsupported claim: " + bogus);
  }
  const ids = Array.from(INDEX_HTML.matchAll(/\bid="([^"]+)"/g)).map((m) => m[1]);
  assert.equal(new Set(ids).size, ids.length, "duplicate element ids");
  const htmlButtons = Array.from(INDEX_HTML.matchAll(/<button\b[^>]*>/g)).map((m) => m[0]);
  assert.equal(htmlButtons.length >= 9, true, "service entries, filters, actions and jump are real buttons");
  assert.equal(htmlButtons.every((tag) => /type="button"|type="submit"/.test(tag)), true);
});

test("connect: Bearer in memory, empty token rejected, urgent prompt before services, serial 2s polls", async () => {
  const app = createApp();
  assert.equal(app.$("auth-panel").hidden, false);
  assert.equal(app.$("dashboard").hidden, true);

  app.submitToken("   ");
  assert.equal(app.calls.length, 0);
  assert.equal(app.$("auth-error").hidden, false);
  assert.ok(app.$("auth-error").textContent.includes("请输入家庭 Token"));

  const first = app.deferred();
  app.setPlan(() => first.promise);
  app.submitToken("family-memory-token");
  assert.equal(app.calls.length, 1);
  assert.equal(app.calls[0].method, "GET");
  assert.equal(app.calls[0].path, "/api/v1/inbox");
  assert.equal(app.calls[0].headers.Authorization, "Bearer family-memory-token");
  assert.equal(app.$("family-token").value, "");
  assert.equal(app.$("loading-state").hidden, false);
  assert.equal(app.$("empty-state").hidden, true);

  const lamp = "客厅吊灯反复闪烁。请确认闪烁是否持续，商量何时安排检修。";
  assert.equal(app.calls[0].headers["X-Xiaoan-Care"], "weekly");
  const fall = "刚才 · 卫生间｜求助中提到有人摔倒，无法自行起身。请立即联系，确认能否回应、身边是否有人。";
  first.respond(200, {
    weekly: "客厅吊灯近 7 天提到 3 次",
    items: [
      item("r-1", { createdAt: "2026-12-18T12:30:00Z", summary: lamp }),
      urgentItem("r-2", { createdAt: "2026-12-18T12:20:00Z", summary: fall }),
      item("r-3", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:10:00Z" })
    ]
  });
  await app.flush();
  assert.equal(app.$("auth-panel").hidden, true);
  assert.equal(app.$("dashboard").hidden, false);
  assert.equal(app.$("loading-state").hidden, true);
  assert.equal(app.$("filter-all").classList.contains("active"), true);
  assert.equal(app.$("urgent-hint").hidden, false);
  assert.ok(app.$("urgent-hint-title").textContent.includes("紧急待跟进"));
  assert.ok(INDEX_HTML.includes("情况紧急请拨打 120。小安不做医疗诊断。"));
  assert.equal(app.$("offline-banner").hidden, true);
  assert.equal(app.$("tool-count").textContent, "共 3 条");
  assert.equal(app.$("last-success").textContent.includes("上次更新"), true);

  const cards = app.cards();
  assert.deepEqual(cards.map((c) => c.dataset.reminderId), ["r-2", "r-1", "r-3"]);
  const urgentText = app.text(cards[0]);
  assert.ok(urgentText.includes(fall));
  assert.equal(app.$("care-week").hidden, false);
  assert.equal(app.$("care-report").textContent, "客厅吊灯近 7 天提到 3 次");
  assert.ok(app.text(cards[1]).includes(lamp));
  assert.ok(!urgentText.includes(lamp));
  assert.ok(cards[0].className.includes("urgent"));
  assert.ok(urgentText.includes("紧急 · 安全求助"));
  assert.ok(urgentText.includes("待跟进"));
  assert.equal(urgentText.includes("r-2"), false, "raw reminder ID is not shown");
  // 收起态不含展开详情/操作/安全长文（安全提示在顶部紧急条先于主动服务入口显示）
  assert.equal(urgentText.includes("优先级"), false);
  assert.equal(urgentText.includes(URGENT_TIP), false);
  assert.equal(urgentText.includes(FOLLOW_NOTE), false);
  assert.equal(app.followButtons().length, 0, "no follow action before expanding");
  assert.ok(app.toggleButton("r-2"));
  assert.equal(app.toggleButton("r-2").getAttribute("aria-expanded"), "false");

  app.toggleCard("r-2");
  const expandedText = app.text(app.cardById("r-2"));
  assert.equal(app.document.activeElement, app.toggleButton("r-2"));
  assert.equal(app.toggleButton("r-2").getAttribute("aria-expanded"), "true");
  assert.ok(app.cardById("r-2").classList.contains("expanded"));
  for (const part of ["类别", "安全求助", "时间", "优先级", "紧急", "状态", "待跟进", URGENT_TIP, "只标记你已跟进，不会关闭家人的事项。", "已跟进"]) {
    assert.ok(expandedText.includes(part), "expanded urgent missing " + part);
  }
  assert.ok(app.followButton("r-2"));
  assert.equal(app.followButton("r-2").disabled, false);
  app.toggleCard("r-2");
  assert.equal(app.toggleButton("r-2").getAttribute("aria-expanded"), "false");
  assert.equal(app.followButtons().length, 0);

  const second = app.deferred();
  app.setPlan(() => second.promise);
  await app.advance(1999);
  assert.equal(app.calls.length, 1);
  await app.advance(1);
  assert.equal(app.calls.length, 2);
  await app.advance(10000);
  assert.equal(app.calls.length, 2, "in-flight poll must not overlap");

  const third = app.deferred();
  app.setPlan(() => third.promise);
  second.respond(200, { items: [item("r-1"), urgentItem("r-2")] });
  await app.flush();
  assert.equal(app.calls.length, 2);
  await app.advance(1999);
  assert.equal(app.calls.length, 2);
  await app.advance(1);
  assert.equal(app.calls.length, 3, "next poll scheduled 2s after completion");

  third.respond(200, { items: [item("r-1")] });
  await app.flush();
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-1"]);
  assert.equal(app.$("urgent-hint").hidden, true);
  assert.equal(app.calls.length, 3);
});

test("V3 services: opening the form and clicking disabled shopping have zero side effects and send no request", async () => {
  const app = createApp();
  app.setPlan(() => ({ status: 200, body: { items: [] } }));
  app.submitToken("family-token");
  await app.flush();
  const callsBefore = app.calls.length;
  const cardsBefore = app.cards().length;
  const delegate = app.$("service-delegate");
  const decision = app.$("service-decision");
  assert.equal(delegate.disabled, false);
  assert.equal(decision.disabled, true);
  assert.equal(delegate.getAttribute("aria-expanded"), "false");
  assert.equal(decision.getAttribute("aria-disabled"), "true");

  assert.ok(decision.getAttribute("aria-label").includes("暂未开放"));
  delegate.dispatch("click");
  decision.dispatch("click");
  assert.equal(app.$("assist").hidden, false);
  assert.equal(app.calls.length, callsBefore, "disabled entries must not trigger network requests");
  assert.equal(app.cards().length, cardsBefore);
  assert.equal(app.$("auth-panel").hidden, true);
  assert.equal(app.$("dashboard").hidden, false);
  assert.equal(app.$("empty-state").hidden, false);
});

test("assist: a legacy backend is not reported as a model failure", async () => {
  const app = createApp();
  app.setPlan(() => ({status:200,body:{items:[]}}));
  app.submitToken("family-token");
  await app.flush();
  app.$("service-delegate").dispatch("click");
  app.setPlan(() => ({status:404,body:{error:"not_found"}}));
  app.$("assist").dispatch("submit");
  await app.flush();
  assert.match(app.$("assist-status").textContent, /未调用模型/);
  assert.equal(app.$("assist-fields").hidden, false);
});

test("assist: preview, explicit confirmation, receipt and logout", async () => {
  const app = createApp();
  app.setPlan(() => ({status:200,body:{items:[]}}));
  app.submitToken("family-token");
  await app.flush();
  app.$("service-delegate").dispatch("click");
  app.$("assist-code").value = "12345678";
  app.$("assist-text").value = "准备一个出门清单";
  for (const [op, state] of [["preview","READY"],["send","PENDING"],["status","DONE"]]) {
    app.setPlan(() => ({status:200,body:{state,ticket:"single-use",plan:{title:"出门清单",guide:"带上水杯和钥匙"}}}));
    app.$("assist").dispatch("submit");
    await app.flush();
    assert.equal(app.calls.at(-1).path, "/api/v1/assist/" + op);
  }
  assert.match(app.$("plan-guide").textContent, /水杯/);
  assert.match(app.$("assist-status").textContent, /确认收到/);
  app.$("disconnect-btn").dispatch("click");
  assert.equal(app.$("assist").hidden, true);
  assert.equal(app.$("assist-code").value, "");
});

test("filters: all/open/followed persist across polls; expanded state follows reminder ID on reorder; scroll/focus kept", async () => {
  const initial = [
    item("r-1", { createdAt: "2026-12-18T12:30:00Z" }),
    urgentItem("r-2", { createdAt: "2026-12-18T12:20:00Z" }),
    item("r-3", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:10:00Z" }),
    item("r-4", { status: "FOLLOWED_UP", createdAt: "2026-12-18T11:50:00Z" })
  ];
  const app = createApp();
  app.setPlan(() => ({ status: 200, body: { items: initial } }));
  app.submitToken("family-token");
  await app.flush();
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2", "r-1", "r-3", "r-4"]);

  app.clickFilter("open");
  assert.equal(app.$("filter-open").classList.contains("active"), true);
  assert.equal(app.$("filter-open").getAttribute("aria-selected"), "true");
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2", "r-1"]);
  assert.equal(app.$("urgent-hint").hidden, false);

  app.toggleCard("r-1");
  assert.equal(app.toggleButton("r-1").getAttribute("aria-expanded"), "true");
  app.$("filter-open").focus();
  app.window.scrollY = 180;

  // Next poll reorders and changes statuses; r-1 stays expanded on the same ID.
  const reordered = [
    item("r-4", { status: "OPEN", createdAt: "2026-12-18T12:40:00Z" }),
    urgentItem("r-2", { createdAt: "2026-12-18T12:20:00Z" }),
    item("r-1", { createdAt: "2026-12-18T12:35:00Z" }),
    item("r-3", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:10:00Z" })
  ];
  app.setPlan(() => ({ status: 200, body: { items: reordered } }));
  await app.advance(2000);
  assert.equal(app.calls.length, 2);
  assert.equal(app.$("filter-open").classList.contains("active"), true);
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2", "r-4", "r-1"]);
  assert.equal(app.toggleButton("r-1").getAttribute("aria-expanded"), "true", "expanded state stays on r-1 after reorder");
  assert.equal(app.toggleButton("r-4").getAttribute("aria-expanded"), "false");
  assert.ok(app.cardById("r-1").classList.contains("expanded"));
  assert.equal(app.document.activeElement, app.$("filter-open"));
  assert.equal(app.window.scrollY, 180);

  app.clickFilter("followed");
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-3"]);
  assert.equal(app.$("urgent-hint").hidden, false);
  app.clickFilter("all");
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2", "r-4", "r-1", "r-3"]);
  assert.equal(app.$("urgent-hint").hidden, false, "urgent prompt remains before services");
});

test("urgent prompt: shown before services whenever urgent open exists; jump selects all and focuses urgent card", async () => {
  const app = createApp();
  app.setPlan(() => ({
    status: 200,
    body: {
      items: [
        item("r-1", { createdAt: "2026-12-18T12:30:00Z" }),
        urgentItem("r-2", { createdAt: "2026-12-18T12:20:00Z" }),
        item("r-3", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:10:00Z" })
      ]
    }
  }));
  app.submitToken("family-token");
  await app.flush();
  assert.equal(app.$("urgent-hint").hidden, false);
  app.clickFilter("followed");
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-3"]);
  assert.equal(app.$("urgent-hint").hidden, false);
  app.$("urgent-jump-btn").dispatch("click");
  assert.equal(app.$("filter-all").classList.contains("active"), true);
  const cards = app.cards();
  assert.equal(cards[0].dataset.reminderId, "r-2");
  assert.ok(cards[0].classList.contains("highlight"));
  assert.equal(cards[0].scrolledIntoView, true);
  assert.equal(app.document.activeElement, cards[0]);
  assert.equal(app.window.scrollY, 0);
});

test("empty states: only successful online empty shows 暂无需要处理的事; filter-empty copy stays distinct", async () => {
  const app = createApp();
  app.setPlan(() => ({ status: 200, body: { items: [] } }));
  app.submitToken("family-token");
  await app.flush();
  assert.equal(app.$("empty-state").hidden, false);
  assert.equal(app.$("reminder-list").hidden, true);
  assert.equal(app.$("empty-title").textContent, "暂无需要处理的事");
  assert.equal(app.$("empty-desc").textContent, "收到的家庭提醒会显示在这里。");
  assert.equal(app.$("tool-count").textContent, "共 0 条");

  app.clickFilter("followed");
  assert.equal(app.$("empty-title").textContent, "暂无需要处理的事");
  assert.equal(app.$("empty-desc").textContent, "收到的家庭提醒会显示在这里。");
  app.clickFilter("all");

  app.setPlan(() => ({ status: 200, body: { items: [item("r-1", { status: "FOLLOWED_UP" })] } }));
  await app.advance(2000);
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-1"]);
  app.clickFilter("open");
  assert.equal(app.$("empty-state").hidden, false);
  assert.equal(app.$("empty-title").textContent, "待跟进的提醒都处理完了");
  assert.equal(app.$("empty-desc").textContent, "已跟进的提醒仍保留在“已跟进”里。");
  app.clickFilter("all");
  assert.equal(app.$("empty-state").hidden, true);
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-1"]);

  app.setPlan(() => ({ status: 200, body: { items: [item("r-2")] } }));
  await app.advance(2000);
  app.clickFilter("followed");
  assert.equal(app.$("empty-title").textContent, "还没有已跟进的提醒");
  assert.equal(app.$("empty-desc").textContent, "点击提醒卡片上的“已跟进”后会出现在这里。");
});

test("inline expand and follow-up: empty POST body, busy guard, 200 refresh keeps card expanded by ID", async () => {
  const app = createApp();
  app.setPlan(() => ({
    status: 200,
    body: {
      items: [
        item("r-1", { createdAt: "2026-12-18T12:30:00Z" }),
        item("r-2", { createdAt: "2026-12-18T12:20:00Z" })
      ]
    }
  }));
  app.submitToken("family-token");
  await app.flush();
  assert.equal(app.followButtons().length, 0);

  app.toggleCard("r-1");
  assert.equal(app.toggleButton("r-1").getAttribute("aria-expanded"), "true");
  assert.ok(app.followButton("r-1"));
  assert.ok(app.text(app.cardById("r-1")).includes("只标记你已跟进，不会关闭家人的事项。"));

  const followOne = app.deferred();
  app.setPlan((call) => {
    if (call.method === "POST" && call.path === "/api/v1/inbox/r-1/follow-up") {
      return followOne.promise;
    }
    if (call.method === "GET" && call.path === "/api/v1/inbox") {
      return {
        status: 200,
        body: {
          items: [
            item("r-1", { createdAt: "2026-12-18T12:30:00Z", status: "FOLLOWED_UP" }),
            item("r-2", { createdAt: "2026-12-18T12:20:00Z" })
          ]
        }
      };
    }
    throw new Error("unexpected call " + call.method + " " + call.path);
  });

  app.clickFollow("r-1");
  assert.equal(app.calls.length, 2);
  const postCall = app.calls[1];
  assert.equal(postCall.method, "POST");
  assert.equal(postCall.path, "/api/v1/inbox/r-1/follow-up");
  assert.equal(postCall.headers.Authorization, "Bearer family-token");
  assert.equal(postCall.body, undefined);
  const busy = app.followButton("r-1");
  assert.equal(busy.disabled, true);
  assert.equal(busy.textContent, "提交中…");

  followOne.respond(200, { id: "r-1", status: "FOLLOWED_UP" });
  await app.flush();
  assert.equal(app.calls.length, 3, "200 follow-up triggers immediate serial refresh");
  assert.equal(app.calls[2].method, "GET");
  assert.equal(app.$("action-feedback").hidden, false);
  assert.ok(app.$("action-feedback").textContent.includes("已标记跟进"));
  assert.equal(app.$("action-feedback").textContent.includes("r-1"), false);
  assert.equal(app.$("filter-all").classList.contains("active"), true);

  assert.equal(app.toggleButton("r-1").getAttribute("aria-expanded"), "true", "expanded card stays expanded after refresh");
  const r1Text = app.text(app.cardById("r-1"));
  assert.ok(r1Text.includes(FOLLOW_DONE));
  assert.ok(r1Text.includes(FOLLOW_NOTE));
  assert.equal(app.followButton("r-1"), null);
  assert.equal(app.toggleButton("r-2").getAttribute("aria-expanded"), "false");
  assert.equal(app.followButton("r-2"), null);

  app.clickFilter("followed");
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-1"]);
  assert.ok(app.text(app.cardById("r-1")).includes(FOLLOW_DONE));
  app.clickFilter("open");
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2"]);
  app.toggleCard("r-2");
  assert.ok(app.followButton("r-2"));
});

test("follow-up by ID after reorder never crosses items and only posts the selected reminder", async () => {
  const app = createApp();
  app.setPlan(() => ({
    status: 200,
    body: {
      items: [
        item("r-1", { createdAt: "2026-12-18T12:30:00Z" }),
        item("r-2", { createdAt: "2026-12-18T12:20:00Z" }),
        item("r-3", { createdAt: "2026-12-18T12:10:00Z" })
      ]
    }
  }));
  app.submitToken("family-token");
  await app.flush();
  app.toggleCard("r-1");
  assert.equal(app.toggleButton("r-1").getAttribute("aria-expanded"), "true");

  // Poll returns the same open items in a different order; r-1 stays expanded by ID.
  app.setPlan(() => ({
    status: 200,
    body: {
      items: [
        item("r-3", { createdAt: "2026-12-18T12:40:00Z" }),
        item("r-2", { createdAt: "2026-12-18T12:35:00Z" }),
        item("r-1", { createdAt: "2026-12-18T12:20:00Z" })
      ]
    }
  }));
  await app.advance(2000);
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-3", "r-2", "r-1"]);
  assert.equal(app.toggleButton("r-1").getAttribute("aria-expanded"), "true");
  assert.equal(app.toggleButton("r-3").getAttribute("aria-expanded"), "false");
  assert.ok(app.followButton("r-1"));
  assert.equal(app.followButton("r-3"), null);

  app.setPlan((call) => {
    if (call.method === "POST") {
      return { status: 200, body: { id: "r-1", status: "FOLLOWED_UP" } };
    }
    return {
      status: 200,
      body: {
        items: [
          item("r-3", { createdAt: "2026-12-18T12:40:00Z" }),
          item("r-2", { createdAt: "2026-12-18T12:35:00Z" }),
          item("r-1", { createdAt: "2026-12-18T12:20:00Z", status: "FOLLOWED_UP" })
        ]
      }
    };
  });
  const postsBefore = app.calls.filter((c) => c.method === "POST");
  assert.equal(postsBefore.length, 0);
  app.clickFollow("r-1");
  await app.flush();
  const posts = app.calls.filter((c) => c.method === "POST");
  assert.equal(posts.length, 1);
  assert.equal(posts[0].path, "/api/v1/inbox/r-1/follow-up");
  assert.ok(app.text(app.cardById("r-1")).includes(FOLLOW_DONE));
  assert.equal(app.followButton("r-3"), null);
});

test("404 collapses closed reminder detail and refreshes; unknown response refreshes to verify and never shows success", async () => {
  const app = createApp();
  app.setPlan(() => ({
    status: 200,
    body: { items: [item("r-1"), item("r-2", { createdAt: "2026-12-18T11:00:00Z" })] }
  }));
  app.submitToken("family-token");
  await app.flush();
  app.toggleCard("r-1");

  let closed = false;
  let postDeferred = null;
  app.setPlan((call) => {
    if (call.method === "POST" && call.path === "/api/v1/inbox/r-1/follow-up") {
      postDeferred = app.deferred();
      return postDeferred.promise;
    }
    if (call.method === "GET") {
      return { status: 200, body: { items: closed ? [item("r-2", { createdAt: "2026-12-18T11:00:00Z" })] : [item("r-1"), item("r-2")] } };
    }
    throw new Error("unexpected call");
  });
  app.clickFollow("r-1");
  const beforeClosed = app.calls.length;
  postDeferred.respond(404, { error: "not_found" });
  closed = true;
  await app.flush();
  assert.equal(app.calls.length, beforeClosed + 1, "404 triggers refresh");
  assert.ok(app.$("action-feedback").textContent.includes("已关闭或不存在"));
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2"]);
  assert.equal(app.toggleButton("r-1"), null, "stale detail for closed reminder gone");

  // Unknown response (network failure): no success; refresh is issued to check server state.
  app.toggleCard("r-2");
  let posts = 0;
  let gets = 0;
  app.setPlan((call) => {
    if (call.method === "POST") {
      posts += 1;
      if (posts === 1) {
        return { reject: new Error("offline") };
      }
      return { status: 200, body: { id: "r-2", status: "FOLLOWED_UP" } };
    }
    gets += 1;
    return {
      status: 200,
      body: { items: [item("r-2", { status: posts >= 2 ? "FOLLOWED_UP" : "OPEN" })] }
    };
  });
  const callsBeforeUnknown = app.calls.length;
  app.clickFollow("r-2");
  await app.flush();
  assert.equal(posts, 1);
  assert.equal(gets, 1, "unknown response triggers refresh to verify state");
  assert.ok(app.calls.length > callsBeforeUnknown);
  assert.ok(app.$("action-feedback").textContent.includes("跟进结果未确认"));
  assert.equal(app.$("action-feedback").textContent.includes("已标记跟进"), false);
  assert.ok(app.followButton("r-2"));
  assert.equal(app.followButton("r-2").disabled, false);
  assert.ok(app.text(app.cardById("r-2")).includes("待跟进"));

  app.clickFollow("r-2");
  await app.flush();
  assert.equal(posts, 2);
  assert.ok(app.$("action-feedback").textContent.includes("已标记跟进"));
  assert.ok(app.text(app.cardById("r-2")).includes(FOLLOW_DONE));
});

test("offline: keeps list/filter/expanded state/time and disables writes; recovery keeps filter and avoids duplicates", async () => {
  const app = createApp();
  const initial = [
    item("r-1", { createdAt: "2026-12-18T12:30:00Z" }),
    urgentItem("r-2", { createdAt: "2026-12-18T12:20:00Z" }),
    item("r-3", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:10:00Z" })
  ];
  app.setPlan(() => ({ status: 200, body: { items: initial } }));
  app.submitToken("family-token");
  await app.flush();
  app.clickFilter("open");
  app.toggleCard("r-2");
  app.$("filter-open").focus();
  app.window.scrollY = 260;

  app.setPlan(() => ({ reject: new Error("network down") }));
  await app.advance(2000);
  assert.equal(app.$("offline-banner").hidden, false);
  assert.equal(app.$("offline-title").textContent, "连接中断 · 保留上次列表");
  assert.ok(app.$("offline-detail").textContent.includes("上次更新"));
  assert.ok(app.$("offline-detail").textContent.includes("网络异常"));
  assert.equal(app.$("offline-retry-btn").disabled, false);
  assert.ok(app.$("connection-label").textContent.includes("离线"));
  assert.equal(app.$("connection-dot").className.includes("offline"), true);
  assert.equal(app.$("filter-open").classList.contains("active"), true);
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2", "r-1"]);
  assert.equal(app.toggleButton("r-2").getAttribute("aria-expanded"), "true", "expanded detail stays with last data");
  assert.ok(app.followButton("r-2"));
  assert.equal(app.followButton("r-2").disabled, true, "offline disables follow writes");
  const callsBeforeClick = app.calls.length;
  app.clickFollow("r-2");
  await app.flush();
  assert.equal(app.calls.length, callsBeforeClick, "offline follow click must not send POST");
  assert.ok(app.$("action-feedback").textContent.includes("当前离线"));
  assert.equal(app.document.activeElement, app.$("filter-open"));
  assert.equal(app.window.scrollY, 260);

  app.setPlan(() => ({
    status: 200,
    body: {
      items: [
        urgentItem("r-2", { createdAt: "2026-12-18T12:20:00Z" }),
        item("r-1", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:30:00Z" }),
        item("r-3", { status: "FOLLOWED_UP", createdAt: "2026-12-18T12:10:00Z" })
      ]
    }
  }));
  await app.advance(2000);
  assert.equal(app.$("offline-banner").hidden, true);
  assert.ok(app.$("connection-label").textContent.includes("实时连接中"));
  assert.equal(app.$("filter-open").classList.contains("active"), true);
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2"]);
  assert.equal(app.toggleButton("r-2").getAttribute("aria-expanded"), "true");
  assert.equal(app.followButton("r-2").disabled, false);
  assert.equal(app.window.scrollY, 260);
  assert.equal(app.$("tool-count").textContent, "共 3 条");

  app.clickFilter("all");
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2", "r-1", "r-3"]);
  assert.equal(new Set(app.cards().map((c) => c.dataset.reminderId)).size, 3);
});

test("offline with last empty list shows disconnect banner and hides empty state; recovery restores empty state", async () => {
  const app = createApp();
  app.setPlan(() => ({ status: 200, body: { items: [] } }));
  app.submitToken("family-token");
  await app.flush();
  assert.equal(app.$("empty-state").hidden, false);

  app.setPlan(() => ({ reject: new Error("network down") }));
  await app.advance(2000);
  assert.equal(app.$("offline-banner").hidden, false);
  assert.equal(app.$("empty-state").hidden, true, "offline must not show empty state");
  assert.equal(app.$("reminder-list").hidden, true);
  assert.ok(app.$("offline-detail").textContent.includes("上次更新"));
  assert.ok(app.$("connection-label").textContent.includes("离线"));

  app.setPlan(() => ({ status: 200, body: { items: [] } }));
  await app.advance(2000);
  assert.equal(app.$("offline-banner").hidden, true);
  assert.equal(app.$("empty-state").hidden, false);
  assert.equal(app.$("empty-title").textContent, "暂无需要处理的事");
  assert.equal(app.$("empty-desc").textContent, "收到的家庭提醒会显示在这里。");
});

test("malformed list payload is treated as failure without wiping old cards", async () => {
  const app = createApp();
  app.setPlan(() => ({ status: 200, body: { items: [item("r-old")] } }));
  app.submitToken("family-token");
  await app.flush();
  app.setPlan(() => ({ status: 200, body: { items: "not-an-array" } }));
  await app.advance(2000);
  assert.equal(app.cards().length, 1);
  assert.equal(app.$("offline-banner").hidden, false);
  assert.ok(app.$("offline-detail").textContent.includes("列表响应格式异常"));
});

test("401 clears inaccessible list/details, shows login only, stops polling, and new token starts clean", async () => {
  const app = createApp();
  app.setPlan(() => ({ status: 200, body: { items: [item("r-last", { summary: "不应保留的内容" })] } }));
  app.submitToken("family-token");
  await app.flush();
  app.toggleCard("r-last");
  assert.ok(app.followButton("r-last"));

  app.setPlan(() => ({ status: 401, body: { error: "unauthorized" } }));
  await app.advance(2000);
  assert.equal(app.calls.length, 2);
  assert.equal(app.$("auth-panel").hidden, false);
  assert.equal(app.$("dashboard").hidden, true);
  assert.ok(app.$("auth-error").textContent.includes("Token"));
  assert.equal(app.cards().length, 0, "old cards cleared from DOM");
  assert.equal(app.rawText(app.$("reminder-list")), "", "old details are not retained");
  assert.equal(app.$("urgent-hint").hidden, true);
  assert.equal(app.timers.size, 0);
  assert.equal(app.document.activeElement, app.$("family-token"));
  await app.advance(6000);
  assert.equal(app.calls.length, 2, "polling stays stopped after auth failure");

  app.setPlan(() => ({ status: 200, body: { items: [] } }));
  app.submitToken("new-valid-token");
  await app.flush();
  assert.equal(app.$("auth-panel").hidden, true);
  assert.equal(app.$("dashboard").hidden, false);
  assert.equal(app.$("offline-banner").hidden, true);
  assert.equal(app.$("empty-state").hidden, false);
  assert.equal(app.$("empty-title").textContent, "暂无需要处理的事");
  assert.equal(app.calls[2].headers.Authorization, "Bearer new-valid-token");
});

test("hidden tab pauses polling; visible return refreshes immediately keeping filter", async () => {
  const app = createApp();
  app.setPlan(() => ({
    status: 200,
    body: { items: [item("r-1"), item("r-2", { status: "FOLLOWED_UP", createdAt: "2026-12-18T11:00:00Z" })] }
  }));
  app.submitToken("family-token");
  await app.flush();
  app.clickFilter("followed");
  assert.equal(app.calls.length, 1);

  app.document.hidden = true;
  app.document.dispatch("visibilitychange");
  await app.advance(6000);
  assert.equal(app.calls.length, 1, "hidden page does not poll");

  app.document.hidden = false;
  app.document.dispatch("visibilitychange");
  await app.flush();
  assert.equal(app.calls.length, 2, "visible page refreshes immediately");
  assert.equal(app.$("filter-followed").classList.contains("active"), true);
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2"]);
});

test("disconnect clears memory token and list and stops polling", async () => {
  const app = createApp();
  app.setPlan(() => ({ status: 200, body: { items: [item("r-1")], weekly: "关怀记录" } }));
  app.submitToken("family-token");
  await app.flush();
  assert.equal(app.$("care-report").textContent, "关怀记录");
  app.$("disconnect-btn").dispatch("click");
  assert.equal(app.$("care-report").textContent, "");
  assert.equal(app.$("care-week").hidden, true);
  assert.equal(app.$("auth-panel").hidden, false);
  assert.equal(app.$("dashboard").hidden, true);
  assert.equal(app.$("family-token").value, "");
  assert.equal(app.cards().length, 0);
  const callsBefore = app.calls.length;
  await app.advance(2300);
  assert.equal(app.calls.length, callsBefore);
});

test("keyboard: arrow/home/end keys switch filters and keep focus on selected native button", async () => {
  const app = createApp();
  app.setPlan(() => ({
    status: 200,
    body: {
      items: [
        item("r-1"),
        urgentItem("r-2", { createdAt: "2026-12-18T11:00:00Z" }),
        item("r-3", { status: "FOLLOWED_UP", createdAt: "2026-12-18T10:00:00Z" })
      ]
    }
  }));
  app.submitToken("family-token");
  await app.flush();
  app.$("filter-all").focus();

  assert.equal(app.pressFilterKey("ArrowRight"), true);
  assert.equal(app.$("filter-open").classList.contains("active"), true);
  assert.equal(app.document.activeElement, app.$("filter-open"));
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-2", "r-1"]);

  app.pressFilterKey("ArrowRight");
  assert.equal(app.$("filter-followed").classList.contains("active"), true);
  assert.equal(app.document.activeElement, app.$("filter-followed"));
  assert.deepEqual(app.cards().map((c) => c.dataset.reminderId), ["r-3"]);

  app.pressFilterKey("ArrowRight");
  assert.equal(app.$("filter-all").classList.contains("active"), true);
  assert.equal(app.document.activeElement, app.$("filter-all"));

  app.pressFilterKey("End");
  assert.equal(app.$("filter-followed").classList.contains("active"), true);
  app.pressFilterKey("Home");
  assert.equal(app.$("filter-all").classList.contains("active"), true);
  assert.equal(app.pressFilterKey("x"), false);
});

test("responsive static: centered max width, single-column stream, details grid and mobile rules without fixed wide widths", () => {
  assert.match(STYLES_CSS, /\.reminder-list\s*\{[^}]*flex-direction:\s*column/s);
  assert.equal(STYLES_CSS.includes("grid-template-columns: minmax"), false, "no fixed two-column reminder layout");
  assert.match(STYLES_CSS, /\.details-grid\s*\{[^}]*grid-template-columns:/s);
  assert.match(STYLES_CSS, /\.page-shell\s*\{[^}]*margin:\s*0 auto/s);
  assert.match(STYLES_CSS, /@media \(max-width: 560px\)/);
  assert.match(STYLES_CSS, /\.input-row\s*\{\s*flex-direction:\s*column/s);
  assert.match(INDEX_HTML, /<meta name="viewport" content="width=device-width, initial-scale=1">/);
  const pixelWidths = Array.from(STYLES_CSS.matchAll(/(?:^|[;\s{])(?:min-)?width:\s*(\d+(?:\.\d+)?)px/g)).map((m) => Number(m[1]));
  for (const value of pixelWidths) {
    assert.ok(value <= 360, "fixed width wider than 360px: " + value);
  }
});

async function main() {
  const reportIndex = process.argv.indexOf("--report");
  const reportPath = reportIndex >= 0 ? process.argv[reportIndex + 1] : null;
  const versionIndex = process.argv.indexOf("--version");
  const versionLabel =
    versionIndex >= 0 && process.argv[versionIndex + 1]
      ? process.argv[versionIndex + 1]
      : "B-r4";
  const startedAt = new Date().toISOString();
  const clock = Date.now();
  const outcomes = [];
  let failed = 0;

  for (const entry of tests) {
    const caseStarted = Date.now();
    try {
      await entry.fn();
      outcomes.push({
        test: entry.name,
        status: "PASS",
        durationMs: Date.now() - caseStarted
      });
      console.log("PASS " + entry.name);
    } catch (error) {
      failed += 1;
      outcomes.push({
        test: entry.name,
        status: "FAIL",
        durationMs: Date.now() - caseStarted,
        detail: String(error && error.stack ? error.stack : error).slice(0, 800)
      });
      console.error("FAIL " + entry.name);
      console.error(error && error.stack ? error.stack : error);
    }
  }

  const summary = {
    suite: "V2 B-side family web behavior (B51 / B-r4 V3 active services)",
    version: versionLabel,
    startedAt,
    durationSeconds: Number(((Date.now() - clock) / 1000).toFixed(3)),
    testsRun: tests.length,
    passed: tests.length - failed,
    failed,
    outcomes
  };
  console.log(JSON.stringify(summary));
  if (reportPath) {
    fs.mkdirSync(path.dirname(reportPath), { recursive: true });
    fs.writeFileSync(reportPath, JSON.stringify(summary, null, 2) + "\n", "utf8");
  }
  process.exitCode = failed > 0 ? 1 : 0;
}

main().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
