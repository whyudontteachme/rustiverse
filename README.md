# Rustiverse — Rust Muse Multiverse

An Android and desktop (Windows, macOS, Linux) app for using
**many Muse accounts in one app**.
Each account profile opens the official [muse.ai](https://muse.ai) in a WebView with
a **separate WebView profile** (AndroidX WebKit multi-profile), so each account's cookies and
login session are isolated — you can switch accounts without logging out. Every Muse account
stays in control of itself; this app only provides
separate profiles for you to sign in to.

- App name: **Rustiverse**
- Tagline: **Rust Muse Multiverse**
- Android package: `app.rustiverse`, version 1.2.1 (versionCode 29), minimum Android 8.0 (API 26)
- Desktop: Tauri v2, version 1.2.1, identifier `app.rustiverse.desktop`
  (Windows, macOS 14+, Linux)
- Website: https://whyudontteachme.github.io/rustiverse/
- Repo: https://github.com/whyudontteachme/rustiverse
- Download the APK: https://github.com/whyudontteachme/rustiverse/releases/latest/download/rustiverse.apk

## What's new in v1.2.1

- **Sidebar profile clicks work.** Pressing a profile row used to
  start the drag machinery on the whole row, and WebView2
  retargeted the click away from the open-profile button, so
  profiles would not open from the sidebar. Dragging now starts
  only from the ⠿ handle, and clicking a profile row or Team card
  opens it explicitly. (This build replaces the first v1.2.1
  upload from the same day, with the same version numbers.)
- **Drag reorder actually works on Windows.** v1.2.0 used HTML5
  drag-and-drop, which the Tauri/WebView2 shell intercepts before
  the page ever sees it, so profiles could not be dragged in the
  sidebar or Team cards. Reordering now uses pointer events with
  a visible drop indicator, works up and down in both places,
  and Move up / Move down in each profile's ⋯ menu (and the edit
  dialog) is the no-drag fallback.
- **Cleaner desktop sidebar.** Each profile row is now just the
  avatar with its status dot, name, role · route, and one ⋯
  menu holding Pin, Move up/down, Route, Edit, and Delete —
  no more row of five icons. The drag handle stays faint until
  you hover the row, sort is a small ⇅ button beside search
  instead of its own dropdown row, the menu above is compact,
  and the footer is one line (tier badge, Settings gear,
  version). Language and Support moved into the Settings panel.
  More profiles fit on screen at once.
