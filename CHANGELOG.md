# Changelog
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/).

## [Unreleased]

## Antenna releases

| Release | Changes |
| --- | --- |
| [1.0.26](https://github.com/kingbonj/antenna/releases/tag/v1.0.26) | Added background subscription checks that run hourly by default, subject to Android’s battery and network conditions. All Signals now puts articles first and shows unseen podcast episodes below them. Both sections collapse, and episode read status is independent of playback. |
| [1.0.25](https://github.com/kingbonj/antenna/releases/tag/v1.0.25) | Added a Suggested stations row with all official Rainwave and Nightride FM channels, Liquid DOS, and Liquid Doom. Each station has its own artwork, and Rainwave track titles come from the official schedule when the stream leaves them blank. |
| [1.0.24](https://github.com/kingbonj/antenna/releases/tag/v1.0.24) | Redesigned the Android home-screen players with edge-to-edge cover art, an uncropped cover, clearer controls, and layouts that adapt as the widget resizes. |
| [1.0.23](https://github.com/kingbonj/antenna/releases/tag/v1.0.23) | Signals opens in Unread only, loads feed timelines in batches of 40, and adds a toolbar action to mark all articles in the selected feed or across all followed feeds as read. |
| [1.0.22](https://github.com/kingbonj/antenna/releases/tag/v1.0.22) | Added optional online search across Feedrule’s public index of English-language feeds and expanded the offline Signals directory to 1,521 feeds. |
| [1.0.21](https://github.com/kingbonj/antenna/releases/tag/v1.0.21) | Added a blank line between paragraphs in Signals articles and offline text downloads. The bundled directory now includes 1,438 feeds. |
| [1.0.20](https://github.com/kingbonj/antenna/releases/tag/v1.0.20) | Fixed publisher thumbnails in Signals lists and images in the article reader, with broader support for RSS, Atom and JSON Feed artwork. |
| [1.0.19](https://github.com/kingbonj/antenna/releases/tag/v1.0.19) | Added topic feeds, public page watches, a one-tap Summary action and pull-to-refresh across media lists. |
| [1.0.18](https://github.com/kingbonj/antenna/releases/tag/v1.0.18) | Improved text contrast across all Gruvbox themes, including the Signals unsubscribe dialog. |
| [1.0.17](https://github.com/kingbonj/antenna/releases/tag/v1.0.17) | Branded Signals icons, separate feed and article search tabs, bulk feed management, optional feed expiry, and All views for Signals and YouTube. |
| [1.0.16](https://github.com/kingbonj/antenna/releases/tag/v1.0.16) | Added Signals with account-free feed discovery, offline articles, RSS alerts, OPML and an updated podcast cover layout. |
| [1.0.15](https://github.com/kingbonj/antenna/releases/tag/v1.0.15) | Added a theme-colored bell to the Notifications row in Settings. |
| [1.0.14](https://github.com/kingbonj/antenna/releases/tag/v1.0.14) | Configurable podcast, YouTube and YouTube Music subscription alerts, with an unread inbox and Android notification channels. |
| [1.0.11](https://github.com/kingbonj/antenna/releases/tag/v1.0.11) | Bundled cassette and vinyl illustrations for the YouTube Music library. |
| [1.0.10](https://github.com/kingbonj/antenna/releases/tag/v1.0.10) | Station filters, podcast sections, YouTube Music and offline audio moved into the toolbar. |
| [1.0.9](https://github.com/kingbonj/antenna/releases/tag/v1.0.9) | Resumable offline audio downloads, a toolbar cover/list switch, channel and playlist thumbnails, and more room for widget artwork. |
| [1.0.8](https://github.com/kingbonj/antenna/releases/tag/v1.0.8) | GitHub update checks, cover views, additional Gruvbox accents and offline YouTube audio. |
| [1.0.6](https://github.com/kingbonj/antenna/releases/tag/v1.0.6) | Fixes to rapid favorite skips, widget rendering, settings, alarm selection and proxy handling. |
| [1.0.4](https://github.com/kingbonj/antenna/releases/tag/v1.0.4) | Signed Android update using the original Antenna release certificate. |
| [1.0.0](https://github.com/kingbonj/antenna/releases/tag/v1.0.0) | First archived signed Antenna APK. |

## RadioDroid history

The entries below record the upstream project before the Antenna fork.

## [0.86] - 2023-09-28
### Added
- Auto stop support for auto start-play

### Changed
- Enabled android tv again
- Distribute package as AAB on play store from now on
- Sorting of entries from loaded files is now the same as the file

## [0.85] - 2023-09-27
### Fixed
- Building works again
- File dialog on android 13 uses system dialog and works now

### Added
- Translations: norwegian(nb), basque(eu)

### Changed
- Server fallback should work now even when the server return 502

## [0.84] - 2020-12-28
### Added
- Refreshable favorites and history lists
- Mark removed stations red, and broken stations yellow
- Translation updates
- Adaptive launcher icon
- Testing framework
- Stop button to MPD
- Very basic android TV support
- LastFM Api key changeable by user in settings menu

### Fixed
- Recording in android 10
- Correctly display audio players in list of external play
- Play audio warnings as music and not as alarm
- False negatives in hls stream detection

## [0.83] - 2020-04-15
### Changed
- "Remove from favorites" usability
- Track history with icons disabled (#774)

### Fixed
- Added fallback if dns resolve does not return anything
- Fix state updating of record button (#785)
- Show previously picked time when editing alarm's time (#784)
- Start recording after storage permissions are granted (#783)

## [0.82] - 2020-03-07
### Fixed
- Audio focus on pause
- Sudden stop of playback after it beeing resumed after connection loss

### Changed
- Swap station name and track name in full screen player

## [0.81] - 2020-03-03
### Added
- Export history to m3u

### Fixed
- Make sure all.api.radio-browser.info is not used directly
- Play time in fullscreen player
- Some crashes
- Stop notification relaunch after stop
- External player interactions
- Autostart of notification

### Changed
- Library: material 1.2.0-alpha05
- Library: gson 2.8.6
- Library: cast 18.1.0
- Library: lifecycle 2.2.0
- Library: searchpreference 2.0.0

## [0.80] - 2020-02-10
### Added
- Fullscreen player
- Password support for MPD
- Show warning for use of metered connections
- Flag symbols in countries tab
- History of the played tracks
- Stations search now shows results as you type
- Option to resume on wired or bluetooth device reconnection

### Fixed
- Connection issues with android 4 for most people

### Changed
- Library: OKhttp 3.12.8
- Library: Cast 18.0.0
- Use countrycode field from API instead of country field
- Reworked user interface for MPD which now allows explicit management of several servers
- Improved user interface of recordings

### Removed
- Server selection from settings. There is an automatic fallback now.
- Old main server is not used anymore (www.radio-browser.info/webservice)

