#!/usr/bin/env python3
"""Free Music ASMR 播客爬虫（GitHub Actions 版）。纯标准库。
公开资源：Apple Podcasts 公开目录 + 公开 RSS，只存链接和元数据。
每小时由 GitHub Actions 运行，结果写 podcast.json 提交仓库，
Free Music App 优先拉 raw JSON，失败本地爬。
"""
import json, re, urllib.parse, urllib.request
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path

UA = "FreeMusic-Crawler/3.17 (public resource discovery)"
ADULT = re.compile(r"sex|erotic|adult|porn|nsfw|成人|情色", re.I)

def fetch(url, timeout=20, headers=None):
    req = urllib.request.Request(url, headers={"User-Agent": UA, **(headers or {})})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()

def fetch_json(url, headers=None):
    return json.loads(fetch(url, headers={"Accept": "application/json", **(headers or {})}))

def dedupe(items):
    seen, out = set(), []
    for it in items:
        if it and it.get("url") and it["url"] not in seen:
            seen.add(it["url"]); out.append(it)
    return out

# ---------- podcast (Apple Podcasts public directory + RSS) ----------
# (search term, subcategory, country) — region from storefront searched
PODCAST_SEARCHES = [
    ("ASMR", "ASMR", "TW"), ("ASMR 助眠", "ASMR", "TW"), ("ASMR", "ASMR", "HK"),
    ("ASMR", "ASMR", "CN"), ("助眠", "助眠", "TW"), ("助眠", "助眠", "HK"),
    ("助眠", "助眠", "CN"), ("讲故事", "讲故事", "TW"), ("讲故事", "讲故事", "HK"),
    ("讲故事", "讲故事", "CN"),
    ("相声", "相声", "CN"), ("相声", "相声", "TW"),
    ("评书", "评书", "CN"), ("有声小说", "评书", "CN"), ("有声书", "评书", "TW"),
    ("ASMR sleep", "ASMR", "US"), ("sleep sounds", "助眠", "US"),
]
REGION = {"TW": "台湾", "HK": "香港", "CN": "中国大陆", "US": "美国", "MO": "澳门"}

def podcast_episodes(feed_url, show, subcat, region, cover, per_show=5):
    """Parse public RSS, return newest episodes with audio enclosure."""
    out = []
    try:
        root = ET.fromstring(fetch(feed_url, timeout=15))
    except Exception:
        return out
    for item in root.iter("item"):
        if len(out) >= per_show:
            break
        enc = item.find("enclosure")
        url = enc.get("url") if enc is not None else ""
        if not url or not url.startswith("http"):
            continue
        if enc.get("type") and "audio" not in enc.get("type") and not re.search(r"\.(mp3|m4a|aac|ogg)(\?|$)", url, re.I):
            continue
        title = (item.findtext("title") or show).strip()
        if ADULT.search(f"{title} {show}"):
            continue
        out.append({"name": title[:120], "artist": f"{show} · {region} · {subcat}",
            "url": url, "cover": cover, "category": "podcast", "kind": "podcast",
            "source": "apple-podcasts-rss", "subcategory": subcat, "region": region,
            "nonMainland": region != "中国大陆"})
    return out

def crawl_podcast():
    shows, seen_feeds = [], set()
    for term, subcat, country in PODCAST_SEARCHES:
        q = urllib.parse.urlencode({"term": term, "media": "podcast",
            "entity": "podcast", "country": country, "limit": 25})
        try:
            results = fetch_json(f"https://itunes.apple.com/search?{q}").get("results", [])
        except Exception as e:
            print("podcast search", term, country, e, flush=True); continue
        for r in results:
            feed = r.get("feedUrl") or ""
            name = r.get("collectionName") or r.get("trackName") or ""
            if not feed or feed in seen_feeds or ADULT.search(name):
                continue
            seen_feeds.add(feed)
            shows.append((feed, name, subcat, REGION.get(country, country),
                          r.get("artworkUrl600") or r.get("artworkUrl100") or ""))
    from concurrent.futures import ThreadPoolExecutor
    out = []
    with ThreadPoolExecutor(max_workers=16) as ex:
        for eps in ex.map(lambda s: podcast_episodes(*s), shows[:120]):
            out += eps
    return dedupe(out)[:600]


def main():
    items = crawl_podcast()
    out_path = Path(__file__).parent / "podcast.json"
    if not items:
        print("crawl empty, keep old podcast.json"); return
    data = {"updated": datetime.now(timezone.utc).isoformat(),
            "count": len(items), "items": items}
    tmp = out_path.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=1), encoding="utf-8")
    tmp.replace(out_path)
    from collections import Counter
    print("podcast", len(items), Counter(i["subcategory"] for i in items),
          Counter(i["region"] for i in items))

if __name__ == "__main__":
    main()
