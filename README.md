<div align="center">

<img src="docs/images/banner.png" width="720" alt="Intelligent Search" />

### Pixel-style search for Android: one bar for your apps, contacts, files and the web, a Discover page for your day, and a customizable home-screen widget.

[![Get it on Google Play](https://img.shields.io/badge/Google%20Play-Get%20it%20now-414141?style=for-the-badge&logo=googleplay&logoColor=white)](https://play.google.com/store/apps/details?id=com.pixel.intelligentsearch)
[![Latest release](https://img.shields.io/github/v/release/Peacetothemountain/Intelligent-Search?style=for-the-badge&logo=android&logoColor=white&color=3DDC84&label=Release)](https://github.com/Peacetothemountain/Intelligent-Search/releases/latest)

[![CI](https://img.shields.io/github/actions/workflow/status/Peacetothemountain/Intelligent-Search/ci.yml?branch=main&style=flat-square&logo=githubactions&logoColor=white&label=CI)](https://github.com/Peacetothemountain/Intelligent-Search/actions/workflows/ci.yml)
[![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/about/versions)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache%202.0-blue?style=flat-square)](LICENSE)

<br/>

<img src="docs/images/demo.webp" width="900" alt="Animated demo: the search bar opens, finds a contact, calculates a tip, offers a timer, then Discover shows your day" />

<img src="docs/images/showcase.png" width="900" alt="Intelligent Search showing Clock as best match, live New York weather, and a 10-minute timer quick action" />

<sub><b>Best match</b> · <b>Instant answers</b> · <b>Quick actions</b></sub>

</div>

---

## Why Intelligent Search

<table>
  <tr>
    <td width="25%" align="center" valign="top"><h3>⚡</h3><b>Instant</b><br/><sub>Answers, conversions, and plain-language actions appear as you type, matched on your phone.</sub></td>
    <td width="25%" align="center" valign="top"><h3>☀️</h3><b>Your day at a glance</b><br/><sub>Discover lays out your plans, weather, quick controls, and live app widgets in Material shapes.</sub></td>
    <td width="25%" align="center" valign="top"><h3>🎨</h3><b>Made yours</b><br/><sub>Material You dynamic color, Gallery looks, seasonal themes, and custom search bar widgets.</sub></td>
    <td width="25%" align="center" valign="top"><h3>🛡️</h3><b>Private by design</b><br/><sub>On-device matching, optional Tor routing, and hardware-backed encrypted backups.</sub></td>
  </tr>
</table>

---

## 📸 Screenshots

<div align="center">

**Search**

<table>
  <tr>
    <td align="center" valign="top"><img src="docs/images/01_best_match.png" width="190" alt="App search with Best Match card" /><br/><sub><b>Best match</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/02_weather.png" width="190" alt="Instant weather forecast for New York" /><br/><sub><b>Weather</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/03_definition.png" width="190" alt="Instant dictionary definition card" /><br/><sub><b>Definitions</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/04_quick_actions.png" width="190" alt="Quick action timer from natural text" /><br/><sub><b>Quick actions</b></sub></td>
  </tr>
</table>

**Discover & Voice**

<table>
  <tr>
    <td align="center" valign="top"><img src="docs/images/05_discover.png" width="190" alt="Discover page with Bento cards and Quick Controls" /><br/><sub><b>Your day</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/06_discover_edit.png" width="190" alt="Discover Edit Mode with Bento presets and Material shapes" /><br/><sub><b>Shapes and layout</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/07_quick_controls.png" width="190" alt="Quick Controls picker sheet" /><br/><sub><b>Quick controls</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/08_voice_search.png" width="190" alt="Voice search listening state with scope pills" /><br/><sub><b>Voice search</b></sub></td>
  </tr>
</table>

**Settings & Customization**

<table>
  <tr>
    <td align="center" valign="top"><img src="docs/images/09_settings.png" width="190" alt="Settings hub with Search-in-Settings and bottom tabs" /><br/><sub><b>Settings</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/10_appearance.png" width="190" alt="Appearance settings with Material Expressive sliders" /><br/><sub><b>Appearance</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/11_widget_customization.png" width="190" alt="Widget Customization editor with live preview" /><br/><sub><b>Widget Customization</b></sub></td>
    <td align="center" valign="top"><img src="docs/images/12_device_health.png" width="190" alt="Device Health and Security diagnostics screen" /><br/><sub><b>Device Health</b></sub></td>
  </tr>
</table>

</div>

---

## 🧭 Features

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>🔍 Search everything</h3>
      <ul>
        <li>Apps across your personal, work, and Private Space profiles, plus Android settings pages.</li>
        <li>Contacts, notifications, and files you pick through the system picker.</li>
        <li>One-tap scope pills (<code>@</code> contacts, <code>#</code> files, <code>&gt;</code> settings, <code>!</code> bangs, <code>=</code> calculator) and Search-in-Settings.</li>
        <li>Live web suggestions with thumbnails, recent searches, web shortcuts (<code>!yt</code>, <code>!w</code>, <code>!gh</code>), and custom search engines.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>⚡ Instant answers &amp; actions</h3>
      <ul>
        <li>Full calculator with an in-app Expressive Calculator Keypad (<code>123</code> / <code>ABC</code>), percentages, bitwise math, and number bases.</li>
        <li>Units, live ECB currency rates, dates, time zones, dictionary definitions, weather, and Wikipedia summaries.</li>
        <li>Plain-language actions: timers, labeled alarms, reminders, calendar events, multi-messenger messages, calls, and directions.</li>
        <li>Optional AI Answers with follow-ups using your own provider key, or built-in AI on supported phones. Nothing is sent until you tap Ask.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>☀️ Discover &amp; Wellbeing</h3>
      <ul>
        <li>Curated Bento, Classic, and Compact presets with Material Expressive shapes, freeform sizing, and auto-collapsed quiet cards.</li>
        <li>Next event with leave-by timing, rest of day, weather ahead, what's playing, quick controls, battery, countdowns, and word of the day.</li>
        <li>Live widgets from your apps, website cards, private-card covers, and a direct Discover launcher shortcut &amp; <code>-1</code> overlay.</li>
        <li>On-device Wellbeing: screen time, optional daily goal, unlocks, notifications, and past-week recaps.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>🧠 Smart matching</h3>
      <ul>
        <li>Typo-tolerant, phonetic, and acronym matching across apps, contacts, and files ("spotfy" finds Spotify, "gps" finds Play Store).</li>
        <li>Usage-ranked best matches with quick app shortcuts and action pills.</li>
        <li>Spelling suggestions, context-aware quick apps, and privacy-safe selected-text lookup confirmation.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>🎙️ Assistant &amp; voice</h3>
      <ul>
        <li>Set as your digital assistant so the assistant gesture opens search, with lock-screen mic protection.</li>
        <li>In-bar voice search, Voice Nebula widget shortcut, and floating Gemini overlay with inline answers.</li>
        <li>Google Lens one tap away.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>🏠 Widgets &amp; launch points</h3>
      <ul>
        <li>Resizable System and Material search bar widgets with saved profiles and a live preview.</li>
        <li>Unified Colors tab, transparency controls, installed-app shortcut picker, and custom G icon styles.</li>
        <li>Animated mini doodles around the G on 79 holidays and special days.</li>
        <li>Quick Settings tile, Discover launcher activity, home-screen shortcuts, notification shortcut, and auto-tucking floating button.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>🎨 Make it yours</h3>
      <ul>
        <li>Material You dynamic color, Light and Dark modes, and seasonal holiday themes (Festive &amp; Tis the Season).</li>
        <li>Gallery: 40 curated looks in Fan or Grid view, live preview, matching wallpaper, and shareable codes &amp; QR cards.</li>
        <li>Full-screen Device Health &amp; Security: Battery diagnostics, live RAM breakdown, and hardware key attestation.</li>
        <li>Icon packs, blur &amp; opacity sliders, Material morph motion, and expressive haptics.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>🛡️ Privacy first</h3>
      <ul>
        <li>All matching and ranking run strictly on your device.</li>
        <li>Contacts, calendar, notifications, and files stay off until you explicitly grant access.</li>
        <li>Choose Tor Browser as your engine and all lookups stay strictly offline or route through Tor.</li>
        <li>Biometric-locked hidden apps, <code>FLAG_SECURE</code> backup &amp; AI screens, and AES-256-GCM backups with passkey ("Use Existing Passkey") or passphrase.</li>
      </ul>
    </td>
  </tr>
</table>

On Android 16 and later, on-device assistants can invoke App Functions to search apps and run calculations—with opt-in support for contacts, files, Android settings, and launching apps. Hidden apps are never exposed, and assistant queries fail closed while the phone is locked.

Read the complete breakdown of what stays on-device and what can reach the network in [PRIVACY_POLICY.md](PRIVACY_POLICY.md).

---

## 📲 Install

- **Google Play:** [Intelligent Search](https://play.google.com/store/apps/details?id=com.pixel.intelligentsearch)
- **GitHub Releases:** Signed APK, Play Store AAB, and R8 mapping on the [Releases page](https://github.com/Peacetothemountain/Intelligent-Search/releases/latest).

Requires Android 12 or later (`minSdk 31`). Designed for Pixel phones, foldables, and tablets, and works on any Android 12+ device.

---

## 🏗️ Architecture

```text
app/src/main/java/com/pixel/intelligentsearch
├── feature
│   ├── search        Search overlay, results, instant answers, calculator keypad, voice, quick apps
│   │   └── today     Discover page, Bento/freeform grid, Material shapes, app widget & website cards
│   ├── settings      Settings hub, Search-in-Settings, Device Health & Security, Widget Editor, Backup
│   ├── tabs          Settings, Gallery (Fan/Grid + QR sharing), Wellbeing, and floating tab pill
│   ├── widget        Search bar widgets, Quick Settings tile, Voice Nebula, holiday doodles
│   ├── gemini        Floating Gemini overlay & inline AI handoff
│   ├── voice         Assistant service, speech recognition, audio focus & dictation
│   ├── launch        Notification shortcut & auto-tucking floating search button
│   └── appfunctions  Android App Functions for on-device assistants
├── core
│   ├── search        Radix tree index, fuzzy/phonetic matching, ranking, calculator, intent parser
│   ├── answers       Weather, dictionary, currency, world clock, Wikipedia summaries & caches
│   ├── ai            Multi-provider AI requests, streaming, and key vault
│   ├── data          Settings store, device sources, Room history database, web suggestions
│   ├── backup        AES-256-GCM envelope v3, passkey PRF slots, automatic weekly backup
│   ├── security      Network/Tor policy, biometric gate, key attestation, safe web launches
│   ├── net           Shared HTTPS client
│   ├── system        Assistant/search roles, system toggles, Direct Boot
│   ├── wellbeing     On-device screen time, daily goal, unlocks, notifications & weekly recaps
│   └── theme, ui     Material You theming, vendored MCU, festive themes, AGSL shaders, Symbols
└── di                Hilt modules
```

Built with Kotlin `2.4.21`, Jetpack Compose (`BOM 2026.12.00`), Material 3 Expressive, Material You dynamic color, AGSL shaders, Navigation 3, Hilt, and Room.

---

## 🛠️ Build from Source

**Requirements:** Android Studio with Android Gradle Plugin `9.5.3`, JDK `17`, and Android 17 SDK (`compileSdk 37.2`, `targetSdk 37`, `minSdk 31`).

```bash
git clone https://github.com/Peacetothemountain/Intelligent-Search.git
cd Intelligent-Search

./gradlew :app:assembleDebug             # debug build
./gradlew :app:assembleRelease           # release APK
./gradlew :app:bundleRelease             # release Play Store AAB
./gradlew :app:lintDebug :app:testDebugUnitTest   # zero-baseline lint, unit, UI & Roborazzi screenshot tests
./gradlew :app:testDebugUnitTest --tests "*.ResponsiveLayoutAuditTest*" -PlayoutAudit  # responsive layout audit
```

Release signing uses `RELEASE_STORE_FILE` (from `local.properties` or environment, allowing the keystore to live outside the repository root) or `release.keystore` in the project root, together with `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`. Without signing credentials, Gradle outputs an unsigned APK and never falls back to debug keys.

Unit, Compose, and Roborazzi screenshot tests run on the JVM via Robolectric with no emulator required. Screenshot goldens live in `app/src/test/screenshots` and can be re-recorded after intentional UI changes with:

```bash
./gradlew :app:testDebugUnitTest -Proborazzi.record=true
```

---

## 📦 CI & Releases

GitHub Actions workflows pin every action to a full commit SHA:

- **`ci.yml`** runs parallel `lint` (zero-baseline, `warningsAsErrors = true`), `unit-tests` (`-PskipScreenshots`), `screenshots` (Roborazzi), and `minified` release build jobs on every push to `dev` and every PR targeting `main` or `dev`, gated by the required `Build & Check` check on `main`.
- **`release.yml`** runs on `v<version>-<code>` tags, builds and signs both the release APK and Play Store AAB, and publishes both with the R8 mapping file to GitHub Releases.

---

## ⚖️ License & Policies

Intelligent Search is open source under the **[Apache License 2.0](LICENSE)** (Copyright 2026 NG Designs).

Third-party notices are documented in [`NOTICE`](NOTICE): Google Sans Flex (SIL Open Font License 1.1), the Android robot (Creative Commons Attribution 3.0), and Material Color Utilities (Apache License 2.0, Copyright 2021–2026 Google LLC).

- **Privacy policy:** [`PRIVACY_POLICY.md`](PRIVACY_POLICY.md)
- **Security policy:** [`SECURITY.md`](SECURITY.md)
- **Repository history:** [`docs/HISTORY.md`](docs/HISTORY.md)

---

## 🏷️ Trademarks

**Intelligent Search** is an independent app by **NG Designs**. It is not affiliated with, sponsored by, or endorsed by Google LLC or any other company named here. The Apache License does not grant permission to use the Intelligent Search or NG Designs names or logos (section 6).

Android, Google, Google Pixel, Google Play, the Google Play logo, Google Lens, Google Sans, Gemini, Chrome, YouTube, and Material You are trademarks of Google LLC. The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the Creative Commons 3.0 Attribution License. Anthropic and Claude are trademarks of Anthropic, PBC. OpenAI and ChatGPT are trademarks of OpenAI, Inc. Tor is a trademark of The Tor Project, Inc. DuckDuckGo is a trademark of Duck Duck Go, Inc. Bing is a trademark of Microsoft Corporation. Wikipedia is a trademark of the Wikimedia Foundation. All other product names, logos, and brands are property of their respective owners and are used for identification only.

Web searches go directly from your phone to the search engine you choose (Google, DuckDuckGo, Bing, Tor Browser, or your own search URL).

---

<div align="center">
<sub>Copyright 2026 NG Designs · Licensed under the Apache License 2.0</sub>
</div>
