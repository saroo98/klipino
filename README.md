<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/klipino-dark.svg">
    <img alt="Klipino" src="branding/klipino.svg" width="300">
  </picture>
</h1>

<p align="center">
  <strong>A truly premium clipboard for Android.</strong><br>
  <strong>100% free forever.</strong>
</p>

<p align="center">
  Search and paste without leaving your app.<br>
  Customise every detail, from folder colours to where Quick copy opens.
</p>

<p align="center">
  <strong>Completely offline. Ad-free. No telemetry.</strong><br>
  Your data is never collected or used for training.
</p>

<p align="center">
  <a href="https://github.com/saroo98/klipino/releases/latest/download/Klipino.apk"><img src="docs/readme/download.svg" height="48" alt="Download the latest Klipino APK for Android 11 or newer"></a>
  &nbsp;
  <a href="https://saroo98.github.io/klipino/#demo"><img src="docs/readme/demo.svg" height="48" alt="Try the interactive demo"></a>
</p>

<p align="center">
  <a href="#set-up">Set up recording</a> ·
  <a href="https://github.com/saroo98/klipino/releases/latest">Release notes</a> ·
  <a href="VERIFICATION.md">Verify the APK</a>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/readme/hero-dark.png">
    <img src="docs/readme/hero-light.png" width="860" alt="Three Klipino screens: the history with copied pictures and texts, a saved booking text with buttons that copy only its code, email address or link, and the Quick copy panel open over a messaging app">
  </picture>
</p>

