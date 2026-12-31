# SONIQ — All in One Media Player

A responsive dark-purple local media player for audio and video files selected by the user.

## Features
- Add multiple audio and video files
- Select a folder (browser-supported directory picker) to add supported media
- Search the current library by filename
- Separate Music and Videos filters
- Audio play/pause, previous/next, seek and volume controls
- Shuffle and repeat-current-track controls
- Three-band bass, mid and treble equalizer using Web Audio API (where supported)
- Video playback in an in-app overlay and Picture-in-Picture where supported
- Sleep timer
- Installable PWA shell and offline caching of the app interface
- Responsive mobile and desktop layout

## Publish with GitHub Pages
1. Open **Settings → Pages** in this repository.
2. Under **Build and deployment**, select **Deploy from a branch**.
3. Choose branch **main** and folder **/(root)**, then press **Save**.
4. Wait for GitHub Pages to publish the site. The Pages URL will appear in that section.

## Browser and Android limitations
- A website cannot silently scan all phone storage. Users must select files or a folder and grant browser access.
- File access is session-based; reselect media after a page reload.
- Codec support depends on the browser and device hardware.
- Background playback, PWA installation, equalizer behavior and Picture-in-Picture vary by platform/browser.
- The playlist controls are a lightweight session feature; playlists are not yet stored permanently.
- This repository is a web/PWA project, not a native Android APK. Full Android MediaStore scanning, persistent background service, system audio focus, advanced subtitles and system-level equalizer require a separate Android implementation.

## Privacy
Selected files are played locally using browser object URLs. SONIQ does not upload selected media to a server.

**SONIQ — Your media. Your moment.**
