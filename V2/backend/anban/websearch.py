"""Web search and live weather helpers for Xiao An's ordinary questions.

No third-party SDKs: DuckDuckGo Lite HTML is parsed for short web snippets and
wttr.in JSON is used for live weather. All failures degrade to empty results so
the model can honestly say it has no live data instead of making things up.
"""
from __future__ import annotations

import html
import json
import re
import urllib.parse
import urllib.request

UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0 Safari/537.36"
)
ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"

_WEATHER_ZH = {
    "sunny": "晴", "clear": "晴", "partly cloudy": "多云", "cloudy": "多云", "overcast": "阴",
    "mist": "薄雾", "fog": "雾", "freezing fog": "冻雾", "haze": "霾",
    "patchy rain possible": "可能有零星小雨", "patchy rain nearby": "附近有零星小雨",
    "light drizzle": "毛毛雨", "light rain": "小雨", "moderate rain": "中雨", "heavy rain": "大雨",
    "light rain shower": "阵雨", "moderate or heavy rain shower": "中到大雨",
    "patchy snow possible": "可能有零星小雪", "light snow": "小雪", "moderate snow": "中雪", "heavy snow": "大雪",
    "blizzard": "暴风雪", "sleet": "雨夹雪", "thundery outbreaks possible": "可能有雷阵雨",
    "thunderstorm": "雷雨", "patchy light rain": "零星小雨", "patchy light rain with thunder": "雷阵雨",
}


def _get(url: str, timeout: float) -> str:
    request = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Language": ACCEPT_LANGUAGE})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read(512 * 1024).decode("utf-8", "replace")


def _clean(fragment: str) -> str:
    text = html.unescape(re.sub(r"<[^>]+>", " ", fragment))
    return re.sub(r"\s+", " ", text).strip()


def search_web(query: str, max_results: int = 4, timeout: float = 12.0) -> list[dict[str, str]]:
    """Return up to max_results {title, snippet} from DuckDuckGo Lite; [] on failure."""
    query = (query or "").strip()
    if not query:
        return []
    try:
        page = _get("https://lite.duckduckgo.com/lite/?q=" + urllib.parse.quote_plus(query), timeout)
    except Exception:
        return []
    rows = re.findall(r"<tr[^>]*>(.*?)</tr>", page, re.S)
    results: list[dict[str, str]] = []
    title: str | None = None
    for row in rows:
        text = _clean(row)
        if not text:
            continue
        if re.match(r"^\d+\.\s*", text):
            title = re.sub(r"^\d+\.\s*", "", text).strip()
        elif title is not None and len(text) >= 12 and not text.startswith("相关搜索"):
            results.append({"title": title[:120], "snippet": text[:260]})
            title = None
            if len(results) >= max_results:
                break
    return results


def _zh_condition(condition: object) -> str:
    if isinstance(condition, list) and condition:
        raw = condition[0].get("value", "") if isinstance(condition[0], dict) else ""
    elif isinstance(condition, str):
        raw = condition
    else:
        raw = ""
    raw = raw.strip()
    return _WEATHER_ZH.get(raw.lower(), raw)


def fetch_weather(city: str, timeout: float = 8.0) -> dict[str, str] | None:
    """Live weather from wttr.in for a city name; None on any failure."""
    city = (city or "").strip()
    if not city:
        return None
    try:
        raw = _get("https://wttr.in/" + urllib.parse.quote(city) + "?format=j1&lang=zh", timeout)
        data = json.loads(raw)
        current = data["current_condition"][0]
        days = data.get("weather") or []
        today = days[0] if days else {}
        tomorrow = days[1] if len(days) > 1 else {}

        def day_condition(day: dict) -> str:
            hourly = day.get("hourly") or []
            for hour in hourly:
                if str(hour.get("time", "")) == "1200":
                    return _zh_condition(hour.get("lang_zh") or hour.get("weatherDesc"))
            if hourly:
                return _zh_condition(hourly[0].get("lang_zh") or hourly[0].get("weatherDesc"))
            return ""

        return {
            "city": city,
            "current_temp_c": str(current.get("temp_C", "")),
            "feels_like_c": str(current.get("FeelsLikeC", "")),
            "humidity": str(current.get("humidity", "")),
            "condition": _zh_condition(current.get("lang_zh") or current.get("weatherDesc")),
            "today_max_c": str(today.get("maxtempC", "")),
            "today_min_c": str(today.get("mintempC", "")),
            "today_condition": day_condition(today),
            "tomorrow_max_c": str(tomorrow.get("maxtempC", "")),
            "tomorrow_min_c": str(tomorrow.get("mintempC", "")),
            "tomorrow_condition": day_condition(tomorrow),
            "observation_time": str(current.get("observation_time", "")),
        }
    except Exception:
        return None
