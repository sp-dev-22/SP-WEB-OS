# SP WEB OS

**Turn any website or single-file HTML into a lightweight Android app — on the phone itself.** No PC, no server.

One APK, two icons:

- **SP WEB OS (Builder)** — pick an HTML file, paste code, or enter a URL; set the app name and icon; the builder patches the built-in WebView template and signs the APK on-device, ready to install.
- **SP Browser** — a small browser with tabs, history, bookmarks, downloads, find in page, desktop mode, night mode and ad block. It can be set as the default browser.

## How it works

1. `template-app/` — the WebView shell that becomes every generated web app. It opens `assets/index.html` or a configured URL full-screen.
2. `builder-app/` — SP WEB OS itself, with the template APK embedded as an asset. Building replaces the template's `index.html`/`config.json`, patches the app name and package (`com.sp.webos.app.<name>`), swaps the icon, and signs with Google's **apksig** library.
3. Generated apps keep their own data, cookies and settings. The ⭐ control panel inside each generated app offers night mode, ad block, background play, picture-in-picture, desktop mode, history, app lock and more. The star can be dragged to either edge, where it half-hides.
4. Auto-save writes each build's HTML, APK and icon to `Downloads/SP WEB OS/<AppName>/`, or to a folder you choose in Settings.

## v6.5.1

- **SP Browser zoom:** the menu has Zoom − / + / Reset with the current percent; every tab keeps its own zoom (pinch zoom is remembered too) and it survives session restore. Settings has a **Default zoom** for new tabs. Default zoom is included in backup Settings, per-tab zoom in History & open tabs.
- **SP Browser desktop mode fix:** fresher desktop Chrome user agent, the page now lays out at desktop width (~980 CSS px, fitted to the screen) instead of phone width, and desktop navigator signals (platform, touch points, `userAgentData`) are presented — sites like WhatsApp Web should no longer stop at the mobile landing page. Turning desktop mode off restores the mobile view; background tabs reload in the new mode when you switch to them.
- **Wake-up fix:** after a long time in the background, generated apps and SP Browser wake the page on resume (visibility/focus/online events) so live sites reconnect and new content appears without a manual refresh. Generated apps also get an optional **Refresh on resume** toggle in the ⭐ panel (off by default, so typed text is safe). Rebuild a generated app with this version to pick it up; it installs over the old build.
- Installs over v6.5.0 (same stable signing) — your data stays.

## v6.5.0

- **Stable signing:** SP WEB OS is now signed with a fixed release key (the keystore ships AES-encrypted as `release.keystore.enc.b64`; the password is a GitHub Actions secret). Updates install over the previous version and keep your data. One last step: uninstall the old version once before installing v6.5.0, because older builds were signed with throwaway debug keys.
- **Login Sync Shortcuts removed.** The Shortcuts tab, Home "Create Shortcut" button and SP Browser "Add shortcut" are gone — build a separate-ID APK for a site instead. Old shortcut data is cleaned up on first launch. Builder and SP Browser still run in separate Recent tasks.
- **Backup export & import:** Builder Settings and the SP Browser menu can export a zip backup and import it back, choosing categories each time — settings, bookmarks, history & open tabs, downloads list, builder data (HTML library, custom icon), login cookies, and web data (site storage & cache, experimental; restart needed after restore). Login cookies are plain text inside the backup file, so keep it private; some session cookies may still expire.

## v6.4.1

- **Web wrappers:** fixed in-page tab navigation (for example Chats → Feed on sites with a bottom tab bar). The attachment-download shim no longer hooks the page's history, so the site's own router updates the screen immediately. Attachment downloads work as before. Rebuild a generated app with this version to pick up the fix; it installs over the old build.

## v6.3.1

- **Web wrappers:** no more HTTP-error toast (the page shows its own message); stronger attachment-download shim (injected at page start and after in-page navigation, blob/data anchors with or without a `download` attribute, `window.open`, save-file picker), with a clear error toast if a download still fails.
- **SP Browser:** tab bar can be shown or hidden (shown by default); redirect block for automatic cross-site redirects and popup spam (toggle in Settings); switching tabs no longer focuses the address bar or opens the keyboard; new-tab button sits beside a compact refresh button.
- Auto-save folder is chosen in the Builder only; SP Browser downloads always go to the public Downloads folder.

## v6.3.0

- **SP Browser** added as a second icon in the same APK: tabs with session restore, blue progress line, history, bookmarks, downloads list, find in page, desktop/night/ad-block modes, default-browser support. No star menu in the browser.
- **Web wrappers:** draggable ⭐, extra browser-bar buttons removed (blue progress line only), session restore after process kill, cookie flush so logins survive, attachment (blob) download and multiple-file upload fixes.
- **Builder:** choose an auto-save folder (icons, HTMLs, APKs) with a Downloads fallback; HTMLs/APKs/Icons tabs read the chosen folder too.
- App language is English across Builder, Browser and all web wrappers. No demo data, no hint text.

## Downloads

Release APKs are on the [Releases](../../releases) page. Every push also builds through GitHub Actions (template first, then embedded into the builder); the artifact is named `SP-WEB-OS-APK`.

## Notes

- HTML must be a **single file** with inline CSS/JS.
- Generated apps are signed on-device with a personal dev key; treat them as personal-use builds.
- Libraries and Scripts were removed permanently in v6.2 and are not coming back.

---
Personal project by **sp-dev-22** • Android 8+ (builder) • Made for fun & learning
