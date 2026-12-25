"""Family-only views derived from already shared reminders."""

import re
from collections import Counter
from datetime import datetime, timedelta, timezone

LOCAL = timezone(timedelta(hours=8))
WEEK = timedelta(days=7)
LAMP = re.compile(
    r"^(?:刚才|刚刚|今天早上|今天下午|今晚|昨晚|昨天|这几天)?"
    r"(?P<room>卫生间|浴室|厨房|客厅|卧室|走廊|楼梯间|阳台|玄关|门口|楼下|洗手间|厕所|餐厅)"
    r"(?P<lamp>吸顶灯|台灯|吊灯|壁灯|床头灯|灯泡|筒灯|顶灯|灯)"
    r"(?P<issue>反复闪烁|时亮时不亮|无法点亮|可能损坏|需要检修)。"
)


def lamp_key(summary):
    match = LAMP.match(summary)
    if not match:
        return None
    room, lamp, _ = match.groups()
    return ("卫生间" if room in ("洗手间", "厕所") else room, lamp)


def stable_summary(topic, summary):
    # The card has its own timestamps. Relative dates become misleading after a merge.
    match = LAMP.match(summary) if topic == "REPAIR" else None
    return summary[match.start("room"):] if match else summary


def find_repeat(conn, topic, summary, now):
    # No fuzzy merging for unnamed objects or generic legacy messages.
    key = lamp_key(summary) if topic == "REPAIR" else None
    if not key and (len(summary) < 8 or summary.startswith(("家里可能", "灯需要检修"))):
        return None
    since = cutoff(now, WEEK if key else timedelta(hours=24))
    rows = conn.execute("""
        SELECT r.id, r.summary, r.status FROM reminders r
        WHERE r.topic=? AND r.priority='NORMAL' AND r.status IN ('OPEN','FOLLOWED_UP')
          AND EXISTS (SELECT 1 FROM events e WHERE e.reminder_id='r-' || r.id
                      AND e.result='CREATED' AND e.processed_at>?)
        ORDER BY r.id DESC
    """, (topic, since))
    for row in rows:
        if row["summary"] == summary or (key and lamp_key(row["summary"]) == key):
            return row
    return None


def local(ts):
    return datetime.fromisoformat(ts.replace("Z", "+00:00")).astimezone(LOCAL)


def cutoff(now, duration):
    return (local(now) - duration).astimezone(timezone.utc).isoformat().replace("+00:00", "Z")


def weekly(conn, items, now):
    rows = conn.execute("""
        SELECT r.id, r.priority, r.summary, r.status, e.processed_at, h.issue
        FROM events e JOIN reminders r ON r.id=CAST(substr(e.reminder_id,3) AS INTEGER)
        LEFT JOIN lamp_history h ON h.event_id=e.event_id
        WHERE e.result='CREATED' AND e.processed_at>? AND e.processed_at<=?
          AND r.status!='REVOKED'
        ORDER BY e.processed_at, e.rowid
    """, (cutoff(now, WEEK), now)).fetchall()
    groups = {}
    signals = Counter()
    for row in rows:
        groups.setdefault(row["id"], []).append(row)
        if row["priority"] == "URGENT" and "求助中提到" in row["summary"]:
            facts = row["summary"].split("求助中提到", 1)[1].split("。")[0]
            signals.update(set(facts.split("，")) - {"提到独处"})

    latest = [group[-1] for group in groups.values()]
    counts = Counter(row["status"] for row in latest)
    urgent = sum(row["priority"] == "URGENT" for row in latest)
    lines = [
        f"截至 {local(now):%m月%d日 %H:%M}（北京时间） · 过去 7 天",
        f"共 {len(latest)} 件事，其中紧急求助 {urgent} 次。",
        f"待跟进 {counts['OPEN']} 件，已跟进 {counts['FOLLOWED_UP']} 件，已解决 {counts['RESOLVED']} 件。",
    ]
    repeated = [f"{fact}（{n} 次）" for fact, n in signals.most_common() if n > 1]
    if repeated:
        lines.append("多次求助提到" + "、".join(repeated[:3]) + "。建议联系家人，了解最近的变化。")
    progress = {}
    for rid, group in groups.items():
        if len(group) < 2 or group[-1]["status"] == "RESOLVED":
            continue
        dates = {local(r["processed_at"]).date() for r in group}
        note = f"近 7 天提到 {len(group)} 次，涉及 {len(dates)} 天，最近一次 {local(group[-1]['processed_at']):%m/%d %H:%M}"
        first, last = group[0]["issue"], group[-1]["issue"]
        if first and last and first != last:
            note += f"。从“{first}”变为“{last}”"
        progress[rid] = note
    for item in items:
        note = progress.get(int(item["id"][2:]))
        if note:
            item["summary"] += "\n" + note

    pending = [r for r in latest if r["status"] != "RESOLVED"]
    pending.sort(key=lambda r: (r["status"] == "OPEN", r["priority"] == "URGENT",
                                len(groups[r["id"]]), r["processed_at"]), reverse=True)
    for row in pending[:4]:
        state = "待跟进" if row["status"] == "OPEN" else "已跟进"
        summary = row["summary"][:160]
        when = local(row["processed_at"]).strftime("%m/%d %H:%M")
        note = progress.get(row["id"], "")
        lines.append(f"\n{when} · {state}\n{summary}" + ("\n" + note if note else ""))
    if len(pending) > 4:
        lines.append(f"另有 {len(pending)-4} 件，请在提醒列表查看。")
    lines.append("\n仅统计已共享的提醒。没有记录不代表全天守护或确认安全。")
    return "\n".join(lines)
