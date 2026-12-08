# ytm-rs for Android

A native Android app (Kotlin, Jetpack Compose, Media3) built on the same YouTube Music
plumbing as desktop ytm-rs, designed for phones. **Jams work across both:** a phone can host
a room that desktop ytm-rs users join, and the other way round.

## Features

| | |
|---|---|
| **Home** | Your YouTube Music home feed with mood chips, quick-pick song pages, endless scroll |
| **Explore** | New releases, charts, new music videos, moods & genres |
| **Search** | Live suggestions, recent searches, top result, filters (songs, videos, albums, artists, playlists, podcasts) |
| **Pages** | Albums, artists (top songs, albums, singles, videos, related, about), playlists with paging |
| **Player** | Background playback with notification, lock screen and headphone controls; full-screen player tinted by the artwork; queue (jump, reorder, remove, clear); shuffle, repeat; sleep timer |
| **Radio** | Tapping a song plays its radio, like YouTube Music; autoplay continues when the queue runs out |
| **Lyrics** | Synced lyrics from LRCLIB (tap a line to seek), YouTube Music's own as a fallback |
| **Library** | Sign in with Google: playlists, liked songs, albums, artists, history; like songs, save to playlists, subscribe |
| **Jam** | Listen together: host or join with a 6-letter code or link, guests add songs and (if allowed) control playback, drift correction to within 350 ms |
| **Links** | Opens `ytm-rs://jam/…` and `grapedjuice.github.io/ytm-rs/jam/?c=…` jam links, music.youtube.com and youtu.be links, and text shared to it |
| **Audio** | Opus or AAC from YouTube's visionOS client (no PO token or cipher), HLS fallback, loudness normalization |

### Not in the mobile app

Desktop-only parts of ytm-rs aren't ported: AirPlay/Chromecast sending, Discord presence,
Last.fm/ListenBrainz scrobbling, Spotify transfer, song recognition, the 30 themes and
karaoke styles, the equalizer, downloads and music videos.

## How it works

- `api/InnerTube.kt`: the `WEB_REMIX` client for browsing (as `src/ytmapi.rs`) and the visionOS
  and iOS Producer player clients for streams (as `src/innertube.rs`).
- `api/Parse.kt`, `api/Music.kt`: reading YouTube Music's responses (as `src/ytm.rs`).
- `playback/`: ExoPlayer with `ytm://<videoId>` URIs resolved to stream URLs only when a song
  plays; a `MediaSessionService` for background playback.
- `jam/`: the jam relay's protocol (as `src/jam.rs`) and the host/guest logic (as `src/ui/jam.rs`).
  Same relay, same room codes, same `Track` JSON, so mixed phone/desktop rooms work.
- `auth/Account.kt`: Google sign-in through a WebView; requests are signed with `SAPISIDHASH`
  like desktop's. Cookies stay in the app's private storage.

## Build

Needs the Android SDK (platform 37) and JDK 17+ (Android Studio's bundled JBR works).

```bash
cd mobile/android
./gradlew assembleDebug
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`. Install it with
`adb install -r app/build/outputs/apk/debug/app-debug.apk`, or open `mobile/android` in
Android Studio and run it.

Tests: `./gradlew testDebugUnitTest`.
