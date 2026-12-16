# AndroidApkBuild — Personal Website to Android Builder

A personal-use Android app builder. It runs only when you manually start a GitHub Actions workflow. There is no public builder website, database, or Supabase integration.

## Build from an Android phone

1. Open the repository's **Actions** tab.
2. If GitHub asks, enable Actions for this repository.
3. Select **Build Personal Android App**.
4. Tap **Run workflow** and keep the branch as `main`.
5. Enter your website's full HTTPS URL, app name, package ID, version name and version code.
6. Choose APK, AAB, or both. Choose whether the Android back button navigates inside the website, whether the app uses fullscreen, and whether website downloads are allowed.
7. Tap **Run workflow**. When it finishes, open the run and download the file under **Artifacts**.

## Signing and testing

- If all four signing secrets are configured, the workflow creates signed **release** APK/AAB files.
- If no signing secrets are configured, it creates automatically signed **debug** APK/AAB files for installation and testing. Debug builds are not intended for Play Store publication.
- If you want persistent release updates, create a new keystore on a trusted device and add these repository secrets under **Settings → Secrets and variables → Actions**:
  - `ANDROID_KEYSTORE_BASE64`
  - `ANDROID_KEYSTORE_PASSWORD`
  - `ANDROID_KEY_ALIAS`
  - `ANDROID_KEY_PASSWORD`
- Never upload a keystore or signing password into the repository. The keystore inside the original starter ZIP is treated as compromised and is not included.
- Keep the same new keystore safely backed up for every future release of the same app.
- Increase the version code for every new release.

## Included behavior

- Website loads in a native Android WebView.
- HTTPS URLs only; same-site navigation remains in the app and external links open in the browser.
- Optional Android back navigation, fullscreen mode, and file downloads.
- Custom launcher icon: upload your square or rectangular PNG to `assets/app-icon.png` on the `main` branch. The build automatically resizes it for Android launcher densities; if the file is absent, an icon is generated from the app name.
- App configuration is generated privately inside the GitHub Actions runner; it is not committed back to the repository.
- No user database, payment logic, wallet integration, or Supabase project is used.

## Notes

This is a starter builder. Test the APK on your phone with your actual website before relying on it. Some websites may block WebView, require special login redirects, file upload handling, push notifications, or native integrations; those capabilities are not promised by this initial version.


## RRGD888 website app detection

The WebView exposes one read-only JavaScript marker, `window.RRGD888Android.getAppMarker()`, returning `RRGD888_ANDROID_APP_V1`. The website uses this only to suppress its browser APK-download bottom sheet inside the installed app. The bridge has no native actions and exposes no account, wallet, payment, file, or database access.

After this native change is committed, build a new APK from **Actions → Build Personal Android App** using the same website URL, package ID, app name, and signing setup as the existing app. Install/update that new APK to activate the detection. Previously installed APKs do not contain this bridge and will continue to be treated as ordinary browsers by the website.
