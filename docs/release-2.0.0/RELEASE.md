# Klipino 2.0

Find yesterday’s address, copy just the code from a booking, or paste a pinned reply without switching keyboards. Klipino keeps text and pictures encrypted on your phone and has no internet permission.

## What’s new since ClipHistory

- Find text across 5,000 recent copies by default. Give important entries a title, pin them or file them in coloured folders.
- Open Quick copy from the tile, notification or app shortcut. Pinned entries share one row above recent copies.
- Write and edit notes, merge selections and copy individual links, codes or addresses.
- Search Settings, choose which apps to skip and control how sensitive text is saved and shown.
- Back up history, pictures and settings with a password. Plain text exports leave out sensitive entries unless you include them for that export.

## Install or update

Download [Klipino.apk](https://github.com/saroo98/klipino/releases/download/v2.0.0/Klipino.apk) on Android 11 or newer. Follow the [setup guide](https://github.com/saroo98/klipino#set-up) for Shizuku in shell mode. No root is required.

**Coming from ClipHistory 1.4.9?** Keep it installed. Klipino is a new app. When Klipino says **Recording**, stop the old recorder. Copy important entries from ClipHistory one at a time, check them in Klipino and back them up before uninstalling ClipHistory. There is no automatic transfer.

**Already using Klipino?** Install the APK over your current release. Open it once and check for **Recording**. To find the next release, open **Settings → About → Updates on GitHub**. For alerts, choose **Watch → Custom → Releases** on the repository.

[Try the demo](https://saroo98.github.io/klipino/#demo) · [Verify the APK](https://github.com/saroo98/klipino/blob/v2.0.0/VERIFICATION.md) · [Report an issue](https://github.com/saroo98/klipino/issues)

## Release record

Klipino 2.0.0, version code 21, package `app.klipino`. Minimum API 30, target API 37. GPL-3.0-only with the additional terms in [NOTICE](../../NOTICE). Copyright (C) 2026 Saro Xizirnijad and Klipino contributors.

| File or check | Value |
| --- | --- |
| Signed APK | `Klipino.apk`, 3,715,133 bytes |
| APK SHA-256 | `29e304996cef9c7d6c4b1cf569fb09e8b13b61e9cc845d8f50c7452de4a54666` |
| Unsigned SHA-256 | `209c39ed2e6bef58c2f3854db59bc237da736291b87e33d40cbbafa1c3993a7c` |
| Signing certificate SHA-256 | `daa1229f6dc205668ccb0ffe53966110b8bef5ea69dcca1e8d8cdfc8cdbb366f` |

The download name stays fixed so the [latest stable download](https://github.com/saroo98/klipino/releases/latest/download/Klipino.apk) keeps working. Use the version-specific link above for reproducibility.

On 21 December 2026 the Windows build passed 387 unit tests and 123 source checks. Lint found zero errors, 28 debug warnings and 27 release warnings. The APK passed alignment and v3 signature checks. Its seven permissions exclude internet access.

On an isolated Android 16 emulator, the signed 1.5.0 to 2.0.0 update kept the app ID, installation time, pinned test note and recorder access. The recorder captured a new test copy. Searching Settings for “updates” found the About action, which sent the latest release URL to the browser. Earlier [device tests](../../DEVICE_TESTS.md) have different coverage. No physical phone was used for this candidate.

The public tag, release downloads, Pages deployment and F-Droid acceptance need separate checks after publication. [Reproduction instructions](../../VERIFICATION.md) · [F-Droid submission](../F_DROID_SUBMISSION.md)
