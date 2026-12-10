# Antenna

<img src="app/src/main/ic_launcher-playstore.png" width="128" alt="Antenna launcher icon">

Antenna plays internet radio, podcasts and public YouTube audio on Android. It is developed by Nebletech Industries as a fork of RadioDroid, created by Alex Segler and the RadioDroid contributors.

Antenna is licensed under the [GNU General Public License, version 3](LICENCE). See the [attribution and modification notice](NOTICE.md).

[Download the latest signed Android release](https://github.com/kingbonj/antenna/releases/latest) · [Google account setup](docs/google-account.md) · [Changelog](CHANGELOG.md) · [Privacy](PrivacyPolicy.md)

## Install and update

Download the `Antenna-<version>.apk` asset on a device running Android 7.0 or newer and open it. If Android prompts you, allow your browser or file manager to install the APK. Install future releases over the existing app to retain settings, favorites and offline audio. Each release includes a checksum.

Antenna checks GitHub at most once a day when opened. Under **Settings → Other**, you can disable that check or tap **Check for Antenna updates**. When an update is available, Antenna opens its release page so you can download it.

## Screenshots

| Station discovery | Podcast search | YouTube Music library | Settings |
| --- | --- | --- | --- |
| ![Popular, local and top-rated station shelves](docs/screenshots/stations.webp) | ![BBC Global News search results in podcast cover view](docs/screenshots/podcasts.webp) | ![Cassette and vinyl covers for My playlists and Liked music](docs/screenshots/music-category-art.webp) | ![Appearance, playback and account settings](docs/screenshots/settings.webp) |

## Radio and favorites

Swipe across station shelves or open **See all**. The toolbar has search and a filter icon for country, language and genre. Tap a star to save a station. Favorites has its own search and cover/list switch. Add a private stream by URL, edit its details later, or import and export favorites as an M3U playlist.

Starting a station from Favorites or from search sets the list used by Next and Previous. If a saved station fails, the player can try another entry. After a directory refresh, Antenna can offer to remove missing directory favorites. Manually entered streams are preserved.

## Playback and appearance

Expand the mini-player for playback controls and track information. Seek within podcast episodes and on-demand YouTube audio. Android media controls, background playback and picture-in-picture let you switch apps while listening. The speaker icon selects the phone, a Google Cast receiver in the Play build, a UPnP/DLNA renderer or a configured MPD server. A remote receiver needs network access to the selected stream.

In Settings, choose a Gruvbox light or dark theme and accent, or configure a station alarm with a time and repeat schedule. The player also offers a sleep timer. Stations without a supplied image can use genre artwork, a symbol with your choice of background color, or an image imported from your device.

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

Use the toolbar section icon to switch between **YouTube**, **YouTube Music** and **Offline audio**. The adjacent cover/list button changes how results appear. Channel and playlist covers use thumbnails where available. The Music library’s cassette opens **My playlists** and the vinyl record opens **Liked music**.

To save an on-demand item, open its options and choose **Save audio offline**. Downloads use resumable chunks. Open **Offline audio** to check progress, play a completed item or remove it. Live streams require a connection.

Open **YouTube** in the bottom bar to search YouTube videos or YouTube Music songs. You can also paste a watch, Shorts, live video or youtu.be link into the search field. Antenna sends an available public audio-only stream to its native media player. Playback supports the Android media controls and continues in the background. Live playback on the phone requires a separate public audio feed from YouTube.

In either build, **Settings → Ad blocking** controls network filtering for native YouTube and YouTube Music requests. It includes EasyList, optional EasyPrivacy and Acceptable Ads, and custom HTTPS lists. You can update enabled lists manually or have Antenna check them daily. The player uses saved rules offline and retains the previous rules if an update fails.

Antenna applies the URL-blocking subset of Adblock Plus filter syntax to requests it makes, including media redirects. Browser cosmetic rules and scripts require a web page. URL filtering cannot remove ads mixed into the requested audio or filter traffic made by a separate receiver.

### YouTube account authorization

**Building or distributing your own APK? Configure your own Google Cloud project, enable YouTube Data API v3, and create an Android OAuth client for your package and signing certificate.** Listeners using a registered APK grant permission from inside Antenna. [Follow the Google setup guide](docs/google-account.md).

On the signed Play build, connect under **Settings → YouTube account**. The link grants read-only YouTube Data API access. After linking, YouTube opens on subscribed channels and YouTube Music opens on a library of owned playlists and liked videos categorized as music. Choose a separate starting view for each tab under **Settings → YouTube account**. Saved albums and personal music uploads are outside this integration. Both builds use signed-out public search and playback, independently of account authorization.

## Podcasts and sharing

Open **Signals** from the bottom navigation bar. In the podcast section, use the magnifying glass to search Apple Podcasts. The toolbar section menu opens **Subscriptions**, **Downloads** and **Add by RSS**. Open a show to subscribe or browse its episodes. Use an episode's menu to download it, then play it under **Downloads**. Unsubscribing keeps episodes you've downloaded until you remove them.

Use **Share** on a station, episode, YouTube item or the Now Playing screen to copy its link or open the Android share sheet. Previously saved radio recordings are still available in the device's Music folder.

## Signals feeds

Use the Signals toolbar menu to open **All Signals**, **Feeds** or **Saved articles**. All Signals brings followed podcasts and RSS articles together. When searching, use **Articles** for your reading library or **Feeds** to find publishers. Choose **Add feed or website** to preview RSS, Atom or JSON Feed links. The feed menu imports and exports OPML and refreshes the public feed directory. Antenna searches a local copy of the directory and downloads updates from GitHub. Browsing and searching the directory require no account or API key.

For more results, enter a publisher or topic in **Feeds** and tap **Find more feeds online**. Antenna uses Feedrule’s public index to find English-language feeds by topic or keyword. Select a result to preview the original publisher feed before following it. [Feedrule's public index](https://feedrule.github.io/indexer/)

Open an article to share it, visit its publisher or save it offline. **Settings → Signals** sets refresh frequency, plain-text or formatted downloads, automatic saving, full public article fetching, images, unmetered downloads and the storage limit. Offline voices support **Listen**. Optional related search uses local article text. Tap the sparkle icon to summarize the text in the reader. Antenna uses an installed on-device model when available and can show key excerpts or the exact page changes. [Android on-device summarization](https://developers.google.com/ml-kit/genai/summarization/android)

Choose **Save topic feed** in article search to follow the same keywords as new items arrive. Topic feeds can filter by source, exclude words, group related coverage, alert on new matches or save them offline when network settings allow. Open **Topic feeds** from the Signals section menu to browse or edit them.

Choose **Watch a web page** in the Feeds overflow menu, enter the public URL and preview the section to follow. Signals records the selected section and posts an item with added and removed text when it changes. Watches use the same checking and notification settings as feeds. Topic feeds and page watches are stored on the device.

Use **Manage** next to **All feeds** to edit a followed feed or remove several at once. Feed settings cover check interval, alerts and automatic removal after a specified number of days. **Settings → Signals** has a default lifetime for new feeds. When a feed is removed, downloaded articles stay in **Saved articles**. RSS alerts appear on the Settings bell and in the **New RSS articles** Android channel. Articles with similar headlines can show related coverage, and edited articles can show their previous version.

The directory combines feed names, topics and public subscription links from three CC0 catalogs. Feedspot's public lists help identify additional English-language publishers across countries and topics. Antenna verifies those feeds and uses the publishers' own RSS or Atom URLs. [Plenary](https://github.com/plenaryapp/awesome-rss-feeds) · [StreamSphere](https://github.com/Martinviv/rss-sources) · [Tidings RSS](https://github.com/fuxiaoai/tidings-rss) · [Feedspot public directory](https://rss.feedspot.com/)

To rebuild the directory, clone the three source catalogs and run the following from the Antenna checkout with the paths to those clones. The validator checks for a readable feed with at least one item. Add `--extend` to retain existing URLs and validate only new ones. To add entries from [the publisher list](tools/signals_publisher_feeds.json) alone, run `python tools/update_signals_directory.py --extend --validate`.

```sh
python tools/update_signals_directory.py <plenary-path> --streamsphere <streamsphere-path> --tidings <tidings-path> --validate
```

## Subscription notifications

Under **Settings → Notifications**, choose which updates to receive for podcasts, YouTube and YouTube Music. Checks run while Antenna is open or playing, once an hour by default. Choose an interval between 15 minutes and 12 hours or turn checks off. The first check for each subscription records existing releases silently. YouTube and YouTube Music alerts require a linked account. Antenna checks up to 24 subscribed YouTube channels per cycle and rotates through larger subscriptions lists.

Tap the bell in the Settings toolbar to open the inbox and clear unread updates. **Android notification settings** controls device alerts and sounds. App icon badges depend on your launcher.

## Home-screen players

Open your launcher’s widget picker and choose Antenna’s **Minibar**, **Medium player**, or **Large player**. Choose the station, YouTube item, podcast episode, podcast series, or Favorites to play. All three resize in both directions and adapt their layout to the space available. The artwork and Antenna logo open the app.

The widgets use Antenna’s media session for playback. Medium and large layouts also provide previous and next controls for collections, or skip back and forward for seekable items. Series widgets cache episodes and refresh their feeds periodically.

## Station directory backup

Antenna tries the available Radio Browser mirrors, then falls back to the last saved results for the same request or the offline station directory. Pull down to refresh a station list, category list or search after reconnecting. This downloads a fresh offline directory of up to 2,000 popular stations that Radio Browser last marked as working. The app keeps the previous directory if the download fails or returns too few stations or countries. New installs start with the bundled directory.

Run `python tools/refresh_station_directory.py` from the repository root to refresh the bundle used by new installs. The script checks station count and country coverage before replacing it.
