## 8 VPN 9.9

### Clubflare: much more complete
- **Update Worker**: uploads the new Worker over the same one (same address and UUID). Deploying no longer leaves a new Worker behind each time. **If you deployed with 9.8, press Update Worker once.**
- **Delete the Worker** from Cloudflare, and **Find old Workers** left by earlier builds (only names of the form `cf-` + 8 hex digits; asks before deleting).
- **Create API token** button now pre-selects only what the app needs (*Workers Scripts: Edit*, *Account Analytics: Read*).
- **Check today's usage**: requests so far today against the free 100,000-a-day limit, with a warning near the limit.
- **Custom domain** for the Worker, for networks where workers.dev is blocked (the domain must already be a zone in your Cloudflare account; needs *Zone: Read* and *DNS: Edit* on the token).
- **Reach Cloudflare's API through ECH**: a switch for when api.cloudflare.com is blocked by name. Needs the new core.
- **Scan for clean IPs**: tests random addresses from Cloudflare's official ranges through your Worker and adds the 10 fastest to the list.
- **Fragment tuning** (size and delay ranges, optional cut inside the server name), **several ProxyIPs** and a **cover site** for the Worker, and under *Advanced TLS* a separate **SNI / ALPN**.
- **New Worker (version 4)**: early data, DNS over HTTPS for port 53, a list of ProxyIPs picked at random, and a cover site for plain web requests. Old Workers keep working.
- **Core**: remembers the last working IP and races the first three, so a dead first IP no longer delays every connection. Two optional settings, both off by default: **ping an idle tunnel** every N seconds and **keep one connection ready** (a ready connection costs one Worker request).

### Notes
- Updating a Worker replaces its settings with the ones saved in the app. Settings you typed by hand in the Cloudflare dashboard (ProxyIP list, cover site) are lost unless you enter them in the app first.
- The new features were written without a build on a device in this release cycle: report anything that fails.

---

## 8 VPN 9.8

### New: Clubflare
- A fifth core: your traffic goes through a Cloudflare Worker in **your own free Cloudflare account**.
- **Settings → Clubflare**: add one or more accounts (name, Account ID, API token from the template *Edit Cloudflare Workers*), then press **Deploy**. The app uploads the Worker and fills in its address and UUID.
- Pick **Clubflare** on the Home screen to connect through the active account.
- **Clean IPs** (IPv4 / IPv6 / `[IPv6]`, optional `:port`). Needed on Android because the core cannot look up the Worker address itself.
- **Test clean IPs** button: a real TLS + WebSocket handshake with your Worker through each IP, with the response time. **Keep working IPs only** removes dead IPs and puts the fastest first.
- Options: fragment the TLS handshake (on by default) and a ProxyIP exit for Cloudflare-hosted sites.
- Carries TCP only (no UDP / QUIC) and offers SOCKS5 only (no HTTP proxy).

### Security
- The Cloudflare API token and the Worker UUID are now stored **encrypted** (AES-256-GCM, key in the Android Keystore). Tokens saved by an earlier build are encrypted automatically on the first start.
- If the Keystore key is ever lost (for example after a factory reset restore), the token must be entered again and the Worker deployed again; the app shows the Deploy button in that case.

### Notes
- The clean IP test shows that an IP reaches your Worker from this network right now; it cannot promise the tunnel stays up under filtering.
- The core's own config file (`clubflare.json`, in the app's private storage) still holds the Worker UUID in plain text, because the core reads it.
- Clubflare core: <https://github.com/clubapp8/Clubflare>.

---

## 8 VPN 9.9 (فارسی)

