Klipino was named ClipHistory (app id app.cliphistory) until version 1.4.9.

# Klipino 1.5.0 release record

Version **1.5.0 / code 20**, application ID `app.klipino`, Android 11 or newer (minimum API 30, target API 37). This is the first release under the name Klipino and under GPL-3.0-only. It installs as a new app next to ClipHistory and does not update it: the application ID and the signing key are new.

## Release candidate

Tag `v1.5.0` includes the app changes through `41724cc`. The release file and the store submission are prepared locally. Public download and repository checks follow publication.

| Item | Value |
| --- | --- |
| File | `Klipino-1.5.0.apk`, 3,714,841 bytes |
| Planned download | https://github.com/saroo98/klipino/releases/download/v1.5.0/Klipino-1.5.0.apk |
| APK SHA-256 | `0c0bc821e3cb274a6300d1d49a34da56d6b66fc017a47b350d56e93df09bbdc0` |
| Unsigned build SHA-256 | `7603ec39c1167705865fe9b76ec9badc5869c85c0e59ee1ab642b2d32629596f` |
| Signing certificate SHA-256 (APK Signature Scheme v3) | `daa1229f6dc205668ccb0ffe53966110b8bef5ea69dcca1e8d8cdfc8cdbb366f` |

## Checks on 21 December 2026

- The signed APK passed signature verification and alignment. The manifest identifies `app.klipino`, version 1.5.0, code 20, target API 37. It has seven permissions and no internet permission.
- Windows and Linux produced identical unsigned APKs. Copying the release signature onto the unsigned build reproduced the signed file byte for byte. See [Verification](../../VERIFICATION.md).
- The local F-Droid check used fdroidserver 2.4.6, the cached category list and the Gradle distribution verified against the wrapper checksum. Metadata checks used the original recipe. Only the source and reference addresses changed for the offline update check and build. Both scans ran. The build matched the reference and accepted the pinned certificate. See [submission details](../F_DROID_SUBMISSION.md).
- All 387 unit tests passed. Debug and release lint found no errors. The [device test record](../../DEVICE_TESTS.md) distinguishes the emulator runs from earlier tests on phones.
- An Android 16 emulator updated an installed release-signed build in place. It kept the original installation time, app identity, sample pinned note and recording access. The final APK was not installed on personal or test phones in this round.

## Changes since the earlier phone tests

- Holding a row selects it at the long-press threshold. A drag can then reorder it. Sensitive text can be filed while retaining its privacy rules and any existing expiry.
- Quick copy respects the chosen height. On short screens, pictures and pins scroll with the results. Clearing a search with a hardware keyboard brings the first items back into view.
- The history and Settings headers show the app mark. Opening a new note keeps the title visible above the editor.
- Picture saves release the image-store lock before notifying widgets. Recorder status refreshes after helper changes. A failed Stop confirmation now gives a specific warning.
- Restoring a backup preserves repeated notes and their folders. The preview explains when keeping copies could change duplicate handling, and the result reports a change. Existing sensitive deadlines cannot be postponed by merging a match.
- The site, demo, README and store assets reflect the revised controls. The local browser checks cover both themes, narrow windows, keyboard navigation, touch gestures, image links and sample backup flows.

## What the spec round changed

After the audit, the owner's specification of 20 December 2026 changed the app before release. The version stayed 1.5.0, code 20, because 1.5.0 had not been released.

