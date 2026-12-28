![SimpleScores: clean and modern sheet music management](docs/store/feature-graphic.png)

# SimpleScores

Clean and modern sheet music management for Android tablets, with a web app for organizing your library from a computer.

- **Mark up your music.** Simple controls: four pen colors, two highlighters, three widths and an eraser.
- **Bookmark pages.** Jump straight to movements and exercises.
- **Tag your library.** Organize and search by group, concert or anything else, and pin the tags you use most.
- **Turn pages hands-free.** Use a Bluetooth pedal, and choose which of its keys turn the page.
- **Sync and back up with Google Drive.** Connect once, and it happens by itself.
- **Manage your music from a computer.** Add, tag and bookmark scores in the browser at <https://brnzhg.github.io/SimpleScores/>.

| Marking up | Bookmarks |
|---|---|
| ![A score with the pen and highlighter controls](docs/store/tablet-1-markup.png) | ![Bookmarks for each movement, beside the score](docs/store/tablet-2-bookmarks.png) |
| **Tags** | **The web app** |
| ![Editing a score's tags](docs/store/tablet-3-tags.png) | ![The library in the web app](docs/web-library.png) |

There are no ads, no tracking and no server: your library stays on your devices and, if you connect it, in your own Google Drive. See the [privacy policy](https://brnzhg.github.io/SimpleScores/privacy.html).

## In this repo

- `android/`: the tablet app (Kotlin, Compose)
- `web/`: the web app (TypeScript, Effect, React). GitHub Actions tests and publishes it on every push to `main` that changes it.
- `docs/format.md`: the file format and sync rules both share
- `docs/store/`: the Play Store listing's text and pictures

## Building

Needs a JDK (17 or newer) and the Android SDK, with its path in `ANDROID_HOME` or `android/local.properties`.

```sh
cd android
./gradlew testDebugUnitTest   # unit tests
./gradlew installDebug        # install on the connected tablet or emulator
```

To start an emulator: `emulator -avd <name> -gpu host`. (Software graphics can crash it at startup.)

The web app needs Node 22 or newer.

```sh
cd web
npm install
npm run dev                             # http://localhost:5173, using your real Drive
npm test                                # unit tests
npm run build                           # a static site in web/dist
npm run test:browser -- some-score.pdf  # drives the build in Chrome, with a stand-in for Drive
```

## Releasing

`./gradlew bundleRelease` makes `android/app/build/outputs/bundle/release/app-release.aab` for the Play Store. Raise `versionCode` in `android/app/build.gradle.kts` first, since Play takes each number once. The upload key is read from `~/.local/share/simplescores-signing/signing.properties` (`storeFile`, `password`, `alias`), or from the path in the Gradle property `simplescores.signing`. Without it the bundle is unsigned.

## Google sign-in

Sync needs a Google Cloud project with the Drive API on and two OAuth clients. For the tablet app, one of type Android with the package name and the signing key's SHA-1. For the web app, one of type Web application listing the site's address as an allowed origin; its ID goes in `web/src/auth.ts`. Client IDs are public, and neither app uses a client secret.