- **macOS build follows later** if it does not make this release
  (GitHub's macOS runners often cancel the job in the queue);
  Windows, Linux, and Android are complete.

## What's new in v1.2.0

- **Profile order, pin, and sort.** Drag profiles into your own
  order in the desktop sidebar and Team cards (pin and up/down
  controls on Android), pin the important ones so they always
  stay on top, or sort by name, role, status, or last used.
  Manual order is the default and is never overwritten by the
  other sort modes. The same order shows in the sidebar, Team
  cards, the Ctrl+K account switcher, and Android, and order
  plus pins travel through export/import. Long profile names
  and emails now truncate cleanly on Team cards.
- **Rustiverse Mail menu.** A Mail menu on desktop and Android
  opens [Rustiverse Mail](https://mail.rustiverse.my.id), the
  persistent mailbox @rustiverse.my.id (Free: 3 addresses,
  invite via Telegram, Plus/Pro without ads), in its own
  session that never touches your Muse profiles or their
  proxies.
- **Encrypted move export (.rvsx).** The normal profiles-only
  export stays the default and still carries no sessions,
  passwords, proxy credentials, or supporter codes, and the
  same file imports across PC and Android. The new optional
  "Move to another device" export encrypts the file with a
  passphrase (PBKDF2-HMAC-SHA256 600,000 iterations +
  AES-256-GCM) and can include session cookies for
  muse.ai/auth.meta.com only, off by default. This is
  **best-effort**: the server may reject or rotate a moved
  session, in which case the profiles still import and you
  simply sign in again. **Treat the .rvsx file plus its
  passphrase like the password to every account inside it** —
  anyone holding both can enter those accounts without an
  email code. Never send it through chat or email, and delete
  it after importing. Test with one profile first.
- **macOS build follows later** if it does not make this release
  (GitHub's macOS runners often cancel the job in the queue);
  Windows, Linux, and Android are complete.

## What's new in v1.1.0

- **Team Profiles for everyone.** Each profile can carry a role
  label (Manager, Software Engineer, QA, ...) and a manual
  one-line task note, shown in the sidebar/switcher and carried
  through export/import. A status dot shows Active / Idle /
  Sleeping from page-activity heuristics (title changes,
  navigation, load finished) — honestly labelled Active, not
  Working, because the app never reads your chat content.
- **Team cards page** (desktop sidebar menu and Android):
  one card per profile with role, status, task note, and route
  (Direct/VPN); clicking a card opens that profile without a
  reload. No supporter gating — all Team features are free for
  every user. Each Muse account still stays in control of
  itself; nothing orchestrates other accounts.
- **macOS build follows later** if it does not make this release
  (GitHub's macOS runners often cancel the job in the queue);
  Windows, Linux, and Android are complete.

## What's new in v1.0.9

- **Approval cards render while a Muse profile is in the
  background.** Inactive Muse tabs are no longer hidden natively
  (which made the page `visibilityState = hidden` and deferred
  rendering permission cards until you opened that profile).
  Desktop parks them offscreen while keeping them visible to the
  page; Android keeps them visible but transparent and
  untouchable. External and connector/MCP authorization tabs
  still hide and pause as before. Minimizing the desktop window
  still suspends pages to save RAM — a waiting approval shows on
  restore without a reload.
- **macOS build follows later** if it does not make this release
  (GitHub's macOS runners often cancel the job in the queue);
  Windows, Linux, and Android are complete.

## What's new in v1.0.8

- **Approval cards appear without switching chats.** Muse pages
  are no longer frozen with `WebView.onPause()` when the Android
  app goes to the background, leaves to the profile list, or
  finishes preloading, so a permission card from a background
  task renders in the chat you are already looking at. On
  desktop, restoring or refocusing the window immediately shows
  a waiting approval without a reload. Memory Saver sleep
  thresholds still bound background RAM/battery use.
- **macOS build follows later** if it does not make this release
  (GitHub's macOS runners often cancel the job in the queue);
  Windows, Linux, and Android are complete.

## What's new in v1.0.7

- **macOS build included.** After several releases where
  GitHub's macOS runners kept cancelling the job in the queue,
  the universal macOS installer made it into this release.
- **Suspend on minimize (Windows desktop).** Minimizing the
  window suspends the profile/tab WebViews with WebView2's
  official TrySuspend and lowers their memory target, so RAM
  is released while the app sits in the taskbar. Restoring
  resumes without a reload — draft and scroll stay put.
  Connector/MCP authorization tabs and running downloads are
  never suspended.
- **Aggressive Saver.** Saver mode now sleeps extra tabs after
  2 minutes and inactive profiles after 5 minutes (desktop and
  Android). Balanced stays 30/60, and existing custom settings
  are kept as they are.

## What's new in v1.0.6

- **macOS build follows later.** Like v1.0.3-v1.0.5, the macOS
  installer is not in this release yet because GitHub's macOS
  runners keep cancelling the job in the queue; it will be added
  when the build gets through. Windows, Linux, and Android are
  complete.
- **Sidebar fixed (desktop).** The account profile list gets the
  main space again instead of being squeezed by the settings
  sections below it. Export/import, Memory Saver, theme, and
  language moved into a floating Settings panel that stays hidden
  until the gear button is clicked (gear again, Escape, or click
  outside closes it).
- **Memory Saver settings actually save (desktop).** The
  get/set memory-settings commands were missing from the ACL, so
  changing the mode was rejected with a toast; both are now
  registered, and identical error toasts no longer stack.

## What's new in v1.0.5

- **macOS build follows later.** Like v1.0.3 and v1.0.4, the macOS
  installer is not in this release yet because GitHub's macOS
  runners keep cancelling the job in the queue; it will be added
  when the build gets through. Windows, Linux, and Android are
  complete.
- **RAM saver (desktop + Android).** Extra tabs and inactive
  profiles that have not been opened for a while now sleep: their
  webviews close, only the URL is kept, and clicking them reloads
  (login sessions stay on disk). The main muse.ai tab and the
  active tab never sleep, and neither do unfinished connector/MCP
  authorization tabs or tabs with a download running. Modes:
  Saver / Balanced / Never sleep, default Balanced (tabs 30 min,
  profiles 60 min) so existing behavior does not change silently;
  Saver is 2/5 min. On Windows, minimizing the window suspends profile pages (WebView2 TrySuspend) and lowers their memory target; restoring resumes them without reloading. Sign-in tabs and running downloads are never suspended. Sleeping tabs/profiles show a dimmed chip
  with a sleeping badge. The active page itself is still ~200 MB —
  that is muse.ai — the point is the total stays around 400 MB
  even with many profiles and tabs.

## What's new in v1.0.4

- **macOS build follows later.** Like v1.0.3, the macOS installer is
  not in this release yet because GitHub's macOS runners keep
  cancelling the job in the queue; it will be added when the build
  gets through. Windows, Linux, and Android are complete.
- **Per-profile tabs (desktop + Android).** Each profile now has its
  own tab bar: the first tab is that profile's muse.ai and cannot be
  closed, external links and connector popups open as real tabs, and
  switching profiles swaps the whole tab set without reloading. All
  tabs share the owning profile's session, proxy, and zoom, so a
  connector/MCP OAuth callback returns to the profile that started
  it and the authorization tab closes itself. Desktop allows up to
  8 tabs per profile (Ctrl/Cmd+T/W/Tab shortcuts); Android up to 5,
  with older tabs sleeping to save RAM.
- **Toastr-style toasts (desktop).** Export/import, download, and
  profile-error notices are now floating toasts that dismiss
  themselves or with the ✕ button, instead of sticking in the
  sidebar.
- **Locked profile delete retried.** Deleting a profile whose
  session folder is still locked by the webview now retries for a
  few seconds instead of failing right away.

## What's new in v1.0.3

- **macOS build follows later.** The v1.0.3 macOS installer is not
  in this release yet because GitHub's macOS runners kept cancelling
  the job in the queue; it will be added to this release when the
  build gets through. Windows, Linux, and Android are complete.
- **Connector popups fixed.** Connecting Gmail and other connectors
  inside a profile no longer fails with "please allow pop-ups":
  `window.open` now returns a real-looking window whose address is
  forwarded to the profile's in-app popup tab, so the OAuth callback
  still returns to the profile that started it.
- **Update check.** Desktop and Android check GitHub for a newer
  release (cached 24 hours, silent on failure) and show a small
  banner with a download button. No silent auto-install.
- **Profile export/import.** Export your profile list and settings
  (theme, language, route labels) to a JSON file and import them on
  another device. Proxy credentials are always stripped, and no
  login sessions, passwords, or supporter codes are included —
  imported profiles start signed out.
- **Per-profile zoom (desktop).** Each profile remembers its own
  zoom level, with toolbar − / % / + controls.
- **Tier-aware supporter dialog.** Once you are Unlimited, the
  redeem form is gone and the dialog shows your redeemed status
  instead. Supporter users still see the form to upgrade.

## What's new in v1.0.2

- **Windows per-profile proxy fixed.** On Windows the proxy is a
  WebView2 environment setting, so a proxied profile now gets its own
  WebView2 environment folder instead of failing to open after a
  direct profile was already running. A profile that fails to open no
  longer locks the UI, and the error box can be dismissed or jump
  straight to editing that profile's route. Fail-closed stays: a
  proxied profile never silently falls back to a direct connection.
  Honest note: on Windows the login session inside a proxied profile
  is separate from the direct one, so you sign in again inside it,
  and changing the proxy endpoint means signing in again.

## What's new in v1.0.1

- **Skill search covers the full catalog.** Searching from the
  Rustiverse Picks tab now also searches the full catalog on Android,
  desktop, and the website: Picks results come first, full-catalog
  results follow with their source labeled, and the not-reviewed
  warning still shows. The catalog also grew to 4,333 skills with
  Muse Video prompt/skill entries.

## Features in v1.0

- **Many Muse accounts, one app.** Each profile opens the official
  muse.ai in its own isolated WebView session on Android and desktop
  (Windows, macOS 14+, Linux). Sign in yourself in each profile; every
  account keeps its own control. Rustiverse has no password form and
  stores no passwords.
- **In-chat account switcher + adaptive WebView pool.** Switch accounts
  from inside the chat (bottom sheet on Android, Ctrl+K / toolbar on
  desktop) instead of going back to the profile list. Kept-alive
  profile WebViews adapt to the device's memory class, with a
  low-memory valve, so switching back does not reload the chat.
- **Community tab from GitHub Discussions.** Read threads freely with
  no account; ask or reply with a free GitHub account. Threads open in
  your system browser, outside every Muse profile, so your GitHub
  identity stays separate from your Muse accounts.
- **Curated skill picks first, full catalog with a warning.** The skill
  page opens on curated Rustiverse Picks; the full community catalog
  (4,326 skills) sits behind a clear warning that most of it has not
  been reviewed, with risk labels and license/source info before you
  copy an install command. Nothing is installed silently — the install
  command asks the target account's Muse to review the skill first.
- **Four distinct themes** — Pine (default), Warm Paper, Midnight
  Violet, Mono Ink — on Android, desktop, and the website, with AA
  contrast and a persistent EN/ID language toggle.
- **Per-profile proxy.** Each profile can have its own opt-in proxy
  (default: direct); a dead proxy fails loudly instead of silently
  going direct.
- **Real downloads.** Files from muse.ai save for real on desktop and
  Android, including blob attachments with their original filename.
- **Free for up to 3 accounts.** A supporter code (a thank-you for a
  voluntary donation of at least Rp10.000 via Saweria, claimed via
  Telegram @btwpay_id) raises the limit to 8; an unlimited code removes
  it. Every other feature is open to everyone. See
  [Supporter codes and donations](#supporter-codes-and-donations).
- **Rustiverse Mail (new).** A persistent mailbox
  **@rustiverse.my.id** you can sign back into anytime with the same
  address, from the **Mail** menu inside the app or at
  [mail.rustiverse.my.id](https://mail.rustiverse.my.id). See
  [Rustiverse Mail](#rustiverse-mail).

## Rustiverse Mail

✉ **Rustiverse Mail** is a separate persistent mailbox service:
your own **@rustiverse.my.id** address that you sign back into
anytime with the same email and password — it does not disappear
when you close the tab. Open it from the **Mail** menu in the
desktop sidebar or on the Android main screen, or in any browser
at [mail.rustiverse.my.id](https://mail.rustiverse.my.id).

- **Free · 3 addresses** per account.
- **Invite via Telegram** — registration is invite-only for now;
  ask [@btwpay_id](https://t.me/btwpay_id) for an invite code.
- **Plus · no ads** — paid plans remove the ads free accounts see.
- **Isolated session, direct connection.** Inside Rustiverse, Mail
  runs in its own WebView session and never uses a Muse profile's
  login or per-profile proxy, so mail and Muse accounts stay
  completely separate.

## Architecture (honestly)

```
crates/rustiverse-core (Rust) -> JNI -> Android shell (Java) -> WebView per profile -> official muse.ai
```

- **Rust core** (`crates/rustiverse-core/`): pure profile logic, no
  dependencies for its logic, tested by `cargo test` and the
  `.github/workflows/rust.yml` CI.
- **Thin Java Android shell**
  (`app/src/main/java/app/rustiverse/`), no Kotlin and no Gradle, only
  for platform APIs: the profile list, multi-profile WebViews, file
  uploads, downloads, external links.
- **The WebView cannot be removed** for official Muse account sign-in:
  muse.ai is a web page and there is no API for controlling a Muse
  account from another app. Rust replaces the logic around it, not the
  Muse page itself.
- **A pure website cannot do multi-account login.** A browser has only
  one session slot per site, so a web page cannot isolate many muse.ai
  account sessions. The solution: the website is a control panel that
  triggers the desktop app through the
  `rustiverse://open?profile=<name>` deep link; the window and login
  sessions stay on the user's computer (see the Desktop section).

## Login security

- This app **has no password form of its own** and **does not store passwords**.
- Sign-in happens only on the official **muse.ai** page inside that profile.
- The app only stores the list of profile names (e.g. "Main Account").
  Login sessions are stored by the WebView in each profile, just like in a browser.
- No Muse API is used to control your account — each account
  runs in its own session on the official muse.ai.

## Installing the APK

This APK is signed with a **debug key** for sideloading yourself, not a
Play Store release. Android will show the usual warning for apps from
outside the Play Store.

1. Download `rustiverse.apk` to your Android phone.
2. Tap the APK file. If an "install from this source is not allowed"
   warning appears, tap **Settings** and enable **Allow from this source**
   for the app you used to open the APK (e.g. Files/Chrome).
3. Tap **Install**, then open the **Rustiverse** app. Profiles and
   sessions carry over on update because the package and signing key are the same.

## How to use

1. Tap **+ Add Account Profile** and give it any name (e.g. "Main Account").
2. Tap its profile card or the **Open** button — the official muse.ai opens.
3. Sign in with your first Muse account on that official page.
4. Go back to the profile list (the **‹ Profiles** button at the top
   left, or Back until you leave the web page).
5. Add a second profile, open it, and sign in with your other Muse
   account. Both account sessions stay separate; just switch profiles to
   switch accounts.
6. To delete a profile, tap **Delete** and confirm. That profile's
   session data is deleted from the app too (your Muse account itself is
   not deleted).

Other features: Back navigates back inside the web page, file uploads
from web pages are supported, phone/email links open in external apps,
and downloads are handed to the browser/system.

## Testing two-account login

This is the test that proves the main feature works on your phone:

1. Create a profile **"Account 1"**, open it, and sign in with the first
   Muse account. Make sure you reach that account's Muse home page (not
   the login page).
2. Go back to the profile list, create a profile **"Account 2"**, open
   it, and sign in with a different second Muse account.
3. Go back to the profile list and open **"Account 1"** again.
   - ✅ Success: you are signed straight in as the first account,
     **without** being asked to log in again and **without** it turning
     into the second account.
   - ❌ Failure: you are asked to log in again, or the second account
     shows — meaning the sessions got mixed (see the multi-profile
     warning below).
4. Repeat by opening **"Account 2"** to make sure the second account is
   also still signed in as itself.

If a step fails, note which step and what error message appeared (a
screenshot is better), so it can be fixed.

## Multi-profile warning and testing status

Session isolation between profiles needs an Android System WebView (or
Chrome as the WebView provider) that supports the multi-profile feature.
If your device's WebView does not support it yet, the app shows a
**clear warning** on the profile list screen and inside the profile —
meaning sessions between profiles **can get mixed** on that device and
the profiles are not truly isolated. Update Android System WebView /
Chrome through the Play Store, then reopen the app.

Honest note: two-account Muse login and session isolation between
profiles are **confirmed working** by the user on their Android phone
(2026-12-20). The adaptive-pool behavior itself has not been
measured on every real device — what is verified is the build: the Rust core
unit tests pass, the APK signature is valid, and the package, version,
label, permissions, and per-architecture native libraries are correct.
On other devices the result still depends on that device's WebView
multi-profile support.

## Desktop (Windows, macOS, Linux) + web panel

The desktop app is in the `desktop/` folder: a **Tauri v2** (Rust) shell
with a lightweight static frontend (HTML/CSS/JS, no framework) and the
same "workshop orbit" design system as the APK/website. Profile logic
uses the same `crates/rustiverse-core` as a dependency.

How to use:

1. Download an installer from the latest release:
   `rustiverse-desktop-windows-x64-setup.exe` / `.msi`,
   `rustiverse-desktop-macos-universal.dmg`, or
   `rustiverse-desktop-linux-x64.AppImage` / `.deb`.
2. Install and run **Rustiverse**. The desktop app is
   **one window**: the profile sidebar on the left, the active profile's
   official muse.ai on the right. Add a profile, sign in in the right
   area, add a second profile for another account — each profile session
   is isolated, and switching accounts is just clicking a profile in the
   sidebar (other profiles' webviews are kept alive, no reload, no new
   window). The toolbar above the content area has
   back/forward/reload/home-to-muse.ai buttons.
3. Deleting a profile also deletes that profile's session data on this
   computer (your Muse account itself is not deleted).

Per-OS session isolation (Tauri v2 `profile_identifier` API, since Tauri 2.13):

- **Windows**: a named WebView2 profile per profile
  (`profile_identifier`), one shared browser process, separate
  cookies/storage.
- **macOS 14+**: a `WKWebsiteDataStore` per profile
  (`profile_identifier`). `data_directory` is not supported by
  WKWebView, which is why the macOS minimum is set to 14.0 in
  `tauri.conf.json`.
- **Linux**: `profile_identifier` is not supported by WebKitGTK, so each
  profile uses its own webview data folder (`data_directory`) in the app
  data folder.

The profile list is stored locally as `profiles.json` in the app data
folder; no passwords are stored and there is no login form of its own.
Only the local frontend webview has IPC access (capabilities are scoped
per-webview) — the muse.ai profile webviews, which live in the same
window as child webviews, are given no Tauri capabilities at all. The
one-window layout uses Tauri's multiwebview API (the `unstable` feature,
Tauri version pinned to minor 2.13). Login sessions carry
over on update: the profile identifiers and data folders used are exactly the same.

### Web control panel and deep link

The website https://whyudontteachme.github.io/rustiverse/ has a control
panel: type a profile name, click open, and the browser opens a
`rustiverse://open?profile=<name>` link and the desktop app activates
that profile in the same window (single-instance: the already-running
app receives the command). The desktop app must be installed and have
been run once so the `rustiverse://` scheme is registered (on macOS the
scheme is registered from the installed bundle). Deep links are strictly
validated in Rust: only `rustiverse://open` with a single `profile`
parameter and an existing profile name — arbitrary URLs cannot be opened.

### Unsigned installers: SmartScreen and Gatekeeper

Desktop installers are built in GitHub Actions
(`.github/workflows/desktop.yml`, Windows/macOS universal/Linux matrix)
**without a signing secret**, so they are unsigned:

- **Windows**: SmartScreen shows "Windows protected your PC" — click
  **More info → Run anyway** if the file was downloaded from this repo's
  release.
- **macOS**: Gatekeeper rejects apps from unknown developers —
  right-click the app → **Open**, or allow it through
  **System Settings → Privacy & Security**.

Honest note: the one-window layout is **not yet tested on the
user's real Windows/macOS** — what is verified is `cargo check`/`cargo
test` on Linux, the three-OS installer build in CI, and the deep-link
validation unit tests. Two-account login on desktop is only proven once
tried on a real computer, with the same test steps as the Android
section above.

### Building the desktop app locally

Needs stable Rust, Node 20+, and the Tauri system dependencies for your
OS (see https://v2.tauri.app/start/prerequisites/).

```bash
cd desktop
npm ci
npx tauri dev     # run for development
npx tauri build   # installer for this OS
```

## Rebuilding the APK from source

```bash
./build.sh
```

That script uses JDK 17 + the Android SDK (platform 34, build-tools
34.0.0) from `~/workspace/tools` (overridable via the `JAVA_HOME` /
`ANDROID_HOME` / `TOOLS_DIR` variables), then runs aapt2 → javac → d8 →
zipalign → apksigner. The needed AndroidX libraries (WebKit 1.12.1,
annotation-experimental 1.4.1, core 1.1.0, annotation 1.8.1) are
**downloaded automatically by `build.sh`** from the official Google
Maven into the `libs/` folder if not already there, so the repo does not
store those library binaries.

The Rust core is built if `cargo` and the Android NDK are available
(`~/workspace/tools/cargo` and `~/workspace/tools/android-ndk-r27c`,
overridable via `CARGO_BIN` / `ANDROID_NDK_HOME`): `build.sh`
cross-compiles `crates/rustiverse-core` for arm64-v8a, armeabi-v7a, and
x86_64 and puts `librustiverse_core.so` into the APK. If the Rust/NDK
toolchain is absent, the APK is still built without the native library
and the app uses the Java fallback. The result is `rustiverse.apk`,
signed with a debug key (`debug.keystore` — that file is not committed
to git, see `.gitignore`).

Testing the Rust core alone:

```bash
cd crates/rustiverse-core
cargo test
```

## Releases (tag pipeline)

Releases are published automatically by `.github/workflows/release.yml`
whenever a `v*` tag is pushed: CI builds the three-OS desktop installers
and the Android APK (signed with the same keystore as local builds,
stored as the `RUSTIVERSE_KEYSTORE_BASE64` secret in GitHub, so updates
can be installed over older versions without losing sessions), then
creates a GitHub Release and attaches all six assets as Latest. No
browser needed.

The flow from a terminal:

```bash
# 1. bump the version everywhere (desktop, Android, website, README),
#    test the local build, then commit
git add -A && git commit -m "Rustiverse vX.Y: ..."
git push origin main

# 2. create an annotated tag; its message becomes the release notes
git tag -a vX.Y -m "Release notes for vX.Y ..."
git push origin vX.Y
```

Warning: **tags are permanent**. A wrong version number or a typo in the
release notes means releasing again with a new number (e.g. vX.Y.1) —
do not delete/move a tag that has already been published. The workflow
can also be run manually (`workflow_dispatch`) with an existing tag as
input for testing or re-runs; its publish step is idempotent (an
existing release is completed, assets are overwritten with the same
names).

## Website

The project website is in the `site/` folder (one lightweight static
HTML file, no heavy images, external fonts, or trackers) and is deployed
to GitHub Pages through `.github/workflows/pages.yml` on every push to
`main` that changes `site/**`, or manually through workflow_dispatch.
It is bilingual: English by default with a persistent EN/ID
toggle, and it has the
same four themes as the apps (Pine default, Warm Paper, Midnight
Violet, Mono Ink), picked from the header swatches and persisted in
`localStorage` (`rustiverse.theme`).
Its address: https://whyudontteachme.github.io/rustiverse/

## Supporter codes and donations

Rustiverse is developed by one person, in the open. The
account count works like this:

| Tier | Accounts | How |
| --- | --- | --- |
| Free | up to **3** | Just install it. |
| Supporter | up to **8** | Voluntary donation of at least **Rp10.000** via [Saweria](https://saweria.co/whyudontteachme), then claim a supporter code as a thank-you. |
| Unlimited | **no limit** | A larger donation, or a license arrangement — ask first, see below. |

Everything else is open to everyone, free or supporter: themes,
per-profile proxy, the skill catalog, downloads, and every other
feature. The account count is the only thing a code changes.

**How to claim a code:**

1. Make a voluntary donation of at least **Rp10.000** via
   [Saweria](https://saweria.co/whyudontteachme) to support this open-source project.
2. Message **[@btwpay_id on Telegram](https://t.me/btwpay_id)** with
   proof of your donation.
3. You get a supporter (or unlimited) code back as a thank-you. Enter
   it in the app to raise your account limit.

Honest notes, so there are no surprises:

- **No Rustiverse account, no Rustiverse server.** A code is a signed
  token the app verifies locally on your device. There is nothing to
  register and nothing phones home.
- **No promise of updates forever.** Donating supports development and
  gets you a code for the versions that exist; it is not a guarantee of
  updates for all eternity. In return, **the version you have will not
  be remotely disabled** — there is no kill switch, and your code keeps
  working in the version you entered it in.
- **The source is MIT-licensed** (see [LICENSE](LICENSE)), so you can
  read exactly how the limit and the code check work.

## License

Rustiverse is open source under the **MIT License** — see
[LICENSE](LICENSE). You may use, copy, modify, and redistribute it,
including commercially, as long as the copyright and permission notices
stay in place. The supporter-code model above is how the official
builds are funded; it does not change your MIT rights in the source.

## Ringkasan (Bahasa Indonesia)

Rustiverse adalah aplikasi Android dan desktop (Windows, macOS, Linux)
untuk memakai **banyak akun Muse dalam satu aplikasi**: tiap profil
membuka [muse.ai](https://muse.ai) resmi di WebView dengan sesi
terpisah, jadi kamu bisa pindah akun tanpa logout. Aplikasi ini tidak
punya form password sendiri dan tidak menyimpan password — login hanya
di halaman resmi muse.ai di dalam profil itu, dan tiap akun Muse tetap
pegang kendali atas dirinya sendiri.

Soal batas akun, terus terang: Rustiverse **gratis
sampai 3 akun**. Donasi sukarela minimal **Rp10.000** lewat
[Saweria](https://saweria.co/whyudontteachme) bisa klaim **kode supporter** sebagai tanda terima kasih
untuk sampai
**8 akun**; donasi yang lebih besar atau kesepakatan lisensi bisa dapat
kode **unlimited** (tanpa batas). Semua fitur lain tetap terbuka untuk
semua orang — yang dibatasi cuma jumlah akun. Kode sumbernya tetap
open source (MIT).
Cara klaim: donasi sukarela minimal **Rp10.000** lewat
[Saweria](https://saweria.co/whyudontteachme), lalu kirim bukti donasi ke Telegram
[@btwpay_id](https://t.me/btwpay_id) dan kamu akan dikirimi kodenya
untuk dimasukkan di aplikasi. Tidak ada akun atau server Rustiverse —
kode diverifikasi lokal di perangkatmu. Donasi mendukung pengembangan,
bukan jaminan update selamanya; sebagai gantinya versi yang kamu punya
tidak akan dimatikan dari jauh. Source code-nya berlisensi **MIT**
(lihat [LICENSE](LICENSE)).

Baru di v1.2.1: **klik profil di sidebar jalan** (drag sekarang
hanya dari pegangan ⠿, klik baris/kartu Tim membuka profil secara
eksplisit; build ini menggantikan unggahan pertama v1.2.1 di hari
yang sama dengan nomor versi yang sama persis), **drag
urutan profil beneran jalan di Windows**
(dulu dicegat WebView2) dan **sidebar desktop lebih bersih** —
tiap baris profil tinggal avatar, nama, peran · rute, dan satu
menu ⋯ berisi Sematkan, Naik/Turun, Rute, Edit, Hapus; sort jadi
tombol ⇅ kecil di samping pencarian, footer satu baris, bahasa
dan Dukung pindah ke panel Pengaturan. Build macOS menyusul bila
tidak ikut rilis ini.

Baru: **Rustiverse Mail** — mailbox persisten **@rustiverse.my.id**
yang bisa dimasuki lagi kapan pun dengan alamat yang sama, dari menu
**Mail** di aplikasi atau di
[mail.rustiverse.my.id](https://mail.rustiverse.my.id). Gratis 3
alamat, pendaftaran sementara hanya lewat undangan Telegram
[@btwpay_id](https://t.me/btwpay_id), Plus tanpa iklan. Di dalam
aplikasi sesi mail terisolasi sendiri dan koneksinya langsung, tidak
pernah memakai login atau proxy profil Muse.

Fitur v1.0: **tab Komunitas** dari GitHub Discussions di desktop dan
Android, **switcher akun di dalam chat** plus **pool WebView adaptif**
yang menyesuaikan perangkat, **empat tema** yang beda satu sama lain
dengan kontras AA, halaman skill yang membuka **Pilihan Rustiverse**
(kurasi) lebih dulu dengan katalog komunitas penuh di balik
**peringatan** dan **label risiko**, **proxy per profil** yang opt-in, serta unduhan file dan lampiran blob yang
tersimpan dengan nama file aslinya.

Unduh APK dan installer desktop dari
[rilis terbaru](https://github.com/whyudontteachme/rustiverse/releases),
atau buka websitenya di https://whyudontteachme.github.io/rustiverse/
(panel kontrol di sana memicu aplikasi desktop lewat tautan
`rustiverse://`; sesi login tetap di komputermu, bukan di website).
Catatan jujur: isolasi sesi butuh WebView perangkat yang mendukung
multi-profile (aplikasi memberi peringatan jelas bila tidak), APK
ditandatangani debug key untuk sideload, dan installer desktop belum
ditandatangani sehingga SmartScreen/Gatekeeper akan menampilkan
peringatan.
