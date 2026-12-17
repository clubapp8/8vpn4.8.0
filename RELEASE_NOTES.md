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
