# Privacy Policy for Antenna

Last updated 8 December 2026

Antenna streams radio, podcasts and public YouTube audio. Stations, favorites and playback history are stored on your device. The app contacts the station directory and the selected media provider to find and stream content.

## Podcasts and sharing

Podcast searches send your search terms and regional catalog selection to Apple Podcasts. Antenna contacts the podcast publisher to load a feed, stream an episode, or download audio. Series widgets periodically refresh the selected feed. Subscriptions and downloads are stored on the device. Sharing sends the selected content to the app you choose.

## YouTube

Public searches send your query and locale to YouTube or YouTube Music. Playback sends the chosen item ID to YouTube and streams audio from Google's media servers. These requests use a signed-out connection. Optional Google authorization in the Play build uses Google's consent prompt for read-only YouTube account access and stores the account link on your device. Opening a personal collection sends an account-scoped access token to Google’s YouTube Data API to retrieve subscriptions, playlists or likes.

Native ad filtering checks request URLs locally. Updating a filter list contacts its publisher at the configured URL. Antenna stores enabled lists and downloaded rules on the device.

## Subscription notifications

Signals stores article subscriptions, the reading index, read state and downloads on your device. It can download a public feed directory from GitHub. Article and built-in directory searches run locally. If you tap **Find more feeds online**, Antenna requests public Feedrule index files hosted on GitHub, which can include the topic in the requested URL. Feed previews and checks contact the publisher. If you enable full article or image downloads, Antenna contacts the corresponding publishers and image hosts. Experimental summaries use an available on-device Android model.

When subscription checks are enabled, Antenna periodically contacts subscribed podcast feeds while the app is open or playing. With a linked Google account and YouTube alerts enabled, it also sends the read-only access token to the YouTube Data API to check subscribed channels for new uploads. Antenna stores seen release IDs, inbox entries and their read status on the device. **Settings → Notifications** controls check frequency and lets you turn checks or Android alerts off.

## Permissions

Antenna uses network access for directories, streams, artwork and downloads. Local-network access and Wi-Fi multicast support discovery of receivers. Selecting a receiver sends it playback information. Android notification and media-playback permissions support background controls. Alarm and boot permissions support scheduled station playback. When you import artwork, Android’s file picker lets you choose the image.

## Offline audio and app updates

Saving YouTube or YouTube Music audio contacts the media provider and stores audio and a local download record on the device. Remove saved items under **Offline audio**. Google account linking and public audio downloads are separate operations. [Google account configuration and disconnection](docs/google-account.md)

When automatic update checks are enabled, opening Antenna can contact GitHub once a day to read the latest public release tag. A manual check makes the same request. You can change this in **Settings → Other**. Opening a release or downloading its APK contacts GitHub through your browser.

## Open Source Nature

The [Antenna repository](README.md) contains the app source code and build instructions.

## Links to Other Websites

Our app may contain links to other websites, for instance, radio websites or related resources. Note that these third-party websites are not operated by us, so we advise you to review the Privacy Policy of these websites. We have no control over and assume no responsibility for the content, privacy policies, or practices of any third-party websites or services.

## Changes to This Privacy Policy

While we do not foresee changes in our approach to privacy, we may update our Privacy Policy from time to time. We will notify users of any changes by posting the new Privacy Policy on this page.
