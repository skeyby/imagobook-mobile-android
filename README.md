# ImagoBook for Android

Native Kotlin and Jetpack Compose photo and video client for OpenBook. This first Android prototype uses ImagoBook Mobile iOS as its product reference.

## Run locally

Open this directory in Android Studio and sync Gradle. Select the **app** configuration and a phone running Android 10 (API 29) or later with a browser. Run the app and enter the domain of an OpenBook instance that supports public OAuth registration. Both `social.example.org` and `https://social.example.org` use HTTPS. Explicit HTTP addresses are rejected.

The app ID is `it.brancatelli.imagobook.android`. The browser redirects to `it.brancatelli.imagobook.android://oauth/callback`. Keep the manifest and OAuth code in sync if changing the ID. No server secret or developer account is required to build the debug APK.

For the shell, follow the [Mac setup guide](docs/SETUP.md) and run from this directory.

```sh
./gradlew testDebugUnitTest assembleDebug lintDebug
./gradlew connectedDebugAndroidTest
./gradlew installDebug
```

Connected tests need a dedicated running emulator. They use simulated API responses and exercise Android Keystore and UI behavior. Use a separate device for live account testing. The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

To include the CameraX capture tests, use an isolated emulator with an emulated back camera and host audio disabled (`-camera-back emulated -no-audio`). These tests grant camera and microphone access on that emulator and capture temporary media. Run `./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.syntheticCamera=true` with that emulator selected.

On Android 13 and later, choose English, Finnish or Italian in the system app language settings. Earlier versions use the device language. English is the fallback. Italian UI tests use the test runner on Android 13+ or require an Italian emulator on older versions. Pass `-Pandroid.testInstrumentationRunnerArguments.screens=true` on a dedicated test emulator to save sample screens to Pictures/ImagoTests.

## Current scope

