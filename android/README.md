# SONIQ Native Android

Native Android starter for SONIQ. It requests Android media-library permission, lists local audio and video indexed by Android MediaStore, and uses AndroidX Media3 playback through a MediaSessionService.

## Build APK
The repository GitHub Actions workflow **Build SONIQ Android APK** builds a debug APK. Open the Actions tab, select the latest successful run, then download the **SONIQ-debug-apk** artifact.

This is an initial native build. Library access follows Android permissions and MediaStore indexing; it does not scan private app folders or bypass user permissions. Video playback UI, persistent playlists, subtitles, and a configurable equalizer are planned follow-up features.