- **Protected entries.** Pinned items and items in folders are exempt from history, age and storage limits. Filed sensitive text still follows the sensitive-text privacy controls. Klipino asks before taking a pin or folder away would delete items, and Clear history keeps them.
- **History limit.** A fresh install keeps 5,000 texts. An update keeps the limit that was set.
- **Sensitive text.** It is shown and searchable by default, marked with a lock and "Sensitive". Privacy has two new switches, Hide sensitive text and Exclude sensitive text from search, with a preview row that uses example text. Auto-delete sensitive text and Skip passwords and other sensitive text are off on a fresh install. An update turns Hide sensitive text on for an existing history, so nothing that was hidden is shown without a choice. The widget, the notification and the lock screen still never show it.
- **Don't record from.** While any app is ticked, a copy whose app the phone doesn't name is skipped too, and counted. This decides A4-01.
- **Search.** A number of 7 to 15 digits typed without spaces finds it written with spaces.
- **Backups.** Backup & export puts Create backup and Restore or import first. Encrypted backups can carry sensitive text (Include sensitive text, on by default), its deletion deadlines and the app's settings. Before automatic backups include sensitive text for the first time, Klipino asks. A restore shows the file's name, date and size before the password, previews counts without revealing sensitive text and reports which settings it kept. Existing limits and sensitive-text deadlines still apply.
- **Exports.** Text, spreadsheet and data files leave sensitive text out unless Include sensitive text is switched on for that one export, with the counts shown first.
- **Settings search.** A search field at the top of Settings finds every setting, also on the pages it opens, and opens the row.
- **Setup help.** Seven steps that show only what the phone still needs, with the maker's wording and battery pages. "After a restart" is never marked done, and the battery status is read again after a return from a battery page.
- **Everyday use.** The recorder notification has Pause and Resume. Quick copy stands at the chosen position on every route, above the keyboard. Copy, Share and Merge join texts in the order they were chosen. At a large font size the list says "Hold to select" until the first hold. Edit puts the cursor at the search match. Remove link tracking says the clipboard keeps the original link. Counts and limits that can reach thousands are grouped by digits.
- **From the device round:** a restore that raises the history limit says so; Don't record from lists saved apps that aren't installed, so they can be unticked; a tile tap on a swipe lock screen opens Quick copy once the phone is unlocked.
- The website, its demo, the README, the F-Droid listing and the screenshots describe all of this.

## Earlier audit

An external audit on 20 December 2026 found 78 issues: 11 high, 40 medium and 27 low. Each one was checked again against the code. The following notes record decisions and limitations from that round.

- **A4-01, decided in the spec round.** When apps are on the skip list and Android does not say which app made a copy, the copy is now skipped and counted, and Don't record from says so before an app is ticked.
- **Known minor items, left as they are:**
  - The widget's mark for two snippets whose first 178 characters are identical.
  - A6-05: the widget still uses Android APIs that are deprecated.
  - Keyboard-only use: Tab skips the View buttons and the strip of images.
  - Rare automatic-backup edge cases, when the backup folder is still loading and writes keep failing.
  - On the website, the screenshot viewer still shows the image menu of one phone maker's browser when its picture is held.

## Device tests

The spec round used the release APK built from `a9122ed` (SHA-256 `f8804cba…`, the same certificate) and debug and validation builds of the same commit. The fixes it led to are in `1e8b35a`, `cd7db5a`, `bfb7537` and `46c1359` (app), and in `f4c6ba9`, `66ae401`, `90a329c` and `f974cc7` (instrumented tests). Those points were checked again with builds of `46c1359` and `f974cc7`.

The earlier phone build (`cd53cd7a…`, built at `46c1359`) was installed in place on all three phones: the installed APK's hash matches and the recorder runs.

Before the spec round, two rounds tested builds of `34357b9` and `d80c89a`; their results follow the spec round's below.

### Spec round

#### Samsung Galaxy A15, Android 17 (One UI 9)

| Build | What was tested | Result |
| --- | --- | --- |
| Release, `a9122ed` | Update in place over the earlier 1.5.0 build | Pass: the history was kept and the recorder replaced itself, with no "Cannot replace recorder" message. The limit and Auto-delete kept their values, and Hide sensitive text was turned on. |
| Release, `a9122ed` | The question before automatic backups include sensitive text | Pass: the automatic backup made before the answer held no sensitive entry; after Include, the next one did. |
| Release, `a9122ed` | Sensitive text with Hide off: the list, Quick copy, the Privacy preview, the widget, the notification; Auto-delete after 5 minutes | Pass: shown with a lock in the app, left out of the widget, and the notification shows no text and is marked secret. |
| Release, `a9122ed` | Setup help: step 6 with the battery exemption removed (Allow background usage, then Unrestricted), the next step with Shizuku-Next stopped, step 7 | Pass: step 6 showed Done on return, and step 7 is never marked done. |
| Release, `a9122ed` | Don't record from with one app ticked, on a phone that names the copying app | Pass: copies from other apps were still saved. |
| Release, `a9122ed` | Quick copy at Top and Bottom from the tile, the notification and the shortcut, with the keyboard up | Pass: the search field and the results stay visible. |
| Release, `a9122ed` | Notification Pause and Resume, double taps, Shizuku-Next stopped during a Pause | Pass: double taps end in the right state, and a Pause that failed says so. |
| Release, `a9122ed` | Encrypted backup with sensitive text; restore with the file details before the password, Choose another file, the preview and the report | Pass: the preview shows counts and no sensitive text. |
| Release, `a9122ed` | Text export with Include sensitive text off, then on | Pass: off left the sensitive entry out of the file and was off again the next time; on included it. |
| Release, `a9122ed` | Settings search: password, backup, samsung, xiaomi, bottom | Pass: a pick opens the row highlighted, and Back returns to the results. |
| Release, `a9122ed` | Copy and Merge in tap order, the Edit cursor after a search match, link cleanup | Pass |
| Release, `46c1359` | Update in place | Pass: recording again. |

