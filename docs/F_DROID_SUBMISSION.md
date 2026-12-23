Klipino was named ClipHistory (app id app.cliphistory) until version 1.4.9.

# Klipino F-Droid submission

The [Klipino submission](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63481) uses a separate package. The [original request](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/50917) was merged as `app.cliphistory`. ClipHistory ended at 1.4.9 with a different application ID, licence and certificate. Keep its signed builds separate. The [archive request](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/63482) should wait until Klipino is available in the index. The old app has no export feature. See [Moving from ClipHistory](../README.md#formerly-cliphistory).

## Klipino 2.0.1

Use the [submission template](../fdroid/submission/app.klipino.yml) for `app.klipino` 2.0.1 (code 22, minimum API 30). For GitLab, replace the build’s `commit: v2.0.1` with the full commit from the public release tag. The [version history](../fdroid/metadata/app.klipino.yml) also retains 2.0.0. The [verification guide](../VERIFICATION.md) lists the 2.0.1 checksums and signer.

## Klipino 2.0.0

| Check | SHA-256 |
| --- | --- |
| `Klipino.apk` | `29e304996cef9c7d6c4b1cf569fb09e8b13b61e9cc845d8f50c7452de4a54666` |
| APK Signature Scheme v3 certificate in `AllowedAPKSigningKeys` | `daa1229f6dc205668ccb0ffe53966110b8bef5ea69dcca1e8d8cdfc8cdbb366f` |
| Unsigned build | `209c39ed2e6bef58c2f3854db59bc237da736291b87e33d40cbbafa1c3993a7c` |

The [2.0.0 verification](https://github.com/saroo98/klipino/blob/v2.0.0/VERIFICATION.md) uses the same tag, version code and signer as the original submission. The source and reference addresses are redirected to a local clone and a loopback server for `checkupdates` and `build`. The checked-in recipe retains the public addresses. The source scanner flags `app/src/test/resources/compat/slot-v2.bin`, a format compatibility test fixture outside the APK. No scan exclusion is needed.

## Submission record for 2.0.0

The [published release](https://github.com/saroo98/klipino/releases/tag/v2.0.0) matches the checksums above. The recipe submitted to F-Droid pins [the release commit](https://github.com/saroo98/klipino/commit/bb74cf824f030f5e3842cd52a597a963af0b014b). The [build and APK checks](https://gitlab.com/xizirsaro/fdroiddata/-/pipelines/3230607311) passed. F-Droid maintainers decide when an app enters the index.

The historical submission notes below date from 1 November 2026. Follow the [Quick Start Guide](https://f-droid.org/en/docs/Submitting_to_F-Droid_Quick_Start_Guide/), [Inclusion Policy](https://f-droid.org/en/docs/Inclusion_Policy/) and [contribution instructions](https://gitlab.com/fdroid/fdroiddata/-/blob/master/CONTRIBUTING.md). The reusable engineering and publication workflow is in [F_DROID_ANDROID_GUIDE.md](F_DROID_ANDROID_GUIDE.md).

The ClipHistory [MR !50917](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/50917) pins published **1.4.5/code 15**, source `329ab008db02a66aae151891b56e2db9d533d9a0`. Its [release record](release-1.4.5/FINAL_RELEASE.md) identifies exact-commit reproduction, the public reference, the final Pixel check and CI status. The [candidate qualification](release-1.4.5/FINAL_QUALIFICATION.md) retains its distinct hashes and wider matrix. Read the live MR before making any external status claim.

## ClipHistory release

- `app.cliphistory`, Android 11/API 30 minimum, native Android Views.
- Public source and issue tracker: https://github.com/saroo98/klipino. Artwork provenance and runtime dependency notices are included.
- Licence: `GPL-3.0-only` from 1.5.0, with additional terms under GPL section 7 in `NOTICE` (attribution, marking of modified versions, no rights to the name and logo). 1.4.9 and earlier, including the pinned 1.4.5 build, were released under MIT. Both recipes now say `License: GPL-3.0-only`; send that value to fdroiddata together with a build pinned to 1.5.0 or later, and mention the licence change in the merge request.
- Separately installed Shizuku API 13+ service with upstream UserService support, non-root shell UID 2000, primary profile. Known manager shortcuts include Shizuku, Shizako, Porter, Shevery and Shizuku+. A known package does not certify every version or mode. Porter needs its compatibility companion. See qualification for tested versions and fresh-approval limits.
- No Internet, overlay, Accessibility-service or keyboard permission, advertising, analytics, account, cloud service, proprietary runtime SDK or bundled native library.
- Seven declared permissions: the original Shizuku access permission, Shevery's user-controlled access permission, foreground service, foreground special use, notifications, boot, and biometric use for the optional app lock. The additional fork permission never substitutes for actual user authorization. Recovery respects explicit Stop and Android user-stop controls.
- Fastlane English descriptions, changelog 20, approved icon, feature graphic and native screenshots are in source. Personal-device evidence remains local.

## Build and submission gates

AGP 9.1.1, Gradle 9.3.1, JDK 17, platform android-37.0, Build Tools 36.0.0. No NDK, build account or API key. Upstream-key reproduction uses `Binaries` and `AllowedAPKSigningKeys`. ClipHistory up to 1.4.9 was signed with an earlier key; Klipino is signed with its own new key, certificate SHA-256 `daa1229f6dc205668ccb0ffe53966110b8bef5ea69dcca1e8d8cdfc8cdbb366f`, which both recipes pin. Current source and APK scans use no custom exclusions.

1. Close confirmed app defects and maintain the qualification register. Retain reproducible upstream limitations and exact hardware gaps. Never replace a reported HyperOS 3 retest with a claim based on a stock emulator or different firmware.
2. With release authorization, freeze reviewed source and store materials in an immutable release commit. Rebuild from that exact commit on Windows and independently on Linux. Compare unsigned bytes, alignment, the Klipino certificate and exact signature reproduction. A working-tree build is preparation, not this release gate.
3. Publish the immutable tag and versioned reference APK. Do not move an old tag or overwrite a public release asset. Download the reference again and verify its hash and signer.
4. Update `fdroid/submission/app.klipino.yml` to the real release commit/version/code. Keep only the latest build in the new-app submission and retain historical Klipino builds in `fdroid/metadata/app.klipino.yml` (ClipHistory builds belong to `app.cliphistory`, not here). Never invent a commit or point the public recipe at an uncommitted candidate.
5. Run current fdroidserver `readmeta`, `rewritemeta app.klipino`, `lint app.klipino`, `checkupdates app.klipino`, and `build --test --scan-binary --no-tarball app.klipino:20` after the code-20 public reference exists. Inspect source/APK scans and reference/signing comparison. Preserve canonical YAML produced by the CI-compatible serializer, including a wrapped `Binaries` value. fdroiddata's CI runs fdroidserver from Git with Debian's ruamel.yaml 0.18, which wraps it; fdroidserver 2.4.6 from PyPI pins ruamel.yaml 0.17.21, so its `rewritemeta` puts the value on one line and its `lint` prints yamllint's trailing-space note for `Binaries:`. Neither is a recipe problem (checked 20 December 2026).
6. Open a new MR for `app.klipino` with only the app metadata (the ClipHistory MR stays as it is). Keep its description concise: behavior fixed, exact versions/devices tested, remaining external retest. Check checklist items only when their evidence exists for the submitted commit.
7. Inspect the actual latest CI jobs and reports. A jobless pipeline is not a pass. If account access prevents the run, ask a maintainer to run it; never change billing or provide identity documents automatically. Historic verification notices do not establish the current account state.
8. After merge, check the production build, signing and index. Confirm the app/version appears in the catalogue. Maintainers decide inclusion; a prepared APK, open MR or passing local build is not publication.

The ClipHistory 1.4.5 APK that MR !50917 pins and its tests are recorded in [1.4.5 release verification](release-1.4.5/FINAL_RELEASE.md). [Publication history](F_DROID_PUBLICATION.md) and [the 1.4.4 release](release-1.4.4/FINAL_RELEASE.md) retain earlier evidence without implying a new pass.
