"use strict";

const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const core = require("../family/family-core.js");

const FAMILY_DIR = path.resolve(__dirname, "../family");
const INDEX_HTML = fs.readFileSync(path.join(FAMILY_DIR, "index.html"), "utf8");
const APP_JS = fs.readFileSync(path.join(FAMILY_DIR, "app.js"), "utf8");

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
    const self = this;
    this.dataset = new Proxy(
      {},
      {
        set(target, prop, value) {
          target[prop] = String(value);
          const attr =
            "data-" +
            String(prop).replace(/[A-Z]/g, (match) => "-" + match.toLowerCase());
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
    if (selector === "button[data-action='follow-up']") {
      if (this.tagName === "BUTTON" && this.dataset.action === "follow-up") {
        return this;
      }
    }
    return null;
  }

  focus() {
    this.focused = true;
  }
}

function collectText(node) {
  let text = node.textContent || "";
  for (const child of node.children || []) {
    text += " " + collectText(child);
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

function createLiveApp(baseUrl, html = INDEX_HTML) {
  const elements = new Map();
  const tagPattern = /<([a-z0-9-]+)([^>]*\bid="([^"]+)"[^>]*)>/gi;
  let match;
  while ((match = tagPattern.exec(html)) !== null) {
    const element = new FakeElement(match[1], match[3]);
    if (match[2].includes('data-local-family="yes"')) {
      element.setAttribute("data-local-family", "yes");
    }
    if (/\bhidden\b/i.test(match[2])) {
      element.hidden = true;
    }
    elements.set(match[3], element);
  }

  const documentListeners = {};
  const document = {
    hidden: false,
    getElementById(id) {
      if (!elements.has(id)) {
        throw new Error("Missing element in HTML: " + id);
      }
      return elements.get(id);
    },
    createElement(tagName) {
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

  const calls = [];
  function liveFetch(resource, options) {
    const opts = options || {};
    calls.push({
      path: resource,
      method: opts.method || "GET",
      at: performance.now(),
      hasAuthorization: Boolean(opts.headers && opts.headers.Authorization),
      body: opts.body
    });
    const url = /^https?:\/\//i.test(resource) ? resource : baseUrl + resource;
    return fetch(url, opts);
  }

  const windowObject = {
    AnbanFamilyCore: core,
    setTimeout: (fn, delay) => setTimeout(fn, delay),
    clearTimeout: (handle) => clearTimeout(handle)
  };
  const sandbox = {
    window: windowObject,
    document,
    fetch: liveFetch,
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

  function get(id) {
    return elements.get(id);
  }
  function submitToken(token) {
    get("family-token").value = token;
    get("auth-form").dispatch("submit");
  }
  function disconnect() {
    get("disconnect-btn").dispatch("click");
  }
  function cards(containerId) {
    return get(containerId).children.slice();
  }
  function followButtons(containerId) {
    return findAll(
      get(containerId),
      (node) => node.tagName === "BUTTON" && node.dataset.action === "follow-up"
    );
  }

  return {
    $: get,
    calls,
    document,
    submitToken,
    disconnect,
    cards,
    followButtons,
    collectText,
    findAll
  };
}

async function waitFor(predicate, options) {
  const opts = options || {};
  const timeout = opts.timeout === undefined ? 7000 : opts.timeout;
  const interval = opts.interval === undefined ? 20 : opts.interval;
  const deadline = Date.now() + timeout;
  let lastError = null;
  while (Date.now() < deadline) {
    try {
      const result = predicate();
      if (result) {
        return result;
      }
      lastError = null;
    } catch (error) {
      lastError = error;
    }
    await new Promise((resolve) => setTimeout(resolve, interval));
  }
  if (lastError) {
    throw lastError;
  }
  throw new Error("waitFor timed out after " + timeout + "ms");
}

module.exports = { createLiveApp, waitFor, collectText, findAll };
