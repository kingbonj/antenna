# Antenna

<img src="app/src/main/ic_launcher-playstore.png" width="128" alt="Antenna launcher icon">

Antenna plays internet radio, podcasts and public YouTube audio on Android. It is developed by Nebletech Industries as a fork of RadioDroid, created by Alex Segler and the RadioDroid contributors.

Antenna is licensed under the [GNU General Public License, version 3](LICENCE). See the [attribution and modification notice](NOTICE.md).

[Download the latest signed Android release](https://github.com/kingbonj/antenna/releases/latest). Open Settings > Other > Check for Antenna updates to check again. Install over the existing app to retain settings.

## Build locally

Use JDK 17, the Android 17.2 SDK platform (`platforms;android-37.2`), and Android SDK Build-Tools 36.0.0. Set `JAVA_HOME` to the JDK and `ANDROID_HOME` to the Android SDK.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Play is the standard Antenna build for development, testing and distribution. It includes Google Cast and optional YouTube account linking. The command above produces one APK under `app/build/outputs/apk/play/debug/`. Release tasks also select Play by default. On Windows, use `gradlew.bat`. Antenna supports Android 7.0 (API 24).

The project retains Free as a fallback for devices without Google Play Services. To build and test it explicitly, run `./gradlew -PantennaFlavor=free :app:assembleDebug :app:testDebugUnitTest`. Its APK is under `app/build/outputs/apk/free/debug/`.

For internal browser testing, pass `-PwebPlayerPrototype=true` to a debug build. This opt-in adds GeckoView and requires Android 8.0 (API 26).

The web prototype has its own signed Adblock Plus extension and filter controls in its toolbar.

## YouTube audio

Open **YouTube** in the bottom bar to search YouTube videos or YouTube Music songs. You can also paste a watch, Shorts, live video or youtu.be link into the search field. Antenna sends an available public audio-only stream to its native media player. Playback supports the Android media controls and continues in the background. Live playback on the phone requires a separate public audio feed from YouTube.

In either build, **Settings → Ad blocking** controls network filtering for native YouTube and YouTube Music requests. It includes EasyList, optional EasyPrivacy and Acceptable Ads, and custom HTTPS lists. You can update enabled lists manually or have Antenna check them daily. The player uses saved rules offline and retains the previous rules if an update fails.

Antenna applies the URL-blocking subset of Adblock Plus filter syntax to requests it makes, including media redirects. Browser cosmetic rules and scripts require a web page. URL filtering cannot remove ads mixed into the requested audio or filter traffic made by a separate receiver.

### YouTube account authorization

The Play build uses Google's authorization prompt under **Settings → YouTube account**. To test a signed build, enable YouTube Data API v3 in its Google Cloud project and register an Android OAuth client with the build's application ID and SHA-1 signing certificate. Run `./gradlew :app:signingReport` for local build fingerprints. Add the account to the OAuth test users if the consent screen is in testing. The release APK uses the Android package `net.programmierecke.radiodroid2` and signing certificate SHA-1 `61:04:CB:15:9E:4D:13:92:CD:83:5F:A1:2B:D9:52:94:31:BA:2D:E0`.

The link grants read-only YouTube Data API access. After linking, YouTube opens on subscribed channels and YouTube Music opens on a library of owned playlists and liked videos categorized as music. Choose a separate starting view for each tab under **Settings → YouTube account**. Saved albums and personal music uploads are outside this integration. Both builds use signed-out public search and playback, independently of account authorization.

## Podcasts and sharing

Open **Podcasts** from the bottom navigation bar. Search Apple Podcasts or add a publisher's RSS feed by URL. Subscribed shows appear under **Subscriptions**. Use an episode's menu to download it, then play it under **Downloads**. Unsubscribing keeps episodes you've downloaded until you remove them.

Use **Share** on a station, episode, YouTube item or the Now Playing screen to copy its link or open the Android share sheet. Previously saved radio recordings are still available in the device's Music folder.

## Home-screen players

Open your launcher’s widget picker and choose Antenna’s **Minibar**, **Medium player**, or **Large player**. Choose the station, YouTube item, podcast episode, podcast series, or Favorites to play. All three resize in both directions and adapt their layout to the space available. The artwork and Antenna logo open the app.

The widgets use Antenna’s media session for playback. Medium and large layouts also provide previous and next controls for collections, or skip back and forward for seekable items. Series widgets cache episodes and refresh their feeds periodically.

## Station directory backup

Antenna tries the available Radio Browser mirrors, then falls back to the last saved results for the same request or the offline station directory. Pull down to refresh a station list, category list or search after reconnecting. This downloads a fresh offline directory of up to 2,000 popular stations that Radio Browser last marked as working. The app keeps the previous directory if the download fails or returns too few stations or countries. New installs start with the bundled directory.

Run `python tools/refresh_station_directory.py` from the repository root to refresh the bundle used by new installs. The script checks station count and country coverage before replacing it.