### Clubflare: خیلی کامل‌تر
- **به‌روزرسانی Worker**: Worker جدید را روی همان Worker قبلی آپلود می‌کند (همان آدرس و UUID). دیگر هر بار یک Worker اضافه باقی نمی‌ماند. **اگر با ۹.۸ ساخته‌اید، یک بار «به‌روزرسانی Worker» را بزنید.**
- **حذف Worker** از Cloudflare و **پیدا کردن Workerهای قدیمی** نسخه‌های پیشین (فقط نام‌هایی به شکل `cf-` و ۸ رقم هگز؛ قبل از حذف تأیید می‌گیرد).
- دکمه‌ی **ساخت API Token** حالا فقط دسترسی‌های لازم را از پیش انتخاب می‌کند (*Workers Scripts: Edit* و *Account Analytics: Read*).
- **بررسی مصرف امروز**: درخواست‌های امروز در برابر سقف رایگان ۱۰۰٬۰۰۰ در روز، با هشدار نزدیک سقف.
- **دامنه‌ی شخصی** برای Worker، برای شبکه‌هایی که workers.dev بسته است (دامنه باید قبلاً Zone همین اکانت باشد؛ توکن *Zone: Read* و *DNS: Edit* می‌خواهد).
- **رسیدن به API کلادفلر از مسیر ECH**: سوئیچی برای وقتی که api.cloudflare.com با نامش بسته است. به هسته‌ی جدید نیاز دارد.
- **اسکن IP تمیز**: آدرس‌های تصادفی از رنج‌های رسمی Cloudflare را از طریق Worker شما امتحان می‌کند و ۱۰ تای سریع‌تر را به فهرست می‌افزاید.
- **تنظیم فرگمنت** (بازه‌ی اندازه و فاصله، برش اختیاری وسط نام سرور)، **چند ProxyIP** و **سایت پوششی** برای Worker، و در *TLS پیشرفته* **SNI / ALPN** جدا.
- **Worker جدید (نسخه‌ی ۴)**: early data، DNS روی HTTPS برای پورت ۵۳، فهرست ProxyIP با انتخاب تصادفی و سایت پوششی برای درخواست‌های معمولی وب. Workerهای قدیمی همچنان کار می‌کنند.
- **هسته**: آخرین IP سالم را به یاد می‌آورد و سه IP اول را همزمان امتحان می‌کند؛ پس IP اول مرده دیگر هر اتصال را کند نمی‌کند. دو گزینه‌ی اختیاری که هر دو پیش‌فرض خاموش‌اند: **پینگ تونل بیکار** هر N ثانیه و **نگه‌داشتن یک اتصال آماده** (اتصال آماده یک درخواست Worker مصرف می‌کند).

### نکته‌ها
- به‌روزرسانی Worker تنظیماتش را با مقادیر ذخیره‌شده در برنامه جایگزین می‌کند. چیزهایی که دستی در داشبورد Cloudflare گذاشته‌اید (فهرست ProxyIP، سایت پوششی) اگر اول در برنامه وارد نشوند از بین می‌روند.
- قابلیت‌های جدید در این دوره روی دستگاه بیلد و آزمایش نشده‌اند: هر چیزی که خراب بود گزارش کنید.

---

## 8 VPN 9.8 (فارسی)

### جدید: Clubflare
- هسته‌ی پنجم: ترافیک شما از یک Worker در **اکانت رایگان Cloudflare خودتان** عبور می‌کند.
- **تنظیمات ← Clubflare**: یک یا چند اکانت اضافه کنید (نام، Account ID، API Token با قالب *Edit Cloudflare Workers*) و **ساخت Worker** را بزنید. برنامه Worker را آپلود می‌کند و آدرس و UUID آن را خودش پر می‌کند.
- در صفحه‌ی اصلی **Clubflare** را انتخاب کنید تا از طریق اکانت فعال وصل شود.
- **IP تمیز** (IPv4 / IPv6 / `[IPv6]` با `:پورت` اختیاری). در اندروید لازم است، چون هسته نمی‌تواند آدرس Worker را خودش پیدا کند.
- دکمه‌ی **تست IPهای تمیز**: دست‌دهی واقعی TLS + WebSocket با Worker شما از هر IP، همراه با زمان پاسخ. گزینه‌ی **فقط IPهای سالم بماند** IPهای خراب را حذف می‌کند و سریع‌ترین را اول می‌گذارد.
- گزینه‌ها: تکه‌تکه کردن دست‌دهی TLS (پیش‌فرض روشن) و خروجی ProxyIP برای سایت‌هایی که روی Cloudflare هستند.
- فقط TCP را عبور می‌دهد (بدون UDP / QUIC) و فقط SOCKS5 دارد (بدون پروکسی HTTP).

### امنیت
- API Token و UUID مربوط به Worker حالا **رمزنگاری‌شده** ذخیره می‌شوند (AES-256-GCM، کلید در Android Keystore). توکن‌هایی که نسخه‌ی قبلی ذخیره کرده بود، در اولین اجرا خودکار رمز می‌شوند.
- اگر کلید Keystore از بین برود (مثلاً بعد از بازگردانی پس از ریست کارخانه)، باید توکن را دوباره وارد و Worker را دوباره بسازید؛ در این حالت دکمه‌ی «ساخت Worker» دوباره نشان داده می‌شود.

### نکته‌ها
- تست IP تمیز نشان می‌دهد یک IP همین الان از این شبکه به Worker شما می‌رسد؛ تضمین نمی‌کند تونل زیر فیلترینگ پایدار بماند.
- فایل پیکربندی خود هسته (`clubflare.json` در حافظه‌ی خصوصی برنامه) هنوز UUID را به‌صورت متن ساده دارد، چون هسته آن را می‌خواند.
- هسته‌ی Clubflare: <https://github.com/clubapp8/Clubflare>.
