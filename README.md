# StreamBox IPTV — compact TV interface + Xtream category model

- Android application ID: `com.streambox.iptv`.
- Arabic RTL interface for Android phone, Android TV and Google TV.
- Compact, aligned poster/channel cards; fixed responsive grid and a separate right-side category list.
- The `إضافة مصدر` control opens a right-side drawer. The drawer is hidden on startup and closes from its close button or the shaded backdrop.
- M3U URL and local M3U import remain available.
- Xtream login now loads categories first using `get_live_categories`, `get_vod_categories`, and `get_series_categories`, then loads their matching catalog endpoints (`get_live_streams`, `get_vod_streams`, `get_series`). Items are assigned to categories by `category_id`, so empty categories remain visible and the category list is not guessed from stream names.
- Live items retain `stream_id`, `stream_icon`, EPG channel ID when supplied, and the generated live URL. Movies retain stream ID/poster/stream URL. Series retain `series_id` and cover; `get_series_info` is requested only when the user opens a series.
- Server/account details are shown in the source drawer when returned by the provider. Provider field names vary, so unavailable fields display as unavailable.
- Native Android Media3 playback is retained for HLS, DASH, RTSP and progressive formats supported by the device. Playback still depends on valid URLs, server access, and device codecs.
- Android network bridge avoids browser CORS enforcement; it does not bypass authentication, provider rate limits, geo restrictions, TLS/DNS errors, or invalid URLs.

## Build

Upload the contents of this folder to the root of a GitHub repository and run `.github/workflows/build.yml`. It builds a debug APK and uploads the `StreamBox-APK` artifact. Package name: `com.streambox.iptv`.

This is a Gradle Android project with native Media3 dependencies; HTML-only APK wrappers cannot compile it.
