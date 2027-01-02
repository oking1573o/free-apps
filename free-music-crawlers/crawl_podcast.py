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


# ---------- GitHub public ASMR/podcast sources ----------
def _gh_item(name, show, url, subcat):
    return {"name": name[:120], "artist": f"{show} · GitHub · {subcat}",
        "url": url, "cover": "", "category": "podcast", "kind": "podcast",
        "source": "github-public", "subcategory": subcat, "region": "GitHub",
        "nonMainland": True}

def crawl_github():
    """Search public GitHub repos for ASMR/podcast RSS/OPML/m3u, parse audio."""
    out, seen_repos = [], set()
    queries = ["asmr rss", "asmr m3u playlist", "podcast rss feeds",
               "sleep podcast rss", "asmr podcast"]
    seeds = ["plenaryapp/awesome-rss-feeds", "saveweb/rss-list",
             "CookiePPP/podcast_rss_feeds"]
    seed_repos = [{"full_name": s, "default_branch": "HEAD"} for s in seeds]
    for repo in seed_repos:
        full = repo["full_name"]; seen_repos.add(full); branch = "HEAD"
        try:
            tree = fetch_json(f"https://api.github.com/repos/{full}/git/trees/{branch}?recursive=1",
                headers={"Accept": "application/vnd.github+json"}).get("tree", [])
        except Exception:
            tree = []
        files = 0
        for node in tree:
            if files >= 8 or len(out) >= 200: break
            path = node.get("path",""); lower = path.lower()
            if node.get("type") != "blob" or node.get("size",0) > 2*1024*1024: continue
            if not lower.endswith((".rss",".xml",".opml",".m3u",".m3u8",".md",".txt",".tsv")): continue
            if lower.endswith((".md",".txt",".tsv")) and not any(k in lower for k in ("readme","feed","podcast","rss","list","completed")): continue
            raw = f"https://raw.githubusercontent.com/{full}/{branch}/{urllib.parse.quote(path)}"
            try: body = fetch(raw, timeout=15).decode("utf-8","ignore")
            except Exception: continue
            files += 1
            if lower.endswith(".opml"):
                for feed in re.findall(r'xmlUrl="([^"]+)"', body):
                    if re.search(r"asmr|sleep|助眠|讲故事|相声|评书", feed, re.I):
                        eps = podcast_episodes(feed, full, "ASMR", "GitHub", "", per_show=3)
                        for e in eps: e["source"] = "github-public"
                        out += eps
            elif lower.endswith((".md",".txt",".tsv")):
                for line in body.splitlines():
                    if not re.search(r"asmr|sleep|助眠|讲故事|相声|评书", line, re.I): continue
                    for feed in re.findall(r"https?://[^\s\"'<>\t]+", line):
                        feed = feed.rstrip(").,]")
                        if ADULT.search(line): continue
                        eps = podcast_episodes(feed, full, "ASMR", "GitHub", "", per_show=3)
                        for e in eps: e["source"] = "github-public"
                        out += eps
                        if len(out) >= 200: break
    for query in queries:
        if len(seen_repos) >= 15 or len(out) >= 200:
            break
        q = urllib.parse.urlencode({"q": query, "sort": "stars", "order": "desc", "per_page": 20})
        try:
            items = fetch_json(f"https://api.github.com/search/repositories?{q}",
                headers={"Accept": "application/vnd.github+json"}).get("items", [])
        except Exception as e:
            print("github search", query, e, flush=True); continue
        for repo in items:
            full = repo.get("full_name", "")
            if not full or full in seen_repos or len(seen_repos) >= 15:
                continue
            seen_repos.add(full)
            branch = repo.get("default_branch", "main")
            try:
                tree = fetch_json(f"https://api.github.com/repos/{full}/git/trees/{branch}?recursive=1",
                    headers={"Accept": "application/vnd.github+json"}).get("tree", [])
            except Exception:
                continue
            files = 0
            for node in tree:
                if files >= 5 or len(out) >= 200:
                    break
                path = node.get("path", ""); lower = path.lower()
                if node.get("type") != "blob" or node.get("size", 0) > 2*1024*1024:
                    continue
                if not lower.endswith((".rss", ".xml", ".opml", ".m3u", ".m3u8")):
                    continue
                if any(k in lower for k in ("iptv", "tv", "test", "sample")):
                    continue
                raw = f"https://raw.githubusercontent.com/{full}/{branch}/{urllib.parse.quote(path)}"
                subcat = "ASMR" if "asmr" in (full+path).lower() else "助眠"
                try:
                    body = fetch(raw, timeout=15).decode("utf-8", "ignore")
                except Exception:
                    continue
                files += 1
                if lower.endswith((".m3u", ".m3u8")):
                    name = path.rsplit("/",1)[-1]
                    for line in body.splitlines():
                        line = line.strip()
                        if line.startswith("#EXTINF"):
                            name = line.split(",",1)[-1].strip() or name
                        elif line.startswith("http") and re.search(r"\.(mp3|m4a|aac|ogg)(\?|$)", line, re.I):
                            if not ADULT.search(name):
                                out.append(_gh_item(name, full, line, subcat))
                elif lower.endswith(".opml"):
                    for feed in re.findall(r'xmlUrl="([^"]+)"', body)[:20]:
                        eps = podcast_episodes(feed, full, subcat, "GitHub", "", per_show=3)
                        for e in eps: e["source"] = "github-public"
                        out += eps
                else:  # rss/xml feed file itself
                    eps = podcast_episodes(raw, full, subcat, "GitHub", "", per_show=5)
                    for e in eps: e["source"] = "github-public"
                    out += eps
    print("github podcast items", len(out), flush=True)
    return dedupe(out)[:200]


def main():
    items = dedupe(crawl_podcast() + crawl_github())[:600]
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
