# SP WEB OS

**Single-file HTML → APK, seedha phone par.** No PC, no server, no internet.

SP WEB OS ek Android app hai jisme ek ready-made **WebView template APK** inbuilt
hota hai. Tum apni single-file HTML file choose karte ho (ya code paste karte
ho), app template ke andar ki `index.html` ko tumhari file se badal deta hai,
aur APK ko phone par hi **sign** karke install ke liye taiyaar kar deta hai.

## Kaise kaam karta hai

1. `template-app/` — chhota sa Android app jo hamesha `assets/index.html` ko
   full-screen WebView mein kholta hai. Isi ka APK template banta hai.
2. `builder-app/` — **SP WEB OS** khud. Iske assets mein template APK aur ek
   signing key (base64) hoti hai.
3. Build button dabane par builder:
   - template ZIP kholta hai, purani signature (META-INF) hatata hai,
   - `assets/index.html` ko tumhare HTML se replace karta hai
     (compression methods aur `resources.arsc` ki alignment sambhal kar),
   - Google ki **apksig** library se APK ko phone par hi sign karta hai (v1 + v2),
   - final APK ko `Android/data/com.sp.webos/files/WebApp.apk` mein save karke
     PackageInstaller se install bhi kar deta hai.

## APK download (GitHub Actions)

Har push par GitHub Actions dono APK banata hai (pehle template, phir use
builder mein embed karke builder). Taiyaar APK repo ke
**Actions → latest run → Artifacts → `SP-WEB-OS-APK`** se download hota hai.

## V2 — naam, package aur browser wali permissions (2026-11-02)

- **Har app ka apna naam + package:** Builder mein app ka naam do to binary
  manifest (AXML string pool) aur `resources.arsc` patch karke us app ko
  apni pehchan milti hai — package `com.sp.webos.app.<naam>`. Alag naam =
  alag app, **kai web apps ek saath** phone par reh sakte hain. Naam khaali
  chhodne par purana default "Web App" (`com.sp.webos.webapp`) banta hai.
  Hindi naam bhi chalega (package ke liye number wala id ban jata hai).
- **Browser-like + advanced permissions:** Generated Web App ab web page ko
  browser jaisi takat de sakta hai — **camera, microphone (WebRTC /
  getUserMedia), location (geolocation), file upload (`<input type=file>`),
  downloads (DownloadManager), HTML5 fullscreen video, notifications
  permission, vibration**. Jaise browser mein hota hai, permission runtime
  par maangi jati hai — page puchega, Android dialog dikhayega, faisla
  user ka. Web notifications ka permission app ke paas hai, lekin WebView
  mein push notification ke liye aage JS bridge chahiye hoga.

## V3 — storage, background aur notifications (2026-11-02)

- **APK Downloads me:** Har bana hua APK `Downloads/SP WEB OS/<App Naam>.apk`
  me bhi copy hota hai.
- **HTML Library:** Har build ka HTML SP WEB OS ke apne storage me save
  hota hai — "📚 Saved HTML (Library)" se kabhi bhi wapas load karke
  dobara APK bana sakte ho.
- **Apna icon:** Generated apps ko ab SP WEB OS ka apna deep-pink "W" icon
  milta hai (pehle wala generic Android icon gaya). Har app ka *alag*
  custom icon abhi nahi hai — icon ek compiled resource hota hai, uske
  liye workflow me ek extra step lagega (aage ka plan).
- **Background + Notifications — `SpWebOS` JS bridge:** Generated app ki
  web page ko ek native bridge milta hai:
  - `SpWebOS.notify(title, body)` — turant notification
  - `SpWebOS.scheduleNotify(seconds, title, body)` — AlarmManager se
    scheduled notification; **app band ho tab bhi aata hai**
  - `SpWebOS.keepAlive(true/false)` — foreground service jo app ko
    background me zinda rakhta hai (persistent notification ke saath)
  - `SpWebOS.toast(text)` — chhota toast
  Sach ye bhi hai: keep-alive process ko zinda rakhta hai, lekin page ke
  JS timers background me WebView/OEM battery manager se throttle ho
  sakte hain — isiliye time-based kaam ke liye `scheduleNotify` hi
  bharosemand rasta hai.

## Build 4 — app ka naam apne aap (2026-11-02)

Har generated app ko ab naam is priority se milta hai:

