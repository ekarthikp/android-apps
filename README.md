# MangaZone

An Android manga reader that can read any HTTPS manga site, JSON API or RSS feed you configure. Built from the MangaZone APK blueprint: Kotlin, Jetpack Compose (Material 3), Room, WorkManager, Coil, OkHttp and jsoup. Android 8.0+ (API 26–36).

## Screens

- **Discover**: search and browse the latest titles from one source or all of them, plus a "Continue reading" row.
- **Sources**: add, edit, enable, duplicate or delete sources, sync from a backend, and import/export source JSON.
- **Library**: bookmarked titles, reading history and downloaded titles.
- **Detail**: cover, synopsis, bookmark, continue reading, and a chapter list with read marks and offline downloads.
- **Reader**: webtoon (vertical) or paged (left-to-right / right-to-left) modes, tap zones, volume-key paging, pinch and double-tap zoom, AMOLED black, and a saved position per title.
- **Settings**: backend registry, reader defaults, Wi-Fi-only downloads, cache and history controls.

## How sources work

The connector engine runs on the phone, so the app works without a server. Each source is one JSON object, and the same format is used for import/export and for the backend registry:

```json
{
  "id": "example",
  "name": "Example Manga",
  "base_url": "https://example.com",
  "mode": "html",
  "lang": "en",
  "enabled": true,
  "html": {
    "latest_url": "{base}/latest?page={page}",
    "search_url": "{base}/search?q={query}&page={page}",
    "list_item": "div.manga-card",
    "list_title": "h3@text",
    "list_url": "a@href",
    "list_cover": "img@data-src|src",
    "chapter_item": "ul.chapters li",
    "chapter_url": "a@href",
    "page_image": ".reader img@data-src|src"
  }
}
```

- **html**: CSS selectors, optionally followed by `@attribute` (`a@href`, `img@data-src|src`, `@text`). `page_regex` can pull page URLs out of a script.
- **json**: dot paths (`data.items`) and URL templates with `{base}`, `{page}`, `{query}`, `{id}`, `{chapterId}`, `{value}`, `{$.path}` and `{@.path}`. The defaults expect normalized JSON: `{"results":[{"id","title","cover"}],"has_more":true}`, then `{"title","cover","synopsis","status","chapters":[{"id","title","number","date"}]}`, then `{"pages":["https://…"]}`.
- **rss**: the feed is one series, each item is a chapter and the images inside an item are its pages.

Every source editor has a **Test** button that runs listing → details → pages and reports where it fails.

## Optional backend registry

Set a backend URL in Settings to share sources between devices without rebuilding the APK:

| Endpoint | Used for |
|---|---|
| `GET /api/v1/sources` | Source list, as a JSON array (or `{"sources": [...]}`) of the objects above. Pulled on launch and from "Sync now". |
| `GET /api/v1/proxy/image?url=…&referer=…` | Optional image proxy (WebP compression, hotlink handling), when "Load images through the backend proxy" is on. |

An API key, if set, is sent as `Authorization: Bearer <key>`. Sources you edit on the phone become local copies that later syncs don't overwrite.

## Building

GitHub Actions builds a signed release APK on every push to this branch (`.github/workflows/build-apk.yml`) and publishes it to the `apk-builds-app-mangazone` branch. `signing/app.jks` (password `android`) is a sideloading key; use a properly protected key for any store release.