#### Redmi 13C, Android 15 (HyperOS)

| Build | What was tested | Result |
| --- | --- | --- |
| Release, `a9122ed` | Update in place | Pass: the history, the limit and Auto-delete were kept, Hide sensitive text was turned on, and the recorder replaced itself. |
| Release, `a9122ed` | Sensitive text with Hide off: the list, Quick copy, the widget, the notification | Pass |
| Release, `a9122ed` | Step 6: the Xiaomi line and Allow background usage, the battery buttons for Klipino and Shizuku-Next, the Autostart button | Pass: each button opens the right Xiaomi page. |
| Release, `a9122ed` | Step 6 after a return from Xiaomi's battery page | HyperOS saves No restrictions about 2 seconds after Back, so step 6 kept the old status until it was opened again. Fixed in `bfb7537`: the status is read once more 3 seconds after the return. |
| Release, `a9122ed` | Settings search: xiaomi, autostart, samsung | Pass |
| Release, `a9122ed` | Quick copy at Bottom and Top, with the keyboard up | Pass |
| Release, `a9122ed` | Restore of the A15's backup: the details, the preview and the report | Pass: the report named the sensitive entry past its deletion time that was skipped, the settings kept as set here, the app not installed here, and asked for the automatic backup folder again. |
| Release, `a9122ed` | Don't record from after that restore | The restored app isn't installed here, so it had no row and could not be unticked. Fixed in `cd7db5a`: such apps get a row marked Not installed. |
| Release, `46c1359` | Step 6 and the Background reliability sheet after Xiaomi's battery page; Don't record from with the app that isn't installed | Pass: both showed Done by themselves within a few seconds, and the app was unticked. |

#### Redmi Note 8, Android 11 (MIUI 12.5)

| Build | What was tested | Result |
| --- | --- | --- |
| Release, `a9122ed` | Update in place | Pass: 674 texts, 22 pinned, 3 folders and 16 images were kept; the filed entries that aren't pinned no longer count toward the limit. The limit and Auto-delete kept their values, and Hide sensitive text was turned on. |
| Release, `a9122ed` | Don't record from on a phone that doesn't name the copying app | Pass: the warning shows before an app is ticked; while one app is ticked nothing is saved and the skipped copies are counted; with nothing ticked, recording is normal again. |
| Release, `a9122ed` | Sensitive text with Hide off and on, the Privacy preview, the notification, Auto-delete after 5 minutes | Pass |
| Release, `a9122ed` | Android 11: no notification question, the three notification buttons with Pause and Resume, no Clipboard access notices row, the Recents line | Pass |
| Release, `a9122ed` | The restore details and preview; lowering the limit | Pass: the question gives the count, and only entries that are neither pinned nor filed are removed. |
| Release, `a9122ed` | Speed with 5,000 ordinary, 300 pinned and 700 filed test entries on top of the phone's own 674 | Cold start median 478 ms (479 ms without them); scrolling 0.54% janky frames; search 83 to 102 ms; Quick copy 196 ms the first time, then 71 to 83 ms; lowering the limit by 4,000 entries drew in 334 ms. The test entries were removed again afterwards. |
| Release, `a9122ed` | Importing a file with more entries than the limit | The limit was raised to 10,000 without saying so. The result now names the new limit (`1e8b35a`), checked on the Android 14 emulator. |
| Release, `46c1359` | Update in place | Pass: recording again. |

#### Emulator, Android 14 (API 34)

