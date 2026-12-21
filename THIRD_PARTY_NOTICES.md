# Third-party components

The release runtime dependency tree contains only:

| Component | Version | Licence |
| --- | --- | --- |
| Shizuku API, provider, aidl and shared | 13.1.5 | MIT, Copyright 2021 RikkaW |
| Kotlin standard library | 2.2.10 | Apache-2.0, JetBrains and contributors |
| JetBrains annotations | 13.0 | Apache-2.0 |
| AndroidX annotation | 1.3.0 | Apache-2.0, Android Open Source Project |

All of these licences are compatible with the GPL-3.0, under which the app is distributed. Complete MIT and Apache licence texts, the Kotlin notice, the app's own GPL-3.0 text and its additional terms are included in `app/src/main/assets/licenses/NOTICES.txt`, available in Help & privacy > Open-source licences. Original app code from version 1.5.0 is licensed under GPL-3.0-only with additional terms under its section 7; see `LICENSE` and `NOTICE`. Versions up to 1.4.9 were released under the MIT License, kept in `LICENSES/MIT-ClipHistory.txt` as the historical licence of those versions. `LICENSES/GPL-3.0-only.txt` is an identical copy of `LICENSE`.

`LICENSES/` also includes JUnit's EPL-1.0 licence (test dependency 4.13.2) and the Gradle distribution notice for the official Gradle wrapper. These development components are not runtime libraries in the APK. JUnit is used only to run host tests at build time and is not linked into or shipped with the app; EPL-1.0 is not compatible with the GPL, so it must stay a test-only tool. Gradle and AGP use Apache-2.0. SDK and JDK distributions are installed separately and retain their own licences.

Shizuku manager is a separate prerequisite, not bundled in this source or APK. Its [official source](https://github.com/RikkaApps/Shizuku) is [Apache-2.0 licensed](https://github.com/RikkaApps/Shizuku/blob/master/LICENSE). Obtain it from its official upstream and review its own notices. Klipino does not use its logo or branding.

The app's original launcher artwork, native interface and synthetic store captures are covered by the project's licence: GPL-3.0-only from version 1.5.0, MIT up to 1.4.9. `NOTICE` grants no trademark rights in the name or logo: modified versions need their own name and icon. No separate font binary or external stock artwork is bundled. Android provides the system typeface at runtime.

The approved Klipino logo is original supplied artwork. Its geometric Android resources contain no font. The repository wordmark contains outlined Inter 4.001 lettering, with provenance in `branding/ARTWORK-PROVENANCE.md` and its source SIL Open Font License in `LICENSES/Inter-OFL.txt`. No Inter font binary is distributed or loaded by the app.

Upstreams: https://github.com/RikkaApps/Shizuku-API, https://github.com/JetBrains/kotlin, https://github.com/JetBrains/java-annotations, https://android.googlesource.com/platform/frameworks/support/, https://github.com/junit-team/junit4, https://github.com/gradle/gradle.
