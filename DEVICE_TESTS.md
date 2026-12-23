# Pixel 8 Pro / Android 17 acceptance checks

The [2.0.1 release record](docs/release-2.0.1/RELEASE.md) covers signed upgrades on three phones and two emulators. The [2.0.0 release record](docs/release-2.0.0/RELEASE.md) covers the earlier signed update on Android 16. The historical Pixel tests below used earlier versions.

**Current evidence: see `VERIFICATION.md`.** This is the broader acceptance checklist, including tests beyond this release's device coverage. Do not infer every item passed from a successful build or connection test.

ClipHistory 1.4.9, the last release under the former name, has its checks in the [1.4.9 release note](docs/release-1.4.9/RELEASE.md); rooted Sui Shell mode was checked for [1.4.7](docs/release-1.4.7/RELEASE.md). The last full emulator and physical-device qualification is 1.4.5's [release record](docs/release-1.4.5/FINAL_RELEASE.md) and [qualification](docs/release-1.4.5/FINAL_QUALIFICATION.md). Earlier tests are documented separately for [1.4.3](docs/release-1.4.3/RELEASE.md) and [1.4.2](docs/release-1.4.2/RELEASE.md); their results do not by themselves qualify the newer APK.

## Earlier 1.4.5 fork candidates

The following checks preceded the latest manager chooser and privacy descriptions. They are retained as scoped integration history, not as tests of the current APK hash. Current artifact identities and reruns are in [1.4.5 qualification](docs/release-1.4.5/QUALIFICATION.md).

- Official Shizuku 13.6.0, shell mode on an Android 14 emulator: the 1.4.5 validation build passed the 34-assertion live capture suite.
- Shizako zako3.17, upstream GitHub build, shell mode on an Android 14 emulator: the 1.4.5 validation build passed the 34-assertion live capture suite. Version 1.4.4 initially showed a misleading missing-service state with this fork, although manually retrying could connect.
- Porter 0.8.1-rc0 with Porter Compatibility, shell mode on an Android 17 emulator: the 1.4.5 validation build passed the same live capture suite. The signed release also connected and captured synthetic text.
- Shevery 14.6.1, upstream GitHub build, shell mode on an Android 17 emulator: the 1.4.5 validation build passed the live capture suite with previously granted access. In a fresh-authorization test, the prompt did not remain visible, so access was granted manually in Shevery.
- Shizuku+ 13.6.0.r2551, upstream native-package build, shell mode on an Android 17 emulator: the 1.4.5 validation build passed the live capture suite without a companion installed. The fixture already had an authorization from earlier manager tests, so this does not establish the fresh-approval flow.
- An in-place signed 1.4.4 to 1.4.5 update on a Pixel 8 Pro with thedjchi's Shizuku 13.7.0 fork preserved the observed history count and settings, and the recorder reported Listening. No clipboard text was read or changed for this phone observation.

Those earlier checks did not verify Shizako's F-Droid variant. The subsequent [current-candidate qualification](docs/release-1.4.5/QUALIFICATION.md) adds its actual CI-built `zako3.17-f` artifact, fresh permission approval without the official launcher, live capture, sensitive retention and Settings checks. It also records the latest Pixel and Android matrix results. Other unlisted forks remain unverified. Root and device-owner modes are not supported: Android refuses clipboard reads from root and clears the clipboard instead (reproduced on an Android 16 emulator, 7 November 2026). The maintainer's reported symptom did not include enough detail to establish whether it was identical to the reproduced missing-service state. 1.4.5 was later submitted in F-Droid MR !50917.

**Emulator note for sensitive tests:** turn off the emulator's clipboard sharing (Extended controls → Settings) before running `sensitive-live`. With sharing on, the emulator re-posts every copy from the host computer as plain text, which drops Android's sensitive flag for every app (seen on an Android 16 emulator, 7 November 2026). The suite stops with `EMULATOR_CLIPBOARD_SYNC_STRIPS_SENSITIVE_FLAG` in that case instead of reporting a false failure. Real phones are not affected.

Use harmless test text, not passwords or private messages. Do not clear or alter valuable history to run a test without first deciding that it is safe to do so. Backups and exports are files the user saves; the app has no cloud service.

## First gate: installation and connection

Install a successfully compiled APK and leave Gboard as the default keyboard. Start Shizuku in wireless-debugging mode, open Klipino and tap Allow access. Allow its Shizuku permission.

Diagnostics should show daemon UID 2000, the actual Android API level, listener registration and verified private storage. A failed connection is not a partial pass. Copy the diagnostic report or keep the build error; do not send raw clipboard data.

Run the app's Connection test after reading its confirmation. It replaces the current Android clipboard with a unique harmless string, exercises the real callback and performs a durable write/read of unchanged history. PASS must appear in Diagnostics. Confirm the history count did not increase and a full history did not lose an item. A late or repeated test callback is meant to be filtered too.

If the Android hidden API layout, shell permission or SELinux descriptor access fails, stop at this gate. Do not enable Accessibility, disable SELinux or root the device to disguise the failure.

## Ordinary background capture

With recording active, leave Klipino and copy distinct harmless texts from Chrome, a notes/editor app, and the messaging apps you normally use. Do not reopen the history app between copies. Include a multiline text and Unicode such as `کوردی فارسی 中文 🙂`.

Reopen history. Check the contents and newest-first order. Tap an older item; the app should return to the previous screen. Paste through Gboard and compare the complete text, including spacing/newlines. Search should return matching saved texts without changing them.

Swiping an app out of Recents and killing its ordinary process are different from Force stop. Test Recents removal first. For an explicit process-death check, use an already-authorised ADB connection from your own PC, leave the app in the background, and run:

```sh
adb shell am kill app.klipino
```

Do not mistake that command's completion for proof that the process was killed; inspect processes where possible. Copy more test text elsewhere, then reopen history. Recording should have continued in the shell helper. Force stop is not a supported promise of continuous recording; do not use it as the normal way to pause the recorder.

## Rolling limit

On disposable test history with limit 100, copy numbered strings `CH-001` through `CH-101` at a human pace while the history UI is closed. There should be 100 entries: `CH-101` at the top and `CH-002` at the bottom, with `CH-001` no longer in the current list. Lower the limit to 20 and confirm the oldest entries are removed. Raise it again and confirm that previously removed entries do not reappear.

Copy `A`, `A` consecutively: one entry. With default unique-text handling, `A → B → A → B` must leave exactly `B, A`. Select consecutive-only handling to obtain four entries for that sequence. Switching back must combine duplicate text, preserve pause/limit and clean both recovery snapshots. Compare complete text, including case, whitespace and Unicode.

## Recovery and pause

Pause the recorder from the menu, copy a harmless secret-like canary elsewhere, and confirm it is not archived. Restart Shizuku/reconnect and confirm the paused setting persists. Resume recording and confirm new copies are saved.

Stop Shizuku while the app is closed. Copy a distinct text. Restart Shizuku and reopen Klipino. The missing interval must not be falsely reported as captured; old committed history should still be available. New copies after reconnection should be saved.