| Build | What was tested | Result |
| --- | --- | --- |
| Debug, `a9122ed` | The defaults of a fresh install | Pass: Hide sensitive text, Exclude sensitive text from search, Skip passwords and other sensitive text, Auto-delete sensitive text and Block screenshots off; limit 5,000; Include images and Include sensitive text on. |
| Debug, `a9122ed` | Update from a `c71564e` debug build | Pass: the history, pin, folder, limit and Auto-delete were kept, and Hide sensitive text was turned on. |
| Debug, `a9122ed` | Protection: the count, age and storage limits; the questions before unpinning, removing from a folder and saving an edit; Clear history | Pass: pinned and filed entries stayed every time, and the questions counted only the entries that would go. |
| Debug, `a9122ed` | Restore of the golden backups of formats 1, 2 and 4 | Pass. Format 2's two test pictures are not decodable images, so they are left out, as intended. |
| Debug and validation, `a9122ed` | Every emulator suite | Pass, except html-port-live and tile-debug, whose checks still expected the old "Connection test" label and the long form of the tile's and the activity's names. Fixed in `f4c6ba9`, `66ae401`, `90a329c` and `f974cc7`; then html-port-live passed (56, light and dark) and tile-debug passed twice (85). tile-performance missed its 500 ms limit, as the build from before the round did on the same emulator that day: the host was slower. manager-shortcuts and fork-discovery cannot run here. |
| Debug, `f974cc7` | Importing a text file with more entries than the limit | Pass: "History limit raised to 250 so nothing was left out." |

#### Emulator, Android 17 (API 37)

