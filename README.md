# UniView

**Minimalist, Glassmorphic All-in-One Document Viewer for Android**

[![Android CI](https://img.shields.io/badge/CI-GitHub%20Actions-2088FF?logo=githubactions&logoColor=white)](.github/workflows/ci.yml)
[![API](https://img.shields.io/badge/API-26%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/oreo)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.10-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)

UniView is a fast, offline-first Android document reader built with **Kotlin**, **Jetpack Compose**, and **Material Design 3**. It combines an adaptive **Glassmorphic** Light/Dark app shell with **true-to-source** document rendering across 40 office, template, PDF, eBook, spreadsheet, presentation, and plain-text formats.

---

## Screenshots

| Home (Light Glass) | Home (Dark Glass) | Viewer & Details Sheet |
| :---: | :---: | :---: |
| <img src="docs/screenshots/home_light.png" width="240" alt="UniView Home Light Mode" /> | <img src="docs/screenshots/home_dark.png" width="240" alt="UniView Home Dark Mode" /> | <img src="docs/screenshots/viewer_details_light.png" width="240" alt="UniView Document Viewer and Details Sheet" /> |

### Adaptive Tablet / Expanded Layout (Dark Glass)

<p align="center">
  <img src="docs/screenshots/tablet_expanded_dark.png" width="760" alt="UniView Expanded Tablet Adaptive Grid Layout" />
</p>

---

## Key Features

- **Adaptive Light & Dark Glass UI:** Follows your system theme automatically (plus Android 12+ Dynamic Color with an indigo/slate fallback) using translucent glass surfaces, `1.dp` hairline borders, ambient background gradients, and API 31+ backdrop blur.
- **True-to-Source Document Fidelity:** Preserves original page backgrounds, gradients, watermarks, typography, font colors, alignments, cell shading, borders, merged spreadsheet regions, offline Excel formulas, conditional formatting, charts, and PowerPoint slide transitions, animations, and template previews—never stripping or inverting document colors in Dark Mode.
- **Responsive Across Form Factors:** Uses `WindowWidthSizeClass` (`Compact`, `Medium`, `Expanded`) to scale smoothly between single-column phone lists, multi-column tablet grids, and centered comfortable reading panes.
- **Smart File Detection & Persistable Recents:** Falls back to extension and magic-byte/container inspection when external apps (like WhatsApp, Telegram, or Downloads) send generic MIME types (`application/octet-stream`), retains persistable SAF URI permissions with an automatic local cache fallback for non-persistable external URIs, and marks missing files cleanly instead of clearing your recents list.
- **Focused Viewer Actions:** Clean 3-action viewer bar for **Share**, **Document Details** (bottom sheet showing name, MIME/type, size, storage location, and timestamps), and native Android **Print / Save as PDF** (`UniViewPrintAdapter`).
- **R8 Full Mode Production Optimization:** Ships with narrow Apache POI / XMLBeans reflection keep rules, resource shrinking, and English locale filtering (~1.72 MB per-ABI APK, ~4.47 MB App Bundle).

---

## Supported Formats

| Category | Extensions | Rendering Capabilities |
| :--- | :--- | :--- |
| **PDF & Fixed Layout** | `.pdf`, `.xps`, `.oxps` | Native `PdfRenderer` high-DPI pages with pinch-to-zoom, pan, and fixed-page rendering |
| **Word & Rich Text** | `.doc`, `.docx`, `.docm`, `.dot`, `.dotx`, `.dotm`, `.odt`, `.ott`, `.rtf` | Headings, rich text runs (bold, italic, underline, strikethrough, super/subscript, colors), lists, tables, headers/footers, watermarks, and embedded images |
| **Spreadsheets & Data** | `.xls`, `.xlsx`, `.xlsm`, `.xlt`, `.xltx`, `.xltm`, `.ods`, `.ots`, `.csv`, `.tsv` | Multi-sheet tabs with tab colors, offline formula evaluator, cell inspector, search, comments, hyperlinks, conditional formatting (data bars, color scales, rules), embedded charts/images, frozen panes, and merged cells |
| **Presentations** | `.ppt`, `.pptx`, `.pptm`, `.ppsx`, `.ppsm`, `.pot`, `.potx`, `.potm`, `.odp`, `.otp` | Slide cards & fullscreen slideshow mode preserving backgrounds, gradients, shapes, preset geometries, charts, SmartArt fallbacks, transitions, click-step animations, speaker notes, slide overview grid, search, and blank template layout previews |
| **eBooks** | `.epub` | Spine chapter navigation, styled HTML content, and metadata resolution |
| **Plain & Structured Text** | `.txt`, `.md`, `.log`, `.json`, `.xml`, `.yaml`, `.yml` | UTF-8 rendering, Markdown formatting, syntax-readable structured text, and horizontal scrolling for long lines |

---

## Download & Installation

1. Open the [**Releases**](../../releases) page.
2. Download the latest `UniView-v*-release.apk` (alongside `SHA256SUMS.txt` to verify integrity).
3. Install on any device running **Android 8.0 (API 26)** or newer.

---

## Build Locally

### Prerequisites
- **Android Studio** (supporting AGP `9.5.3` / Gradle `9.6.0`)
- **JDK 21**
- **Android SDK 37** (`compileSdk = 37`, `minSdk = 26`, `targetSdk = 37`)

### Commands

```bash
# Run unit tests (including Robolectric UI & parser resilience tests)
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build minified R8 Full Mode release APKs & App Bundle
./gradlew assembleRelease bundleRelease

# Regenerate README screenshots into docs/screenshots/
./gradlew testDebugUnitTest --tests com.example.uniview.ReadmeScreenshotTest
```

### Release Signing (Optional for Local Builds)
1. Copy [`keystore.properties.template`](keystore.properties.template) to `keystore.properties` (never commit `keystore.properties` or `*.jks`/`*.keystore`).
2. Generate an upload keystore with `keytool` and fill in `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`.
