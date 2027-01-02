# Free Music ASMR 播客爬虫（GitHub 版）

- 脚本 `crawl_podcast.py`：纯 Python 标准库，Apple Podcasts 公开目录（TW/HK/CN/US）
  搜 ASMR/助眠/讲故事/相声/评书 + 公开 RSS 取每节目最新 5 集音频直链；
  并在 GitHub 公开仓库搜 ASMR/播客 RSS/OPML/m3u 源解析音频，上限 600 集，
  成人关键词过滤。只存公开链接和元数据，不登录、不绕付费墙。
- GitHub Actions 每小时（UTC 每小时 17 分）自动爬，结果写 `podcast.json` 提交本仓库；
  爬空不覆盖旧数据。也可在 Actions 页手动运行。
- Free Music App 优先拉
  https://raw.githubusercontent.com/oking1573o/free-apps/main/free-music-crawlers/podcast.json
  失败自动本地爬取备用。
