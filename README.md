# SONIQ — All in One Media Player

A responsive, dark-purple local media player web app for playing audio and video files selected by the user.

## Features
- Local audio and video file selection (multiple files)
- Separate Music and Videos filters
- Audio playback controls: play/pause, previous/next, seek and volume
- Shuffle and repeat-current-track controls
- Video playback in an in-app overlay
- Picture-in-Picture where supported by the browser
- Sleep timer
- Responsive layout and installable PWA shell
- No account, upload, or external media server required

## Run locally
Open `index.html` in a modern browser, or serve this folder using a local static web server. For PWA installation and service-worker offline caching, use HTTPS (GitHub Pages works) or localhost.

## Publish with GitHub Pages
1. Open **Settings → Pages** in this repository.
2. Under **Build and deployment**, choose **Deploy from a branch**.
3. Select **main** and **/(root)**, then Save.
4. Wait for GitHub Pages to publish the site.

## Important browser limitations
SONIQ plays files the user explicitly selects. Browsers do not allow a website to silently scan all phone storage. Supported codecs depend on the browser and device. Background playback, Picture-in-Picture, and PWA installation vary by platform. This web project is not a native Android APK; full Android library scanning, persistent background service, system equalizer, and advanced gesture controls require a separate Android app implementation.

## Privacy
Selected media is played locally in the browser. This app does not upload media to a server. File access is session-based; reselect files after a page reload.

---
**SONIQ** — Your media. Your moment.
