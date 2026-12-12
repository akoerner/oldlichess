oldlichess
--------------------

![GitHub](https://img.shields.io/badge/license-GPL--3.0-orange)

**oldlichess** is an unofficial hard fork of the old lichess.org mobile app,
[lichobile](https://github.com/lichess-org/lichobile), which was retired in
favour of a [rewrite](https://github.com/lichess-org/mobile). It exists for
people who still prefer the old client.

It is maintained by [akoerner](https://github.com/akoerner) at
[akoerner/oldlichess](https://github.com/akoerner/oldlichess), and is not
affiliated with or endorsed by lichess.org. Do not report bugs from this build
to the lichess issue tracker.

Differences from upstream:

* the end-of-life and "please upgrade" dialogs driven by `/api/status` are gone
* the API and socket endpoints are injected at build time, so the app can point
  at lichess.org (or anywhere else) without editing tracked files
* a containerised build that produces an installable APK with a single command
* renamed to `com.oldlichess`, so it installs alongside the official app

![lichess mobile screenshots](portfolio.png)

The app is written in [TypeScript](http://www.typescriptlang.org/), with
a bit of Kotlin and Swift.
It is a web application that accesses the native SDK, thanks to [Ionic capacitor](https://capacitor.ionicframework.com/).
The rendering library is [mithril.js](http://mithril.js.org/).
It talks to a native [Stockfish](https://stockfishchess.org/) engine, [supporting multiple variants](https://github.com/ddugovic/Stockfish), through a
[capacitor plugin](https://github.com/veloce/capacitor-stockfish).
Multi-variant chess library is brought by [a JavaScript version of scalachess](https://github.com/veloce/scalachessjs).

## Building with Docker

The `Dockerfile` pins the whole Android toolchain (JDK 17, SDK 32, build tools
32.0.0, NDK 23.1.7779620) so nothing has to be installed on the host. All you
need is Docker, plus `adb` if you want the `install` target.

    $ make build

The image build runs `npm ci`, the web build, `cap update android` and
`gradlew assembleDebug`. The container then copies the APK out:

    dist/oldlichess.apk

Install it on a connected device:

    $ make install

Other targets: `make shell` opens a shell in the build image, `make clean`
removes `dist/` and the image, `make package` tarballs the source tree.

The first build downloads the SDK and the NDK, so expect a large image and a
long run.

### Caching

Everything expensive lives in a layer above the source `COPY`, so editing the
app never refetches it:

| Layer | Holds |
| --- | --- |
| apt + `sdkmanager` | JDK 17, SDK platform, build tools, NDK |
| `npm ci` | node_modules, rerun only when `package-lock.json` changes |
| `make net` | the Stockfish NNUE net |
| `COPY android` + `gradlew assembleDebug` | the Gradle distribution, the maven artifacts from google() and mavenCentral(), and the compiled stockfish native objects |

That last layer is a throwaway build with no web assets in place. Its point is
that `android/` changes far less often than `src/`, so the real build after the
source `COPY` finds the NDK output already up to date and mostly repackages.
`android/build`, `android/app/build` and `android/.gradle` are in
`.dockerignore` so the second `COPY` cannot clobber them.

`make clean` removes the image and with it all of the above. To keep the
toolchain while forcing a rebuild, delete `dist/` and rebuild instead, or
`docker rmi` only dangling images.

Bumping `CMDLINE_TOOLS`, `ANDROID_PLATFORM`, `BUILD_TOOLS` or `NDK` reruns
`sdkmanager` and refetches the NDK. Editing anything gradle rebuilds the
native code.

### Build variables

| Variable | Default | Purpose |
| --- | --- | --- |
| `FREE` | `1` | Runs `patch-nonfree`, dropping Firebase and GMS. Sets the applicationId to `com.oldlichess.free`. Set to `0` to keep push notifications, which also needs a `google-services.json` in `android/app/`. |
| `API_ENDPOINT` | `https://lichess.org` | HTTP API the app talks to. |
| `SOCKET_ENDPOINT` | `wss://socket.lichess.org` | WebSocket endpoint. |
| `APP` | `oldlichess` | Base name of the APK written to `dist/`. |
| `PLATFORM` | `linux/amd64` | The NDK has no linux/arm64 host build, so this is emulated on Apple Silicon and correspondingly slow. |

For example, to build against a local lichess instance:

    $ make build API_ENDPOINT=http://10.0.2.2:9663 SOCKET_ENDPOINT=ws://10.0.2.2:9664

Both endpoints end up in the page CSP as well as in `window.lichess`, so they
have to be set at build time rather than in the app.

The APK is a debug build signed with Gradle's debug key. It installs over
`adb` but will not update an install of the official app, and vice versa: the
signature and, for free builds, the applicationId differ.

## Building on the host

### Required dependencies

* [node](http://nodejs.org) latest LTS version
* [ionic capacitor dependencies](https://capacitorjs.com/docs/getting-started/environment-setup)

**Android:**

* in addition to capacitor dependencies, [android ndk](http://developer.android.com/tools/sdk/ndk/index.html) for stockfish compilation (to install with Android Studio).

### Setup project

The lockfile pins mithril to a `git+ssh` URL. Without a GitHub SSH key, rewrite
it first:

    $ git config --global url."https://github.com/".insteadOf "ssh://git@github.com/"

Make sure to install all dependencies:

    $ npm install

Write an `appconfig.prod.json` with the endpoints you want:

    {
      "apiEndPoint": "https://lichess.org",
      "socketEndPoint": "wss://socket.lichess.org"
    }

Capacitor needs the web app before sync, so build it:

    $ APP_MODE=release APP_CONFIG=prod npm run build

Sync capacitor:

    $ npx cap sync

### Running in the browser

    $ npm run serve

Will serve assets at `http://localhost:8080`.
Once the server is up, browse to [http://localhost:8080/www](http://localhost:8080/www).

You should use a chromium based browser to be close to the android webview which
is based on chrome.

Be sure to [Toggle Device Mode](https://developers.google.com/web/tools/chrome-devtools/device-mode/)
or else you won't be able to click on anything.

### Running in a device/emulator

Be sure to install all the dependencies and follow the steps above in the [Setup
project section](#setup-project).

Stockfish embeds its default net with incbin, so the file has to be in
`node_modules/capacitor-stockfish/stockfish/src` before either platform
compiles the engine:

    $ npm run fetch-nnue

That script also copies the net into `ios/App/Pods`, which only exists after a
pod install. To fetch it without the copy:

    $ (cd node_modules/capacitor-stockfish/stockfish/src && make net)

#### Android

Using command line:

    $ npx cap run android

Using android studio:

    $ npx cap open android

More information available [here](https://capacitorjs.com/docs/android).

##### Free version

By default, the output APK will rely on [Firebase Cloud
Messaging](https://firebase.google.com/docs/cloud-messaging) to support push
notifications. However, it is possible to remove this dependency if you don't
care about push notifications.

To build the free version:

    $ npm run patch-nonfree
    $ npx cap update android
    $ cd ./android
    $ ./gradlew assembleDebug

#### iOS

You will need a `GoogleService-Info.plist` file in order to compile iOS project.
You can download a dummy one from the [firebase open-source project](https://raw.githubusercontent.com/firebase/firebase-ios-sdk/master/Firestore/Example/App/GoogleService-Info.plist).
Put it in the `ios/App/App/` folder.
Only debug builds are allowed with that example file. Push notifications
won't work, but you will be able to run the app on a simulator just fine.

Using command line:

    $ npx cap run ios

Using Xcode:

    $ npx cap open ios

More information available [here](https://capacitorjs.com/docs/ios).

## Advanced setup

See the [wiki](https://github.com/veloce/lichobile/wiki/Setting-up-the-app-using-a-local-setup-of-lichess).

## License

GPL-3.0-or-later, unchanged from upstream. See `COPYING.md` and `LICENSE`.
