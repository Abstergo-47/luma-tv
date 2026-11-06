# Luma

A calm home screen for Android TV and Google TV: your favourite apps over a wallpaper, with Continue Watching, the
clock and the weather, and no ads, sponsored rows or tracking. It needs no account and no other app.

## Requirements

|             | You need                                                                                                                                                                 |
| ----------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| TV          | Android TV or Google TV, Android 9 or newer, with **network debugging** turned on (Settings → Device Preferences → About: press _Build_ 7 times, then Developer options) |
| Computer    | macOS or Linux with [ADB](https://developer.android.com/tools/releases/platform-tools)                                                                                   |
| To build it | JDK 17 or newer, and the Android SDK build-tools and a platform (`android-34` or newer). No Gradle                                                                       |

## Install

Put the computer and the TV on the same network, then connect once (the TV asks you to allow it):

```bash
adb connect 192.168.1.50:5555   # your TV's address: Settings → Network
```

Install the APK from [Releases](../../releases), or build it and install it yourself:

```bash
git clone https://github.com/Abstergo-47/luma-tv.git && cd luma-tv
./build.sh                                  # writes dist/luma-tv.apk
adb install -r dist/luma-tv.apk
```

The build finds the Android SDK in `$ANDROID_SDK_ROOT`, `$ANDROID_HOME` or the usual install folders, and the JDK in
`$LUMA_JDK`, `$JAVA_HOME` or on the `PATH`. The first build creates a signing key in `.signing/`; keep it, or Android
will refuse to update Luma with a build signed by another key. `LUMA_KEYSTORE`, `LUMA_KEY_ALIAS` and `LUMA_KEY_PASS`
choose a different key.

## Make Luma your home screen

Open Luma, then Settings → _Default launcher_ → _Luma_. Android asks you to confirm (on Android 9, it opens the TV's
home app setting instead). Pick another launcher there to go back.

Some TVs, Google TV among them, keep opening their own launcher when you press Home. On those, switch the stock
launcher off from the computer. This keeps it installed with its data:

```bash
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
# the last line is the launcher Home opens now, for example com.google.android.apps.tv.launcherx/...
adb shell pm disable-user --user 0 com.google.android.apps.tv.launcherx
adb shell cmd package set-home-activity --user 0 dev.luma.tv/.MainActivity
```

On Google TV, check the first command again: if Home now opens `com.google.android.tungsten.setupwraith` (its setup
screen), switch that off the same way.

To go back, switch on again what you switched off, then choose the launcher in Settings → _Default launcher_:

```bash
adb shell pm enable com.google.android.apps.tv.launcherx
adb shell pm enable com.google.android.tungsten.setupwraith   # if you switched it off
```

`adb uninstall dev.luma.tv` removes Luma.

## License

[MIT](LICENSE). The downloadable photos in [`wallpapers/`](wallpapers/) are from the
[Plume Launcher](https://github.com/aradhyas8/Plume_Launcher) project and stay under GPL-3.0.
