# Start here

**Klipino 2.0.1, code 22, Android 11+.** Klipino was named ClipHistory (app id app.cliphistory) until version 1.4.9. Klipino 2.0.1 updates 2.0.0 in place. Klipino uses `app.klipino` and installs separately from ClipHistory.

Use the signed release from https://github.com/saroo98/klipino/releases. See `VERIFICATION.md` for current build and device evidence. The source archive includes no private signing key.

## On your Windows computer

1. Download and **extract the whole ZIP**. Do not run the script inside Windows' ZIP preview. A short local folder such as `C:\Users\YourName\Klipino` is suitable.
2. Double-click **`BUILD_WINDOWS.cmd`**. It asks before downloading missing build tools. Read and respond to the Android SDK licence prompts. It does not need to root or access your phone, and it does not upload the source.
3. A successful run creates **`Klipino-<version>.apk`** and its checksum, using the version in `app/build.gradle.kts`. A failed run leaves an error and `build-windows.log`; do not treat an old APK as a newly successful build.

The first build needs an internet connection and may download substantial development tools. Subsequent builds can reuse them. The release uses the pinned toolchain through the official Gradle wrapper; build and release checks are recorded separately.

## On your Pixel — after the build succeeds

Open the generated APK on your phone and use Android's installation prompts. Start Shizuku, open **Klipino**, tap **Allow access**, and allow the Shizuku request.

Open **⋮ → Diagnostics → Run connection test**. It temporarily replaces the current Android clipboard with harmless test text. It does not insert that test into your saved history. Read the result in Diagnostics.

Go to **Settings → Quick access → Add the Klipino tile**. In 2.0.0, look for **Clipboard**. Keep your existing keyboard selected. Copy normal text in other apps; open Klipino from the icon or tile to retrieve it. Tap a saved item to copy it and return, then paste normally.

On Android 11–12, the app explains how to drag **Klipino** into Quick Settings using Edit. On these versions, blocking screenshots also hides Recents previews; the separate Recents control requires Android 13+.

Tap **View** on an entry to read it whole; holding an entry selects it. Use **Settings → Appearance** for System, Light, or Dark. Turn off **Settings → Return after copying** to stay in the app after copying.

Open **Settings** for duplicate handling, recovery, reboot resumption, explicit Start/Stop, optional battery guidance, floating or full-history tile mode, screen privacy, motion and welcome options.

Coming from ClipHistory: Klipino starts with an empty history. History saved in ClipHistory 1.4.9 cannot be moved to Klipino yet, because 1.4.9 has no backup or export. Tap **Allow access**, then stop ClipHistory's recorder so that only one app records your copies. Uninstalling ClipHistory deletes the history it holds.

After a restart, unlock the phone and check whether Shizuku is running. Start on boot can fail, so start Shizuku manually if needed. Enabled recovery attempts reconnection once Shizuku is available and Android permits it. Otherwise reopen Klipino and reconnect. Copies made before reconnection cannot be recovered. Step 7 of the setup guide in **Help & privacy**, After a restart, explains the steps.

Screenshots and screen recording are allowed by default. Turn on **Block screenshots** to block them. Recents hiding can be controlled separately on Android 13+; on Android 11–12 it follows screenshot blocking. Version 1.3 migrates saved history to v2, so downgrading to older releases is unsupported. Update with the same signer without uninstalling to preserve history.

Version 1.4 encrypts saved history and migrates it to v3. Allow Shizuku during the first conversion so the previous writer can be stopped safely. Do not downgrade afterward. **Settings → Privacy** controls source-marked sensitive text. Such text, like a password, is saved by default, shown with a lock and found by search. **Hide sensitive text**, **Exclude sensitive text from search** and **Auto-delete sensitive text** change that, and **Skip passwords and other sensitive text** stops saving it; all four are off on a new install. Encryption is always enabled.

For future Android apps, follow the [complete F-Droid guide](docs/F_DROID_ANDROID_GUIDE.md).

## Keep these files

Keep the project and especially the hidden **`.signing`** folder created on your PC. Its key and password are needed for future app upgrades without uninstalling. Do not share that folder or password.

For a build failure, the useful file is **`build-windows.log`**. For a phone integration issue, use **⋮ → Diagnostics → Copy report**. Do not send clipboard contents, private signing files or passwords.