| Build | What was tested | Result |
| --- | --- | --- |
| Debug, `a9122ed` | Update with history; sensitive text with Hide off in the list, Quick copy, the widget, the notification and on the lock screen | Pass: shown in the app only. |
| Debug, `a9122ed` | Notification buttons while recording, paused and stopped, with double and triple taps and Shizuku-Next stopped | Pass |
| Debug, `a9122ed` | Quick copy at Top, Middle and Bottom with the keyboard up, in landscape and in split screen | Pass |
| Debug, `a9122ed` | The tile on a swipe lock screen | The first tap only unlocked, and a second tap opened Quick copy. Fixed in `46c1359`: with the fix the first tap opened Quick copy 3 times out of 3. |
| Debug, `a9122ed` | The Edit cursor (a match, the person's own selection, after scrolling); Copy, Share and Merge in tap order; Hold to select at font sizes 1.5 and 2.0 | Pass |
| Debug, `a9122ed` | Settings search: rotation, Back, the highlight, TalkBack following a pick | Pass |
| Debug, `a9122ed` | Font size 2.0: the Privacy preview, the export sheet, the setup steps, and the restore report (on Android 14) | Pass. At this size the restore question's buttons start below the screen's edge and come into view when it scrolls. |

### Before the spec round

These rounds tested the app before the spec round's changes.

The first round used the release APK built from `34357b9` (SHA-256 `d78d1745…`, the same certificate) and debug and validation builds of the same commit. The fixes it led to are in `716a43d`, `253339d`, `d80c89a` and `e624aa3` (app), and in the tools and website commits after `34357b9`. The second round uses builds of `d80c89a`, which has all of them.

The second round's release APK (SHA-256 `ed4b9f8c…`) differed from the APK prepared at that time (`dad4517f…`) in one file, `META-INF/version-control-info.textproto`, which named the commit and is now left out; its signing block also still held the encrypted dependency block. `dad4517f…` was installed on all three phones before the spec round.

#### Samsung Galaxy A15, Android 17 (One UI 9)

| Build | What was tested | Result |
| --- | --- | --- |
| Release, `34357b9` | Clean install and first run: welcome sheet, setup guide, Shizuku-Next's Always allow, recorder start, first copy, notification question, background sheet | Pass. The recorder started by itself within about 8 seconds of Always allow. |
| Release, `34357b9` | Quick Settings tile added and used, Quick copy from the tile and the notification, an image copy, the home screen widget and its three backgrounds | Pass |
| Release and debug, `34357b9` | Backup with a password, restore into the release build, restore of a debug build's backup | Pass: 125 texts, 20 pinned and every folder came back with the same texts in the same order. |
| Validation, `34357b9` | Phone suites: key-check (13), keystore probe, phone-core (7), phone-live (18) | Pass. phone-live passed once Always allow was pressed by hand; the tools now press it. |
| Validation, `34357b9` | phone-observe, tile-performance | phone-observe stopped on a test problem (it expected "N / M saved" and the history showed pins), fixed in the tool. tile-performance needs a disposable emulator and now runs only there. |
| Release, `34357b9` | TalkBack with keyboard focus and TalkBack's on-screen speech: history, search, selection, detail, editor, colours, order, Quick copy, widget, settings | Pass. Every screen is labelled, and Quick copy copies once per activation; the widget was checked by its node dump. Keyboard-only notes are in the known minor items. |
| Website, `34357b9` | The demo phone in two browsers: holding rows, chips, buttons and pictures | Holding some pictures opened the browser's image menu and holding some buttons selected their label; fixed on the website (`eff5242`, `f3b5f0e`, `7df2ace`). |
| Release, debug and validation, `d80c89a` | Phone suites: key-check (13), keystore probe, phone-core (7), phone-observe, phone-live (20) | Pass. phone-live now handles Shizuku-Next's confirmation by itself. |
| Release, `d80c89a` | Update in place | Pass: the history list was the same before and after, the recorder came back within 3 seconds and a new copy was recorded. |
| Release, `d80c89a` | Quick copy from the tile and the notification, the widget | Pass |
| Website, `a57d3fb` | The demo phone in two browsers: the first round's holds, then selecting rows, the search and the full text | Pass: every first-round failure passes, and selection still works. |

#### Redmi 13C, Android 15 (HyperOS)

| Build | What was tested | Result |
| --- | --- | --- |
| Release, `34357b9` | Setup and first run, text and image capture, Quick Settings tile, notification and app-icon Quick copy | Pass |
| Release and debug, `34357b9` | Backup and restore, including a debug build's backup into the release build | Pass: the same texts, pins, titles and folders in the same order. With 1 image saved and a backup of 20, the restore dropped an image without saying so; it now counts the saved images against the limit and says what it removed (`716a43d`). |
| Release, `34357b9` | Widget: sizes, settings, backgrounds, a tap, an update after a new copy, after a force stop, after a copy made in landscape | The line of pictures disappeared after a copy made in landscape; fixed in `e624aa3`. Everything else passed. |
| Release, `34357b9` | Automatic backups | Seven empty backup files were left by runs that never finished; such files are now deleted by the next run (`253339d`, `d80c89a`). |
| Validation, `34357b9` | Phone suites: key-check (13), phone-core (7), phone-live (18) | Pass. phone-live passed after Autostart was allowed for the validation app and Always allow was pressed by hand. |
| Validation, `34357b9` | phone-observe | Stopped on the same test problem as on the A15; fixed in the tool. |
| Website, `34357b9` | The demo phone in two browsers: holding rows, chips, buttons, pictures and settings | Holding some pictures opened the browser's image menu and holding some buttons selected their label; fixed on the website (`eff5242`, `f3b5f0e`, `7df2ace`). |
| Release, debug and validation, `d80c89a` | Phone suites, phone-live (20) | Pass |
| Release, `d80c89a` | Update in place, a smoke test | Pass: 723 texts kept and the recorder came back by itself. |
| Release, `d80c89a` | Restore preview with an image already saved | Pass: "1 image. With the ones already saved, the newest 20 are kept." |
| Release, `d80c89a` | Widget after an update made in landscape | Pass: the line of pictures stays. The launcher draws the row text smaller until the next upright update; that is the launcher, not the widget. |
| Website, `a57d3fb` | The demo phone in two browsers | Pass in one. In the phone maker's browser, pictures on the demo phone opened its image menu; fixed in `a57d3fb` (they take no touches) and checked on the phone. |

#### Redmi Note 8, Android 11 (MIUI 12.5)

| Build | What was tested | Result |
| --- | --- | --- |
| Release, `34357b9` | The installed APK: version 1.5.0, code 20, signature scheme v3, certificate `daa1229f…` | Pass |
| Release, `34357b9` | Setup, Autostart, text and image capture, Quick Settings tile, notification Quick copy | Pass |
| Release and debug, `34357b9` | Backups of the debug and release builds restored into each other, folders after restore | Pass |
| Release, `34357b9` | Widget: adding, moving, tapping, an update after a new copy, settings, backgrounds, removing | Pass |
| Release, `34357b9` | Deleting a selected text and a selected image; typing in search while timing the screen | Pass |
| Validation, `34357b9` | Phone suites: key-check (13), keystore probe, phone-core (7), phone-live (18) | Pass. phone-live passed on its second run. |
| Validation, `34357b9` | phone-observe | Stopped on the same test problem as on the A15; fixed in the tool. |
| Website, `34357b9` | The demo phone in a browser: holding rows, buttons, chips and pictures | Holding some pictures opened the browser's image menu and holding some buttons selected their label; fixed on the website (`eff5242`, `f3b5f0e`, `7df2ace`). |
| Release, debug and validation, `d80c89a` | Phone suites, phone-live (20) | Pass |
| Release, `d80c89a` | Update in place, a smoke test | Pass: the history was kept and the recorder came back. |
| Website, `a57d3fb` | The demo phone in a browser: the first round's holds | Pass: both first-round failures pass. |

#### Emulator, Android 14 (API 34)

| Build | What was tested | Result |
| --- | --- | --- |
| Debug and validation, `34357b9` | Every emulator suite | 70 pass. manager-shortcuts and fork-discovery cannot run here: they need a second helper app and an unauthorised one. |
| Debug and validation, `34357b9` | Gestures with Shizuku stopped and running (34 each), tile 5 times in a row (85), tile-performance (353) | Pass |
| Debug and validation, `34357b9` | The full CI flow on a fresh emulator | 24 of 24 passed once the authorisation helper also pressed Allow access and Android's notification question; the helper now does. |
| Debug and validation, `d80c89a` | Every emulator suite | 63 pass. The 7 tile runs failed because the debug app's own Clipboard tile in Quick Settings matched the test's search for "Quick copy"; with that tile removed the tile suite passed 5 of 5 (85). The test is fixed in `5c7eabd`: its "Quick copy" checks look only at the app under test, and with the debug app's tile in Quick Settings it passed 5 of 5 (85), where the old test failed. |
| Debug and validation, `d80c89a` | Gestures with Shizuku stopped and running | Pass (34 and 34) |
| Debug and validation, `d80c89a` | The full CI flow on a fresh emulator, with the repository's own authorisation helper | Pass (24 of 24) |

#### Emulator, Android 16 (API 36)

| Build | What was tested | Result |
| --- | --- | --- |
| Debug and validation, `34357b9` | The full CI flow on a fresh emulator, gestures (34) | Pass (24 of 24, with the same helper change) |
| Release, `34357b9` | The widget with Shizuku-Next; an update from code 20 to code 21 with history and settings compared before and after | Pass: history, folders and settings kept, and the first copy after the update recorded. |
| Release, `d80c89a` | The update from code 20 to code 21, again | Pass: everything kept, and the recorder came back by itself about 1 second later. |
| Debug, fix branches | The restore and image limit, the widget after a copy in landscape, an automatic backup stopped in the middle of writing | Pass after the fixes. The widget lost its pictures and the stopped backup left an empty file before them. |

#### Emulator, Android 17 (API 37)

| Build | What was tested | Result |
| --- | --- | --- |
| Debug and validation, `34357b9` | Every emulator suite, with Shizuku stopped and running | 71 pass. manager-shortcuts and fork-discovery cannot run here, as on Android 14. |
| Debug and validation, `34357b9` | The tile suite, 57 runs | 3 runs failed at "outside tap dismisses the panel": the tap reached the closing Quick Settings shade instead of the panel. The suite now waits for the shade to let go of touches: 45 of 45 for that check. |
| Debug and validation, `d80c89a` | Every emulator suite | 72 pass. manager-shortcuts and fork-discovery cannot run here. |
| Debug and validation, `d80c89a` | The tile suite: 10 runs in a row and 5 in the batch; gestures | Pass: 10 of 10 and 5 of 5; gestures 34 and 34. |

### Not tested

- Safari: there was no Apple device.
- TalkBack swipe gestures. TalkBack was checked with keyboard focus and its on-screen speech instead.
- The Pixel 8 Pro was outside these test rounds.
- In the spec round: App lock and anything else that needs a screen lock, because the test phones have none and no credential was entered; the lock screen on the phones (it was checked on the Android 17 emulator); the widget on the Note 8, whose launcher would not take one over adb; the Samsung wording of setup step 2, which the A15 skips because the step is done.

## Left for the owner

1. Push `main` and the tag `v1.5.0`.
2. Create the GitHub release `v1.5.0` with `Klipino-1.5.0.apk`, then download it again and check its SHA-256 and certificate.
3. Turn on GitHub Pages for the website (Settings, Pages, source: GitHub Actions).
4. Submit `app.klipino` to F-Droid, as described in [F_DROID_SUBMISSION.md](../F_DROID_SUBMISSION.md).

Support stays Android 11+, the phone's main profile, and a Shizuku API 13+ service in shell mode. There is no claim of universal device compatibility.
