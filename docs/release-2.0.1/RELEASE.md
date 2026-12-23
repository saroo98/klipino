# Klipino 2.0.1

- If Shizuku or Shizuku-Next refuses access once, tap **Allow access** to try again. The setup guide also explains what to check when a Xiaomi, Redmi or POCO phone limits ADB access.
- If Android force-stops Klipino before the first connection, reopening Klipino still shows how to install or start the helper.
- In Quick Settings, look for the **Klipino** tile. Searching Settings for **Clipboard tile** still finds it.

To update from Klipino 2.0.0, install [Klipino.apk](https://github.com/saroo98/klipino/releases/download/v2.0.1/Klipino.apk) over the existing app. [Verify the APK](../../VERIFICATION.md).

## Release record

Klipino 2.0.1, version code 22, package `app.klipino`. Minimum API 30, target API 37. GPL-3.0-only with the additional terms in [NOTICE](../../NOTICE). Copyright (C) 2026 Saro Xizirnijad and Klipino contributors.

| SHA-256 | Value |
| --- | --- |
| Klipino.apk | `a972d491293efab1efe3b892e4b4c75c4840df37b80966d36bf0476b8ab65c3c` |
| Unsigned build | `114f565854bca95e8512264f2ec22afc01e8c4880d23d413e2ad73b4ea02fbc6` |
| Signing certificate | `daa1229f6dc205668ccb0ffe53966110b8bef5ea69dcca1e8d8cdfc8cdbb366f` |

On 23 December 2026, the Windows build passed 388 unit tests. Lint reported no errors, 28 debug warnings and 27 release warnings. The APK passed alignment and v3 signature checks. The signing certificate and seven permissions match 2.0.0. Klipino has no internet permission.

We installed the signed 2.0.0 APK over 1.5.0, then updated to 2.0.1 on a Redmi Note 8 (Android 11), Redmi 13C (Android 15) and Galaxy A15 (Android 17). All three kept their installation identity, history limits, saved, pinned and filed counts, permissions and tile placement. Each recorded a new test copy from another app and found it in search.

On an Android 14 emulator, the signed upgrade kept two test entries, a pin and a custom history limit. The existing tile opened Quick copy under its new name. On Android 17, a recorder stopped before the update stayed stopped until **Start recorder** was tapped. A copy made while stopped stayed out of history.

The Xiaomi limited-ADB warning could not be reproduced on these devices. The guide explains the separate manufacturer setting. Klipino still requires approval in the helper.
