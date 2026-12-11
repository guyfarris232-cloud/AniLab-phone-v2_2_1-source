# AniLab (Android phone edition)

This is the AniLabTV project reworked for phones. Data, API and playback code (`data/`, `KyotoRepository`, player logic) are unchanged; only the UI and manifest were adapted.

## Phone changes
- **Navigation:** top tab bar -> bottom navigation bar with icons (Home, Explore, For You, My List, Search).
- **Layouts:** 16dp screen margins (was 48dp), 120x180dp poster rows, poster grids with 3+ columns that keep a 2:3 shape, full-width hero poster with the title/buttons over a bottom fade, smaller headings.
- **Touch:** press-in feedback on posters/buttons, full-width bottom sheets, back arrow on the details screen. Long-press a poster for options.
- **Orientation:** app screens are portrait; the player is sensor-landscape with immersive (hidden) system bars.
- **Manifest:** no Leanback launcher / TV banner / "no touchscreen" feature flags; normal phone launcher entry.
- **Version:** 2.0.1. Package name is still `com.xo.anilab` (installing replaces the TV build).

---

# AniLabTV + Kyoto (merged)

This is the AniLabTV Kotlin app merged with KYOTO playback code so playback happens **inside this app** (no redirect to the external KYOTO player app).

## What was changed
- Kept AniLabTV UI/content source (`https://anilab2.amdapi.click/api/`) for home/explore/search/details/my-list.
- Integrated KYOTO API client (from decompiled `com.kyotoplayer`, base `https://api.kyotoplayer.com/`) as internal data source for stream resolution:
  - `data/kyoto/KyotoModels.kt`
  - `data/kyoto/KyotoApi.kt`
  - `data/kyoto/KyotoClient.kt`
  - `data/kyoto/KyotoRepository.kt`
- Added in-app player: `ui/PlayerActivity.kt` (Media3 ExoPlayer) with episode list panel and D-pad controls.
- Updated `ui/PostActivity.kt` `play()` to launch internal `PlayerActivity` instead of launching external player package via `playerConfig`.
- Added Media3/Retrofit/Gson dependencies and player manifest entry/theme.

## Playback flow
1. User opens a title in AniLabTV (AniLab post ID).
2. Play launches internal `PlayerActivity`.
3. PlayerActivity uses KYOTO API: `episodes` -> `servers` -> `stream`.
4. Stream URL is played with ExoPlayer inside the app.

## Kyoto signing/header flow (reverse-engineered from libkyoto.so)
Extracted from `com.kyotoplayer.security.NativeSigner` + okhttp interceptor (`w8`) + native `libkyoto.so`:

- Signed endpoints use these headers:
  - `Accept: application/json`
  - `os-version: <Build.VERSION.SDK_INT>`
  - `app-id: com.kyotoplayer`
  - `app-version: 135`
  - `device-model: <Build.MODEL>`
  - `X-Kyoto-Ts: <unix_ts + server_offset>`
  - `X-Kyoto-Nonce: <random 16 bytes, base64url no padding>`
  - `X-Kyoto-Sig: <hex hmac-sha256>`
- `/update` is sent with base headers but without signature headers (per original interceptor).
- Canonical string (newline-joined): `METHOD_UPPER + "\n" + encodedPath + "\n" + sha256Hex(bodyBytes) + "\n" + ts + "\n" + nonce + "\n" + "135"`
- Native signing algorithm: `HMAC-SHA256(derivedKey, canonical).hexLower()`
- Native key derivation:
  - `keyA` = 32-byte embedded constant XOR-decoded by `(i*73+41)&0xff`
  - `certMaterial` = SHA-256 of APK signer certificate DER (from APK signing block v2/v3)
  - `derivedKey` = `HMAC-SHA256(keyA, certMaterial)`

Reproduced in: `app/src/main/kotlin/com/xo/anilab/data/kyoto/KyotoSigner.kt` (and wired via `KyotoClient.kt`).

Verification (real request): signed `POST https://api.kyotoplayer.com/update` returns `200 {"update":"none","version":133}`.
Note: in this Termux/network environment, other Kyoto endpoints still return Cloudflare 403 challenge pages even when signed; `/update` proves the signature/header flow is correct. Runtime behavior may depend on network/Cloudflare risk policy.

## Debug (added)
- In-app debug log: `ui/Debug.kt` (`DebugLog`) captures Kyoto request/response + player flow.
- Open debug log: long-press **Play** on details screen, or long-press player title/status, or choose **Debug log** on player error sheet.
- HTTP debug includes method/path, status/content-type, and basic OkHttp logs.

## Notes
- The AniLab post ID is passed as the KYOTO series ID (same ID the original external player intent received).
- If KYOTO has no episodes/server/stream for a title, the player shows an error (no external redirect).
- Original package/app remains `com.xo.anilab`.

## 2.1.0
- New player screen (back/title/quality top-left, download/CC/external top-right, rewind-play-forward centre, seek bar + time bottom-left, Episodes/Server/speed/quality pills bottom-right).
- Each title remembers its server (dub/sub #1/#2) and quality; Continue Watching reopens on them.
- New Settings tab: default server (default Dub 2) and default quality (default 360p).
- Downloads: single episode or whole season as one ZIP, saved to Downloads/AniLab (foreground service + notification).

## v2.2.0 - slow-internet downloads
- Episode picker: type `1,3,6, 8-10`, `5-` (to the end) or `all` (Persian/Arabic digits work too).
- Downloads are cached on disk as they arrive (HLS segments / 512 KB file blocks) and survive app kills, crashes and dead connections.
- Several parallel connections (Settings > Parallel connections), adaptive back-off, wait-for-network, link refresh when signed URLs expire.
- Settings > Downloads & cache: pause / resume / cancel, cache size, Wi-Fi only, auto-resume on app open.
