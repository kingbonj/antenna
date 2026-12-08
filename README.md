# Antenna

Private release archive for the Antenna Android app. It contains the release documentation and checksums. The signed installers are attached to the GitHub releases.

## Download v1.0.4

Sign in to GitHub with an account that has access to this repository. Download the APK and its checksum from the release assets.

- [Antenna-1.0.4.apk](https://github.com/kingbonj/antenna/releases/download/v1.0.4/Antenna-1.0.4.apk)
- [SHA256SUMS](https://github.com/kingbonj/antenna/releases/download/v1.0.4/SHA256SUMS)

| APK detail | Value |
| --- | --- |
| Package ID | `net.programmierecke.radiodroid2` |
| Version name and code | `1.0.4` and `101` |
| Minimum Android version | Android 7.0 (API 24) |
| Target Android API | 37 |
| Signing certificate SHA-256 | `ac48107c4c25bf93f186fe2a544afb650a0eea851d351924f313cd4f91328789` |

## Verify and install

Keep both downloads in the same directory. On Linux, run the commands below. On Windows, use `Get-FileHash .\Antenna-1.0.4.apk -Algorithm SHA256` in PowerShell and compare the result with [the checksum in Git](releases/1.0.4/SHA256SUMS).

```sh
sha256sum -c SHA256SUMS
apksigner verify --verbose --print-certs Antenna-1.0.4.apk
```

`apksigner` comes with the Android SDK Build Tools. Its `Signer #1 certificate SHA-256 digest` should match the certificate fingerprint in the table.

Open the verified APK on an Android device, or run `adb install Antenna-1.0.4.apk` with a device connected and USB debugging enabled. To update an existing installation from this archive, use `adb install -r Antenna-1.0.4.apk`. If Android reports a signature conflict, check the existing app’s signing certificate before changing the installation.

Earlier versions are available on the [releases page](https://github.com/kingbonj/antenna/releases). See [the release and signing guide](docs/releasing.md) for the steps to archive future builds.
