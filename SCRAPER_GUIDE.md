# NovelReaderV3 — Novel Scraper Library

A modular, extensible system for extracting chapter text, resolving navigation, and managing translation context from 11+ novel websites. Designed for Android WebView-based readers but the architecture is reusable in any JVM or browser context.

---

## Table of Contents

1. [Architecture Overview](#1-architecture-overview)
2. [File Structure](#2-file-structure)
3. [Core Interface: `WebsiteSupport`](#3-core-interface-websitesupport)
4. [Registry: `WebsiteSupportRegistry`](#4-registry-websitesupportregistry)
5. [Common Selectors & Patterns](#5-common-selectors--patterns)
6. [Site Implementations (11 Sites)](#6-site-implementations-11-sites)
7. [JavaScript Extraction System](#7-javascript-extraction-system)
8. [ExtractionEngine: Inline JS Builder](#8-extractionengine-inline-js-builder)
9. [WtrChapterUrlResolver: HTTP-Based Navigation](#9-wtrchapterurlresolver-http-based-navigation)
10. [WtrNextChapterHandler: Background Auto-Advance](#10-wtrnextchapterhandler-background-auto-advance)
11. [NovelContextManager: Translation Glossary](#11-novelcontextmanager-translation-glossary)
12. [Adding a New Site](#12-adding-a-new-site)
13. [Dependency Graph](#13-dependency-graph)
14. [Adapting for Non-Android Use](#14-adapting-for-non-android-use)

---

## 1. Architecture Overview

```
                          ┌─────────────────────────┐
                          │   WebsiteSupportRegistry │
                          │  (domain → support map)  │
                          └─────────┬───────────────┘
                                    │ findSupport(url)
                          ┌─────────▼───────────────┐
                          │    WebsiteSupport       │
                          │  (interface / config)   │
                          └──┬──────────────┬───────┘
                             │              │
              ┌──────────────▼──┐    ┌───────▼──────────────┐
              │ SiteExtractorHelper│   │ ExtractionEngine     │
              │ (loads JS assets)  │   │ (builds inline JS)   │
              └────────┬──────────┘   └───────┬──────────────┘
                       │                       │
              ┌────────▼──────────┐   ┌────────▼──────────────┐
              │ Shared JS Utils   │   │ WebView.evaluateJs()  │
              │ (extractor-utils) │   │ (inline extraction)   │
              └────────┬──────────┘   └────────┬──────────────┘
                       │                       │
              ┌────────▼─────────────────────────▼──────────┐
              │         Site-Specific JS Extractors          │
              │  (wtrlab, webnovel, twkan, novelhubapp...)   │
              └─────────────────────────────────────────────┘
                       │
        ┌──────────────┼──────────────┐
        ▼              ▼              ▼
  ┌──────────┐  ┌──────────────┐  ┌──────────────────┐
  │  WtrChapter    │ WtrNextChapter │ NovelContextManager│
  │  UrlResolver   │ Handler       │ (glossary/terms)  │
  │  (pure HTTP)   │ (bg service)  │                   │
  └──────────┘  └──────────────┘  └──────────────────┘
```

The system has **two extraction paths**:

| Path | Trigger | Mechanism |
|------|---------|-----------|
| **Custom JS Extractor** | Site has `customJsExtractor` path | `SiteExtractorHelper` loads shared utils + site-specific JS from `assets/`, evaluates in WebView, parses JSON result |
| **Inline JS** | Site has no custom extractor (or as fallback) | `ExtractionEngine` builds a JavaScript string from the site's CSS selectors, evaluates in WebView |

Both paths produce the same output: a `List<String>` of paragraph texts.

---

## 2. File Structure

```
novel-scrapers/
├── SCRAPER_GUIDE.md                    ← This documentation
├── kotlin/
│   ├── sites/
│   │   ├── WebsiteSupport.kt           ← Core interface (contract)
│   │   ├── WebsiteSupportRegistry.kt   ← Domain→support lookup + title parsing
│   │   ├── SiteExtractorHelper.kt      ← Custom JS loader/executor
│   │   ├── commons/
│   │   │   └── Commons.kt              ← Shared selectors, junk keywords, regex patterns
│   │   ├── wtrlab/WtrLabSupport.kt
│   │   ├── webnovel/WebNovelSupport.kt
│   │   ├── novelhall/NovelHallSupport.kt
│   │   ├── fanmtl/FanMtlSupport.kt
│   │   ├── novelbin/NovelBinSupport.kt
│   │   ├── freewebnovel/FreeWebNovelSupport.kt
│   │   ├── timotxt/TimoTxtSupport.kt
│   │   ├── novel543/Novel543Support.kt
│   │   ├── twkan/TwkanSupport.kt
│   │   ├── novelhub/NovelHubSupport.kt
│   │   └── novelhubapp/NovelHubAppSupport.kt
│   ├── ui/browser/
│   │   └── ExtractionEngine.kt         ← Inline JS builder + Gemini translation pipeline
│   ├── WtrChapterUrlResolver.kt        ← HTTP-based next-chapter URL resolver
│   ├── WtrNextChapterHandler.kt        ← Background auto-advance orchestration
│   └── NovelContextManager.kt          ← Translation glossary & term detection
└── js-extractors/
    ├── _shared/
    │   └── extractor-utils.js          ← WtrExtractorUtils (isJunk, prepareBr, etc.)
    ├── wtrlab/extractor.js
    ├── webnovel/extractor.js
    ├── novelhall/extractor.js
    ├── novelhubapp/extractor.js
    ├── twkan/extractor.js
    ├── timotxt/extractor.js
    └── novel543/extractor.js
```

---

## 3. Core Interface: `WebsiteSupport`

Every supported site implements this interface. It is a **pure data contract** — no behavior, just configuration properties.

```kotlin
interface WebsiteSupport {
    val siteId: String              // Unique identifier: "webnovel", "timotxt", etc.
    val domains: List<String>       // Matching domains: ["webnovel.com", "m.webnovel.com"]
    val keywords: List<String>      // URL shortcut keywords: ["webnovel", "wn"]
    val requiresAutoTranslate: Boolean  // Does this site need Google Translate proxy?

    // --- DOM Extraction Config ---
    val containerSelectors: List<String>   // CSS selectors for the content container(s)
    val paragraphSelector: String         // CSS selector for individual paragraphs
    val excludeSelectors: List<String>    // CSS selectors for elements to skip
    val requiresBrPreparation: Boolean    // Does content use <br> instead of <p>?

    // --- Junk Filtering ---
    val siteSpecificJunkKeywords: List<String>  // Site-specific junk/ad text to filter
    val adBlockKeywords: List<String>           // Keywords indicating ad-blocker walls

    // --- Title Parsing ---
    val titleSuffixes: List<String>  // Suffixes to strip from page titles

    // --- Optional Custom JS ---
    val customJsExtractor: String?   // Path in assets/ to a custom JS extractor
    val isSPA: Boolean               // Is the site a single-page app?
}
```

### Property Reference

| Property | Purpose | Example |
|----------|---------|---------|
| `containerSelectors` | CSS selectors that wrap the chapter content. First match wins. | `[".chapter-content .content", "#htmlContent"]` |
| `paragraphSelector` | Selector for individual text elements within the container. | `"p, .wtr-line-segment"` |
| `excludeSelectors` | Elements to skip (ads, nav, comments, etc.). Always includes `CommonSelectors.COMMON_EXCLUDE`. | `[".chapter-nav", "script", ".ads"]` |
| `requiresBrPreparation` | Set `true` for sites that use `<br>` tags instead of `<p>` tags. The extractor will split BR-separated text into individual paragraph spans. | `true` for TimoTxt, Novel543, Twkan |
| `requiresAutoTranslate` | Set `true` for Chinese sites that need Google Translate proxy. | `true` for TimoTxt, Novel543, Twkan, NovelHubApp |
| `customJsExtractor` | Path to a JS file in `assets/sites/` that defines `window.__siteExtractor(opts)`. When set, `SiteExtractorHelper` loads it instead of using inline JS. | `"sites/wtrlab/extractor.js"` |
| `isSPA` | Set `true` for sites rendered entirely by client-side JS (no SSR). The system waits for content to appear before extracting. | `true` for NovelHubApp (Nuxt.js) |

---

## 4. Registry: `WebsiteSupportRegistry`

The central lookup mechanism. Maps URLs to the correct `WebsiteSupport` implementation.

### Key Methods

```kotlin
// Find support for any URL — handles translate.goog proxies, www subdomains, etc.
val support = WebsiteSupportRegistry.findSupport("https://m.webnovel.com/book/123/456")
// → returns WebNovelSupport instance

// Get all domains that need auto-translation
val domains = WebsiteSupportRegistry.getAutoTranslateSites()
// → ["timotxt.com", "timotxt.cn", "novel543.com", "twkan.com", ...]

// Parse "Battle Through the Heavens - Chapter 42" into novel + chapter
val (novel, chapter) = WebsiteSupportRegistry.extractNovelAndChapter(title, url)
// → Pair("Battle Through the Heavens", "Chapter 42")
```

### Domain Matching Logic

1. Parse host from URL
2. Strip `www.`, `.translate.goog` (Google Translate proxy encoding)
3. Exact match against registered domains
4. Fallback: partial host contains check
5. Handle Google Translate proxy URLs by decoding the original domain (e.g., `webnovel--com.translate.goog` → `webnovel.com`)

### Title Extraction Logic

The `extractNovelAndChapter()` method:
1. Strips site-specific suffixes (e.g., " - WebNovel", "_timotxt.com")
2. Strips generic suffixes (" online free", " read online")
3. Removes Chinese book title brackets (《》)
4. Splits on separators (" - ", " | ", " – ", " — ")
5. Uses regex patterns to identify which part is the chapter number:
   - English: `Chapter 42`, `Ch. 42`, `Episode 5`
   - Chinese: `第42章`, `第三回`, `第一百零五节`
   - URL fallback: `/chapter-42.html`, `/_42.html`
6. Returns `Pair(novelTitle, chapterTitle)`

---

## 5. Common Selectors & Patterns

Defined in `commons/Commons.kt`.

### CommonSelectors

```kotlin
object CommonSelectors {
    const val STANDARD_PARAGRAPH = "p, .wtr-line-segment"

    val COMMON_EXCLUDE = listOf(
        ".author-note", ".comment-area", ".j_recommendation",
        ".cha-nav", ".chapter-control", ".nav", ".nav-btn",
        ".next_chap", ".prev_chap", ".ads", ".adsbygoogle",
        ".btn-group", ".chapter-nav", ".footer", ".header",
        "#header", "#footer"
        // ... and more
    )
}
```

### CommonPatterns — Title & URL Regex

```kotlin
object CommonPatterns {
    // Matches "Chapter 42", "Ch. 3", "Episode 1", "第42章", etc.
    val TITLE_PATTERNS: List<Regex>

    // Matches "/chapter-42", "/ch-3", "/42.html", "/42"
    val URL_PATTERNS: List<Regex>
}
```

### CommonJunkKeywords

A shared list of promo/ad text patterns to filter from extracted paragraphs. Includes English ("join our discord", "support the author") and Chinese ("温馨提示", "本章未完", "更多精彩内容"). Site implementations add their own via `siteSpecificJunkKeywords`.

---

## 6. Site Implementations (11 Sites)

### Quick Reference Table

| Site | Domains | Auto-Translate | Custom JS | BR Prep | SPA | Content Container |
|------|---------|---------------|-----------|---------|-----|-------------------|
| **Wtr-Lab** | wtr-lab.com, wtr-lab.co | No | Yes | No | No | `.chapter-body`, `div.wtr-line` |
| **WebNovel** | webnovel.com, m.webnovel.com | No | Yes | No | No | `.cha-content`, `.cha-words` |
| **NovelHall** | novelhall.com, novelhall.net | No | Yes | Yes* | No | `#htmlContent` |
| **FanMTL** | fanmtl.com | No | No | No | No | `.chapter-content`, `#chapter-content` |
| **NovelBin** | novelbin.com, .net, .me | No | No | No | No | `#chr-content`, `.chr-c` |
| **FreeWebNovel** | freewebnovel.com | No | No | No | No | `.txt #article`, `#article` |
| **TimoTxt** | timotxt.com, timotxt.cn | Yes | Yes | Yes* | No | `.chapter-content .content` |
| **Novel543** | novel543.com | Yes | Yes | Yes* | No | `.chapter-content .content` |
| **Twkan** | twkan.com, ttkan.co/com | Yes | Yes | Yes | No | `#txtcontent0` |
| **NovelHub** | novelhub.net | No | No | No | No | `#chapter-content`, `main article` |
| **NovelHubApp** | novelhubapp.com | Yes | Yes | No | Yes | Multiple fallback selectors |

*BR Prep is conditional: the JS extractor checks if the page has >3 `<p>` tags. If yes, uses standard `<p>` extraction. If no, falls back to BR-split preparation.

### Per-Site Notes

**Wtr-Lab**: Uses non-standard `<div class="wtr-line">` elements instead of `<p>`. Supports multi-chapter infinite scroll — the extractor iterates all `.chapter-container` divs and calculates a viewport-based start index.

**WebNovel**: The custom JS extractor parses `window.__NEXT_DATA__` (Next.js SSR JSON) to extract `nextChapterId` / `preChapterId` for navigation. The prev chapter link is NOT in the DOM — only the next chapter link is.

**Twkan**: Uses a specialized BR-preparation mode (`prepareBrParagraphs(container, true)`) that removes ad containers, splits on `<br>`, and extracts text from `<font>`/`<span>` tags. Also filters self-promo text ("twkan", "ttkan").

**NovelHubApp**: Pure SPA (Nuxt.js). The extractor tries multiple possible content containers in sequence, then falls back to a "most `<p>` children" heuristic — it finds the DOM element with the most `<p>` children and extracts from that.

---

## 7. JavaScript Extraction System

### How It Works

```
1. SiteExtractorHelper loads assets/sites/_shared/extractor-utils.js
2. SiteExtractorHelper loads assets/sites/{siteId}/extractor.js
3. Both scripts execute in the WebView
4. SiteExtractorHelper calls window.__siteExtractor(opts) with:
   {
     containerSelectors: [...],
     paragraphSelector: "p, .wtr-line-segment",
     excludeSelectors: [...],
     requiresBrPreparation: true/false,
     siteJunkKeywords: [...],
     url: "https://..."
   }
5. The extractor returns: { paragraphs: string[], startIndex: number }
6. SiteExtractorHelper parses the JSON and returns ExtractionResult
```

### Shared Utilities (`extractor-utils.js`)

Exposes `window.WtrExtractorUtils` with:

| Function | Signature | Description |
|----------|-----------|-------------|
| `isJunk(text, url, siteJunkKeywords)` | → boolean | Returns true if text is too short (<4 chars) or matches promo/ad patterns |
| `matchesExclude(el, excludeSelectors)` | → boolean | Checks if an element matches any CSS exclude selector |
| `prepareBrParagraphs(container, isTwkan)` | → string[] | Splits BR-separated content into paragraph spans. Twkan mode removes ads and filters self-promo |
| `findScrollStartIndex(container, selector)` | → number | Finds the paragraph nearest to 100px from viewport top (for auto-focus/resume reading) |
| `extractStandardParagraphs(opts)` | → string[] | Full extraction pipeline: find containers → query paragraphs → filter junk → deduplicate |

### Writing a Custom JS Extractor

Create `assets/sites/your-site/extractor.js`:

```javascript
(function() {
    'use strict';
    var utils = window.WtrExtractorUtils;

    // This function MUST be defined on window.__siteExtractor
    window.__siteExtractor = function(opts) {
        // 1. Find your content container
        var container = document.querySelector('#your-content-div');
        if (!container) {
            // Fallback to standard extraction
            return { paragraphs: utils.extractStandardParagraphs(opts), startIndex: 0 };
        }

        // 2. Extract paragraphs (using shared utils or custom logic)
        var paragraphs = [];
        var elements = container.querySelectorAll('p, .your-paragraph-class');
        for (var i = 0; i < elements.length; i++) {
            var text = elements[i].textContent.trim();
            if (!utils.isJunk(text, window.location.href, opts.siteJunkKeywords)) {
                elements[i].setAttribute('data-wtr-index', String(paragraphs.length));
                paragraphs.push(text);
            }
        }

        // 3. Optionally find scroll start index
        var startIdx = utils.findScrollStartIndex(container, 'p');

        // 4. Return result
        return { paragraphs: paragraphs, startIndex: startIdx };
    };
})();
```

### Special: WebNovel Navigation Extraction

The WebNovel extractor also stores navigation info on `window.__wtrNavInfo`:

```javascript
window.__wtrNavInfo = {
    bookId: "22304873205063905",
    chapterId: "66831965102536961",
    title: "Chapter 1: A Disappointing Reunion",
    nextChapterId: "67244198523286019",
    nextUrl: "https://m.webnovel.com/book/22304873205063905/67244198523286019",
    prevChapterId: null,
    isLocked: false,
    isEncrypted: false
};
```

The Kotlin side reads this via `SiteExtractorHelper.getNavInfo(webView)`.

---

## 8. ExtractionEngine: Inline JS Builder

`ExtractionEngine.kt` provides static functions that build JavaScript strings for evaluation in a WebView. This is the **fallback path** when a site has no custom JS extractor.

### Key Functions

| Function | Purpose |
|----------|---------|
| `buildGeminiExtractionJs(containerSel, pSel, excludeSel, brPrep)` | Builds JS for Gemini translation pipeline: extract paragraphs → mark with `wtr-translation-id` → return JSON array |
| `buildFullExtractionJs(params)` | Full extraction with twkan fast-path, fallback heuristics, BR preparation, scroll start index detection |
| `buildPreExtractJs(params)` | Pre-extraction (no index marking) for quick content checks |
| `buildAutoFocusHighlightJs(index)` | Highlights the currently-read paragraph with a colored background |
| `buildClearHighlightJs()` | Removes all highlight styling |
| `buildNextChapterJs(support)` | Clicks the next chapter link. Has site-specific logic for WebNovel (uses `__wtrNavInfo`) and Chinese sites (looks for "下一章" text) |
| `getSiteSupportParams(url)` | Resolves a `SiteSupportParams` data class from the registry for a given URL |
| `performGeminiTranslation(webView, url, apiKey, context)` | Complete Gemini translation pipeline: extract → translate → inject → auto-detect terms |

### SiteSupportParams

```kotlin
data class SiteSupportParams(
    val containerSelectors: List<String>,
    val paragraphSelector: String,
    val excludeSelectors: List<String>,
    val requiresBrPreparation: Boolean,
    val siteSpecificJunkKeywords: List<String>,
    val customJsExtractor: String?,
    val siteId: String
)
```

---

## 9. WtrChapterUrlResolver: HTTP-Based Navigation

A **pure-Kotlin** HTTP resolver that finds the next chapter URL without a WebView. Safe to call from background services.

### Resolution Strategy

```
1. Fetch current page HTML via HttpURLConnection (8s timeout)
2. Site-specific resolution:
   a. WebNovel: regex match /book/{bookId}/{chapId}, find links to other chapters
   b. Chinese sites (TimoTxt, Novel543, Twkan): find <a> with text "下一章"
3. Generic resolution:
   a. Look for <a> tags with CSS classes: .btn-next, .next-chapter, .next_chap
   b. Look for <a> tags with text: "next chapter", "next page", "下一章"
4. Fallback: numeric URL increment
   a. /chapter-5.html → /chapter-6.html
   b. /novel/_42.html → /novel/_43.html
5. Convert relative URLs to absolute using base URL
```

### Usage

```kotlin
val nextUrl = WtrChapterUrlResolver.resolveNextChapterUrl(
    currentUrl = "https://www.timotxt.com/novel/12345/67890",
    autoTranslateDomains = "timotxt.com, novel543.com",
    autoTranslateEnabled = true
)
// → "https://www.timotxt.com/novel/12345/67891" (or whatever the next link is)
```

### HTTP Details

- Uses `HttpURLConnection` (no OkHttp dependency)
- Mobile User-Agent: `Mozilla/5.0 (Linux; Android 13; Pixel 7) Chrome/125.0.0.0 Mobile Safari/537.36`
- Follows redirects (300-399) recursively
- 8-second connect + read timeout
- UTF-8 encoding

---

## 10. WtrNextChapterHandler: Background Auto-Advance

Orchestrates auto-advance to the next chapter from a foreground service (screen off, app backgrounded).

### Flow

```
1. Read settings from SharedPreferences (translate enabled, domains, Gemini key)
2. Strip translate.goog proxy from current URL to get real URL
3. Call WtrChapterUrlResolver.resolveNextChapterUrl() on IO thread
4. Determine final URL:
   - If Gemini active + chapter + domain matched → load raw URL (Gemini handles translation)
   - If Google Translate active + domain matched → apply translate.goog proxy
   - Otherwise → load raw URL
5. Load URL in WebView via callback (main thread)
6. Poll for page load + extraction completion (25s for Google, 45s for Gemini)
7. If timeout → trigger manual extraction fallback
```

### Dependencies

- `WtrChapterUrlResolver` — HTTP URL resolution
- `WtrAudioControlBridge` — WebView loading callback, playback state, extracted URL
- `NovelContextManager.isLikelyInfoPage()` — skip non-chapter pages
- `SecurePreferences.getGeminiApiKey()` — Gemini API key
- `WtrLogManager` — diagnostic logging

---

## 11. NovelContextManager: Translation Glossary

Manages per-novel translation context for AI translation (Gemini). Auto-detects proper nouns from translated text and builds a structured glossary.

### Key Functions

| Function | Description |
|----------|-------------|
| `buildNovelKey(url, title)` | Creates a stable novel identifier: `"timotxt.com:Battle Through the Heavens"` |
| `buildNovelKeyFromUrl(url)` | URL-path-based novel key (no title needed) |
| `hasBookmarkedNovel(context, url, title)` | Checks if the novel is bookmarked (triggers glossary usage) |
| `buildContextString(context, novelKey)` | Formats glossary as text for Gemini prompt. Max 50 terms, 9 categories, 4000 chars |
| `autoDetectTermsFromTranslation(context, novelKey, chineseParagraphs, translatedParagraphs)` | Extracts `<wtr-name>` tags from Gemini output, aligns Chinese↔English, classifies terms |
| `isChineseContent(text)` | Returns true if ≥30% of characters are CJK |
| `isLikelyInfoPage(url)` | Heuristic URL analysis to distinguish chapter pages from info/home pages |

### Glossary Categories

1. **CHARACTERS** — Personal names (kept in Pinyin)
2. **SECTS & ORGANIZATIONS** — Clan/sect/guild names
3. **POWER SYSTEMS & CULTIVATION** — Realms, energy types, stages
4. **TECHNIQUES & ABILITIES** — Martial arts, skills
5. **ITEMS & ARTIFACTS** — Weapons, pills, treasures
6. **LOCATIONS** — Mountains, cities, realms
7. **RELATIONSHIPS** — "Elder brother", "Master"
8. **TITLES & HONORIFICS** — "Elder", "Sect Master"
9. **OTHER TERMS** — Catch-all

### Glossary Output Format (for Gemini prompt)

```
NOVEL-SPECIFIC GLOSSARY:
(Use these exact translations. Wrap ALL listed terms in <wtr-name> tags.)

[CHARACTERS]
  秦山 → Qin Shan (Qin Shan)
  萧炎 → Xiao Yan (Xiao Yan)

[POWER SYSTEMS & CULTIVATION]
  斗气 → Dou Qi
  金丹 → Golden Core

[SECTS & ORGANIZATIONS]
  萧家 → Xiao Family
```

### Term Classification Heuristics

- **Sect**: Chinese suffix 宗/门/派/阁/殿/城/宫/帮/会/盟/族/世家
- **System**: Contains 气/灵/修/丹/境/阶/级/道/法/力/神/仙/魔/妖
- **Technique**: Ends with 功/法/诀/术/武/剑/掌/拳
- **Item**: Ends with 剑/刀/枪/鼎/炉/珠/镜/丹/药/符/阵
- **Location**: Ends with 山/海/林/谷/洞/域/界/州/省/国/大陆
- **Title**: Contains 老祖/前辈/长老/宗主/掌门/帝/皇/圣/尊
- **Default**: Character (most common proper noun type)

---

## 12. Adding a New Site

### Step 1: Create the Kotlin Support File

```kotlin
// kotlin/sites/your-site/YourSiteSupport.kt
package com.paras.novelreaderkt.sites.yoursite

import com.paras.novelreaderkt.sites.WebsiteSupport
import com.paras.novelreaderkt.sites.commons.CommonSelectors

class YourSiteSupport : WebsiteSupport {
    override val siteId = "yoursite"
    override val domains = listOf("yoursite.com", "www.yoursite.com")
    override val keywords = listOf("yoursite", "ys")
    override val requiresAutoTranslate = false  // true if Chinese content needing translation
    override val containerSelectors = listOf(".chapter-text", "#content")
    override val paragraphSelector = CommonSelectors.STANDARD_PARAGRAPH
    override val excludeSelectors = CommonSelectors.COMMON_EXCLUDE + listOf(".ad-banner")
    override val requiresBrPreparation = false  // true if site uses <br> instead of <p>
    override val siteSpecificJunkKeywords = listOf("yoursite.com", "read free novels")
    override val adBlockKeywords = emptyList<String>()
    override val titleSuffixes = listOf(" - YourSite", "_yoursite.com")
    // Optional: override for custom JS extraction
    // override val customJsExtractor = "sites/yoursite/extractor.js"
    // override val isSPA = true
}
```

### Step 2: Register in `WebsiteSupportRegistry.kt`

```kotlin
import com.paras.novelreaderkt.sites.yoursite.YourSiteSupport

val supports = listOf(
    // ... existing entries ...
    YourSiteSupport()  // Add here
)
```

### Step 3: (Optional) Create a Custom JS Extractor

```javascript
// js-extractors/yoursite/extractor.js
(function() {
    'use strict';
    var utils = window.WtrExtractorUtils;
    window.__siteExtractor = function(opts) {
        // Your custom extraction logic here
        return { paragraphs: utils.extractStandardParagraphs(opts), startIndex: 0 };
    };
})();
```

### Step 4: (Optional) Add HTTP Navigation to `WtrChapterUrlResolver`

If the site has a non-standard next-chapter link pattern, add a block in `resolveNextChapterUrl()`:

```kotlin
if (hostNoWww.contains("yoursite")) {
    val nextUrl = findLinkByTextKeywords(html, listOf("Next Chapter", "next"))
    if (nextUrl != null) return makeAbsoluteUrl(nextUrl, currentUrl)
}
```

### That's It

No other files need modification. The registry, extraction engine, and all downstream systems will automatically pick up the new site.

---

## 13. Dependency Graph

```
WebsiteSupport (interface)
    ├── WtrLabSupport
    ├── WebNovelSupport
    ├── NovelHallSupport
    ├── FanMtlSupport
    ├── NovelBinSupport
    ├── FreeWebNovelSupport
    ├── TimoTxtSupport
    ├── Novel543Support
    ├── TwkanSupport
    ├── NovelHubSupport
    └── NovelHubAppSupport
         │
         ▼
WebsiteSupportRegistry (uses all above)
    ├── SiteExtractorHelper (uses WebsiteSupport)
    │   └── [loads] extractor-utils.js + {site}/extractor.js
    ├── ExtractionEngine (uses WebsiteSupportRegistry, CommonSelectors)
    │   └── [builds] inline JS strings
    └── extractNovelAndChapter() (uses CommonPatterns)

WtrChapterUrlResolver (standalone — pure Kotlin + java.net.HttpURLConnection)
    └── Used by: WtrNextChapterHandler

WtrNextChapterHandler
    ├── Uses: WtrChapterUrlResolver
    ├── Uses: NovelContextManager.isLikelyInfoPage()
    ├── Uses: WtrAudioControlBridge (callback interface)
    └── Uses: SecurePreferences (API key storage)

NovelContextManager
    ├── Uses: AppDatabase / BrowserDao (Room DB for glossary storage)
    └── Uses: SharedPreferences (reading info cache)
```

### Android-Specific Dependencies

These files have Android-specific imports that need adaptation for non-Android use:

| File | Android Dependency | Replacement for Non-Android |
|------|-------------------|----------------------------|
| `SiteExtractorHelper.kt` | `android.webkit.WebView`, `android.content.Context`, assets | Browser `fetch()` API or any JS runtime |
| `ExtractionEngine.kt` | `android.webkit.WebView`, `android.content.Context` | Any browser automation (Playwright, Puppeteer, Selenium) |
| `NovelContextManager.kt` | `android.content.Context`, `SharedPreferences`, Room DB | File-based storage, SQLite, or in-memory |
| `WtrNextChapterHandler.kt` | `android.os.Handler`, `android.content.SharedPreferences` | Any coroutine/event loop |
| `WebsiteSupportRegistry.kt` | `android.net.Uri` | `java.net.URI` |
| `WtrChapterUrlResolver.kt` | `android.util.Log` | `java.util.logging` or SLF4J |

---

## 14. Adapting for Non-Android Use

The core scraping logic (CSS selectors, JS extractors, HTTP resolution) is platform-agnostic. To use in a non-Android project:

### For a Browser Extension or Node.js Project

1. **Copy the JS files directly**: `extractor-utils.js` + site-specific `extractor.js` files work in any browser context
2. **Port the `WebsiteSupport` config** to JSON:
   ```json
   {
     "siteId": "timotxt",
     "domains": ["timotxt.com"],
     "containerSelectors": [".chapter-content .content"],
     "paragraphSelector": "p, .wtr-line-segment",
     "excludeSelectors": [".author-note", ".ads", "..."],
     "requiresBrPreparation": true,
     "siteJunkKeywords": ["timotxt", "手机用户"],
     "customJsExtractor": "extractors/timotxt.js"
   }
   ```
3. **Use the registry logic** to match URLs to configs
4. **Call `SiteExtractorHelper` equivalent**: load shared utils → load site JS → call `__siteExtractor(opts)` → get paragraphs

### For a Python Web Scraper

1. Use `playwright` or `selenium` to load pages
2. Port CSS selectors from the Kotlin site support files
3. Use `extractor-utils.js` in the browser context for junk filtering and BR preparation
4. Use the HTTP resolver logic from `WtrChapterUrlResolver.kt` — it's pure `java.net.HttpURLConnection` which maps directly to Python `urllib` or `requests`

### For a Server-Side Kotlin/Java Project

1. Replace `android.webkit.WebView` with Javascrpt engine (GraalVM JS, Nashorn, or J2V8)
2. Replace `android.net.Uri` with `java.net.URI`
3. Replace `android.content.Context` / `SharedPreferences` with your config system
4. The `WtrChapterUrlResolver` works as-is (only depends on `java.net`)