Klipino is an offline clipboard manager for **Android 11 or newer**. It saves text and pictures on your phone and works with any keyboard. Background recording needs [Shizuku](#why-it-needs-shizuku), a free helper that works without root.

[🔎 Find and copy](#what-you-can-do) · [🎨 Customise](#make-it-yours) · [🔒 Privacy](#privacy-and-how-it-works) · [📦 Backups](#backup-export-and-moving-to-a-new-phone) · [Updates](#updates) · [FAQ](#questions) · [Build](#build-from-source)

## What you can do

### Find anything you copied

Search every line of a saved text, even if only the first is visible. Searching for `79460958` also finds `7946 0958`. Tap **Pinned** or a folder to narrow the list.

Remember the hotel name but lost the address? Open the matching result and tap **Show in timeline**. You’ll see the texts you copied just before and after it.

<p align="center">
  <img src="docs/readme/search.png" width="270" alt="Searching for lisbon: two matches, each with the word underlined">
  &nbsp;
  <img src="docs/readme/folders.png" width="270" alt="The Travel folder selected, with Pinned and Travel in different colours: a train booking, a link, a pinned hotel address and a booking confirmation">
</p>

### Keep what matters

- **Pin or file a copy** to keep it beyond the history, age and storage limits. Sensitive text still follows its privacy timer.
- **Write a note** with **+**, give it a title and put it in a folder. You can also share text to Klipino from another app.
- **Hold to select**, then tap more entries. Copy or share them in the order you tapped. Turn them into a numbered list with **Settings → Between several items**. **Merge into one** saves a new entry and keeps the originals. Sensitive text can’t be merged.
- **Hold and drag** a text up or down outside search. Slide a folder sideways to reorder it, or hold and release to choose its colour.
- **Move to top** brings a single entry back within reach. Select one of your pins and choose **More → Order pinned items** to arrange your favourites.
- **Swipe to delete** and tap **Undo** if you change your mind. Clear history leaves pinned and filed entries alone.

<p align="center">
  <img src="docs/readme/select.png" width="270" alt="Three entries selected, with Copy, Pin, Share, Delete and More at the bottom">
  &nbsp;
  <img src="docs/readme/undo.png" width="270" alt="An entry just deleted by a swipe, and the Undo bar with its countdown ring">
</p>

### Copy just the part you need

Open a booking confirmation and tap a code, link, email address or phone number to copy it. For anything else, select the exact words you want, even a Wi-Fi password buried in a long email. Sensitive entries have no automatic shortcuts.

**Edit** takes you to the matching text in a search result. Changing a saved reply for a different customer? Choose **Save as copy** to keep the original.

Hold the app icon and choose **New note** to write something down. To send a short text to a nearby phone, open **QR code** and let the other person scan it.

<p align="center">
  <img src="docs/readme/note.png" width="270" alt="A new note titled Lisbon, day two, with a short plan, the Travel folder and the Keep pinned switch">
  &nbsp;
  <img src="docs/readme/qr.png" width="270" alt="A saved booking text shown as a QR code">
</p>

### Quick copy without leaving your app

Pull down Quick Settings and tap **Klipino**. Pick a pinned reply, a recent copy or a picture. With the recorder connected, Klipino can paste into compatible fields. Turn off **Paste after picking** if you only want to copy.

| Where you are | What to do |
| --- | --- |
| Typing a reply | Open **Quick copy** from the notification or hold the app icon. |
| On the home screen | Tap a widget entry to copy it. |
| Editing a sentence | Select text, choose **Klipino** in the selection menu and pick its replacement. |
| Switching between apps | Enable **Return after copying** to go back to the previous app as soon as you tap a saved text. |

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/readme/access-dark.png">
    <img src="docs/readme/access-light.png" width="560" alt="Left: Quick Settings with Klipino's tile and notification with Pause, Quick copy and Stop recorder. Right: the widget on a home screen with recent pictures and three pinned entries, once with a solid background and once with a clear one">
  </picture>
</p>

### Pictures too

Copy a picture in your gallery, browser or a chat and it appears in the row above your texts, in Quick copy and in the widget. Tap it to copy it again. Hold it to see it larger, share it or delete it. Choose how many pictures to keep (10, 20, 50, 100 or 200), or turn picture saving off. Each picture can be up to 64 MB. The oldest go first when the collection exceeds 1 GB. **Delete after** applies to pictures too.

## Make it yours

Search Settings for a word like **widget**, **colour** or **updates**. Tap a result to jump to that control. Searches stay on the phone and aren’t saved.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/readme/options-dark.png">
    <img src="docs/readme/options-light.png" width="860" alt="Three settings pages: Quick copy, the widget's background choice, and image quality">
  </picture>
</p>

<details>
<summary><b>History limits, Quick copy, widget and display options</b></summary>

| Part | What you can set |
| --- | --- |
| History | How many entries to keep: 50 to unlimited, 5,000 on a new install. Delete after a day, a week, a month, three months, a year, or never. A storage limit, up to 128 MB. Pinned entries and entries in folders don't count towards these limits and are never deleted by them. One entry per exact text, or skip only repeats in a row. Tidy extra spaces and blank lines. Remove tracking tags like utm_source from the links Klipino saves; the clipboard keeps the original link until you copy the cleaned one from history or Quick copy. Apps you never record from. |
| Copying | Go back to the previous app after copying. What goes between several items: an empty line, a new line, bullets, dashes, numbers, commas or spaces. |
| Chips | A colour for All, Pinned and each folder: the default look, one of nine colours, or your own hue and intensity. Hold a chip to change it, or pick the colour when you create a folder. |
| Quick copy | Whether the tile opens Quick copy or the full app. Panel height and position from the tile, the notification and the app icon alike. Picture size, lines per item, the search field, the Pinned and folder chips, and pasting after you pick. |
| Widget | Pinned then recent, pinned only, or recent only. Picture size, text size, lines per item. A solid, soft or clear background. |
| Pictures | How many to keep. Keep them as copied, or save them smaller. How large they show on the main page. |
| Full text view | Which parts get a copy button: links, email addresses, phone numbers, codes. The QR code button. |
| Display | Light, dark or the phone's setting. Motion that follows the phone's setting, or none. |
| Recorder | Pause recording, here or from the notification. Reconnect by itself after an interruption, or after a restart once Shizuku is running. A notification if recording stops and cannot come back by itself. |

</details>

## Privacy and how it works

<img align="right" src="docs/readme/privacy.png" width="250" alt="Privacy settings for clipboard access notices, excluded apps and sensitive text, with an example of a hidden entry">

**Your history stays on your phone.** Klipino encrypts text and pictures with AES-256-GCM and protects the key with Android Keystore. There is no account.

**Sensitive text is saved and searchable by default.** A lock identifies entries marked sensitive by the source app. The widget, notifications and lock screen never show them. Some apps don’t mark passwords.

In **Settings → Privacy** you can hide sensitive text, exclude it from search, set a deletion timer or skip it entirely. Skipping also deletes previously saved sensitive entries, including pinned and filed ones. Older installations that hid sensitive text keep it hidden.

**App lock** can lock history as soon as you leave or after one or five minutes. You can block screenshots and hide the preview in Recents.

**Don’t record from** lets you exclude specific apps. While any app is excluded, Klipino skips copies whose source it can’t identify. On Android 11 this can mean every copy. Remove the exclusions to resume recording from all apps.

<br clear="right">

### Why it needs Shizuku

Android restricts background clipboard access. [Shizuku](https://github.com/RikkaApps/Shizuku) starts a small recorder with Android debugging shell privileges. Android notifies it of new copies. Klipino reads and encrypts the data locally.

Shell access is powerful. Only grant it to apps you trust. You can revoke access in Shizuku at any time. After a restart, some phones need you to start the helper again.

The full security model, including what encryption does not protect against, is in [SECURITY.md](SECURITY.md).

## Get Klipino

**[Download the latest APK](https://github.com/saroo98/klipino/releases/latest/download/Klipino.apk)** · [All releases](https://github.com/saroo98/klipino/releases) · [Verify the signature](VERIFICATION.md)

**You need** Android 11 or newer, the phone's main profile (work profiles are not supported) and a helper that supports Shizuku API 13 or newer and UserService in shell mode. Choose [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next) (recommended), Shizuku or a compatible app. Start it with wireless debugging or from a computer. On a rooted phone you can use Sui with Shell mode instead.

### Updates

- **GitHub** Open **Settings → About → Updates on GitHub** in Klipino or visit the [latest release](https://github.com/saroo98/klipino/releases/latest). Install `Klipino.apk` over your current Klipino. If Android asks you to uninstall first, stop and check the [signing certificate](VERIFICATION.md).
- **Release alerts** On the [repository](https://github.com/saroo98/klipino), choose **Watch → Custom → Releases** and apply your selection. Your GitHub notification preferences control delivery.
- **On your phone** Klipino only opens the release page when you ask. It never checks for updates in the background. Open it once after updating and check that it says **Recording**.

**Compatibility** See the [2.0.1 release checks](docs/release-2.0.1/RELEASE.md) and [phone tests](DEVICE_TESTS.md).

For [2.0.0](docs/release-2.0.0/RELEASE.md), [21 emulator runs](https://github.com/saroo98/klipino/actions/runs/50916967661) passed on Android 11 through 17. The signed upgrade from 1.5.0 to 2.0.0 kept the test history and recorder access on Android 16.

## Set up

<p align="center">
  <img src="docs/readme/setup-steps.png" width="860" alt="The seven setup steps: get Shizuku-Next, turn on wireless debugging, start Shizuku-Next and pair it the first time, allow Klipino access, check recording, background reliability, and after a restart">
</p>

[Download Klipino](https://github.com/saroo98/klipino/releases/latest/download/Klipino.apk) and open the file to install it. If the phone asks, allow installing apps from your browser. Open Klipino and tap **Open setup guide**. If you already have a compatible helper running in shell mode, go to step 4.

1. **Install Shizuku-Next.** [Download it](https://github.com/rushiranpise/Shizuku-Next/releases/latest/download/shizuku-next.apk) and open the file to install it. This free helper lets Klipino record your copies in the background. Return to Klipino after installing it.
2. **Turn on wireless debugging.** Connect to Wi-Fi. Open **Settings › About phone** and tap **Build number** 7 times (on Samsung it is under **Software information**; on Xiaomi, Redmi and POCO phones, tap **OS version** or **MIUI version**). Return to Klipino's guide and tap **Developer options**. Under Debugging, turn on **Wireless debugging**, choose **Always allow on this network**, then tap the words beside the switch to open its settings.
3. **Start Shizuku-Next.** Open it, allow notifications and tap **Start**; if asked, choose **Manual**. The first time, pair it: in Wireless debugging, tap **Pair device with pairing code**, keep the six-digit code visible, pull down notifications and enter it in Shizuku-Next's notification. When Shizuku-Next says Running, return to Klipino.
4. **Allow Klipino access.** Shizuku-Next gives Klipino access through Android's debugging shell so it can record your copies; you can revoke this in Shizuku-Next at any time. Tap **Allow access**, then **Always allow** in Shizuku-Next or **Allow all the time** in Shizuku. On Android 13 and newer, allow Klipino notifications if you want recorder alerts and **Quick copy** in the notification.
5. **Check recording.** **Run connection test** replaces your clipboard with a short test text and checks that Klipino sees it; the test text doesn't appear in history. Then copy something in another app: it appears in Klipino.
6. **Background reliability.** Let Klipino and Shizuku-Next use the battery without restrictions. On Xiaomi, Redmi and POCO phones, choose **No restrictions** for both. On Samsung and on Android 14 or newer, if you see **Allow background usage**, tap the words beside the switch, leave it on and choose **Unrestricted**.
7. **After a restart.** In Shizuku-Next, open **Settings › Startup** and turn on **Start on boot**. On Xiaomi, Redmi and POCO phones, also turn on **Autostart** for Klipino and Shizuku-Next (**Settings › Apps › Permissions › Autostart**). Some phones still need you to open Shizuku-Next and tap **Start** after a restart.

You can reopen the guide under **Help & privacy**. It has instructions for Samsung, Xiaomi and other phones. Confirmed steps show **Done** and may be grouped under **Completed steps**. Step 7 says **Check this yourself** because Klipino can't verify what happens after a restart.

<img align="right" src="docs/readme/setup-guide.png" width="250" alt="Help & privacy in Klipino: the setup guide with its first steps marked Done">

**Already use Shizuku** or another compatible app? That works too. To switch to Shizuku-Next, uninstall Shizuku first: the two cannot be installed side by side.

**The tile.** Add the Klipino tile (called **Clipboard** in 2.0.0) from **Quick Settings › Edit**. On Android 13 and newer, you can also add it from Klipino's **Settings › Quick access**.

On Android 12 and newer you may see **“Shell pasted from your clipboard”** when you copy. Klipino's recorder runs as the shell, so Android names the shell. Go to **Settings › Privacy › Clipboard access notices** in Klipino for a shortcut to Android's privacy settings. Turning off the notice there affects all apps.

<details>
<summary><b>Rooted phone</b></summary>
<br>

Use [Sui with Shell mode](https://github.com/XiaoTong6666/Sui), which starts with the phone:

1. Install the Sui module in Magisk with Zygisk enabled (or in KernelSU or APatch with a Zygisk implementation), then restart.
2. Open Klipino and tap **Allow access**. When Sui asks, choose **Always (Shell)**.

With **Automatic recovery** and **Resume after reboot** on, Klipino can reconnect after a restart without wireless debugging. If you picked another option, open Sui (hold the Settings app icon, then tap Sui), choose **Allowed (Shell)** for Klipino and go back to the app. Klipino refuses to run its recorder as root, because Android does not serve the clipboard to root.

</details>

<br clear="right">

## Backup, export and moving to a new phone

<img align="right" src="docs/readme/backup.png" width="250" alt="Backup &amp; export with Create backup and Restore or import first. Include images and Include sensitive text are on for encrypted backups. Text and spreadsheet exports appear below.">

Open **⋮ → Backup & export**.

- **Create backup** saves your history, folders, colours and transferable settings. Pictures and sensitive text are included by default. Keep the password safe. It can’t be recovered.
- **Back up automatically** saves changes once a day and keeps the last seven files. Deleting an entry doesn’t remove it from older backups.
- **Export** creates a readable TXT, CSV or JSON file. Hold a text, select the entries you want and choose **More → Export** to save just those. Plain exports contain text only and leave out sensitive entries unless you opt in each time.
- **Restore or import** lets you preview the contents before you confirm. Sensitive entries are counted but never displayed in the preview.

<br clear="right">

<details>
<summary><b>What changes when you restore?</b></summary>

- **A restore never weakens this phone's protections.** App lock, Block screenshots, hiding from Recents, Hide sensitive text, Exclude sensitive text from search, Skip passwords and other sensitive text, and Auto-delete sensitive text stay on if they are on here, and Include sensitive text stays off if it is off here. The shorter timer wins. The two lists of excluded apps are combined, up to 200 apps, with this phone's choices first.
- **What stays as it was.** If picture saving is off, it stays off. Klipino keeps a limit or duplicate setting if changing it would delete or combine entries already here. It also keeps Skip or Auto-delete off if turning either on would remove existing sensitive text. The restore report lists what changed and what still needs your attention.
- **What stays behind.** Android's permissions, Shizuku-Next's access, battery settings, the setup guide's progress, and the automatic backup folder and its password belong to the old phone. The backup doesn't contain your fingerprint, PIN or Klipino's own encryption keys.

</details>

**Moving to a new phone:** create a backup, copy the file to the new phone, install Klipino and set it up, then choose **Restore or import**. Afterwards, do what the report asks, such as turning on **Back up automatically** and choosing a folder again, allowing notifications, or setting a screen lock for App lock.

<br clear="right">

### Formerly ClipHistory

<details>
<summary><b>Moving from ClipHistory 1.4.9? Keep it installed until you’ve checked your copies.</b></summary>

Klipino was called ClipHistory up to version 1.4.9, with the app id `app.cliphistory`. Klipino has the id `app.klipino`, so it installs as a new app next to ClipHistory rather than as an update.

1. Keep ClipHistory installed. Its last version has no export function.
2. Install Klipino and follow [Set up](#set-up). Once it says **Recording**, stop the recorder in ClipHistory.
3. Open ClipHistory and copy the entries you need, one at a time. Check them in Klipino. For anything missing, use **New note** in Klipino and paste it there.
4. Make an [encrypted backup](#backup-export-and-moving-to-a-new-phone) before removing ClipHistory. Uninstalling the old app deletes its history.

The old F-Droid listing cannot install Klipino as an update. [Follow the Klipino submission](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63481). Start with the [latest Klipino release](https://github.com/saroo98/klipino/releases/latest).

</details>

## Questions

<details>
<summary><b>Does it need root?</b></summary>
<br>

No. Shizuku started with wireless debugging is enough. Rooted phones can use Sui with Shell mode; see [Set up](#set-up).

</details>

<details>
<summary><b>Does it work with my keyboard?</b></summary>
<br>

Yes, with any keyboard: Gboard, Samsung Keyboard, SwiftKey and the rest. Klipino never replaces it.

</details>

<details>
<summary><b>Is anything uploaded?</b></summary>
<br>

Klipino has no internet permission and does not upload your history. If you share a copy or save a backup or export, the receiving app or storage provider handles it.

</details>

<details>
<summary><b>Does it drain the battery?</b></summary>
<br>

Android tells the recorder when something is copied. Nothing checks the clipboard on a timer. Some phones still stop apps in the background to save battery; step 6 of the setup guide, **Background reliability**, shows how to let Klipino and Shizuku-Next run without restrictions.

</details>

<details>
<summary><b>What happens after a restart?</b></summary>
<br>

Unlock the phone. With **Automatic recovery** and **Resume after reboot** on, recording resumes when Shizuku-Next starts (or Sui on a rooted phone). If Shizuku-Next doesn't start, open it and tap **Start**. If recording is still stopped, tap **Start recorder** in Klipino. Copies made before that are not saved. Your saved history can always be opened and copied, even while recording is stopped.

</details>

<details>
<summary><b>What does it not save?</b></summary>
<br>

Text over 64 KiB, a copy that holds several texts at once, and anything that is neither text nor a picture (up to 10 pictures copied together are kept). Sensitive text, if you turn on skipping it. Copies made in apps you chose not to record from and, while any app is on that list, copies whose app Android doesn't name. Copies made while recording is paused. New copies while pinned entries and entries in folders fill all the room Klipino can use: it then says **History is full** and deletes nothing. Not every app marks passwords as sensitive, so pause recording when that matters.

</details>

<details>
<summary><b>Can I lock it?</b></summary>
<br>

Yes. Turn on **Settings › Privacy › App lock**. Klipino uses the screen lock you already have, so there is no extra code to remember. It can lock again as soon as you leave, or after 1 or 5 minutes away. Recording carries on while it is locked.

</details>

## Build from source

On Windows, double-click `BUILD_WINDOWS.cmd`; [START_HERE.md](START_HERE.md) walks you through it. With an Android SDK installed:

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

The quick host checks need the Kotlin compiler and Java 17 or newer:

```sh
bash tools/test-core.sh
python3 tools/audit_source.py
```

[BUILDING.md](BUILDING.md) has the pinned toolchain, signing and the F-Droid build. [DEVICE_TESTS.md](DEVICE_TESTS.md) describes the emulator and phone tests. Report bugs and ideas in [Issues](https://github.com/saroo98/klipino/issues). Report security problems privately, as described in [SECURITY.md](SECURITY.md#reporting-an-issue).

| Folder | What it holds |
| --- | --- |
| `core/` | History rules, storage format, export, backup and encryption, with host tests |
| `daemon/` | The recorder that Shizuku starts, and its storage writer |
| `client/` | The Shizuku connection, history access from the app, and the picture store |
| `ui/` | The screens, Quick copy, the widget and the Quick Settings tile |
| `app/src/main/aidl/` | The interface between the app and the recorder |
| `tools/` | Tests, the source audit and build scripts |
| `fdroid/`, `fastlane/` | F-Droid recipe and store listing |

Code folders are under `app/src/main/java/app/klipino/` unless a path says otherwise.

## License and credits

Copyright (C) 2026 Saro Xizirnijad and Klipino contributors.

Klipino is free software under the [GNU General Public License version 3 only](LICENSE) (GPL-3.0-only), with additional terms under its section 7 in [NOTICE](NOTICE). Anyone may share it or a changed version, free or for money, as long as they pass on the complete source under the same license, keep the copyright notices and the credit "Based on Klipino by Saro Xizirnijad" with the author's full name, mark their changes, and use their own name and icon. [NOTICE](NOTICE) has a plain-language summary.

Klipino builds on the [Shizuku API](https://github.com/RikkaApps/Shizuku-API) and the Kotlin and AndroidX libraries, which keep their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). The wordmark is set in Inter, under the [SIL Open Font License](LICENSES/Inter-OFL.txt).

## ⭐ Star history

<a href="https://www.star-history.com/#saroo98/klipino&amp;Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=saroo98/klipino&amp;type=date&amp;theme=dark&amp;legend=top-left">
    <img width="860" alt="Klipino GitHub stars over time" src="https://api.star-history.com/chart?repos=saroo98/klipino&amp;type=date&amp;legend=top-left">
  </picture>
</a>

[Explore the chart](https://www.star-history.com/#saroo98/klipino&Date) · [Share feedback](https://github.com/saroo98/klipino/issues)
