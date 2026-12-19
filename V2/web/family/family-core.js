(function (root, factory) {
  "use strict";
  var api = factory();
  if (typeof module !== "undefined" && module.exports) {
    module.exports = api;
  }
  if (root) {
    root.AnbanFamilyCore = api;
  }
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
  "use strict";

  var CATEGORIES = { REPAIR: true, OTHER: true, URGENT: true };
  var STATUSES = { OPEN: true, FOLLOWED_UP: true };
  var PRIORITIES = { NORMAL: true, URGENT: true };
  var FILTERS = { all: true, open: true, followed: true };
  var URGENT_TIP = "可能的安全求助，请立即联系确认；情况紧急请拨打 120。小安不做医疗诊断。";

  function isNonEmptyString(value) {
    return typeof value === "string" && value.trim().length > 0;
  }

  function validateItem(item) {
    if (!item || typeof item !== "object" || Array.isArray(item)) {
      throw new Error("提醒数据格式无效");
    }
    if (!isNonEmptyString(item.id)) {
      throw new Error("提醒缺少 id");
    }
    if (!CATEGORIES[item.category]) {
      throw new Error("提醒类别无效");
    }
    if (typeof item.summary !== "string") {
      throw new Error("提醒摘要无效");
    }
    if (!STATUSES[item.status]) {
      throw new Error("提醒状态无效");
    }
    if (!PRIORITIES[item.priority]) {
      throw new Error("提醒优先级无效");
    }
    if (!isNonEmptyString(item.createdAt) || isNaN(Date.parse(item.createdAt))) {
      throw new Error("提醒时间无效");
    }
    return {
      id: item.id,
      category: item.category,
      summary: item.summary,
      status: item.status,
      createdAt: item.createdAt,
      priority: item.priority
    };
  }

  function parseInboxPayload(payload) {
    if (!payload || typeof payload !== "object" || !Array.isArray(payload.items)) {
      throw new Error("列表响应格式无效");
    }
    return payload.items.map(validateItem);
  }

  function isUrgent(item) {
    return Boolean(
      item && (item.priority === "URGENT" || item.category === "URGENT")
    );
  }

  function isUrgentOpen(item) {
    return isUrgent(item) && item.status === "OPEN";
  }

  function normalizeFilter(filter) {
    return FILTERS[filter] ? filter : "all";
  }

  /** 紧急待处理置顶；其余按时间倒序；同一时间按 id 稳定倒序。 */
  function compareItems(a, b) {
    var pinDelta = Number(isUrgentOpen(b)) - Number(isUrgentOpen(a));
    if (pinDelta !== 0) {
      return pinDelta;
    }
    var timeDelta = Date.parse(b.createdAt) - Date.parse(a.createdAt);
    if (timeDelta !== 0) {
      return timeDelta;
    }
    if (a.id === b.id) {
      return 0;
    }
    return a.id < b.id ? 1 : -1;
  }

  function partitionItems(items) {
    var pending = [];
    var followed = [];
    (Array.isArray(items) ? items : []).forEach(function (item) {
      if (item.status === "FOLLOWED_UP") {
        followed.push(item);
      } else if (item.status === "OPEN") {
        pending.push(item);
      }
    });
    pending.sort(compareItems);
    followed.sort(compareItems);
    return { pending: pending, followed: followed };
  }

  function filterItems(items, filter) {
    var list = Array.isArray(items) ? items : [];
    var key = normalizeFilter(filter);
    var filtered = list.filter(function (item) {
      if (key === "open") {
        return item.status === "OPEN";
      }
      if (key === "followed") {
        return item.status === "FOLLOWED_UP";
      }
      return true;
    });
    return filtered.sort(compareItems);
  }

  function summarizeItems(items) {
    var list = Array.isArray(items) ? items : [];
    var groups = partitionItems(list);
    var urgentOpen = groups.pending.filter(isUrgent).length;
    var urgentTotal = list.filter(isUrgent).length;
    return {
      total: list.length,
      pending: groups.pending.length,
      followed: groups.followed.length,
      urgentOpen: urgentOpen,
      urgentTotal: urgentTotal
    };
  }

  /** 存在紧急待跟进提醒时，紧急提示条先于主动服务入口显示。 */
  function shouldShowUrgentHint(_filter, items) {
    return (Array.isArray(items) ? items : []).some(isUrgentOpen);
  }

  function emptyCopy(filter, total) {
    var key = normalizeFilter(filter);
    if (total > 0 && key === "open") {
      return {
        title: "待跟进的提醒都处理完了",
        desc: "已跟进的提醒仍保留在“已跟进”里。"
      };
    }
    if (total > 0 && key === "followed") {
      return {
        title: "还没有已跟进的提醒",
        desc: "点击提醒卡片上的“已跟进”后会出现在这里。"
      };
    }
    return {
      title: "暂无需要处理的事",
      desc: "收到的家庭提醒会显示在这里。"
    };
  }

  function priorityLabel(item) {
    return isUrgent(item) ? "紧急" : "普通";
  }

  function buildFollowUpUrl(id) {
    return "/api/v1/inbox/" + encodeURIComponent(String(id)) + "/follow-up";
  }

  function pad2(value) {
    return value < 10 ? "0" + value : String(value);
  }

  function formatLocalTime(isoString, now) {
    var date = isoString instanceof Date ? isoString : new Date(isoString);
    if (isNaN(date.getTime())) {
      return "时间未知";
    }
    var reference = now instanceof Date ? now : new Date();
    var hm = pad2(date.getHours()) + ":" + pad2(date.getMinutes());
    var sameDay =
      date.getFullYear() === reference.getFullYear() &&
      date.getMonth() === reference.getMonth() &&
      date.getDate() === reference.getDate();
    if (sameDay) {
      return "今天 " + hm;
    }
    return (
      date.getFullYear() +
      "-" +
      pad2(date.getMonth() + 1) +
      "-" +
      pad2(date.getDate()) +
      " " +
      hm
    );
  }

  function formatClock(date) {
    if (!(date instanceof Date) || isNaN(date.getTime())) {
      return "尚未更新";
    }
    return pad2(date.getHours()) + ":" + pad2(date.getMinutes()) + ":" + pad2(date.getSeconds());
  }

  function categoryText(category) {
    return category === "REPAIR" ? "修灯" : category === "URGENT" ? "安全求助" : "其他";
  }

  function badgeLabel(item) {
    if (isUrgent(item)) {
      return "紧急 · 安全求助";
    }
    return item && item.category === "REPAIR" ? "修灯提醒" : "其他提醒";
  }

  function categoryLabel(item) {
    return badgeLabel(item);
  }

  function statusLabel(status) {
    return status === "FOLLOWED_UP" ? "已跟进" : "待跟进";
  }

  function metaText(item, now) {
    return (
      categoryText(item.category) +
      " · " +
      formatLocalTime(item.createdAt, now) +
      " · 来自老人端"
    );
  }

  return {
    URGENT_TIP: URGENT_TIP,
    validateItem: validateItem,
    parseInboxPayload: parseInboxPayload,
    isUrgent: isUrgent,
    isUrgentOpen: isUrgentOpen,
    normalizeFilter: normalizeFilter,
    compareItems: compareItems,
    partitionItems: partitionItems,
    filterItems: filterItems,
    summarizeItems: summarizeItems,
    shouldShowUrgentHint: shouldShowUrgentHint,
    emptyCopy: emptyCopy,
    priorityLabel: priorityLabel,
    buildFollowUpUrl: buildFollowUpUrl,
    formatLocalTime: formatLocalTime,
    formatClock: formatClock,
    categoryText: categoryText,
    badgeLabel: badgeLabel,
    categoryLabel: categoryLabel,
    statusLabel: statusLabel,
    metaText: metaText
  };
});