Reboot a disposable test device. Before restarting Shizuku, history must not claim active recording or expose text before unlocking. With resumption enabled, unlock and start Shizuku; recovery should reconnect when permitted. With resumption Off, Binder delivery must not start the recorder until explicit activation. A previously paused history must remain paused. Non-root Shizuku restart remains a manual requirement.

For disposable data only, also test Android's Clear storage and uninstall/reinstall behavior. Previously cleared history must not be resurrected from a surviving helper's memory. The implementation checks replacement file identities and rejects unlinked backing files; this platform behavior still requires device validation.

## Privacy, permission and size boundaries

Use only a synthetic marked-sensitive clip, not an actual password, to test sensitive saving (the default) and the opt-in skipping. The app checks `android.content.extra.IS_SENSITIVE`; an app that does not mark its own secret cannot be recognised reliably by that flag. Test skipping off (the default), skipping on, Auto-delete off on a fresh install, its timer starting at 5 minutes when it is turned on, a custom duration, confirmed indefinite retention and the cleanup when skipping is turned on. Oversized UTF-8 text should increment the skipped counter rather than appearing truncated.

Revoke Klipino's Shizuku permission and confirm that recording stops or access is denied. Re-authorise it, reopen the app and check a new copy. Verify that other unprivileged apps cannot bind directly to the private history interface.

History must not be exposed while locked. The tile should require unlocking. Screenshots are allowed by default; Block screenshots must take effect in the Activity, each sheet and the tile dialog, including recreation and locking. Recents hiding must remain independent. Screen recording and actual Recents snapshot checks are separate from window-flag assertions. Diagnostics must contain no saved text.

## Longer-run evidence

Before treating the app as dependable, repeat normal copy/paste use over several hours, including device idle periods and switching networks/apps. Check recorded counts/content, reconnect behavior, memory use and battery impact on the actual phone. There is no benchmarked battery or memory claim in this delivery.

Excessively fast clipboard changes may overwrite intermediate system clipboard values before a listener can retrieve them. Record such misses honestly. The helper has a bounded queue and reports overload drops; a historical drop must not be concealed by a generic “active” message.

## Exit criteria

Record the APK hash, app version, Android build/security patch, Shizuku version and each result. Mark PASS only after observing the expected behavior. Leave unexecuted cases NOT RUN. An unresolved Android compile, connection, data-loss, privacy or background-capture failure means device acceptance has not passed.

## Automated isolated regression suites

For fork discovery, install the validation app and test APK on a disposable emulator. With Shizako running as shell and validation access not yet granted, `adb shell am instrument -w -e suite fork-discovery app.klipino.validation.test/app.klipino.UiSmokeInstrumentation` checks that a live compatible Binder reaches the permission state without an official Shizuku launcher. With Shizako installed but its service stopped, use `-e suite fork-stopped -e expected_manager com.churan.shizako` to check stopped-service detection and the manager shortcut. With both Shizako and Porter installed, `-e suite fork-ambiguous` checks that the shortcut does not choose one silently. These checks do not establish capture until a separate live capture test is run.

Build the validation variant described in `BUILDING.md` for an owned disposable emulator. Grant that separate application Shizuku access first. The `live`, `html-port`, `html-port-live`, history-seeding and corruption suites refuse physical devices. A separate package does not isolate Android's shared clipboard: synthetic writes can still reach a personal phone's production recorder. Never use these suites on personal history.

```sh
adb shell am instrument -w -e suite live app.klipino.validation.test/app.klipino.UiSmokeInstrumentation
```

The live suite uses the test APK's clipboard producer, verifies real capture and restores the original clipboard as an opaque object on the disposable emulator. Enable **Settings → Recovery → Automatic recovery** before running it: the failed-notification-Stop assertion exercises that optional supervisor. A reused emulator can retain this option disabled by a previous settings suite. It clears only the validation app's synthetic history. The normal `app.klipino` package is not its target. For a personal phone, use a signed upgrade/launch check and read-only inspection; do not infer that restoring the clipboard reverses a synthetic capture by another recorder.

On a disposable emulator with Shizuku stopped, build the normal debug app and run `-e suite regression`, `-e suite layout` or `-e suite capacity` against `app.klipino.test/app.klipino.UiSmokeInstrumentation`. Omit `suite` for the UI checks and synthetic screenshots. Layout requires an open software keyboard. Capacity uses 500 entries of 64 KiB, then restores small synthetic history.

Additional validation modes are `settings`, `privacy`, `recovery`, `onboarding`, `customization`, `paused-connection`, `tile` and `tile-performance`. The paused connection check performs no clipboard writes. Like `tile`, `tile-performance` seeds synthetic history and runs only on a disposable emulator; it refuses a phone. `tools/test-tile-timing.py` performs ten 60-second idle trials and two 120-second trials, with private bounded video/traces. It requires the isolated validation variant and a stopped validation recorder. Do not publish raw phone traces or full notification-shade images. See `docs/release-1.3/TILE_TIMING.md` for measured stages and limits.

Stop the helper before fixture seeding: the helper is the single writer and must not hold different in-memory history while tests replace its files. The test APK and fixtures are never distributed in the production APK.

## UI audit regression additions (1.3.1)

Freshly build/install the validation app and test APK. On an owned disposable emulator, run the existing instrumentation command with `-e suite audit-navigation` for nested Back/scroll/recreation and real Settings copy actions, or `-e suite audit-diagnostics` for readable presentation and exact raw report codes. Diagnostic presentation tests do not imply a live Shizuku result.

The `accessibility` suite checks actual heading/pane/disclosure controls, the history row's custom full-text action through its accessibility node, unchanged clipboard contents while viewing, and transient feedback lifetime. For its extended-timeout case, preserve the emulator's original `accessibility_non_interactive_ui_timeout_ms`, set it to `5000` through `adb shell settings put secure`, run the suite, then restore the original value (delete the key if originally absent). Do not change a personal phone's accessibility preferences for automated tests. These node/lifetime checks do not certify spoken TalkBack traversal.

The test-only producer also supports action `app.klipino.test.READ_HASH`. Launch its Activity in the foreground on a synthetic test emulator; the visible SHA-256 allows exact UTF-8 clipboard verification without displaying or changing clipboard text. This Activity is absent from the production APK.

For images and paste after picking the same producer has three more actions. `app.klipino.test.WRITE_IMAGE` copies a generated picture as a content URI, the way a gallery or browser does (`--ei seed N` picks the picture, `--ez big true` makes it a few megabytes, `--ei megabytes N` pads the file to N MB, `--ei count N` puts N images in one copy, `--ez sensitive true` marks it sensitive, which must not be saved). It reports the byte count and the start of the SHA-256 of what it copied. For a real photo in another format, put a `.jpg`, `.jpeg`, `.webp`, `.gif` or `.png` file into the test app's `files` folder (`adb push` it to `/data/local/tmp`, then `adb shell run-as app.klipino.test cp /data/local/tmp/NAME files/NAME`) and pass `--es file NAME`. `app.klipino.test.READ_IMAGE` opens the image currently on the clipboard as a pasting app would and shows its size, byte count and the same hash, so a saved image can be proven identical after Klipino hands it back (`--ez partial true` reads only the first bytes and closes, which must not crash Klipino). `app.klipino.test.PASTE_TARGET` shows a focused text field: open Quick copy over it from the tile or the shortcut, pick an entry and check that the field holds it; with **Settings → Paste after picking** off the field must stay empty. Add `--ez web true` for a web page's text field instead, which pastes through the browser engine; the line above it mirrors what the field holds. The `live` suite runs all three on its own: a copied picture must be saved byte for byte, open unchanged in another app when Klipino copies it back, and Quick copy must paste into the field only while Paste after picking is on.

