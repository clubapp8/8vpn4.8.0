<div align="center">

<img src="banners/github-banner-en.png" alt="8 VPN" width="100%">

**English · [فارسی](README.fa.md) · [日本語](README.ja.md)**

[![Latest release](https://img.shields.io/github/v/release/clubapp8/8vpn?label=latest%20release&logo=github)](https://github.com/clubapp8/8vpn/releases/latest)
[![Telegram](https://img.shields.io/badge/Telegram-@Clubapp8-26A5E4?logo=telegram&logoColor=white)](https://t.me/Clubapp8)
[![License](https://img.shields.io/badge/license-AGPL--3.0-blue)](LICENSE)
![Version](https://img.shields.io/badge/version-10.8-brightgreen)
![Platform](https://img.shields.io/badge/platform-Android%208%2B-3DDC84?logo=android&logoColor=white)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)

</div>

---

# 8 VPN — English

A lightweight Android VPN client built on the **Aether** core, with **sing-box** (libbox) as the default TUN engine and **hev-socks5-tunnel** as the fallback.
Jetpack Compose, Material 3, dark by default, English and Persian (RTL).

📢 Telegram channel: <https://t.me/Clubapp8>

## Latest release

⬇️ **[Download the latest version](https://github.com/clubapp8/8vpn/releases/latest)**: opens the newest release on GitHub, with the APK files under *Assets*.

## Features

- **Firefox VPN** (new in 8.8): a fourth core next to Aether, Psiphon and Tor. Sign in with your own free Firefox Account (the app links to <https://accounts.mozilla.org>, <https://accounts.firefox.com> and a temporary mail, <https://boomlify.com>, for making one). Server: Auto, Fast or a country you choose. It runs alone (**Firefox**) or behind Aether (**Aether → Firefox**: Mozilla is reached through Aether, HTTP/2 is used then), with the same Auto / Fast / chosen-country server options.
  - **Sign in with the browser**: if the sign-in form is refused (Mozilla's security check, a blocked network, a Google/Apple account) the app offers Mozilla's own sign-in page, inside the app; a button below the form opens it any time. The password never reaches the app.
  - **Account management**: order (up/down), turn each account on or off, update its data, "use now" while connected, and the percent of data after which the next account takes over.
  - **Daily usage chart** per account (or all together, 7 or 30 days), counted from the data left on each account. Light bars drawn on a plain Canvas.
  - **Low-data alert**: a notification when an account passes the percent you choose (default 90%) and when the active account changes. The ongoing notification also shows the data left.
  - **Backup and restore** of the accounts between devices: saved with the system file picker and locked with a password you choose (AES-256-GCM).
- **Clubflare** (new in 9.8, much extended in 9.9): a fifth core. It sends your traffic through a Cloudflare Worker in your own free Cloudflare account (sign up at <https://dash.cloudflare.com/sign-up>). Add the account in **Settings → Clubflare** (name, Account ID and an API token made with the **Create API token** button, which pre-selects only the permissions the app needs), press **Deploy**, and the app uploads the Worker for you. Since 9.9 you can also **Update Worker** (same address and UUID, no new Worker each time), delete it, find and remove old Workers left by earlier builds, check today's request usage against the free 100,000-a-day limit, attach your own domain when workers.dev is blocked, scan Cloudflare ranges for clean IPs, tune the fragment size and delay, set several ProxyIPs, a cover site and a separate SNI/ALPN, and reach Cloudflare's API through ECH when it is blocked. **If you deployed with an older version, press Update Worker once** to get the new Worker (early data, DNS over HTTPS for port 53, ProxyIP list). Updating replaces the Worker's settings with the ones saved in the app, so a ProxyIP list or cover site you typed by hand in the Cloudflare dashboard must be entered in the app first.
  - **Clean IPs**: Cloudflare entry IPs the app connects to (IPv4, IPv6 or `[IPv6]`, optional `:port`). Required on Android, because the core cannot look up the Worker address itself.
  - **Test clean IPs** button: opens a real TLS + WebSocket connection to your Worker through each IP and shows the response time. *Keep working IPs only* drops the dead ones and puts the fastest first.
  - **Fragment the TLS handshake** (on by default) and an optional **ProxyIP exit** for sites that are hosted on Cloudflare.
  - **Encrypted secrets**: the API token and the Worker's UUID are stored with AES-256-GCM, with a key in the Android Keystore. Tokens saved by an older build are encrypted on the first start.
  - Carries **TCP only** (no UDP or QUIC) and offers SOCKS5 only (no HTTP proxy). Several accounts are supported; one is active.
- **Two modes**: VPN (the whole device goes through the tunnel) or Proxy-only (a local SOCKS5 and optional HTTP proxy). The VPN / Proxy choice and the route switcher live in **Settings**, so the home screen stays clean.
- **Route switcher**: Aether, Aether → Psiphon, Aether → Tor, Psiphon only, Tor only, and the reverse routes (Psiphon → MASQUE, Tor → MASQUE).
  Aether protocols: MASQUE, WireGuard, WARP-in-MASQUE (Gool), WARP-in-WARP (Gool classic) and MASQUE-in-MASQUE. Psiphon has region and mode selection, Tor has bridge options including **custom bridges** (obfs4 and webtunnel lines in a fixed-size scrollable box, with a button to get bridges from the Telegram bot @GetBridgesBot and paste them).
- **Smart reconnect**: reconnects when the core dies, when pings fail, or when the network changes (Wi-Fi ↔ mobile data). It retries with a fresh gateway scan, or goes back quickly to the last working gateway.
- **Custom endpoint**: set your own gateway `IP:port` (outer and inner hop) and skip the scan.
- **Share the proxy with other devices**: let a laptop or another phone use the SOCKS5 / HTTP proxy through your hotspot or USB tethering. The *Share SOCKS5 and HTTP* section lists every address you can connect to in one box (tap to copy), with separate switches for HTTP on this phone and for other devices.
- **One address for everything**: *Share everything on one address* gives SOCKS5 and HTTP on a single port (default `1830`) that always carries the **final output** of the connected mode (Aether, Aether → Psiphon, Aether → Tor, Psiphon only or Tor only).
- **Split tunneling**: include only selected apps or exclude them.
- **Routing rules**: block list and direct list (domains, IPs, CIDR, ports), custom DNS inside the tunnel, upstream proxy (`socks5://` or `http://`).
- **Pause and resume**: the Stop button turns the VPN off while the core keeps running, so Start resumes at once.
- **Tuning**: scan level, obfuscation profile, IP version, performance profile, TUN MTU, TCP buffer, ping interval and failure count, connection attempts and delay, extra Aether arguments.
- **Live info**: ping, download/upload speed, link speed, exit IP with country flag, the reason of the last drop, and logs you can copy or share.
- **Update check**: checks the latest GitHub release from the About screen. It never downloads or installs anything by itself.
- **Collapsible settings**: General, Split tunneling, Core and protocol, Routing, Psiphon, Tor, Share SOCKS5 and HTTP, Advanced and Clear cache are separate sections, and a logs button sits at the top of Settings.
- **Home-screen widget** (connect / disconnect, data left, 7-day mini chart) and a **long-press shortcut** on the app icon that connects or disconnects.
- Quick Settings tile (toggle the VPN from the status bar), start on boot, battery-optimization shortcut, dynamic color (Android 12+), dark / light theme.
- English and Persian UI with full RTL support.

## Screenshots

<p align="center">
  <img src="screenshots/01-home.jpg" width="180" alt="Home, connected">
  <img src="screenshots/02-settings.jpg" width="180" alt="Settings sections">
  <img src="screenshots/03-share.jpg" width="180" alt="Share SOCKS5 and HTTP">
  <img src="screenshots/04-light-theme.jpg" width="180" alt="Light theme">
  <img src="screenshots/05-about.jpg" width="180" alt="About">
</p>

## How it works

```
VPN mode:    apps -> VpnService (TUN) -> sing-box (gVisor stack) -> SOCKS5 127.0.0.1:1819 -> Aether / Psiphon / Tor -> internet
Proxy-only:  apps -> SOCKS5 127.0.0.1:1819 (or HTTP 127.0.0.1:1822) -> Aether / Psiphon / Tor -> internet
```

Ports: SOCKS5 `1819` (configurable; Clubflare listens on it too), Tor `1820`, Psiphon `1821`, optional HTTP `1822` (configurable), shared single address `1830` (configurable, listens on `0.0.0.0` by default).

**TUN engines** (Settings → VPN engine):

- **sing-box** (default): DNS is answered by sing-box (DNS over TCP through the proxy). For Psiphon and Tor, non-DNS UDP is refused at once, so apps fall back from QUIC to TCP.
- **hev-socks5-tunnel**: the lightweight alternative. The app falls back to it automatically if the sing-box library is missing or fails to start.

## Engines and credits

<img src="banners/engines-banner.png" alt="Engines" width="100%">

| Component | Role | Link | License |
|---|---|---|---|
| **Aether** (CluvexStudio) | Core engine used for every route | <https://github.com/CluvexStudio/Aether> | AGPL-3.0 |
| **sing-box** (libbox) | Default TUN engine (gVisor stack) | <https://github.com/SagerNet/sing-box> | GPL-3.0 with extra terms |
| **Psiphon** (psiphon-tunnel-core) | Censorship circumvention route | <https://github.com/Psiphon-Labs/psiphon-tunnel-core> | GPL-3.0 |
| **Tor** | Onion routing route | <https://www.torproject.org> | BSD-3-Clause |
| **Lyrebird** | Tor pluggable transports (obfs4, webtunnel) | <https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird> | BSD-3-Clause |
| **Firefox VPN core** (ClubWizard by clubapp8, uses Mozilla's servers) | Firefox VPN route | <https://github.com/clubapp8/ClubWizard> | GPL-3.0 |
| **Clubflare** (clubapp8) | Clubflare route: SOCKS5 to a Worker in your own Cloudflare account | <https://github.com/clubapp8/Clubflare> | see the repository |
| **hev-socks5-tunnel** | Fallback TUN → SOCKS5 engine | <https://github.com/heiher/hev-socks5-tunnel> | MIT |

> Please check each upstream repository for its current license terms.

## Notes

- Firefox VPN is an unofficial client. Firefox and Mozilla are trademarks of Mozilla; 8 VPN is not made or endorsed by Mozilla. Use only accounts you are allowed to use and follow Mozilla's terms.

- Aether is AGPL-3.0, so this project is AGPL-3.0 too (see [LICENSE](LICENSE)).
- The Firefox VPN core, ClubWizard (GPL-3.0, <https://github.com/clubapp8/ClubWizard>), is downloaded and built from its own repository by the workflow, including its Android runner (`cmd/fxcore`); no part of it is kept in this repository. It is credited in the app under Settings → Firefox VPN and About.
- Aether's trademark policy asks derivative products to use their own name and branding, so the app is named **8 VPN** and the core is only credited.
- The Psiphon region list is static; the real set depends on Psiphon's servers.
- Custom Tor bridges only support obfs4, webtunnel and plain bridges; other transports are skipped.
- Sharing the proxy lets anyone on the same hotspot or Wi-Fi network use it. Use a strong hotspot password and turn sharing off when you are done.
- Clubflare needs your own Cloudflare account and follows Cloudflare's terms. The Worker is created in your account and stays there when you remove the account from the app. The API token is used only to manage the Worker. The token button asks for *Workers Scripts: Edit* and *Account Analytics: Read* (usage check); the custom-domain button adds *Zone: Read* and *DNS: Edit*, and only if you use that feature.
- The Clubflare core is downloaded and built from <https://github.com/clubapp8/Clubflare> by the workflow (`clubflare_repo` and `clubflare_ref` inputs). The Worker uploaded by the app is `app/src/main/assets/clubflare-worker.js`, a copy of the Worker in that repository: keep the two in sync.
- The clean IP test shows that an IP reaches your Worker from this network now. It cannot promise that the tunnel stays up under filtering.
