# AXION AdMob integration notes

This project has been modified to add Google Mobile Ads (AdMob).

## Ad placements and timing

- Banner ad: anchored adaptive banner at the bottom of the app's navigation shell.
- Interstitial ad: first becomes eligible after 5 minutes of foreground/active app time.
- Further interstitials: become eligible 10 minutes after the previous interstitial is dismissed.
- Interstitials are only attempted after a navigation destination changes. If an ad is not loaded yet, it waits for a later navigation transition.

## AdMob IDs

Release builds use the IDs supplied by the app owner:
- App ID: `ca-app-pub-3449812173238940~1437919646`
- Banner: `ca-app-pub-3449812173238940/7536424136`
- Interstitial: `ca-app-pub-3449812173238940/5008664841`

Debug builds use Google's official sample App ID and test ad-unit IDs. This is intentional: use test ads during development and do not click live ads while testing.

## Build

Open the project in Android Studio and allow Gradle sync to finish. Then build a debug APK with:

```bash
./gradlew assembleDebug
```

The debug APK is normally created at `app/build/outputs/apk/debug/app-debug.apk`.

A release build uses the production AdMob IDs. Configure the app's release signing key before distributing a release APK.

## Verification note

The source changes have been applied, but this environment does not have an Android SDK installed, so an APK build and device test could not be run here. Please build and test the debug variant in Android Studio first; it should show Google's test ads, not live ads.