Image limits to check with these: a copy of 4 images saves 4 in copy order; a 20 MB image is saved and read back with the same hash; a 70 MB image is refused (the limit is 64 MB); a copy of more than 10 images keeps the first 10. For backups, create one with **Include images** on, set **Save images** to Off (which deletes them), set it back, restore the file and compare the hashes of the restored images. Picking an image in Quick copy, the shortcut picker or the widget must put that image on the clipboard; a plain text field then stays empty, and an app that accepts images (a messaging app's compose field) receives the picture.

On a disposable emulator, `-e suite quick-size` replaces the validation history with three synthetic entries. It chooses Compact, Standard and Tall in Settings and checks that the tile panel and the window shared by the notification and app shortcut get progressively taller and keep their height during an empty search. Repeat with `-e entries 18` for a scrolling list. With a software keyboard available, add `-e keyboard true` to check that Tall fits above it and returns to its original height when it closes.

The `quick-errors` suite requires a disposable emulator. It replaces both isolated validation history slots with invalid synthetic payloads, checks the actual floating error panel, restores valid data before activating Retry, and verifies that Open app closes the error panel and returns focus to Main. A separate fresh Main launch exercises its failed-read Diagnostics, system Back, and Try again controls against the same fault fixture. Its `finally` block restores the valid history and the fixture's screenshot protection. It does not simulate a ClipboardManager write failure or run on a personal phone.

For error-state captures, pass `-e theme light` or `-e theme dark` to that suite. It restores the isolated fixture's Light appearance afterward. Captures under the target's `files/ui-evidence/` are actual Activity decor drawings, not full-system screenshot attestations.

The `tile` suite also changes the existing tile between Open full history and Quick copy. It checks the published SystemUI subtitle and actual destination in each mode, including returning an existing Settings Activity to History. Closing Quick copy is checked separately from the Main Activity underneath it. For signed-production acceptance, repeat the mode change through the real Settings radio controls and exercise the cached tile before reopening the shade; the published direct-launch intent must match the new mode.

The `command-errors` suite requires an owned disposable emulator, the isolated validation package and an authorized Shizuku server running as shell UID 2000. Run it with `-e suite command-errors -e theme light` or `dark`. It connects a paused real recorder, invokes Main's command entry with a real invalid-capacity RPC, and activates the operation-failure sheet's View diagnostics and Done accessibility controls. The harness bypasses the normal capacity field's input validation; it does not fabricate a daemon response or simulate storage exhaustion, IPC death, or a normal user input. It verifies unchanged snapshot/generation/count/capacity and stops only the validation recorder in `finally`. It performs no clipboard writes. Its captured PNGs are Activity decor drawings, not full-system screenshots.

The diagnostic audit additionally checks initial, updated and reported unavailable duplicate policy against the existing Not confirmed text. The `quick-errors` suite verifies the same value in the actual failed-read Diagnostics page. The clipboard-write-exception message now names the existing entry retry and Close paths; these suites do not induce an Android ClipboardManager write exception.

## HTML UI port checks

On the disposable validation emulator run `-e suite html-port` for Settings controls and summaries, native choice dialogs, Help disclosures and restoration, diagnostic disclosure, late-text search, quick-copy loading/empty/error states and selectable copy recovery. Copy-denial recovery is a synthetic presentation check, not an induced Android clipboard-permission failure.

With shell-mode Shizuku authorized on that emulator, run `-e suite html-port-live -e theme light` and `dark`. It uses the real paused helper and verifies deletion, pending Undo across navigation and rotation, full-capacity refusal without eviction, original ID/time/text restoration, stale-token rejection and Dismiss. It writes only disposable synthetic history. Its issue-only status check exercises the UI metadata-loss boundary, then independently verifies the actual helper token is unchanged; it is not a fabricated IPC failure claim.

Activity/window decor captures in `files/ui-evidence/` are actual native drawings. Full-system screenshots, motion measurements, hardware behavior and spoken TalkBack results require separate evidence. See `docs/HTML_UI_PORT.md` for this build's executed checks and limits.

## Encryption and sensitive retention (1.4)

Use `-e suite encryption` on the owned disposable emulator for Keystore wrapping, modified-record rejection, legacy v1/v2 migration, a partial first key write, mixed plaintext/ciphertext interrupted migration, completed-phase plaintext rejection, missing-key failure and expiry on a cached offline read. It creates isolated test directories and does not overwrite personal data.

`-e suite key-check` is phone-safe on the separate validation package. It creates new test files, reports the observed Keystore security level, and performs no clipboard write, history seeding, deletion of existing history or permission change. It does not certify the signed production upgrade.

`-e suite sensitive-ui` tests saved offline settings in both themes, screenshot controls, full-text expiry, quick-panel expiry and ID-based retry expiry. `-e suite sensitive-live` requires authorized shell-mode Shizuku and tests actual marked capture, classification on unmarked recopy, preserved clipboard flags, saved/skipped counters, purge policy, real native controls, custom-duration bounds, indefinite confirmation and an actual one-minute deadline. These modes refuse physical phones.

History fixtures use the production encryption wrapper after proving that their helper has stopped. Deliberate corrupt payloads remain test-only. No test hook or fixture Activity is included in the release. Local evidence, build labels and coverage limits are in `docs/release-1.4/RELEASE.md`.

The timing driver requires `--expected-version` with the exact validation version, for example `1.4.0-validation`. Run identical hardware, fixture, theme and measurement modes for before/after comparisons. Capture actual frame/video evidence; accessibility-dump timings are not rendering timings.

`-e suite missing-snapshots` verifies recovery with one authenticated copy and fail-closed handling when both history files are empty or missing after a completed migration. It leaves the wrapped key unchanged. The full `encryption` suite includes these cases. `-e suite storage-threading` invalidates caches off the main thread, then exercises loading, search, full text and copy under a main-thread StrictMode policy. This is a focused disk-work check, not proof that StrictMode observes every JNI or Binder operation.

`tools/test-encrypted-upgrade.py` requires the owned API 34 emulator with a stopped older Klipino validation build already installed, named with `--baseline`, for example `--baseline 1.5.0`. It stages timed sensitive, indefinite sensitive and ordinary entries using the installed app’s own encryption. ClipHistory baselines (1.4.x and earlier) are the separate package `app.cliphistory.validation`, which Android cannot update in place to Klipino; the driver refuses them and installs nothing. It starts the real old shell recorder, enables Automatic recovery through the native Settings control, installs the new APK in place, and compares the full committed state in test memory. Enabling that fixture option is necessary to expect automatic reconnection after the update. Its sanitized report records helper replacement, exact state preservation, authenticated copies, wrapped-key preservation for encrypted baselines, and private file modes. Never run it on a personal phone.

`tools/test-lifecycle.py` uses native UI and the actual process/task registry instead of instrumentation for lifecycle observations. Android starts and finishes instrumentation by force-stopping its target, which would invalidate a recorder-recovery check. The driver waits for acknowledged listener readiness and verifies synthetic producer events against Android's clipboard hash. Destructive modes refuse a physical device and require this task's disposable Klipino emulator. A protected Recents task can omit its accessibility label; the driver verifies native Overview dismissal against the task registry.

For a fork, supply its observed `--manager-package` and `--server-process` to the lifecycle driver, for example `com.churan.shizako` and `shizako_server`. Startup uses that manager's installed native starter; this driver is not a universal launcher for forks with different setup mechanisms. Verify the process name and shell UID first. Stop the previous service through its manager and account for native watchdogs before switching. An empty server query is a fixture failure, not proof that app recovery failed.

After `--mode start`, `--mode clear-storage` explicitly clears only this owned emulator's `app.klipino.validation` data. It verifies a connected zero-entry fresh store, a replacement key record/helper, and exactly one newly captured synthetic entry. This is a destructive fixture test, never a personal-phone command. Authentication can then be checked with `-e suite stored-status`; instrumentation must run after, not during, lifecycle observation.

`-e suite phone-observe` without a `pause` argument is read-only on production Klipino while running from the separate validation package. It exports only count, limit, known recorder/settings state and whitelisted encryption diagnostics. It performs no clipboard writes, personal-history export, screenshot, clearing, pause change or connection test. With explicit `-e pause true` or `false`, it operates the native pause switch and waits for acknowledgement instead; the caller must restore the reported original state in `finally`.

`-e suite phone-core -e allowPhone isolated-synthetic` runs the committed-sensitivity, queued-expiry and Undo regressions in private synthetic memory. `-e suite phone-live -e allowPhone isolated-synthetic -e productionPaused acknowledged` requires the production recorder to have been paused through its acknowledged UI first. It binds a separate `:phonecheck` helper with new encrypted test files, tests actual sensitive capture, interleaved recopy and one-minute expiry, then restores the eligible original system clipboard from foreground process memory. It refuses marked-sensitive, multi-item, URI and intent clipboard checkpoints. Never run it concurrently with another clipboard recorder or the owner copying text. Restore the production pause state and any temporary service authorization afterward, including on failure. A process crash can prevent clipboard restoration; these safeguards do not make a shared clipboard isolated.

`-e suite manager-shortcuts` uses only the validation app. With two or more known managers installed, it checks chooser cancellation, every selected launcher and the corresponding trusted Android battery-settings destination. Outgoing intents are intercepted; separately open one actual system Settings destination on hardware and inspect the chooser in both themes and at large font scale.

The matrix driver requires the exact validation version and records the APK hashes, AVD identity and OS build. Set `--manager-package` for a fork. The requested manager and its installed version do not independently prove it supplies the active Binder; verify only its service is running. Older reports' `shizuku_package` field described the installed official manager, not necessarily the active service. Record the service and distribution separately:

```sh
python tools/test-android-matrix.py --adb /path/to/adb --serial emulator-5596 --apk /path/to/validation.apk --test-apk /path/to/validation-test.apk --expected-version 1.4.5-validation --output reports/current --suite live settings encryption
```

Before cold or idle timing, restore the three-entry ordinary synthetic fixture with the existing `quick-errors` suite. Sensitive-expiry tests intentionally remove their fixture entries and are not a timing baseline. Select the serial from fresh device and AVD identity checks; do not reuse another project's emulator port. Raw video and traces remain private under `.tools/`.

For a signed current-release upgrade, use a fresh disposable emulator with the production package absent. Verify the public baseline APK's hash and certificate, install it, give real service approval and capture two synthetic texts in A/B/A/B order. Handle the observed optional background-setup sheet with **Not now** before asserting visible history. Record the UID, exact synthetic contents and inspected settings. Install the candidate with `adb -s <owned-emulator> install -r <candidate.apk>`, verify its version and unchanged UID, then require retained contents/settings, an active recorder and a new external copy. Repeat after Android Force stop: reopening and reinstalling must preserve the stopped state, and only explicit **Start recorder** should restore capture. Cover API 30, 31, 32 and 33 when qualifying the older-Android update policy. Do not use the historical `test-upgrade.py` legacy-format fixture as evidence of this current signed flow.

On a failed matrix suite, the driver preserves logcat, the crash buffer, windows, activities and target exit records in UTF-8 before stopping. Check the focused window and timestamps before attributing a hidden control or failed copy to the product. Keep only one UI-automation process on each device. A boot-time System UI failure must be recorded and the fixture recovered before testing; never disable ANR reporting to obtain a pass.

## 1.5.0 emulator run (2026-12-14)

These runs used development builds of 1.5.0 under the app's former name, ClipHistory (app id app.cliphistory).

Two disposable Google APIs x86_64 emulators, Android 14 (API 34) and Android 17 (API 37), 1080×2400 at 420 dpi, headless. Shizuku-Next 14.0.43-next ran as shell (UID 2000) and was authorised for the validation package through its own dialog. Both variants were built from the same sources: the validation app with its test APK, and the normal debug app with its test APK. The four install side by side because each test APK now names its image provider after its own package.

Every suite below passed on both Android versions with the same assertion counts:

- Debug app, Shizuku stopped: `ui` 31, `regression` 12, `layout` 12, `capacity` 5, `storage-threading` 5.
- Validation app, Shizuku stopped, then again with Shizuku running: `settings` 25, `privacy` 11, `recovery` 11, `onboarding` 30, `customization` 9, `accessibility` 23, `audit-navigation` 50, `audit-diagnostics` 35, `key-check` 13, `encryption` 99, `missing-snapshots` 4, `sensitive-ui` 25, `storage-threading` 5, `quick-errors` 24 (light and dark), `html-port` 122 (light and dark), `tile` 84.
- Validation app, Shizuku stopped: `keystore-device-probe`, `phone-core` 7, `phone-observe`, `upgrade-fixture` 14, then `stored-fingerprint` 14, `stored-status` 1, `stored-upgrade` 16 and `stored-assert` 1 on that fixture, `tile-performance` 353, `fork-stopped`.
- Validation app with the real recorder: `live` 36, `sensitive-live` 41, `paused-connection` 9, `boot-identity` 9, `helper-failure` 11, `recovery-failures` 11, `recovery-pending` 7, `html-port-live` 55 (light and dark), `command-errors` 21 (light and dark), `phone-live` 18.
- `tile` five more times in a row without restarting the emulator: 5 of 5 on both.
- Host tools: `tools/test-android-matrix.py`, `tools/test-cold-launch.py` (ten cold launches: p50 647 ms and p95 909 ms on Android 14, p50 755 ms and p95 864 ms on Android 17), `tools/test-tile-timing.py --smoke`, and every `tools/test-lifecycle.py` mode (start, helper-death, app-death, server-death, recents, idle, boot, clear-storage, helper-death-off, boot-off, task-stop, force-stop).

`manager-shortcuts` and `fork-discovery` did not run to a result: the first needs two service managers installed, the second a manager that has not yet authorised the app. `tools/test-upgrade.py` and `tools/test-encrypted-upgrade.py` were not run because they need a signed public baseline APK.

Notes for the next run:

- The `tile` suite compares what is on screen with the text "Quick copy". Another Klipino variant's tile in Quick Settings or its recorder notification, or those of the former ClipHistory app, makes that check fail. Keep only the package under test active.
- The suite now waits until System UI has let go of the removed tile before it ends. Without that, Android 14 kept a dead binding and later tile runs failed until the emulator restarted.
- Two tile presses delivered before the first panel is drawn are part of the suite, and must open one panel.
- System UI reports the shade collapsed while its full-screen window is still shown for up to a few hundred milliseconds, and that window takes every touch until it is hidden. The suite's taps on the panel's Close and outside the panel wait until Android's input no longer lists the shade's window as visible and touchable. Before that wait, about 1 tile run in 20 on Android 17 failed at "Outside tap dismisses the native quick dialog": System UI's touch log showed the tap delivered to the shade's window, not to the panel.
- With a headless emulator there is no host clipboard sharing, so `sensitive-live` needs no extra setting.

Checked by hand on the Android 17 emulator, because it needs the device date to change: with **Delete after** set to 1 day and the date moved three days ahead, a new copy left every older entry and every image in place; after the date was set right again nothing had been lost. An image saved under a date three days in the past was deleted, with its thumbnail, once the date was right, and the other images stayed.

## 1.5.0 feature run (2026-12-15)

These runs used development builds of 1.5.0 under the app's former name, ClipHistory (app id app.cliphistory).

The build with copying a part of a text, Pinned and folders in Quick copy, the order of pinned items, QR codes, the app lock, the widget setting and import of notes backups.

Emulators, Android 14 (API 34) and Android 17 (API 37), same fixture as the run above. Every suite listed there passed again on both with the same assertion counts, except the two that grew: `ui` 34 and `regression` 13 (it now also runs the part finder on the device, because Android's own text matching differs from the desktop one). `manager-shortcuts` and `fork-discovery` did not run to a result, for the reasons given above. On an earlier build of this run `ui` failed once on Android 14 at "A known cause was not named beside saved text"; it passed in the next 10 runs there and was not seen again, and the code it checks was not changed.

Checked by hand on the Android 14 emulator, and the app lock again on Android 17, with a screen lock set for the purpose and removed afterwards:

- App lock. Switching it on asks for the screen lock. Opening the app, Quick copy from the tile, from the shortcut and from selected text each ask first. Cancelling leaves a cover with an Unlock button and does not ask again by itself. Turning the phone while unlocked does not ask. A Quick copy panel left open, then reopened after going Home, asks again. While locked the widget shows "Locked. Tap to open ClipHistory." and no saved text. With no screen lock on the phone, the switch explains what is needed and stays off. After the screen lock is removed the widget shows history again as soon as the app is opened.
- QR code. A 1,150 character text was shown and read back exactly by a decoder on the host; a 1,500 character text shows "This text is too long for a QR code." The sheet fits with the phone on its side, and closes when its entry is deleted or expires.
- Import. A notes backup from another app (notes with titles, tags and stars, one of them in its bin) came in as entries with titles, folders and pins, without the binned note. Importing the same file again added nothing.
- Copy a part, the Quick copy filters and the order of pinned items; the QR sheet also in the dark theme.
- A widget added fresh on the Android 17 emulator came in at 4 x 3, with the picture strip and three text rows in view.

Three phones over wireless debugging, none with a screen lock that the test could use: Samsung Galaxy A15 (Android 17), Redmi 13C (Android 15, HyperOS) and Redmi Note 8 (Android 11, MIUI 12.5).

- An 11 minute scripted run on each, repeated for 7 minutes on the final build: copies made in another app while ClipHistory is in the background, three copies in a row, tap to copy, Quick copy, search, pin and unpin, delete and undo, notes, every page, a copied picture, paste into another app's field, leaving and returning, the part buttons (link, email address and code each checked against the clipboard), the QR sheet, the Quick copy filters, moving a pinned item down and up, the Quick Settings tile (search, pick, clipboard checked), the notification shade (no saved text in it) and one turn to landscape and back. No step failed, no crash, no "not responding" report. Frame times, final build: median 9 ms on all three; 90th percentile 16 ms, 13 ms and 19 ms.
- Every new setting was switched off and on again on each phone and the screen it controls checked: the four kinds of part one by one, Pinned and folders in Quick copy, QR code, and the three choices for the widget.
- On the two phones that have the widget on a home screen (A15, 13C) it followed its setting, and a tap on a row put that text on the clipboard. On the Redmi Note 8 the launcher offers the widget as 4 x 3; it could not be dropped onto a home screen there by adb.
- A QR code shown on the A15 and on the 13C was read back exactly from a screenshot, with **Allow screenshots** switched on for that and off again.
- Text was pasted from Quick copy into the phone's own messaging app (13C, Note 8) and into the search field of Settings (A15, 13C), a copy made inside Settings was saved (A15, 13C), and text shared to ClipHistory was saved. Nothing was sent.
- The notes backup was imported twice on each phone with the same result as on the emulators.
- App lock on the two phones without a screen lock showed the "Set a screen lock first" sheet. The Redmi Note 8 has a screen lock: Android's own unlock sheet came up, and cancelling it left the switch off. Unlocking was only tested on the emulators.

Notes for the next run:

- On Android 11 the system file picker ignores `adb shell input tap` on its rows. Move with the arrow keys and press Enter (`input keyevent 20`, then `66`).
- A file pushed with adb appears under **Downloads** in the picker only after the phone has indexed it.
- The test helper writes to the clipboard once its window has focus. Start it again sooner than about a quarter of a second and the earlier text is never written; that is the helper, not a missed copy.
- The widget's first size is now 4 x 3 and it can be made as small as 4 x 2. Widgets that are already on a home screen keep their size.

## 1.5.0 second feature run (2026-12-16)

These runs used development builds of 1.5.0 under the app's former name, ClipHistory (app id app.cliphistory).

The build with swipe to delete, hold and drag to reorder entries and folders, the ring on Undo, a folder for a new note, the option pages for the widget, Quick copy and images, the choice of what goes between several items, the 128 MB text limit with pinned entries outside it, up to 200 images, one name for each recorder state, and the fixes from the design review.

Emulators, Android 14 (API 34) and Android 17 (API 37), same fixture as the runs above. Every suite passed on both with the same assertion counts. Counts that changed since the run above: `html-port` 127 (light and dark), `html-port-live` 56 (light and dark), `tile` 85, `sensitive-live` 43; all others are as listed there. `manager-shortcuts` and `fork-discovery` did not run to a result, for the reasons given above. Unit tests: 262.

Checks that were changed, and why:

- `tile-performance` read one pixel in the middle of the Quick copy panel to see whether a screenshot shows it. With the recorder's state line above the list that pixel can land on an image thumbnail. It reads a grid of 25 points now: all dark when screenshots are blocked, at least 20 light when they are allowed.
- `sensitive-live` read both history files the moment a sensitive copy appeared. The recorder shows a copy once the first file holds it and writes the second in the same step, so the check could catch the second file half written (seen on Android 14, where that write takes 60 to 100 ms on the emulator). It now confirms that one file holds the copy, waits for the recorder to report the save as done, and then applies the same check of both files. With the recorder killed in that window 15 times, the copy came back every time.
- The fixtures tell Android their choice of light or dark, as the app now does, and the Settings checks follow the groups' new names, Recorder and Display.

Notes for the next run:

- `tile-performance` keeps its limit of 500 ms for the 95th percentile of 30 warm openings. It measured 406 ms on Android 14 and 412 ms on Android 17 with nothing else running on the PC, and 560 to 1030 ms while Gradle builds ran beside it. The build from before this round fails in the same way under the same load. Run it on a quiet PC.
- A Quick copy panel remembers how many rows it last showed. The first panel after an install has nothing to remember and can change size once.

The 128 MB limit, filled to the top with generated text through **Restore or import**, real recorder, debug build:

- Redmi 13C (Android 15, heap limit 256 MB raised to 512 MB by the recorder): 128 MB of unpinned text plus 40 MB pinned, 48,457 entries. Count and checksum identical after a recorder restart and after Clear history with Undo. A new copy 29 to 43 ms, search about 0.12 s, pin about 2 s, delete or edit about 4 s, recorder start about 18 s, recorder memory 469 MB at its peak.
- Redmi Note 8 (Android 11, heap limit 128 MB raised to 512 MB): 128 MB of unpinned text, 36,889 entries: a new copy 17 ms, search 0.09 s, pin 2.1 s, delete or edit 4.3 s, recorder start 24.5 s. Worst case, 64 MB pinned plus 120 MB of text with an emoji in most entries, 106,858 entries: a new copy 35 to 63 ms, delete or edit about 7 s, recorder start about 41 s, recorder heap 333 of 448 MB usable, recorder memory 485 MB at its peak. Ten minutes in the background with six other apps opened: nothing was killed. A backup of that history (199.5 MB) restored into an empty history with the same counts.
- With pinned text at its ceiling of 64 MB, a further pin was refused with "No room for more pinned text" and a restore with its own message; nothing was deleted and recording went on.
- Lowering the limit from 128 to 64 MB left every pinned entry in place.
- Two faults showed only with a history this large and are fixed in this build: a save used to overwrite the whole file after the history had once been large (a delete took 2 s with 674 entries left, 94 ms after the fix), and the app kept a read history in memory after it was hidden while **Automatic recovery** was on (about 300 MB, 2 to 4 MB after the fix).
- With the widget on a home screen, a new copy used to make the app read the whole history file (3.4 s on the Redmi 13C with 176 MB files). The widget now asks the recorder for its rows: 17 to 43 ms.

Checked by hand on the final build, Samsung Galaxy A15 (Android 17) and Redmi 13C (Android 15, HyperOS):

- Three entries selected, copied and pasted into another app's note came out with one empty line between them. New line, Bullet, Dash, Number, Comma and Space each gave what they say.
- A swipe of less than half the width springs back; past half the entry is deleted and **Undo** shows with its ring, which empties in about 5 seconds and keeps its time when the phone is turned. Undo puts the entry back in its place.
- Entries moved by holding and dragging kept their order after the app was closed, also among pinned entries. A pinned entry copied again from Quick copy, the widget, the main list and another app stayed in its place.
- Folder chips moved by holding kept their order. A note saved with a folder showed under that folder.
- Sheets closed when pulled down from anywhere on them.
- Paused and stopped read the same on the main page, in Settings, the Recorder sheet, Diagnostics, Quick copy, the picker, the tile and the widget, each with its one action.
- Every option of the Widget, Quick copy, Image size and Image quality pages changed what it names. The same photo was kept at 2.1 MB as Original, and came to 0.82 MB on High and 0.24 MB on Smaller.
- The widget at 4 x 2, 4 x 3 and 4 x 4 on the Redmi 13C, with the recorder running, paused and stopped; a tap on a row copied it in each state.
- Update over the data of the build before: 687 entries and 22 pinned before and after on the Redmi 13C.
- Home, screen off for a minute, the app swiped away from Recents: copies made in another app were saved. After a force stop the app showed "Recording stopped" and one tap on **Start recorder** brought recording back.
- After a restart of either phone nothing was saved until Shizuku-Next ran again; it does not start by itself on these two phones. The notification, the tile and the main page said "Shizuku-Next is not running" with **Open Shizuku-Next**, and recording went on by itself within seconds of it starting.

Not covered: the question that names the number of entries a lower storage limit deletes was seen on the emulator only, because both phones' histories fit in 5 MB. The Redmi Note 8 was restarted at the end and could not be reached afterwards, because its adb over Wi-Fi does not survive a restart.

## 1.5.0 Klipino run (2026-12-16/17)

The app is now called Klipino, with the application id app.klipino. These runs used debug builds of 1.5.0 under the new name. A phone that had ClipHistory installed gets Klipino as a separate app and moves its history over with an encrypted backup.

Emulators, Android 14 (API 34) and Android 17 (API 37), same fixture as the runs above, final build: 66 runs passed on each. `manager-shortcuts` and `fork-discovery` did not run to a result, for the reasons given above. Counts that changed since the run above: `html-port` 128 (light and dark); all others are as listed there. The tile suite passed 5 of 5 in a row on both. `tile-performance`, 95th percentile of 30 warm openings with nothing else running on the PC: 206 ms on Android 14 and 202 ms on Android 17 (limit 500 ms). Unit tests: 273.

On an earlier build of this run one of the five tile runs on Android 17 failed once at "Outside tap dismisses the native quick dialog" and passed 5 of 5 when run again. It did not come back on the final build, and its cause is not known.

Moving from ClipHistory to Klipino, through an encrypted backup with images:

- Samsung Galaxy A15 (Android 17): 114 of 114 entries and 13 images restored; a digest of the whole history was the same before and after.
- Redmi 13C (Android 15, HyperOS): 687 of 687 entries and 20 images restored, digest the same.
- A wrong password was refused.
- After a restart of the A15, Klipino started recording again by itself about 5 seconds after Shizuku-Next was started.
- In One UI's widget stack on the A15 a tap on a row does not copy it; the same widget outside the stack copies.

Faults found and fixed in this run:

- The widget's background and recorder line were not applied on Pixel-style launchers on Android 17.
- When a text matched a search only on a later line, its row showed the lines before the match and nothing was marked.
- With pictures shown, the widget on Android 15 and later added another set of pictures to its stored views with each change, until Android refused them and the widget stopped updating.
- A restore sorted the entries by time and lost an order made by hand, pinned entries included.
- Turning on automatic backup wrote the same backup twice, the second as "(1)".
- The setup guide, and the recorder line in Diagnostics, still named a Connect button. The button is called Allow access everywhere; a Diagnostics line names the button of its state, or none when it can appear in several states.
- An update could leave recording stopped. When a process of the app started during the update, One UI ended it 0.5 to 1.1 s after the install with a second force stop ("due to pkg removed"), recorded as USER REQUESTED like the owner's own Force stop. A user-requested exit from 5 s before to 10 s after the package's update time is now the update's, unless it names a caller or the user ("from pid", "from process", "by user request"). The recorder left over from before the update, which survives it and keeps the old code also under the same version, is now replaced at the next connection.

Final build on the phones, each recorder stopped in Settings and started again afterwards:

- Samsung Galaxy A15: "Recording", "94 / 100 saved · 20 pinned". Diagnostics showed "Recorder stopped by you." while it was stopped.
- Redmi 13C: "Recording", "687 saved · 22 pinned".
- Redmi 13C, automatic backup: turned off and on again; after choosing the folder and a password exactly one new file came, with no "(1)" twin. The pair the build before had written that afternoon is still in the folder.
- Redmi 13C, pinned order: one pinned entry was moved to the top, an encrypted backup made, and the backup restored ("Everything in this file is already saved."). The pinned list had the same order afterwards, also after a second restore. The entry was then moved back.
- Redmi 13C, search: in a three-line note, a word on the third line was searched. The row showed "… Third line with" that word, with the match in view. The note was deleted afterwards.
- Update while recording, by `adb install -r` with the app's widget poked meanwhile so that a process of it was running during the install: on the A15 the build before stopped recording ("pkg removed" exit 0.46 s after the install, "Recording stopped"). The fixed build, installed over it and then over itself, recorded on by itself both times despite that exit (0.68 s and 0.58 s), each time with a recorder started after the install. On the Redmi 13C, whose updates end only with a "PACKAGE UPDATED" exit, the same two updates went on recording with a new recorder. On both phones Stop recorder in Settings followed by an update stayed stopped, and Force stop in the system's app info without an update stayed stopped ("Recording stopped", **Start recorder**). On the A15 a force stop by command 2 s after an update also stayed stopped. On the Android 17 emulator the recorder suites (`live` section, `recovery`, the debug suites) passed, and the lifecycle modes gave the same results as the build before, including its force-stop and task-stop passes; `recents`, `clear-storage`, `boot-off` and the two starts after `clear-storage` fail the same way on both builds (the tool does not find Recents' Clear all, and after clearing storage it waits for the old "Listening" label). Unit tests: 278.

Notes for the next run:

- Right after the owner's own stop, Diagnostics shows "Recorder disconnected." rather than the line for a stop of their own.
- Screenshots of the Redmi 13C came out black over adb, also of its home screen, so the mark on a search match was read from the text of the row only.

Not covered: the Pixel 8 Pro was locked and was left alone; it still has the build installed earlier the same day. The Redmi Note 8 could be reached again over adb but still has only ClipHistory, so nothing was moved or installed there. The widget fixes were not checked again on the final build.

## 1.5.0 chip colours (2026-12-17)

All, Pinned and each folder chip can now have a colour. Debug builds of 1.5.0.

Emulators, Android 14 (API 34) and Android 17 (API 37), same fixture: the new `chip-colors` suite (22 assertions) passed with Shizuku stopped and running on both. It sets a colour on a folder, All and Pinned through the chooser, a custom colour with the hue slider, checks contrast, and checks the colours again after a restart in the dark theme and after Default. Android 14: 68 runs passed; `manager-shortcuts` and `fork-discovery` did not run to a result, as above; the tile suite passed 5 of 5. Android 17: the same 68 passed except one of the five tile runs, which failed at "Outside tap dismisses the native quick dialog". Run again alone it failed once in five again; the build before this change, run ten times the same way, failed once at the same step, so the fault is older than this change. `tile-performance`, 95th percentile of 30 warm openings: 196 ms on Android 14 and 204 ms on Android 17 (limit 500 ms). Unit tests: 288.

Looked at on the Android 17 emulator, light and dark, at font size 1.0 and 1.3 and on a narrow screen (720 × 1600): the chip row with chosen and unchosen colours, the chooser (6 + 5 swatches, 4 + 4 + 3 on the narrow screen) and the custom panel.

Fault found and fixed: after the first move of a slider in the custom panel its track filled the whole 48 dp height.

Phones, final build, each recorder stopped in Settings and started again after the install:

- Samsung Galaxy A15: Pinned set to Gold, "Sample folder" to Teal and "impa15" to Purple by holding their chips. An encrypted backup was made, Pinned and "impa15" set back to Default, and the backup restored: both colours came back, "Sample folder" kept its own. "Recording", "94 / 100 saved · 20 pinned".
- Redmi 13C: Pinned set to Orange, "impr13c" to Blue and "Sample folder" to Green. The same backup and restore brought back Pinned and "impr13c". "Recording", "687 saved · 22 pinned". The colours were read from the app's stored settings, as screenshots of this phone come out black over adb.

## 1.5.0 privacy defaults (2026-12-17)

Passwords and other text that apps mark as private are saved by default, and screenshots are allowed by default; "Skip passwords and other sensitive text" and "Block screenshots" turn them off. Debug builds of 1.5.0, Android 14 emulator only.

- Fresh install: a marked copy was saved, shown as "Sensitive text · hidden" in the list and in Quick copy, and its full-text page said "Deleted in 5 minutes". `screencap` of the main window, Quick copy and the welcome sheet showed the app. With skipping on, the saved one was deleted and the next marked copy was skipped ("1 private copy skipped"); with blocking on, `screencap` of all three came back empty and the main window had FLAG_SECURE.
- Upgrade from the build before, settings never touched: screenshots allowed afterwards (nothing was stored); skipping stayed on, because that build stored "don't save" in the history.
- Upgrade with screenshots explicitly blocked and sensitive capture turned on: both kept (Block screenshots on, Skip off).
- `run_all.sh`: every suite passed (`settings` 28, `sensitive-live` 46) except `manager-shortcuts` and `fork-discovery`, which need a second service manager.

## 1.5.0 Quick copy windows (2026-12-17)

The window that the notification's Quick copy button, the app icon's menu and the tile with the app lock on open now matches the tile's panel: the Quick copy title and close mark, the hint line, and pinned entries first. Debug builds of 1.5.0.

Android 17 emulator: the new `quick-order` suite (13 assertions) passed with Shizuku stopped and running. It saves an older pinned entry, a newer plain one and an image, then checks that the window from the notification and the tile's panel both list the pinned entry first under the Quick copy title, and that the text-selection list stays newest first with neither that title nor images. 70 runs passed; `manager-shortcuts` and `fork-discovery` did not run to a result, as above; the tile suite passed 5 of 5. `tile-performance`, 95th percentile: 265 ms (limit 500 ms). Unit tests: 292.

Looked at on the same emulator: the notification's button and the app icon's Quick copy open a window called Quick copy with the four pinned entries first, as the tile's panel shows them; on its side the window has no title row and its close mark ends the search field, as the panel does; the text-selection list looks as before. With the app lock on, the window asks for the PIN and then shows the title. Picking in it pasted into the messaging app's message box and into the Settings search field.

## 1.5.0 closing run (2026-12-17)

Debug builds of 1.5.0 with every change of the day. Unit tests: 293.

Emulators, the same fixture, one at a time with nothing else running on the PC. Android 17 (API 37, cold boot): 69 runs passed; `manager-shortcuts` and `fork-discovery` did not run to a result, as above; one of the five tile runs failed at "Outside tap dismisses the native quick dialog", the older fault noted under chip colours, and the five run again alone all passed. `tile-performance`, 95th percentile of 30 warm openings: 226 ms (limit 500 ms). The Quick Settings tiles were the same afterwards. Android 14 (API 34): 69 runs passed; `manager-shortcuts` and `fork-discovery` as above, and `phone-live` failed with FRAME_LENGTH_INVALID. It failed 2 of 5 runs: after the one-minute deadline the check read the history files directly while the recorder was rewriting them, and a slot reads as invalid while it is written. The check now waits until both slots open and hold no sensitive entry; it then passed 6 of 6. The tile suite passed 5 of 5. `tile-performance`: 275 ms.

Phones, the final build installed over the build before (same version), recorder replaced by the app on its own:

- Samsung Galaxy A15: installed at 15:39:41, new recorder started at 15:39:43 after Klipino was opened. "Recording", "94 / 100 saved · 20 pinned" before and after. Block screenshots was on and was turned off; Skip passwords and other sensitive text was already off. The notification's Quick copy opened a window titled Quick copy whose first rows were the pinned entries in the Pinned list's order, while the newest entry, not pinned, heads the main list. Left on the home screen, screen off.
- Redmi Note 8: installed at 15:46:49, new recorder at 15:46:50. "Recording", "672 saved · 22 pinned" before and after. Skip passwords and other sensitive text was on and was turned off; Block screenshots was already off. Quick copy from the notification as on the A15. Left on the home screen, screen off.
- Redmi 13C: not reachable during the run (its wireless-debugging address refused connections, no port open, not on USB); reached at 18:31 after wireless debugging was turned back on. Installed at 18:31:40 with no Install via USB prompt, new recorder at 18:31:41, before Klipino was opened. "Recording", "687 saved · 22 pinned" before and after. Skip passwords and other sensitive text and Block screenshots were both on and were turned off. Quick copy from the notification as on the A15. Left on the home screen, screen off.

Not covered: the Pixel 8 Pro was not touched.

## 1.5.0 new logo (2026-12-19)

The "Soft cascade" logo replaces the slip-and-holder symbol in the launcher icon, its themed (monochrome) layer, and the notification and tile icon. Debug build of 1.5.0, installed with `install -r` over the build before (same version, data kept). Unit tests, lint (the same 30 warnings as before, none new) and the source audit passed.

Emulators, Android 14 (API 34) and Android 17 (API 37, cold boot):

- App drawer and long-press menu: the new icon in Android's circle mask, whole and centred; the Quick copy and New note shortcuts keep their own icons.
- Themed icons (Android 17, Wallpaper & style > Icons > Minimal, set back to Default afterwards): the monochrome mark on the home screen, in the theme colours, the same weight as the other themed icons.
- Status bar (Android 14; Android 17 hides silent notifications there) and shade: the recorder notification shows the new mark, crisp at status-bar size; on Android 17 the notification itself shows the launcher icon.
- Quick Settings: the Clipboard tile, added for the check and removed again, shows the new mark on both; Android 17's own "Add tile to Quick Settings" question shows it in both tile sizes ("Don't add tile" pressed). The Android 17 tile list was the same as before afterwards.
- Splash screen, caught with animations slowed (set back afterwards): Android builds it from the launcher icon, the green circle with the white mark on the page colour, so no separate splash icon was added.
- Settings > About and the welcome sheet: the 48 dp icon beside the name. The main screen's header has no logo, only the name. Block screenshots was turned off for these captures and on again afterwards.

Phones, recorder state checked after the install:

- Samsung Galaxy A15: installed at 19:50:51, new recorder started a second later by itself. Launcher icon in One UI's squircle mask: the mark whole, close to the mask edge but not cut. Status bar, Clipboard tile (second page of Quick Settings): new mark. Left on the home screen, screen off.
- Redmi 13C: installed at 19:50:52 with no Install via USB prompt. Shizuku was not running before the install, so the recorder was not either; Shizuku was started over adb and the recorder came back by itself four seconds later. Launcher icon (fourth home page, HyperOS mask), status bar and the tile (second page of the control centre): new mark. Left on the home screen, screen off.
- Redmi Note 8: installed at 19:51:24, new recorder a second later by itself. Launcher icon in MIUI's mask, status bar and tile: new mark. Left on the home screen, screen off.

Not covered: the Pixel 8 Pro was not touched. The validation variant (`app.klipino.validation`) on the emulators was not rebuilt and still shows the old icon.

## Klipino 1.5.0 release preparation (2026-12-21)

The release uses the app source through `41724cc`. The following checks used synthetic data on disposable emulators. Real phone results for earlier revisions are recorded separately in the [release record](docs/release-1.5.0/RELEASE.md).

- Android 14 and 17 ran the debug and validation suites with the helper stopped and running. These runs covered setup, recovery, encryption and storage, offline history, gestures, sensitive text and folders, settings, accessibility, search, copying, widgets and Quick copy. Each emulator passed five consecutive tile runs with 85 assertions per run. Across 30 warm tile openings each, the loaded dialog’s pre-draw p95 was 223 ms on Android 14 and 385 ms on Android 17. Accessibility availability took longer (878 and 873 ms respectively). These are local emulator results.
- Two checks require a different setup. In a temporary read-only Android 16 emulator, the chooser test passed 12 assertions with two managers, including cancellation and Android’s battery settings for each choice. The guide reopens when returning from Settings, so the test closes it before the second manager. With only the alternate launcher available and client access not yet granted, the stopped and running discovery checks passed. Neither condition was present in the regular 14 and 17 runs.
- With the keyboard open, Quick copy fits the available height and returns to its saved size when the keyboard closes. After scrolling a compact panel with a picture and 12 texts, clearing a search in keyboard mode used to jump past the picture. Five consecutive Android 14 runs reproduced the problem. The fix passed four consecutive runs there and three on Android 16. The final keyboard checks passed on 14, 16 and 17. A warm panel checks the remembered number of loading rows, bounded from 3 to 12.
- A long press selects before release and can turn into a drag without copying. The sensitive-text tests cover moving a text into a folder, keeping its deadline and reporting a move that lost its target. On Android 17 a single keyboard selection produced two clipboard callbacks with the same timestamp and text. The test requires one pick and treats callbacks as the same copy only when both values agree and the timestamp is positive.
- In a clean temporary Android 16 instance, installing the release-signed APK over an earlier signed 1.5.0 kept the package UID, original install time, a pinned sample note and recording access. This checks the Klipino update path. ClipHistory 1.4.9 has a separate application ID.
- The release round used 387 unit tests. The full emulator sweep preceded the last keyboard fix. Affected flows were run again with the revised builds. This round did not exercise phone credentials, physical screen-reader gestures or additional vendor firmware.
