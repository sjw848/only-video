# MeeTube v3.9.0 reference integration notes

## Scope

MeeTube v3.9.0 is being used as a feature and architecture reference. Only Video keeps its existing interface and its own implementation. This branch does not copy MeeTube source files.

## Existing Only Video capabilities

- Android WebView wrapper with a persistent WebView holder during active playback.
- Native Media3 ExoPlayer service for local audio files.
- MediaSession controls for play, pause, seek, and app-owned queue navigation.
- A separate WebView playback service for the existing web player.
- Existing browser-side media import and direct-media URL handling.

## Changes in this branch

1. The native local-audio position ticker now runs only while the player is actively playing. It stops while paused or idle, avoiding repeated main-thread work.
2. Native local playback now opts into Media3 audio-focus handling, allowing Android to coordinate playback with other audio apps and interruptions.

## Follow-up work

- Verify notification and lock-screen controls on current Android versions.
- Test background playback through screen-off, app switching, audio interruptions, and queue navigation.
- Improve direct-media download reliability and progress handling for media the user is authorized to save.
- Keep any future download feature limited to direct files and sources that permit downloading; do not bypass platform access controls or DRM.

## Validation

The Android APK workflow is configured to build the native wrapper. A successful CI build is necessary but does not replace device testing.
