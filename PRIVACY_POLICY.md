# Privacy Policy & Privacy Governance

**Effective Date:** November 11, 2026  
**Last Updated:** December 27, 2026  
**Application:** Intelligent Search (`com.pixel.intelligentsearch`)  
**Developer / Publisher:** NG Designs  
**Contact:** [support.ngdesigns@gmail.com](mailto:support.ngdesigns@gmail.com)  
**Hosted Policy URL:** [https://github.com/Peacetothemountain/Intelligent-Search/blob/main/PRIVACY_POLICY.md](https://github.com/Peacetothemountain/Intelligent-Search/blob/main/PRIVACY_POLICY.md)

---

## 1. Executive Summary & Core Privacy Commitment

**Intelligent Search** is engineered and published by **NG Designs** with a strict, non-negotiable **On-Device First Privacy Architecture**. 

We believe that your personal device search queries, contacts, schedule, files, and installed applications are your private property. Intelligent Search is built so that **your personal data stays on your device**. The exceptions are things you choose to send: web searches and live web suggestions go to the search engine you pick (see Section 3), voice input may be handled by your device's speech recognizer (see Section 2.H), and, only if you turn on AI Answers with your own key and tap Ask, your question (and any follow-ups in that conversation) goes to the AI provider you chose (see Section 3; on supported phones, built-in AI can answer on your phone instead). Live currency rates are downloaded from the European Central Bank without sending any of your data (see Section 3). Dictionary definitions and weather forecasts are part of web suggestions: they are sent only while Web Suggestions is on, and never while Tor is your search engine (see Section 3). A translation goes to Google Translate only when you tap to open it there (see Section 3).

* **Zero Cloud Data Exfiltration**: We do not maintain, operate, or connect to remote servers that collect, store, profile, or analyze your searches or personal information.
* **Zero Advertising & Zero Tracking**: Intelligent Search contains **no advertisements**, **no advertising SDKs**, **no commercial tracking beacons**, and **no third-party behavioral analytics libraries** (such as Firebase Analytics, Mixpanel, or Facebook SDK).
* **Zero Sale of User Data**: We have never sold, rented, monetized, or shared your personal information, and we never will.

---

## 2. On-Device Data Processing & Android Permissions

Intelligent Search requires certain Android platform permissions solely to enable search and device-management functionality on your local device. Every permission is handled with minimal privilege and strict user transparency, and what each one reads stays on your device, with two exceptions you control: if you let the weather use your approximate location, the rounded coordinates go to Open-Meteo for the forecast (Section 2.J); and if you opt in to **Leave-by** time for Discover (off by default) while **Web** is on and Tor is not your search engine, your next calendar event's address is sent to Android's Geocoder to look up its location (Section 2.B):

### A. Contacts (`android.permission.READ_CONTACTS`)
* **Purpose**: Allows you to search your contacts by name, display phone numbers, and trigger one-tap calls or SMS messages directly from the search bar. With the same permission, **At a Glance** shows contacts' birthdays in the coming week above the empty search while contact search is on (turn At a Glance off in **Settings -> Search Behavior -> At a Glance**).
* **Processing & Security**: Contact indexing is executed entirely within your device's local memory. Contact data is **never** transmitted over the internet, never backed up to remote servers, and never shared with third parties.
* **User Control**: Contacts search is disabled by default. Enabling it requires your explicit runtime consent, preceded by an in-app prominent disclosure dialog explaining local-only usage. You can disable Contacts search at any time in **Settings -> Search Sources -> Contacts**, or revoke the permission via Android System Settings.

### B. Calendar (`android.permission.READ_CALENDAR`)
* **Purpose**: Lets you search your recent and upcoming calendar events (from the past 7 days through the next 90 days) directly in the search overlay—with one-tap Join Call and Directions actions extracted locally from the event's own fields—and displays upcoming agenda items in At a Glance and Discover.
* **Processing & Security**: Queried strictly on-device from the Android `CalendarContract` provider. Event titles, locations, times, and validated HTTPS meeting links are held in ephemeral memory only and are **never** persisted to remote servers or transmitted off-device, with one optional exception you control: **Leave-by** on Discover (off by default; turn it on in **Settings -> Search Behavior -> Discover Overlay -> Leave-By Time**, and only if you allowed approximate location) looks up where your next event is, so it can say when to leave. The event's address goes to Android's own map lookup (the phone's geocoder, which may ask Google's servers), and only while **Web** is on and Tor is not your search engine. Nothing else about the event is sent, and the found place is kept in memory only. Tapping **Join Call** or **Directions** only opens the link or map when you tap it (and routes strictly through Tor Browser while Tor is your search engine).
* **User Control**: Calendar access is requested at runtime only when you turn on **Calendar Events** in At a Glance or **Up Next** in Discover, preceded by an in-app explanation. Revoking Calendar access in Android Settings clears cached events from memory immediately.

### C. Installed Applications & Shortcuts (`android.permission.QUERY_ALL_PACKAGES`)
* **Purpose**: As a Pixel-inspired universal search launcher and indexer, the primary core functionality of Intelligent Search is locating, organizing, and launching installed applications and dynamic app shortcuts.
* **Processing & Security**: App metadata (package names, display labels, launch intents, and—when Android grants shortcut-host access such as default assistant role—manifest, dynamic, and pinned app shortcuts via `LauncherApps`) is indexed locally in memory. Hidden apps, locked Private Space apps, and OS App-Locked packages are excluded from shortcut indexing. This data remains strictly on your device.

### D. Files, Photos, & Videos (Android System Pickers)
* **Zero Broad Storage Permissions**: In full compliance with Google Play's Photo and Video Permissions policy, Intelligent Search **does not** request or declare broad storage permissions (such as `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`, `READ_MEDIA_VISUAL_USER_SELECTED`, or `READ_EXTERNAL_STORAGE`).
* **Scoped System Pickers**: When you choose to index or open local files and media, Intelligent Search relies exclusively on Google-recommended system pickers:
  * **Android Photo Picker (`ActivityResultContracts.PickMultipleVisualMedia`)**: Allows you to interactively pick specific photos and videos without granting broad storage access to your media library.
  * **Storage Access Framework (SAF - `ActivityResultContracts.OpenDocumentTree`)**: Allows you to explicitly designate a specific directory for document indexing. Persistable read grants are retained locally on your device.
* **On-Device Content Search & Quick Look**: For folders you choose via the system picker, Intelligent Search indexes file names and locally extracted document text in an on-device full-text index (`file_content_index_v1.db`) so you can search inside documents and preview them inline with Quick Look. Removing folder access or turning off **Settings -> Search Sources -> Files** purges the local index.
* **Search Text in Images** (off by default): With **Settings -> Search Sources -> Files -> Search Text in Images** on, text in images from your chosen folders and photos is read on your phone by Google Play services (Google ML Kit) and kept in the same on-device index. Your images and their text never leave your phone. While it is on, ML Kit sends Google usage and performance statistics, such as your phone model, app version, and how long reading took ([what ML Kit collects](https://developers.google.com/ml-kit/android-data-disclosure)). While it is off, no images are read. Turning it off deletes the text read from your images.
* **Data Guarantee**: File paths, thumbnails, extracted text, and media contents are processed 100% locally, are excluded from Android cloud backup and device-to-device transfer, and are never exfiltrated.

### E. App Usage Statistics (`android.permission.PACKAGE_USAGE_STATS`)
* **Purpose**: Used optionally to rank your most frequently and recently used applications at the top of search suggestions, to answer "screen time" searches with today's total and the apps that took most of it, and to show the **Wellbeing** page (screen time, unlocks and notifications by day, week and month).
* **Processing & Security**: Queried locally via Android `UsageStatsManager`. Access requires explicit authorization through the Android "Usage Access" system settings screen. No usage metrics or device statistics are ever transmitted externally.
* **Wellbeing history**: a daily summary (time per app, unlocks and notification counts) is kept on your phone for up to 400 days so past days stay available after Android drops its own records. It is never sent anywhere and is not included in backups. **Clear History** on the Wellbeing page deletes it.

### F. System Settings & Toggles (`WRITE_SETTINGS`, `ACCESS_NOTIFICATION_POLICY`, `ACCESS_WIFI_STATE`, `ACCESS_NETWORK_STATE`)
* **Purpose**: Powers quick search-action tiles (such as Wi-Fi status, Do Not Disturb, Flashlight, Brightness, Screen Timeout, Auto-Rotate, and Airplane Mode).
* **Processing & Security**: Reads network connectivity state locally to update toggle UI, and applies setting changes strictly when commanded by the user.

### G. Biometric Security & Hardware Keys (`USE_BIOMETRIC`, `QUERY_ADVANCED_PROTECTION_MODE`)
* **Purpose**: Protects hidden applications, the encrypted backup screen, and your saved backup passphrase with your fingerprint, face unlock, or screen lock. On Android 16 and later, `QUERY_ADVANCED_PROTECTION_MODE` reads whether Android's Advanced Protection mode is enabled so the Hardware Security diagnostics card can display it.
* **Processing & Security**: Authentication is handled entirely by Android. Encryption keys are created inside the Android Keystore (in the StrongBox security chip, such as Titan M, where the device has one, otherwise in the processor's secure area) and cannot be copied out. Biometric data is never accessible to Intelligent Search, and Advanced Protection status is read locally on the device only.

### H. Microphone (`android.permission.RECORD_AUDIO`)
* **Purpose**: Voice search, used only when you start it (for example from the microphone button or when Intelligent Search is your default assistant).
* **Processing & Security**: Intelligent Search records from the microphone only while you are doing a voice search, keeps the audio in memory, and hands it straight to your phone's speech recognizer, which turns it into text. The app saves no audio and sends none anywhere itself. The search bar's microphone uses the on-device recognizer when it has your language; otherwise, and for the **Voice Nebula** widget shortcut when Tor is not selected, your phone's speech recognition service (for example Google's) handles the audio under its own privacy policy. While Tor is your search engine, voice search uses the on-device speech recognizer only and never falls back to a cloud speech service.
* **User Control**: The microphone permission is requested at runtime and can be revoked in Android System Settings.

### I. Secure Settings (`WRITE_SECURE_SETTINGS`)
* **Purpose**: `WRITE_SECURE_SETTINGS` cannot be granted by installing the app; it only works if you grant it yourself over ADB, and is then used to register Intelligent Search as the device's search engine choice and to allow direct toggling of Battery Saver, Dark Theme, and Location in Discover's Quick Controls. (Wi-Fi, Bluetooth, and other restricted controls open Android's own panels or settings pages instead.)
* **Processing & Security**: Read and applied locally only when you use these features.

### J. Approximate Location (`android.permission.ACCESS_COARSE_LOCATION`)
* **Purpose**: Optional foreground approximate location (precise location is never requested), asked only when you choose **Use Approximate Location** on the weather card, allow location on Discover, or turn on **Leave-By Time** in Discover settings.
* **Processing & Security**: The permission is requested after an in-app explanation describing all uses. Once allowed, approximate location is used for weather answers, Discover Weather (rounded to about a kilometer and sent to Open-Meteo for the forecast; see Section 3), and—only if you turn on **Leave-By Time**—locally on your phone to estimate travel time to your next calendar event. It is never stored.
* **User Control**: Choose **Set Location** or **Change Location** on the weather card to use a city you pick instead, or revoke the permission in Android System Settings.

### K. On-Device Assistants (Android App Functions)
* **Purpose**: On Android 16 and later, on-device assistants can ask Intelligent Search to search or open your installed personal-profile apps, run a calculation, search Android Settings pages, or (only when you explicitly opt in under **Settings -> Search Sources**) search your contacts or files.
* **Processing & Security**: Requests are answered on the device only while the device is unlocked. Hidden apps and work/clone/private profile apps are never returned, and contacts or files are never shared while their search source or **Share with Assistants** switch is off (both opt-in switches are off by default and excluded from backup restores).

### L. Notifications (Notification Access, `BIND_NOTIFICATION_LISTENER_SERVICE`)
* **One grant, no separate switch**: Intelligent Search has a single notification listener, so it appears once in Android's Notification Access list. Notification Access is off until you grant it, and there is no switch of the app's own: the grant on Android's screen turns it on, and revoking it there turns it off. Google Play allows notification access for an app's core feature; here it is used only for the features below. Revoke it any time in Android Settings -> Notifications -> Device & app notifications (Notification Access).
* **Consent**: Before Android's Notification Access screen opens, the app explains what access is used for, and you grant it yourself on Android's screen. Nothing is read unless you do.
* **What is read, and what for**: while access is granted, Intelligent Search reads the notifications showing on your phone so that typed searches can find them (including dismissing or sending an inline reply via the notification's own Android action, and showing active unread alerts on matching contact cards), **Discover's Catch Up** can show missed calls, messages and packages, and **At a Glance** can show running timers and stopwatches. Notifications are held in the app's memory only: their title, text, app and time. While **Settings -> Search Behavior -> Recall Dismissed Notifications** is on (enabled by default once Notification Access is granted; tap **Clear Dismissed** in search results or switch it off at any time), dismissed non-sensitive notifications are also kept in ephemeral RAM for up to 24 hours (capped at 100 entries) so you can still find a notification you accidentally swiped away. One-time codes, media/progress/service alerts, notifications marked secret, hidden apps, and OS App-Locked apps are left out. Nothing read is ever written to storage, the database, preferences or backups, and nothing leaves your phone; closing the process, switching off Recall Dismissed Notifications, or revoking Notification Access forgets everything at once. Intelligent Search sees only what each notification itself shows; it cannot open or read your messages, Gmail or other emails behind them.
* **At a Glance media controls** (shown while **Settings -> Search Behavior -> At a Glance** is on and notification access is granted): Android lets an app with notification access see which media apps are playing. At a Glance uses this to show what is playing with play, pause and skip, on the device only, while the search is on screen.

### M. At a Glance (Alarms, Media, Birthdays & Timers)
* **Purpose**: Above the empty search, At a Glance can show your next alarm, what is playing, birthdays this week and running timers, with a clock you can hide. Turn it on or off in **Settings -> Search Behavior -> At a Glance**; each item shows only when it has something to show and what it reads from is already on.
* **Processing & Security**: These are read from Android on the device, only while the search is empty and on screen, and are never stored or transmitted. No permission is needed for the alarm. Birthdays come from your contacts and show only while contact search (**Settings -> Search Sources -> Contacts**) is on and contacts access is allowed; Birthdays never asks for contacts access itself. Timers, Media Controls, and Calendar Events ask for Notification Access or Calendar access only when you turn those switches on in At a Glance settings. Media from apps you hid is never shown.

### N. Clipboard (Smart Clipboard Suggestions)
* **Purpose**: Only if you turn on **Settings -> Search Behavior -> Smart Clipboard Suggestions** (off by default), the empty search offers an action for what you copied: open a link, call a number, search the text, or **Search with Lens** for a copied image.
* **Processing & Security**: The clipboard is read only while the search is on screen and in focus, as Android requires. Clips marked sensitive (passwords) are never offered. For an image, only its description (that it is an image, and when it was copied) is read to offer the action; the image's address is read only when you tap **Search with Lens**, and is then shared to Google Lens or the Google app with read access to that one image. Intelligent Search never reads, stores or uploads the image itself. Lens is a hand-off to another app on your phone, not a request Intelligent Search makes, so it is offered whatever your search engine, Tor included, as the search bar's Lens button is.

### O. Ways to Open Search & Live Updates (`POST_NOTIFICATIONS`, `POST_PROMOTED_NOTIFICATIONS`, `SYSTEM_ALERT_WINDOW`)
* **Purpose**: In **Settings -> Launch Portal -> Always Within Reach**, each off by default: the **Notification Shortcut** (a silent notification that opens search, with **Voice** and, when Google Lens is installed, **Lens** buttons that open voice search and Lens; it needs permission to post notifications on Android 13 and later), and the **Floating Search Button** (a small button drawn over other apps, needing **Display over Other Apps**). On Android 16 and later, `POST_PROMOTED_NOTIFICATIONS` also allows active **Focus / Compound Mode** and **Leave-By** timers you start in Search or Discover to appear as a live countdown pill in the status bar and on the lock screen (with internal `+5m`, **End & Restore**, and **Dismiss** actions handled strictly on-device).
* **Processing & Security**: Each permission is asked for when you switch its option on, after an in-app explanation; Display over Other Apps is granted by you on Android's own page. They only open search: nothing on screen or in other apps is read, nothing is stored apart from where you placed the button and strip, and nothing is sent anywhere. No accessibility service is used. The notification shows no content on the lock screen.
* **User Control**: Switch the options off on the same page, or revoke the permissions in Android System Settings. A restored backup never switches them on (see Section 4).

### P. Wallpaper (`SET_WALLPAPER`)
* **Purpose**: Lets **Gallery** set a look's matching wallpaper on your phone, only when you tap **Set Wallpaper** and confirm. The wallpaper is drawn on your phone; nothing is downloaded or sent.

---

## 3. Web Search, External Search Engines, Live Currency Rates, Instant Answers & AI Answers

When you execute a web search or request live autocomplete suggestions:
1. **Direct Communication**: Search queries are transmitted directly and securely (via HTTPS) to your chosen search engine provider (e.g., Google, DuckDuckGo, Bing, or your configured Custom Search URL).
   * **Live suggestions are on by default**: while web search is on, the text you type in the search bar is sent to your search engine as you type to fetch suggestions. Turn this off in **Settings -> Web Search -> Web Suggestions**. The same switch covers definitions and weather forecasts, which go to the Free Dictionary API and Open-Meteo (see Instant answers below).
2. **No Intermediary Logging**: Intelligent Search operates **no intermediary proxy server**, tracking gateway, or cloud middleman. We never intercept, inspect, log, or record your web searches.
3. **Third-Party Privacy Policies**: Your interactions with external search engines are governed by the respective provider's privacy policy:
   * [Google Privacy Policy](https://policies.google.com/privacy)
   * [DuckDuckGo Privacy Policy](https://duckduckgo.com/privacy)
   * [Microsoft Bing Privacy Statement](https://privacy.microsoft.com/en-us/privacystatement)
4. **Tor Browser Integration**: If configured, web queries can be routed directly to the official Tor Browser application on your device for enhanced anonymity. Searches sent to Tor Browser are never saved to your search history.

**Live Currency Rates** are separate from web searches and send nothing you type:
* **On by default, and only with the Calculator**: Currency answers come from the Calculator, so rates are downloaded only while both **Settings -> Search Sources -> Calculator** and **Live Currency Rates** are on. Nothing is downloaded until you first convert a currency in the search bar.
* **What is downloaded**: The European Central Bank's public daily exchange-rate file (`https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml`), over HTTPS, then about once a day. The rates are kept on your device so conversions work offline.
* **What is sent**: The request is the same for every user. It contains nothing you typed and no account, identifier or other personal information, and it names the app only as the fixed User-Agent `IntelligentSearch/1.0` instead of Android's default, which would name your phone model. As with any internet request, the European Central Bank can see your IP address.
* **Tor and turning it off**: Nothing is downloaded while Tor is your search engine. Turning off **Live Currency Rates** or the **Calculator** stops the downloads at once. With Live Currency Rates off, conversions use the rates already on your device.

**Instant answers** show some answers inside the search overlay. They have no switches of their own. Definitions and weather forecasts are part of web suggestions: they are sent only while Web and **Web Suggestions** (**Settings -> Web Search -> Web Suggestions**) are on, and never while Tor is your search engine. Every request is over HTTPS, carries no account or identifier, and names the app only as the fixed User-Agent `IntelligentSearch/1.0`; like any internet request, it lets the service see your IP address.
* **Definitions** (Free Dictionary API, `https://api.dictionaryapi.dev`, built from Wiktionary): when you search for a definition ("define serendipity", "serendipity meaning", "serendipity?"), the word is sent to look it up. Definitions are kept on your device for up to 30 days so they show again offline, then deleted; turning Web Suggestions or Web off deletes them. [Free Dictionary API](https://dictionaryapi.dev/)
* **Weather** (Open-Meteo, `https://api.open-meteo.com` and `https://geocoding-api.open-meteo.com`): when you search for the weather, the coordinates of the place (the location you set on the weather card, or else your approximate location if you allowed it), rounded to about a kilometer, are sent for the forecast. A place named in the search ("weather in Johnson City"), or typed when you set a location, is sent to Open-Meteo's place search to find it. Forecasts are kept on your device for 15 minutes and place lookups for 30 days, then deleted; a forecast for your approximate location is kept in memory only, so where your phone was is never written to storage. Turning Web Suggestions or Web off, from anywhere, deletes them. The location you set is saved in the app's settings and included in your encrypted backups. [Open-Meteo Terms & Privacy](https://open-meteo.com/en/terms)
* **Translations**: searches like "translate hello to Spanish" show a card that sends nothing by itself. Only when you tap **Translate in Google Translate** is the text handed to Google Translate: the Google Translate app if your phone has it, otherwise `https://translate.google.com` in your browser. What happens there is covered by Google's own policy. [Google Privacy Policy](https://policies.google.com/privacy)
* **Screen Time** answers are read from Android's usage statistics on your phone (Section 2.E) and send nothing.

**AI Answers** (optional, off by default, intended for adults 18 and older) send a question to an AI provider with **your own API key**:
* **Only when you tap Ask, only that question**: with **Settings -> Web Search -> AI Answers** on and your key saved, a search ending with "?" or starting with "ask" shows an **Ask** row. Nothing is sent as you type. Only when you tap Ask is that one question (without the word "ask") sent over HTTPS, with fixed instructions to answer briefly, to the provider you chose; no other searches, contacts, files, account or device details go with it. If you ask a follow-up on the answer card, the earlier questions and answers in that conversation are sent with it; conversations are not saved and end when you search for something else. If you saved API keys for more than one provider and the chosen provider fails with a temporary provider error, timeout, or quota limit, Search's AI Answers card may automatically try another provider whose key you saved (it never switches providers after a safety refusal).
* **Look Things Up on the Web** (off by default; Claude and OpenAI only): with this on, your AI provider may search the web to answer your question, and the answer links its sources. The provider runs those searches under its own terms; the app sends it nothing more than the question and conversation above.
* **Use This Phone's AI** (off by default; only on phones that have Gemini Nano): questions are answered on your phone by Google's Gemini Nano, with no API key, and are not sent to an AI provider. They go to a provider only if you tap that provider's name on the answer card. With it on, a request typed in your own words, such as "don't let me forget the dentist tomorrow at 3pm", is also read on your phone to offer the matching action; nothing happens until you tap it. Google ML Kit runs the model and sends Google usage and performance statistics, such as your phone model, app version, and how long an answer took, but not your questions, requests, or answers ([what ML Kit collects](https://developers.google.com/ml-kit/android-data-disclosure)). Turning it on may download the model from Google.
* **Providers, endpoints, and applicable terms**:
  * **Anthropic Claude** (`api.anthropic.com`): [Anthropic Commercial Terms](https://www.anthropic.com/legal/commercial-terms), [Anthropic Usage Policy](https://www.anthropic.com/legal/aup), and [Anthropic Privacy Policy](https://www.anthropic.com/legal/privacy). Use a standard Claude API key from `platform.claude.com` (consumer Claude subscription OAuth tokens and admin keys are rejected).
  * **OpenAI** (`api.openai.com`): [OpenAI Business Terms](https://openai.com/policies/business-terms/), [OpenAI Usage Policies](https://openai.com/policies/usage-policies), and [OpenAI Privacy Policy](https://openai.com/policies/privacy-policy). Use a standard OpenAI API key from `platform.openai.com` (browser session tokens and admin keys are rejected).
  * **Google Gemini** (`generativelanguage.googleapis.com`): [Gemini API Additional Terms of Service](https://ai.google.dev/gemini-api/terms), [Generative AI Prohibited Use Policy](https://policies.google.com/terms/generative-ai/use-policy), and [Google Privacy Policy](https://policies.google.com/privacy). Use a Gemini API key from `aistudio.google.com` (Google OAuth tokens are rejected). Under Google's Gemini API terms, you must be **18 or older**, prompts and outputs on the **Free Tier** may be used by Google to improve its products (including review by human reviewers), and users in the **EEA, Switzerland, and the United Kingdom** may use **Paid Services** only.
  * Each provider bills your API account directly for usage (Fast mode and higher Reasoning levels cost more), handles your question under its own terms and policies, and can see your IP address.
* **Your key**: it is encrypted with an Android Keystore key on your phone, never written to the app's settings, backups, logs or Android backup, shown only masked (its last four characters), sent only to the provider it belongs to, and deleted with **Remove Key**. A restore from a backup never switches AI Answers on.
* **Reporting AI answers**: finished AI answers in Search and the Gemini overlay include a **Report** action that immediately hides the answer on screen and lets you send a report to `support.ngdesigns@gmail.com`.
* **Tor and Web**: AI Answers are off while Tor is your search engine or **Settings -> Search Sources -> Web** is off.

**Discover website cards** (only websites you add yourself): adding one reads that page over HTTPS (its title, description and picture, which may come from another address the page names), and Discover reads it again at most once a day while it is open, so the card stays current. Nothing you typed or anything about you is sent; like any web request, the site can see your IP address. What a card shows is kept on your phone until you remove the card. Nothing is read, and no card can be added, while Tor is your search engine or **Settings -> Search Sources -> Web** is off; tapping a card opens the site in your browser, or only in Tor Browser while Tor is your search engine.

**AI assistant shortcuts** (`!gpt`, `!pplx`, `!gemini`, `!claude`, `!copilot`, and AI apps added to Quick Launch) open ChatGPT, Perplexity, Gemini, Claude or Copilot with your query, in their app or your browser, like any other web shortcut: the query goes to that service only when you use the shortcut.

**Gemini overlay** (optional widget action): lets you ask a question using your own configured AI Answers key (under the AI Answers rules above), hand off a typed prompt or picked attachment to the Google Gemini app, open Google Lens / Drive / Maps, or invoke Android's assistant hand-off (`SearchManager.launchAssist`) for Google's floating Gemini Live overlay. Nothing is sent until you submit a prompt or choose a hand-off, and no accessibility service is used. While Tor is your search engine, Gemini text and Drive/Maps hand-offs open only in Tor Browser, attachment and Gemini Live hand-offs are blocked, and camera opens only your phone's local camera app.

---

## 4. Local Data Storage, Encryption, & Backup Security

* **Local Storage**: Your search history is stored in a local database (`IntelligentSearchDatabase`, Android Room), optional indexed text from user-picked SAF folders is stored in a local on-device SQLite FTS5 index (`file_content_index_v1.db`), and your settings and custom bangs are stored in local app preferences. Definitions and forecasts keep their recent answers in the app's cache folder while Web Suggestions is on (Section 3), and an AI provider key you saved is kept, encrypted with an Android Keystore key, in its own file. These are not separately encrypted; they are protected by Android's app sandbox and your device's storage encryption, and are excluded from Android cloud backup and device-to-device transfer.
* **Recent Search Cards**: The search overlay keeps your recent queries as cards for quick reuse. **Clear all** on those cards removes them, and the **Search History** switch in **Settings -> Search Sources -> Web** stops saving them. Your full web search history is kept by the browser or search engine you choose, under its own privacy policy.
* **Encrypted Backups**: Intelligent Search provides an encrypted backup and restore mechanism. When exporting a backup file:
  * Application preferences, hidden apps, and search history are encrypted locally using **AES-256-GCM**.
  * With a passphrase, the key is derived from it using **PBKDF2** (600,000 iterations, random salt), so the backup can be restored on any device.
  * Without a passphrase, the key is created inside this device's Android Keystore and never leaves it, so the backup can only be restored on the same device and installation.
  * With a **passkey** (Android 14 and later, optional), the backup is encrypted with a random key that is itself encrypted with a secret only your passkey can produce (the WebAuthn PRF extension). The passkey is created and kept by the password manager you choose, such as Google Password Manager, for the website `intelligentsearchapp.github.io`, which only links the passkey to this app; nothing is sent to that website or to us. Your password manager syncs the passkey as it normally does, so the backup can be restored on any phone signed in to it, after your fingerprint, face or screen lock. The key the passkey produces is kept on this phone encrypted with an Android Keystore key, so automatic backups can be made without asking. If you also give a passphrase, the same backup opens with either.
  * Backup files are saved strictly to the storage location or cloud drive chosen by the user via the Android system file creator.
  * Restoring a backup never switches on Web, contact sharing, Direct Call, clipboard suggestions, web suggestions (and with them definitions and forecasts), AI Answers, Leave-by time, Recall Dismissed Notifications, the Notification Shortcut, the Floating Search Button or the **Live Currency Rates** switch itself, and never adds unconsented Discover website cards; it can only leave them as you set them on this phone or switch them off. It never moves your search engine off Tor either: while Tor is selected on this phone, a backup's other search engine or custom search address is not restored. It does bring back your **Calculator** and other search engine choices, which also decide whether currency rates are downloaded (see Section 3): with Live Currency Rates on, a restore that turns the Calculator on lets the downloads resume.
  * A passphrase you choose to save on the phone is encrypted with an Android Keystore key that works only while the phone is unlocked and shortly after you authenticate.

---

## 5. Third-Party Libraries & Software Architecture

* **Zero Analytics SDKs**: Intelligent Search contains **no** third-party analytics trackers, telemetric SDKs, or crash-reporting services that monitor user behavior.
* **Open & Verifiable Dependencies**: The libraries integrated into Intelligent Search are open-source AndroidX (including Jetpack Compose, Room, Navigation, Credentials, and App Functions), Material Components, Kotlin/KotlinX, and Hilt components maintained by Google, JetBrains, and the Android Open Source Project (AOSP). The one exception is Google ML Kit, which is not open source and is used only while Search Text in Images or Use This Phone's AI is on, or when AI Answers settings checks whether your phone has built-in AI.

---

## 6. Closed Beta Testing & Email Governance

For users who voluntarily enroll in the **Google Play Store Closed Beta Testing Track**:
* **Single-Purpose Collection**: Email addresses provided via the Google Play Closed Beta sign-up form are used **exclusively** to register your Google Account for Google Play Store testing permissions.
* **Strict Non-Disclosure**: Your email address is never sold, rented, leased, disclosed, or transferred to any third party.
* **Zero Marketing / Non-Spam Guarantee**: NG Designs will **never** send promotional marketing emails, advertisements, sponsored messages, or newsletters.

---

## 7. User Data Rights & Data Deletion

Because Intelligent Search operates on an On-Device First model and does not collect or transmit user data to external servers:
* **Right to Access & Control**: You have direct, unhindered access to all settings, search history, and indexed data within the application UI on your physical device.
* **Right to Erasure**: You can delete all search history at any time with **Clear Search History** in **Settings -> Search Sources -> Web**. 
* **Complete Removal**: Uninstalling Intelligent Search from your device immediately and permanently purges all local app data, databases, preferences, and cache files stored in the app's sandboxed storage.

---

## 8. Compliance with International Privacy Regulations

### A. General Data Protection Regulation (GDPR / UK GDPR)
Under the GDPR, Intelligent Search acts neither as a data controller nor as a data processor for personal data on remote servers, because the app sends no personal data to us or to any server we operate. What you choose to send to your search engine goes directly to that provider (see Section 3). Downloading live currency rates sends no personal data; like any internet request, it lets the European Central Bank see your IP address. Definitions and forecasts, sent only while Web Suggestions is on, send only what each needs (a word to the Free Dictionary API, rounded coordinates or a place name to Open-Meteo), as described in Section 3. AI Answers send only the question you tap Ask on to the AI provider you chose, with your own key; and a translation is handed to Google Translate only when you open it there. All data subjects retain absolute local control, rectification, and erasure capabilities directly within the app.

### B. California Consumer Privacy Act (CCPA / CPRA)
* We do not collect personal information for commercial sale.
* We do not "sell" or "share" personal information or sensitive personal information as defined under the California Consumer Privacy Act.

### C. Children's Online Privacy Protection Act (COPPA), GDPR-K & AI Age Requirement
Intelligent Search is a general-audience device utility and is not directed to children under the age of 13 (or under 16 in applicable European jurisdictions). We do not knowingly collect or solicit personal information from children. The optional **AI Answers** feature (which uses your own developer API keys or your phone's built-in AI) is intended strictly for users **18 years of age and older**, in accordance with AI provider API terms (including Google's Gemini API Additional Terms of Service).

---

## 9. Updates to This Policy

We may periodically update this Privacy Policy to reflect application updates, new features, or regulatory compliance requirements. Any modifications will be indicated by the **"Last Updated"** date at the top of this document. Continued use of Intelligent Search following any updates constitutes your acceptance of the revised policy.

---

## 10. Contact Information & Developer Support

If you have any questions, feedback, or security inquiries regarding this Privacy Policy or our privacy practices, please contact us:

* **Developer / Publisher:** NG Designs  
* **Support Email:** [support.ngdesigns@gmail.com](mailto:support.ngdesigns@gmail.com)  
* **Official Repository:** [https://github.com/Peacetothemountain/Intelligent-Search](https://github.com/Peacetothemountain/Intelligent-Search)  
* **Application Package:** `com.pixel.intelligentsearch`
