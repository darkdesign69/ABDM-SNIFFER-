# Changes from AB Download Manager (Apache 2.0, see LICENSE)

- Android only: desktop modules and upstream CI removed.
- Browser link detector: `android/app/.../pages/browser/MediaSniffer.kt` and `SniffedList.kt`.
- Captured `Range` headers are no longer passed to downloads.
- Upstream update check turned off; package id `com.abdownloadmanager.sniffer`.
- `android/app/repo.keystore` is a public signing key (password `android`).

Not supported: DRM video, DASH (`.mpd`), encrypted or fMP4 HLS, YouTube.
