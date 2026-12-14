# Mulfet TV

Mulfet TV is an iPhone app for browsing and watching movies and series. Titles, artwork and
details come from TMDB and the Cinemeta catalog. Playback runs in a built-in web player: it tries
[VidRift](https://vidrift.net) first and moves on to backup servers on its own when one fails, so
the viewer only sees a Mulfet TV loading screen.

## Building the iPhone app

The IPA is built by GitHub Actions on a macOS runner (`.github/workflows/ios-ipa.yml`).

1. Add a repository secret named `TMDB_API_KEY` (Settings → Secrets and variables → Actions).
2. Push to `main`, or run **Mulfet TV iOS IPA** from the Actions tab.
3. Download the `MulfetTV-iOS-IPA` artifact. The IPA is unsigned: install it with a sideloading
   tool such as Sideloadly or AltStore, which signs it with your Apple ID.

The app source is in `mobile/` (Kotlin Multiplatform and Compose Multiplatform). The player is in
`mobile/composeApp/src/commonMain/kotlin/com/mulfet/tv/player/`.

## Credits and license

Mulfet TV is based on [Notflix](https://github.com/DaoeZ/notflix), which is built on
[NuvioMobile](https://github.com/NuvioMedia/NuvioMobile). Like them, it is licensed under the
GNU General Public License v3.0; see [LICENSE](LICENSE).
