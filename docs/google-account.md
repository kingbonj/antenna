# Connect a YouTube account

Radio, podcasts and public YouTube audio work signed out. Account linking in the **Play build** adds read-only access to subscribed channels, owned playlists and liked videos. YouTube Music shows playlists and likes categorized as music.

## Using an APK that is already registered

Open **Settings → YouTube account → Connect Google account**. Select your account, approve read-only YouTube access and look for **Connected as** when you return. Choose the starting view for YouTube and YouTube Music here. Use **Disconnect YouTube** to revoke access. If revocation fails, **Remove local link** clears the link on the device. You can review remaining grants in [your Google Account](https://myaccount.google.com/connections).

## Registering your own build

If you build or distribute Antenna yourself, **configure your own Google Cloud project and Android OAuth client**. The Google account picker can recognize a listener even when the installed app still needs registration. Listeners using an already configured APK only need to grant consent.

1. Create or select the Google Cloud project you control. Keep it selected for all the following steps. [Create a project](https://console.cloud.google.com/projectcreate)
2. Enable **YouTube Data API v3**. [API Library](https://console.cloud.google.com/apis/library/youtube.googleapis.com)
3. In **Google Auth Platform**, choose **Get started** and configure the app name, support email and developer contact. Select **External** if people outside your organization will use the app. Keep the publishing status at **Testing** for development. Under **Audience → Test users**, add the exact Google account you will select on the phone. [Branding](https://console.cloud.google.com/auth/branding) · [Audience](https://console.cloud.google.com/auth/audience)
4. Under **Data Access → Add or remove scopes**, add and save `https://www.googleapis.com/auth/youtube.readonly`. [Data Access](https://console.cloud.google.com/auth/scopes)
5. Under **Clients → Create client**, choose **Android**. Enter the installed app’s package name and the SHA-1 fingerprint of the certificate that signed it. Create separate clients for debug and release signatures if you use both. [Android OAuth clients](https://console.cloud.google.com/auth/clients)
6. Install the matching Play-flavor APK on a device with Google Play services and connect through Antenna’s Settings. Google matches the package and signing certificate. A generic API key cannot authorize access to a private library. There is no client secret or API key to paste into Antenna.

| APK | Registration details |
| --- | --- |
| Official GitHub release | Package `net.programmierecke.radiodroid2`, signing SHA-1 `61:04:CB:15:9E:4D:13:92:CD:83:5F:A1:2B:D9:52:94:31:BA:2D:E0`. |
| Your debug build | Use the installed application ID and the debug SHA-1 from `./gradlew :app:signingReport` or `gradlew.bat :app:signingReport`. |
| Your release | Use your application ID and the SHA-1 from `apksigner verify --print-certs your-release.apk`. For Play App Signing, use the app-signing certificate Google uses for distribution. |

**If the popup closes without connecting**, check the installed APK’s identity, the selected test account, and that the API and client belong to the same project. Status 8 is a generic Play services internal error. Antenna retries once. If a linked account hits the API quota, check the project’s shared allowance. Before enabling access for a public audience, review Google’s OAuth publishing and verification requirements. [Android authorization](https://developer.android.com/identity/authorization) · [YouTube quotas](https://developers.google.com/youtube/data/getting-started#quota) · [Google Auth Platform](https://support.google.com/cloud/answer/15544987)