- Open Settings from the account menu to view your profile, manage blocked accounts, find instance contacts and policies, get app support or disconnect from the instance. Report another person’s post or comment from its menu. Block someone from a post, comment or the three-dot menu beside their profile picture. The profile menu also offers private and external sharing when neither account has blocked the other. Unblocking does not restore follows.
- Browser sign-in with PKCE, encrypted session restoration, token renewal and local sign-out.
- Personal timeline, visual attachment filtering, continuous pagination, refresh and explicit retry.
- Pull down at the top of Home, a profile, a hashtag or a post to refresh it. The account menu refreshes Home from any of those screens while keeping the current screen open. Refreshing a post checks the current content warning before reloading comments.
- Full-width photos, mixed carousels, muted inline video and sensitive content covers. Feeds, details and comments request full-size photos. Pinch up to 6× and pan with two fingers, or use the magnification accessibility action. Tap a feed photo to open its post. Use the three dots at the top right of the media in post detail for sharing and post actions. Detail shows local time, client, place, per-photo camera settings and one level of protected quotes when available. Swipe or use the arrows around the counter at the bottom of each carousel. Double tap a loaded photo or a video with hidden controls to toggle a like. An equivalent accessibility action is available. Confirmed reactions follow the post across screens.
- On Android 14 and later with a compatible display, visible photos and video posters request HDR when the decoder preserves an Ultra HDR JPEG gain map or a PQ/HLG color space from an AVIF image. HDR detection never triggers an extra download. On Android 14+, libavif handles full-range identity-matrix BT.2020 PQ and HLG AVIF photos to preserve their RGB channels.
- Tap a video to select it and show controls, even while another video is playing. Scrolling keeps the current video active until it leaves the viewport with a small margin. The fullscreen button at the bottom right expands the video. Use the same button or Android Back to return. The × hides the controls. The crossed-out eye covers sensitive content again and closes fullscreen playback. Video drafts support fullscreen preview too.
- Select an author or the identity in the account menu to open a profile. View the avatar, handle, biography and the instance’s visible photo and video posts, including shares. Profile information and the gallery have separate retry buttons when a read fails.
- Select the caption or **Apri post** to open the corresponding attachment, full Markdown text and paginated discussion. Write top-level text comments with Markdown and mentions. Use the post menu to boost, undo a boost or share. A missing comments endpoint is distinguished from an empty discussion. Back restores the source feed and carousel. Protected posts require fresh consent if their content changes.
- Swipe through original photos and videos in each comment or use the arrows around the page counter. Comment videos share playback with the post and start muted when visible. Other files open via explicit HTTPS links. Double-tapping a comment attachment leaves the post’s like unchanged.
- Tap a full `@username@domain` or hashtag in a caption, biography or comment to open an exact profile match or a photo and video feed for that tag. Relative Markdown links resolve against the original post, profile or comment URI. Web links require HTTPS. In full text, explicit email and phone links open a mail draft or the dialler for review. Links use the surrounding text color and show feedback on touch or focus.
- Follow profiles or hashtags. Profiles requiring approval show **Richiedi di seguire**. Inactive and suspended profiles cannot receive new requests. Tap the clock or checkmark on a profile to refresh the follow status, withdraw a pending request or unfollow. Unfollowing and withdrawal require confirmation and a fresh status check.
- On profiles and hashtags, the follow control sits to the left of the portrait or hash symbol. The share control on the right offers the system share sheet or a private message to a single OpenBook recipient. Tap the account avatar to see the instance host, open your profile, refresh Home or sign out locally. If loading the account fails, retry it independently of the timeline.
- Select the camera at the bottom of Home to open the CameraX viewfinder. Tap to focus, pinch or use the zoom buttons, and tap the zoom value to reset. Switch between **Foto** and **Video**. Microphone access is requested when starting a recording. Leaving the app stops recording. The system library remains available even if camera access is denied.
- Choose one or more photos and videos in the system picker. Use **+** to add more from the library or camera. Swipe or use the arrows to select an attachment, edit its alternative text, or use **•••** to move or remove it.
- A caption, audience and optional sensitive content warning apply to the entire carousel. The default audience is **Everyone**. **Everyone (outside World)** and **Followers only** are also available. Approximate location is optional and off by default.
- Imported HEIC/HEIF photos are converted to JPEG copies. Drafts are temporary. When discarding one you can go straight back to media selection. The app checks instance limits before adding more files and again before upload. To stop an upload, tap **Stop upload** and confirm. Confirmed publication returns you to Home. Keep the receipt open to monitor video processing or check your profile later. If delivery is uncertain, check for duplicates before submitting again.

In **Settings → Blocked accounts**, tap a name to open the profile. Tap the red lock beside the avatar and confirm to unblock the account.

In Settings, **Delete account** requests a code by email. An eight-digit code and final confirmation are required. Deletion applies across apps. Signing out only clears the local session. If the result is uncertain, check the account on the instance website.

See [product decisions](docs/KICKOFF.md), [architecture](docs/ARCHITECTURE.md), [API coverage](docs/API_COVERAGE.md) and [agent guidelines](AGENTS.md).

## Check the API contract

Run `python3 Scripts/check_api.py` with Python 3.9 or later. No third-party Python packages or account are required. The checker reads `../openbook/docs/api/openapi.json`. Use `--spec /path/to/openapi.json` for another checkout layout. It compares the version, SHA-256 and server operation inventory against [the baseline](docs/api-baseline.json).

Review upstream changes and adapt affected code and tests before running `python3 Scripts/check_api.py --record`. This replaces the baseline and regenerates the [test examples](app/src/test/resources/fixtures) from OpenAPI. Review both sets of changes.

## Provenance

[Guidelines](AGENTS.md) and [contract checker](Scripts/check_api.py) adapted from `imagobook-mobile-ios` at `ece1510`. The [source SVGs](design/brand) come from its `App/Assets.xcassets` and `App/AppIcon.icon/Assets`. The [original license text](docs/LICENSE-ios.txt) accompanies those materials. The Android vector drawables and adaptive icon are local to this project. The Android build is independent of the read-only iOS checkout.