1. **User input** — builder me naam diya to wahi
2. **HTML `<title>`** — naam khaali ho to page ke title tag se
3. **File ka naam** — title bhi na ho to chuni hui HTML file ke naam se
   (extension aur library ka timestamp hata kar)

Koi source na mile tabhi purana default "Web App" banta hai. Jo naam
mila, usi se us app ka alag package id bhi banta hai, aur builder ki
preview line me naam ka source bhi dikhta hai.

## V6.2.1 — attachment download + multiple upload fix (2026-12-25)

- **Attachment (blob) download theek:** Muse jaise sites file ko
  fetch karke blob banate hain, phir `<a download>` click karke
  blob URL turant revoke kar dete hain, ya `showSaveFilePicker`
  mangte hain jo WebView me hota hi nahi — isliye site
  "download failed" dikha deti thi, jabki direct https link theek
  chalta tha. Ab har page par ek chhota shim lagta hai: blob yaad
  rakhta hai (revoke ke baad bhi), blob/data download click aur
  `showSaveFilePicker` ko bridge se Downloads folder me save
  karta hai, aur `window.open(blob:)` ko bhi download banata hai.
  Popup window ko bhi JS, bridge aur download listener milta hai.
  32 MB se badi blob file par saaf message aata hai (direct link
  use karo) taaki kam-RAM phone ki memory na bhare.
- **Multiple files upload theek:** file picker ab seedha
  DocumentsUI (`ACTION_OPEN_DOCUMENT`) se khulta hai — pehle
  chooser ke andar intent jane se kuch phones par multiple-select
  gum ho jata tha. Accept types saaf karke diye jate hain aur
  chuni hui saari files page ko milti hain. Pehli file par
  long-press karke baaki files chuno.
- Dhyaan: fix generated package ke andar jata hai, isliye naya
  builder install karke package **phir se banana** padega — purana
  package update nahi hoga.

## V6.2 — browser bar, ⭐ panel, downloads aur night mode (2026-12-24)

- **Browser basic features:** Har generated app me upar browser bar —
  ◀ peeche, ▶ aage, ↻ reload / ✖ stop, address/search box (URL ya
  search shabd + Go) aur loading progress. URL apps me bar pehle se
  dikhti hai; HTML apps me ⭐ panel ke "🌐 Browser Bar" toggle se
  chalu hoti hai.
- **Secret panel ab bade ⭐ star se** khulta hai (purana chhota "•"
  dot gaya) — top-right kone me, aasani se tap hota hai.
- **Downloads theek:** http/https (DownloadManager, cookie/UA ke
  saath), blob: aur data: — teeno type ki files Downloads folder me
  save hoti hain; na ho paye to wajah saaf dikhti hai.
- **"Could not load" ilaaj:** cookies (third-party samet), popups/
  nayi windows, mixed content aur Chrome jaisa user-agent — jo page
  Chrome me khulta hai woh yahan bhi khulna chahiye. Page phir bhi
  fail ho to Retry wala error page aata hai. SSL certificate ki
  dikkat par andha proceed nahi hota — chetaavni ke saath user se
  poochha jata hai.
- **Night Mode asli dark:** WebView ka force-dark/algorithmic
  darkening (purane Android par CSS filter), tasveerein sahi rehti
  hain, aur toggle par page refresh NAHI hota.
- **Icon par text:** Icon Maker me ab icon ke upar text bhi likh
  sakte ho — rang aur size ke saath, lamba text apne aap fit ho
  jata hai.
- **Libraries aur Scripts hamesha ke liye hataye gaye:** builder ki
  library selection (Three.js/Chart.js/KaTeX) aur generated apps ke
  preset/custom scripts — UI, prefs, assets aur code sab saaf. Koi
  hidden toggle ya wapas lane wala rasta nahi rakha gaya.

## Seemayein (honest list)

- HTML **single file** hona chahiye — CSS/JS usi file ke andar inline.
- Signing key repo mein base64 form mein hai (password `spwebos123`) — ye ek
  throwaway **dev key** hai, sirf personal use ke liye. Kabhi public release
  karna ho to apni private key use karna.
- On-device signing apksig se hota hai; kisi phone par install error aaye to
  error message ke saath issue kholo — wahi sabse achha test data hai.

## Roadmap

- ZIP se multi-file projects (assets folder ke saath)

---
Personal project by **sp-dev-22** • Android 12+ • Made for fun & learning
