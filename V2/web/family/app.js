(function () {
  "use strict";

  var core = window.AnbanFamilyCore;
  if (!core) {
    throw new Error("AnbanFamilyCore 未加载");
  }

  var POLL_INTERVAL_MS = 2000;
  var REQUEST_TIMEOUT_MS = 5000;
  var SVG_NS = "http://www.w3.org/2000/svg";
  var FILTERS = ["all", "open", "followed"];

  function byId(id) {
    var node = document.getElementById(id);
    if (!node) {
      throw new Error("缺少页面元素: " + id);
    }
    return node;
  }

  var els = {
    authPanel: byId("auth-panel"),
    authForm: byId("auth-form"),
    tokenInput: byId("family-token"),
    authError: byId("auth-error"),
    dashboard: byId("dashboard"),
    connectionDot: byId("connection-dot"),
    connectionLabel: byId("connection-label"),
    lastSuccess: byId("last-success"),
    offlineBanner: byId("offline-banner"),
    offlineTitle: byId("offline-title"),
    offlineDetail: byId("offline-detail"),
    offlineRetryBtn: byId("offline-retry-btn"),
    filterRow: byId("filter-row"),
    filterButtons: {
      all: byId("filter-all"),
      open: byId("filter-open"),
      followed: byId("filter-followed")
    },
    urgentHint: byId("urgent-hint"),
    urgentHintTitle: byId("urgent-hint-title"),
    urgentJumpBtn: byId("urgent-jump-btn"),
    actionFeedback: byId("action-feedback"),
    loadingState: byId("loading-state"),
    emptyState: byId("empty-state"),
    emptyTitle: byId("empty-title"),
    emptyDesc: byId("empty-desc"),
    reminderList: byId("reminder-list"),
    toolCount: byId("tool-count"),
    refreshBtn: byId("refresh-btn"),
    disconnectBtn: byId("disconnect-btn")
  };

  var state = {
    token: null,
    sessionId: 0,
    items: [],
    hasLoaded: false,
    online: false,
    lastSuccessAt: null,
    lastError: "",
    authError: null,
    inFlight: false,
    rerunRequested: false,
    stopped: true,
    pollTimer: null,
    controllers: new Set(),
    busyIds: new Set(),
    expandedIds: new Set(),
    feedback: null,
    filter: "all",
    highlightId: null,
    lastListSig: ""
  };

  var feedbackTimer = null;

  function el(tagName, className, text) {
    var node = document.createElement(tagName);
    if (className) {
      node.className = className;
    }
    if (text !== undefined) {
      node.textContent = text;
    }
    return node;
  }

  function scrollWindow(y) {
    if (typeof window.scrollTo === "function") {
      try {
        window.scrollTo(0, y);
      } catch (_error) {
        /* ignore */
      }
    }
  }

  function currentScrollY() {
    return typeof window.scrollY === "number" ? window.scrollY : 0;
  }

  function showAuthError(message) {
    els.authError.textContent = message || "";
    els.authError.hidden = !message;
  }

  function setFeedback(type, message) {
    if (feedbackTimer !== null) {
      window.clearTimeout(feedbackTimer);
      feedbackTimer = null;
    }
    state.feedback = message ? { type: type, text: message } : null;
    if (message) {
      var current = state.feedback;
      feedbackTimer = window.setTimeout(function () {
        if (state.feedback === current) {
          state.feedback = null;
          render();
        }
      }, 5000);
    }
  }

  function clearPollTimer() {
    if (state.pollTimer !== null) {
      window.clearTimeout(state.pollTimer);
      state.pollTimer = null;
    }
  }

  function stopSession() {
    resetAssist(true);
    state.sessionId += 1;
    state.stopped = true;
    state.rerunRequested = false;
    clearPollTimer();
    state.controllers.forEach(function (controller) {
      try {
        controller.abort();
      } catch (_error) {
        /* ignore */
      }
    });
    state.controllers.clear();
    state.inFlight = false;
  }

  function showWeekly(text) {
    var panel = byId("care-week");
    var report = byId("care-report");
    var value = typeof text === "string" ? text : "";
    if (report.textContent !== value) report.textContent = value;
    panel.hidden = !value;
    if (!value) panel.open = false;
  }

  function resetState() {
    showWeekly("");
    state.items = [];
    state.lastListSig = "";
    if (els && els.reminderList) {
      els.reminderList.replaceChildren();
    }
    state.hasLoaded = false;
    state.online = false;
    state.lastSuccessAt = null;
    state.lastError = "";
    state.authError = null;
    state.feedback = null;
    state.busyIds.clear();
    state.expandedIds.clear();
    state.filter = "all";
    state.highlightId = null;
    state.lastListSig = "";
    if (feedbackTimer !== null) {
      window.clearTimeout(feedbackTimer);
      feedbackTimer = null;
    }
  }

  function apiFetch(path, options, session) {
    if (localFamily) {
      options.headers = Object.assign({}, options.headers, {"X-Xiaoan-Demo": "family"});
      delete options.headers.Authorization;
    }
    var controller = new AbortController();
    var timeoutId = window.setTimeout(function () {
      controller.abort();
    }, path === "/api/v1/assist/preview" ? 28000 : REQUEST_TIMEOUT_MS);
    state.controllers.add(controller);
    var fetchOptions = Object.assign({}, options || {}, {
      signal: controller.signal,
      cache: "no-store",
      credentials: "same-origin"
    });
    return fetch(path, fetchOptions)
      .then(function (response) {
        return response.text().then(function (bodyText) {
          var data = null;
          if (bodyText) {
            try {
              data = JSON.parse(bodyText);
            } catch (_error) {
              data = null;
            }
          }
          if (session !== state.sessionId) {
            return null;
          }
          return { response: response, data: data };
        });
      })
      .finally(function () {
        window.clearTimeout(timeoutId);
        state.controllers.delete(controller);
      });
  }

  function handleAuthError(status, session) {
    if (session !== state.sessionId) {
      return;
    }
    clearPollTimer();
    state.online = false;
    state.stopped = true;
    state.authError =
      status === 403
        ? "当前 Token 无权查看家庭提醒，请重新输入家庭 Token。"
        : "家庭 Token 无效或已失效，请重新输入。";
    if (localFamily) state.authError = "本机测试连接不可用，请刷新页面。";
    state.lastError = state.authError;
    // 401/403 清理不可访问内容，避免从旧列表或旧详情链接读到旧内容。
    resetAssist(true);
    state.token = null;
    showWeekly("");
    state.items = [];
    state.hasLoaded = false;
    state.lastSuccessAt = null;
    state.lastListSig = "";
    state.expandedIds.clear();
    state.busyIds.clear();
    state.highlightId = null;
    state.filter = "all";
    state.feedback = null;
    els.reminderList.replaceChildren();
    els.urgentHint.hidden = true;
    els.emptyState.hidden = true;
    showAuthError(state.authError);
    render();
    els.tokenInput.focus();
  }

  var ICON_DEFS = {
    wrench: {
      viewBox: "0 0 20 20",
      items: [
        { tag: "path", attrs: { d: "M12.8 3.2a4.2 4.2 0 0 0-5 5.4L3 13.4 5.6 16l4.8-4.8a4.2 4.2 0 0 0 5.4-5l-2.6 2.6-2.2-.4-.4-2.2 2.2-2.6Z", stroke: "currentColor", "stroke-width": "1.5", "stroke-linejoin": "round" } }
      ]
    },
    alert: {
      viewBox: "0 0 20 20",
      items: [
        { tag: "path", attrs: { d: "M10 2.8l7.4 13.2H2.6L10 2.8Z", stroke: "currentColor", "stroke-width": "1.6", "stroke-linejoin": "round" } },
        { tag: "path", attrs: { d: "M10 7.6v3.6M10 13.8h.01", stroke: "currentColor", "stroke-width": "1.8", "stroke-linecap": "round" } }
      ]
    },
    check: {
      viewBox: "0 0 20 20",
      items: [
        { tag: "path", attrs: { d: "M4 10.5l4 4 8-9", stroke: "currentColor", "stroke-width": "2", "stroke-linecap": "round", "stroke-linejoin": "round" } }
      ]
    }
  };

  function svgNode(tag, attrs) {
    var node =
      typeof document.createElementNS === "function"
        ? document.createElementNS(SVG_NS, tag)
        : document.createElement(tag);
    Object.keys(attrs || {}).forEach(function (key) {
      node.setAttribute(key, attrs[key]);
    });
    return node;
  }

  function makeIcon(name, size) {
    var def = ICON_DEFS[name];
    var svg = svgNode("svg", {
      viewBox: def.viewBox,
      width: String(size),
      height: String(size),
      fill: "none",
      class: "inline-icon",
      "aria-hidden": "true"
    });
    def.items.forEach(function (item) {
      svg.append(svgNode(item.tag, item.attrs));
    });
    return svg;
  }

  function findNode(node, predicate) {
    if (!node) {
      return null;
    }
    if (predicate(node)) {
      return node;
    }
    var kids = node.children || [];
    for (var i = 0; i < kids.length; i += 1) {
      var found = findNode(kids[i], predicate);
      if (found) {
        return found;
      }
    }
    return null;
  }

  function findActionButton(action, reminderId) {
    return findNode(els.reminderList, function (node) {
      return (
        String(node.tagName || "").toUpperCase() === "BUTTON" &&
        node.dataset &&
        node.dataset.action === action &&
        node.dataset.reminderId === reminderId
      );
    });
  }

  function findFollowButton(reminderId) {
    return findActionButton("follow-up", reminderId);
  }

  function toggleCard(reminderId) {
    if (!state.hasLoaded || !reminderId) {
      return;
    }
    if (state.expandedIds.has(reminderId)) {
      state.expandedIds.delete(reminderId);
    } else {
      state.expandedIds.add(reminderId);
    }
    state.highlightId = null;
    renderList(true, true, false);
  }

  function detailsIdFor(reminderId) {
    return "details-" + String(reminderId).replace(/[^A-Za-z0-9_-]/g, "_");
  }

  function buildCard(item) {
    var urgent = core.isUrgent(item);
    var followed = item.status === "FOLLOWED_UP";
    var busy = state.busyIds.has(item.id);
    var expanded = state.expandedIds.has(item.id);
    var offline = !state.online;
    var detailsId = detailsIdFor(item.id);

    var card = el("article", "reminder-card");
    card.setAttribute("role", "listitem");
    card.setAttribute("tabindex", "-1");
    card.dataset.reminderId = item.id;
    if (urgent) {
      card.classList.add("urgent");
    }
    if (followed) {
      card.classList.add("followed");
    }
    if (expanded) {
      card.classList.add("expanded");
    }
    if (state.highlightId === item.id) {
      card.classList.add("highlight");
    }

    // 收起态：类别、摘要、时间、状态；点击整块标题展开/收起（原生按钮，键盘可用）。
    var toggle = el("button", "card-toggle");
    toggle.type = "button";
    toggle.dataset.action = "toggle-card";
    toggle.dataset.reminderId = item.id;
    toggle.setAttribute("aria-expanded", expanded ? "true" : "false");
    toggle.setAttribute("aria-controls", detailsId);

    var topline = el("span", "card-topline");
    var badge = el("span", "badge " + (urgent ? "category-urgent" : "category-normal"));
    badge.append(makeIcon(urgent ? "alert" : "wrench", 12), el("span", "", core.badgeLabel(item)));
    var status = el("span", "status-text " + item.status, core.statusLabel(item.status));
    topline.append(badge, status);

    var subline = el("span", "card-subline");
    var time = el("time", "reminder-time", core.formatLocalTime(item.createdAt));
    time.dateTime = item.createdAt;
    var toggleText = el("span", "toggle-text", expanded ? "收起详情" : "展开详情");
    subline.append(time, toggleText);

    var summary = el("span", "reminder-summary", item.summary || "（无摘要）");
    toggle.append(topline, summary, subline);
    card.append(toggle);

    // 展开态：仅显示现有接口允许字段与按 ID 的跟进操作，不编造更多详情。
    var details = el("div", "card-details");
    details.id = detailsId;
    details.hidden = !expanded;

    var grid = el("dl", "details-grid");
    function addDetail(label, value) {
      var itemBox = el("div", "detail-item");
      itemBox.append(el("dt", "", label), el("dd", "", value));
      grid.append(itemBox);
    }
    addDetail("类别", core.categoryText(item.category));
    addDetail("时间", core.formatLocalTime(item.createdAt));
    addDetail("优先级", core.priorityLabel(item));
    addDetail("状态", core.statusLabel(item.status));
    details.append(grid);

    if (urgent) {
      var tip = el("div", "urgent-tip");
      tip.append(makeIcon("alert", 14), el("span", "", core.URGENT_TIP));
      details.append(tip);
    }

    if (followed) {
      var done = el("div", "done-note");
      done.append(makeIcon("check", 14), el("span", "", "已跟进 · 提醒仍保留"));
      details.append(done);
    } else {
      var button = el("button", "follow-btn");
      button.type = "button";
      button.dataset.action = "follow-up";
      button.dataset.reminderId = item.id;
      button.disabled = busy || Boolean(state.authError) || offline;
      if (offline) {
        button.title = "当前离线，保留上次数据，暂不能标记跟进。";
      }
      if (busy) {
        button.textContent = "提交中…";
      } else {
        button.append(makeIcon("check", 14), el("span", "", "已跟进"));
      }
      details.append(button);
    }
    details.append(el("p", "follow-note", "只标记你已跟进，不会关闭家人的事项。"));
    card.append(details);
    return card;
  }

  function renderFilterButtons() {
    FILTERS.forEach(function (filter) {
      var button = els.filterButtons[filter];
      if (!button) {
        return;
      }
      if (state.filter === filter) {
        button.classList.add("active");
        button.setAttribute("aria-selected", "true");
      } else {
        button.classList.remove("active");
        button.setAttribute("aria-selected", "false");
      }
    });
  }

  function listSignature(visible) {
    var parts = [state.filter, state.highlightId || "", state.online ? "online" : "offline"];
    visible.forEach(function (item) {
      parts.push(
        [
          item.id,
          item.status,
          item.summary,
          item.priority,
          state.busyIds.has(item.id) ? "1" : "0",
          state.expandedIds.has(item.id) ? "expanded" : "collapsed"
        ].join(",")
      );
    });
    return parts.join("|");
  }

  function renderList(preserveScroll, force, scrollTop) {
    var visible = state.hasLoaded ? core.filterItems(state.items, state.filter) : [];
    var signature = listSignature(visible);
    if (!force && signature === state.lastListSig) {
      return;
    }
    state.lastListSig = signature;

    var previousY = currentScrollY();
    var active = document.activeElement;
    var focusAction = null;
    var focusReminder = null;
    if (
      active &&
      active.dataset &&
      (active.dataset.action === "follow-up" || active.dataset.action === "toggle-card") &&
      els.reminderList.contains(active)
    ) {
      focusAction = active.dataset.action;
      focusReminder = active.dataset.reminderId;
    }

    els.reminderList.replaceChildren();
    visible.forEach(function (item) {
      els.reminderList.append(buildCard(item));
    });

    if (scrollTop) {
      scrollWindow(0);
    } else if (preserveScroll) {
      scrollWindow(previousY);
    }
    if (focusAction && focusReminder) {
      var again = findActionButton(focusAction, focusReminder);
      if (again && typeof again.focus === "function") {
        again.focus();
      }
    }
  }

  function renderConnection() {
    els.connectionDot.className = "status-dot";
    if (state.authError) {
      els.connectionDot.classList.add("error");
      els.connectionLabel.textContent = "需要重新连接";
      els.lastSuccess.textContent = state.lastSuccessAt
        ? "上次更新 " + core.formatClock(state.lastSuccessAt)
        : "尚未更新";
      return;
    }
    if (!state.hasLoaded) {
      els.connectionDot.classList.add("connecting");
      els.connectionLabel.textContent = state.inFlight ? "正在连接…" : "等待连接…";
      els.lastSuccess.textContent = "尚未更新";
      return;
    }
    if (state.online) {
      els.connectionDot.classList.add("online");
      els.connectionLabel.textContent = "实时连接中 · 正在接收提醒";
      els.lastSuccess.textContent =
        "上次更新 " + core.formatClock(state.lastSuccessAt) + " · 每 2 秒自动刷新";
      return;
    }
    els.connectionDot.classList.add("offline");
    els.connectionLabel.textContent = "离线 · 保留上次列表";
    els.lastSuccess.textContent = "上次更新 " + core.formatClock(state.lastSuccessAt);
  }

  function render(options) {
    var opts = options || {};
    var showAuth = !state.token || Boolean(state.authError);
    els.authPanel.hidden = !showAuth;

    var showDashboard = Boolean(state.token) && !(state.authError && !state.hasLoaded);
    els.dashboard.hidden = !showDashboard;
    if (!showDashboard) {
      return;
    }

    renderConnection();
    renderFilterButtons();

    var summary = core.summarizeItems(state.items);
    var showUrgentHint = core.shouldShowUrgentHint(state.filter, state.items);
    els.urgentHint.hidden = !showUrgentHint;
    if (showUrgentHint) {
      els.urgentHintTitle.textContent = "有紧急待跟进提醒，请立即联系确认。";
    }

    var showOffline =
      Boolean(state.token) && !state.online && Boolean(state.lastError || state.authError);
    els.offlineBanner.hidden = !showOffline;
    if (showOffline) {
      if (state.authError) {
        els.offlineTitle.textContent = "身份校验失败，刷新已暂停";
        els.offlineDetail.textContent = state.lastError + " 已保留上次成功数据。";
      } else if (state.hasLoaded) {
        els.offlineTitle.textContent = "连接中断 · 保留上次列表";
        els.offlineDetail.textContent =
          "上次更新 " +
          core.formatClock(state.lastSuccessAt) +
          " · " +
          (state.lastError || "网络异常") +
          "，将每 2 秒继续重试。";
      } else {
        els.offlineTitle.textContent = "暂时无法连接到后端";
        els.offlineDetail.textContent =
          (state.lastError || "网络异常") + "，将每 2 秒继续重试。";
      }
    }

    if (state.feedback) {
      els.actionFeedback.hidden = false;
      els.actionFeedback.className = "feedback " + state.feedback.type;
      els.actionFeedback.textContent = state.feedback.text;
    } else {
      els.actionFeedback.hidden = true;
      els.actionFeedback.className = "feedback";
      els.actionFeedback.textContent = "";
    }

    var loading = Boolean(state.token) && !state.hasLoaded && !state.authError && !state.lastError;
    els.loadingState.hidden = !loading;

    var visible = state.hasLoaded ? core.filterItems(state.items, state.filter) : [];
    var isEmpty = state.hasLoaded && visible.length === 0;
    // 仅在线且成功返回空列表时显示空态；离线只显示断线提示并保留上次列表。
    els.emptyState.hidden = !(isEmpty && state.online);
    if (isEmpty) {
      var copy = core.emptyCopy(state.filter, state.items.length);
      els.emptyTitle.textContent = copy.title;
      els.emptyDesc.textContent = copy.desc;
    }

    els.reminderList.hidden = !(state.hasLoaded && visible.length > 0);
    els.toolCount.textContent = "共 " + summary.total + " 条";

    renderList(opts.preserveScroll !== false, Boolean(opts.forceList), opts.scrollTop === true);

    els.refreshBtn.disabled = state.authError !== null;
    els.offlineRetryBtn.disabled = state.inFlight || state.authError !== null;
  }

  function setFilter(filter, options) {
    var next = core.normalizeFilter(filter);
    if (state.filter === next) {
      return;
    }
    state.filter = next;
    state.highlightId = null;
    renderFilterButtons();
    render({ preserveScroll: false, forceList: true, scrollTop: true });
    if (options && options.focus) {
      var button = els.filterButtons[next];
      if (button && typeof button.focus === "function") {
        button.focus();
      }
    }
  }

  function jumpToUrgent() {
    var urgent = core
      .filterItems(state.items, "open")
      .filter(core.isUrgent)[0];
    state.filter = "all";
    state.highlightId = urgent ? urgent.id : null;
    renderFilterButtons();
    render({ preserveScroll: false, forceList: true, scrollTop: true });
    if (!urgent) {
      return;
    }
    var card = findNode(els.reminderList, function (node) {
      return (
        String(node.tagName || "").toUpperCase() === "ARTICLE" &&
        node.dataset &&
        node.dataset.reminderId === urgent.id
      );
    });
    if (card) {
      if (typeof card.scrollIntoView === "function") {
        try {
          card.scrollIntoView({ block: "start" });
        } catch (_error) {
          card.scrollIntoView();
        }
      }
      if (typeof card.focus === "function") {
        try {
          card.focus({ preventScroll: true });
        } catch (_error2) {
          card.focus();
        }
      }
    }
  }

  function scheduleNext(session, delay) {
    clearPollTimer();
    if (
      !state.token ||
      state.stopped ||
      state.authError ||
      session !== state.sessionId ||
      document.hidden
    ) {
      return;
    }
    state.pollTimer = window.setTimeout(function () {
      state.pollTimer = null;
      if (session === state.sessionId) {
        void performRefresh(session);
      }
    }, delay);
  }

  function performRefresh(session) {
    if (
      !state.token ||
      state.stopped ||
      state.inFlight ||
      state.authError ||
      session !== state.sessionId
    ) {
      return;
    }

    clearPollTimer();
    state.inFlight = true;
    render();

    apiFetch(
      "/api/v1/inbox",
      {
        method: "GET",
        headers: { Authorization: "Bearer " + state.token, "X-Xiaoan-Care": "weekly" }
      },
      session
    )
      .then(function (result) {
        if (!result || session !== state.sessionId) {
          return;
        }
        var response = result.response;
        var data = result.data;
        if (response.status === 401 || response.status === 403) {
          handleAuthError(response.status, session);
          return;
        }
        if (!response.ok) {
          throw new Error("HTTP " + response.status);
        }
        state.items = core.parseInboxPayload(data);
        showWeekly(data.weekly);
        state.hasLoaded = true;
        state.online = true;
        state.lastSuccessAt = new Date();
        state.lastError = "";
        // 已撤回/关闭或 404 的提醒不再保留展开状态，避免串项或从旧详情读到旧内容。
        var liveIds = new Set(state.items.map(function (it) { return it.id; }));
        Array.from(state.expandedIds).forEach(function (id) {
          if (!liveIds.has(id)) {
            state.expandedIds.delete(id);
          }
        });
      })
      .catch(function (error) {
        if (session !== state.sessionId || state.authError) {
          return;
        }
        state.online = false;
        if (error && error.name === "AbortError") {
          state.lastError = "请求超时";
        } else if (
          error &&
          typeof error.message === "string" &&
          (error.message.includes("格式无效") ||
            error.message.includes("缺少") ||
            error.message.includes("无效"))
        ) {
          state.lastError = "列表响应格式异常";
        } else {
          state.lastError = "网络异常";
        }
      })
      .finally(function () {
        if (session !== state.sessionId) {
          return;
        }
        state.inFlight = false;
        render();

        var shouldRerun =
          state.rerunRequested && !document.hidden && !state.authError;
        state.rerunRequested = false;
        if (shouldRerun) {
          void performRefresh(session);
        } else {
          scheduleNext(session, POLL_INTERVAL_MS);
        }
      });
  }

  function requestRefresh() {
    if (!state.token || state.stopped || state.authError) {
      return;
    }
    var session = state.sessionId;
    if (state.inFlight) {
      state.rerunRequested = true;
      return;
    }
    clearPollTimer();
    void performRefresh(session);
  }

  function startSession(token) {
    stopSession();
    resetState();
    state.token = token;
    state.stopped = false;
    showAuthError("");
    render();
    void performRefresh(state.sessionId);
  }

  function disconnect() {
    stopSession();
    resetState();
    state.token = null;
    els.tokenInput.value = "";
    showAuthError("");
    render();
    els.tokenInput.focus();
  }

  function handleFollowUp(reminderId) {
    if (
      !state.token ||
      state.stopped ||
      state.authError ||
      state.busyIds.has(reminderId)
    ) {
      return;
    }
    if (!state.online) {
      setFeedback("warning", "当前离线，暂不能标记跟进；已保留上次数据。");
      render();
      return;
    }
    var session = state.sessionId;
    state.busyIds.add(reminderId);
    state.highlightId = null;
    setFeedback("", "");
    render({ forceList: true });

    apiFetch(
      core.buildFollowUpUrl(reminderId),
      {
        method: "POST",
        headers: { Authorization: "Bearer " + state.token }
      },
      session
    )
      .then(function (result) {
        if (!result || session !== state.sessionId) {
          return;
        }
        var response = result.response;
        if (response.status === 401 || response.status === 403) {
          handleAuthError(response.status, session);
          return;
        }
        if (response.status === 200) {
          setFeedback("success", "已标记跟进，提醒仍保留。");
          requestRefresh();
          return;
        }
        if (response.status === 404) {
          state.expandedIds.delete(reminderId);
          setFeedback("warning", "该提醒已关闭或不存在，正在刷新列表。");
          requestRefresh();
          return;
        }
        setFeedback(
          "error",
          "跟进操作未成功（HTTP " + response.status + "），请重试。"
        );
      })
      .catch(function (error) {
        if (session !== state.sessionId || state.authError) {
          return;
        }
        var reason = error && error.name === "AbortError" ? "请求超时" : "网络异常";
        // 响应不明时不显示成功；先刷新核对服务端状态。
        setFeedback("warning", "跟进结果未确认（" + reason + "），正在刷新核对状态。");
        requestRefresh();
      })
      .finally(function () {
        if (session !== state.sessionId) {
          return;
        }
        state.busyIds.delete(reminderId);
        render({ forceList: true });
      });
  }

  els.authForm.addEventListener("submit", function (event) {
    event.preventDefault();
    if (localFamily) return startSession("local-family");
    var token = els.tokenInput.value.trim();
    if (!token) {
      showAuthError("请输入家庭 Token。");
      els.tokenInput.focus();
      return;
    }
    els.tokenInput.value = "";
    startSession(token);
  });

  FILTERS.forEach(function (filter) {
    var button = els.filterButtons[filter];
    if (!button) {
      return;
    }
    button.addEventListener("click", function () {
      if (!state.token || !state.hasLoaded) {
        return;
      }
      setFilter(filter, { scrollTop: true });
    });
  });

  els.filterRow.addEventListener("keydown", function (event) {
    var key = event && event.key;
    var index = FILTERS.indexOf(state.filter);
    var nextIndex = index;
    if (key === "ArrowRight" || key === "ArrowDown") {
      nextIndex = (index + 1) % FILTERS.length;
    } else if (key === "ArrowLeft" || key === "ArrowUp") {
      nextIndex = (index - 1 + FILTERS.length) % FILTERS.length;
    } else if (key === "Home") {
      nextIndex = 0;
    } else if (key === "End") {
      nextIndex = FILTERS.length - 1;
    } else {
      return;
    }
    if (event.preventDefault) {
      event.preventDefault();
    }
    if (nextIndex === index) {
      var currentButton = els.filterButtons[FILTERS[index]];
      if (currentButton && typeof currentButton.focus === "function") {
        currentButton.focus();
      }
      return;
    }
    setFilter(FILTERS[nextIndex], { focus: true });
  });

  els.urgentJumpBtn.addEventListener("click", function () {
    if (!state.token || !state.hasLoaded) {
      return;
    }
    jumpToUrgent();
  });

  els.refreshBtn.addEventListener("click", function () {
    requestRefresh();
  });

  els.offlineRetryBtn.addEventListener("click", function () {
    requestRefresh();
  });

  els.disconnectBtn.addEventListener("click", function () {
    disconnect();
  });

  els.reminderList.addEventListener("click", function (event) {
    var target = event.target;
    if (!target || typeof target.closest !== "function") {
      return;
    }
    var toggle = target.closest("button[data-action='toggle-card']");
    if (toggle && els.reminderList.contains(toggle)) {
      var toggleId = toggle.getAttribute("data-reminder-id");
      if (toggleId) {
        toggleCard(toggleId);
      }
      return;
    }
    var button = target.closest("button[data-action='follow-up']");
    if (!button || !els.reminderList.contains(button)) {
      return;
    }
    var reminderId = button.getAttribute("data-reminder-id");
    if (reminderId) {
      handleFollowUp(reminderId);
    }
  });

  document.addEventListener("visibilitychange", function () {
    if (document.hidden) {
      clearPollTimer();
      state.rerunRequested = false;
      return;
    }
    if (state.token && !state.stopped && !state.authError) {
      if (state.inFlight) {
        state.rerunRequested = true;
      } else {
        requestRefresh();
      }
    }
  });

  const assist = byId("assist");
  const trigger = byId("service-delegate");
  const next = byId("assist-next");
  const cancel = byId("assist-cancel");
  const message = byId("assist-status");
  const results = {
    READY: "请核对上面的内容。发送后由家人确认，具体设置由本人修改。",
    PENDING: "已发送，等待家人在两分钟内确认。",
    APPLYING: "正在核对家人手机上的结果…",
    DONE: "家人已确认收到建议。", OPENED: "手机已请求打开设置，具体选项由家人操作。",
    DECLINED: "家人已拒绝。",
    EXPIRED: "请求已过期。", CANCELLED: "本次协助已取消。",
    FAILED: "未能打开，请让家人手动操作。", UNKNOWN: "结果待确认，请与家人核实。"
  };
  let ticket = "", operation = "preview", timer, busy = false;
  function toggleAssist(open) {
    assist.hidden = !open;
    trigger.setAttribute("aria-expanded", String(open));
    byId("notice-delegate").textContent = open ? "收起" : "开始协助";
    window.clearTimeout(timer);
    if (open && ticket && !busy) runAssist("status");
  }
  function resetAssist(close) {
    window.clearTimeout(timer);
    busy = false;
    ticket = "";
    operation = "preview";
    byId("assist-code").value = "";
    byId("assist-text").value = "";
    message.textContent = "";
    byId("assist-fields").hidden = false;
    byId("assist-plan").hidden = true;
    byId("plan-title").textContent = "";
    byId("plan-guide").textContent = "";
    next.disabled = false;
    next.textContent = "AI 预览";
    cancel.hidden = true;
    if (close) toggleAssist(false);
  }
  async function runAssist(op) {
    if (busy || !state.token) return;
    if (!state.hasLoaded || !state.online) {
      message.textContent = "家庭后端尚未连接，未调用模型。请先检查连接状态。";
      return;
    }
    if (op === "reset") return resetAssist(false);
    window.clearTimeout(timer);
    const session = state.sessionId;
    const body = ticket ? {ticket} : {
      protocol: "guide-v1", code: byId("assist-code").value, text: byId("assist-text").value.trim()
    };
    busy = next.disabled = cancel.disabled = true;
    if (op === "preview") message.textContent = "正在识别请求…";
    try {
      const res = await apiFetch("/api/v1/assist/" + op, {
        method: "POST", redirect: "error", body: JSON.stringify(body),
        headers: {Authorization: "Bearer " + state.token, "Content-Type": "application/json"}
      }, session);
      if (!res || !state.token) return;
      if ([401, 403].includes(res.response.status)) return handleAuthError(res.response.status, session);
      const data = res.data || {};
      if (!res.response.ok || !results[data.state]) {
        if (res.response.status === 410) resetAssist(false);
        const errors = {
          not_found: "当前后端没有协助接口，未调用模型。请确认两端连接同一个新版服务（本次演示用 8010）。",
          invalid_request: "请检查协助码和提问内容，提问限 200 字。",
          save_failed: "模型已返回，但问答保存失败。请检查后端存储。",
          invalid_code: "协助码无效或已用过，请核对。", expired: "会话已结束，请重新配对。",
          unsupported: "请说明具体需求，涉及敏感操作的请求无法发送。",
          model_failed: "模型未返回有效结果，请稍后重试。", model_unconfigured: "服务端尚未配置模型。",
          busy: "操作频繁，请稍后再试。"
        };
        throw new Error(errors[data.error] || "未能确认状态，请重试。");
      }
      if (data.state === "READY" && (!data.plan?.title || !data.plan?.guide))
        throw new Error("没有有效的预览，请刷新后重试。");
      if (data.plan) {
        byId("plan-title").textContent = data.plan.title;
        byId("plan-guide").textContent = data.plan.guide;
        byId("assist-plan").hidden = false;
      }
      if (op === "preview") ticket = data.ticket;
      byId("assist-fields").hidden = true;
      message.textContent = results[data.state];
      cancel.hidden = !["READY", "PENDING"].includes(data.state);
      operation = data.state === "READY" ? "send" :
        ["PENDING", "APPLYING", "UNKNOWN"].includes(data.state) ? "status" : "reset";
      next.textContent = {send: "确认发送", status: "查询结果", reset: "再帮一次"}[operation];
      if (!assist.hidden && ["PENDING", "APPLYING"].includes(data.state))
        timer = window.setTimeout(() => runAssist("status"), 3000);
    } catch (err) {
      if (session !== state.sessionId || !state.token) return;
      message.textContent = err.name === "AbortError" ? "等待家庭后端超时，请先确认连接状态。" :
        err.constructor === Error ? err.message : "连接失败，结果待确认。";
      if (ticket) {
        operation = "status";
        next.textContent = "查询结果";
      }
    } finally {
      if (session === state.sessionId) busy = next.disabled = cancel.disabled = false;
    }
  }
  trigger.addEventListener("click", () => toggleAssist(assist.hidden));
  assist.addEventListener("submit", event => {
    event.preventDefault();
    runAssist(operation);
  });
  cancel.addEventListener("click", () => runAssist("cancel"));
  const localFamily = els.authPanel.getAttribute("data-local-family") === "yes";
  if (localFamily) {
    els.tokenInput.hidden = true;
    els.tokenInput.required = false;
    byId("token-label").hidden = true;
    byId("auth-lead").textContent = "双端测试 · 本机子女端";
    byId("connect-btn").textContent = "重新连接";
    startSession("local-family");
  } else {
    render();
  }
})();

