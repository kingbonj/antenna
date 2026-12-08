# Releasing Antenna

## Signing key and update identity

The Windows signing directory for Antenna is `%LOCALAPPDATA%\Antenna\Signing`. Keep the existing release key and its credentials in secure storage outside GitHub. Use that same key to sign future APKs intended to update installations made from this release.

For each APK update, keep the package ID `net.programmierecke.radiodroid2`, increase `versionCode` beyond the version being updated, and confirm that the APK signer’s SHA-256 certificate fingerprint matches the fingerprint recorded when the first release was archived. [v1.0.0 README](https://github.com/kingbonj/antenna/blob/v1.0.0/README.md)

If Play App Signing is enabled, compare the fingerprint of the installed or distributed app with the app signing certificate in Play Console. Google Play may sign its distributed APKs with a different key from the one used for uploads. [Android app signing documentation](https://developer.android.com/studio/publish/app-signing)

## Archive a release

The in-app checker reads the public GitHub `releases/latest` endpoint and compares the three numeric parts of a tag such as `v1.0.11` with the installed version name. Use a published release with a stable `vMAJOR.MINOR.PATCH` tag and mark it latest. Keep the source commit used for the build in the release notes. A documentation-only change can be pushed to main independently.

1. Build and sign the release APK on the build machine. Give it a versioned filename in the form `Antenna-<version>.apk`. Record the source revision alongside the release notes. The v1.0.0 APK records build revision `4325633ab3eb9e1f7f3afb19d281cc0e89bf1c9d` in its embedded metadata.
2. From the directory holding that APK, run `apksigner verify --verbose --print-certs <filename>` and check the certificate. Run `sha256sum <filename> > SHA256SUMS` and then `sha256sum -c SHA256SUMS`. Use the filename alone so the manifest also works after downloading both files into a new directory. [APK signature verification reference](https://developer.android.com/tools/apksigner)
3. Test a fresh install and an in-place update from the previous archived APK on a test device. Confirm that the app launches and that the update retains existing app data.
4. Commit the checksum as `releases/<version>/SHA256SUMS` and update the README download links and release metadata. Push the documentation, tag that commit `v<version>`, then push the tag.
5. Create the GitHub release in `kingbonj/antenna` for that tag. Attach the signed APK and `SHA256SUMS` as release assets. Download both into a clean directory using `gh release download <tag> --repo kingbonj/antenna`, then repeat the checksum and signature verification against those downloaded files.

6. Confirm that an unauthenticated request to [the endpoint Antenna uses](https://api.github.com/repos/kingbonj/antenna/releases/latest) returns the new tag and both assets. On a prior installation, use **Settings → Other → Check for Antenna updates**.

The source includes CI definitions in [workflow templates](workflow-templates/). Fork maintainers who distribute their own builds should register their Android OAuth client and point the update checker at their own release repository. [Google account setup](google-account.md)
