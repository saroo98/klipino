#!/usr/bin/env python3
"""Static delivery guards. This does NOT compile Android or inspect a built APK."""
from pathlib import Path
import hashlib
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main"
ANDROID = "{http://schemas.android.com/apk/res/android}"
results: list[tuple[str, bool]] = []

def check(name: str, condition: bool) -> None:
    results.append((name, bool(condition)))
    print(f"{'PASS' if condition else 'FAIL'}  {name}")

def text(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

manifest = ET.parse(MAIN / "AndroidManifest.xml").getroot()
app = manifest.find("application")
assert app is not None
permissions = {p.get(ANDROID + "name") for p in manifest.findall("uses-permission")}
check("source requests exactly the seven reviewed permissions", permissions == {
    "moe.shizuku.manager.permission.API_V23", "com.hamondev.shevery.permission.PRIVILEGED_API", "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", "android.permission.POST_NOTIFICATIONS",
    "android.permission.RECEIVE_BOOT_COMPLETED", "android.permission.USE_BIOMETRIC"})
check("source disables Android backup", app.get(ANDROID + "allowBackup") == "false" and app.get(ANDROID + "fullBackupContent") == "false")
check("source disables cleartext traffic", app.get(ANDROID + "usesCleartextTraffic") == "false")
providers = app.findall("provider")
providers_by_name = {p.get(ANDROID + "name"): p for p in providers}
shizuku_provider = providers_by_name.get("rikka.shizuku.ShizukuProvider")
image_provider = providers_by_name.get(".client.ImageProvider")
check("Shizuku provider protected by system signature permission", len(providers) == 2 and shizuku_provider is not None and
      shizuku_provider.get(ANDROID + "permission") == "android.permission.INTERACT_ACROSS_USERS_FULL")
check("image provider is private and shares one image at a time by grant", image_provider is not None and
      image_provider.get(ANDROID + "exported") == "false" and image_provider.get(ANDROID + "grantUriPermissions") == "true")
services = app.findall("service")
services_by_name = {s.get(ANDROID + "name"): s for s in services}
tile, recovery, rows, backup_job = (services_by_name.get(n) for n in (".ui.ClipboardTileService", ".client.RecordingRecoveryService", ".ui.HistoryWidget$Service", ".ui.AutoBackup$Job"))
check("tile, private special-use recovery, private widget rows and private backup job are the only Android services",
      len(services) == 4 and None not in (tile, recovery, rows, backup_job) and
      tile.get(ANDROID + "permission") == "android.permission.BIND_QUICK_SETTINGS_TILE" and
      recovery.get(ANDROID + "exported") == "false" and recovery.get(ANDROID + "foregroundServiceType") == "specialUse" and
      rows.get(ANDROID + "exported") == "false" and rows.get(ANDROID + "permission") == "android.permission.BIND_REMOTEVIEWS" and
      backup_job.get(ANDROID + "exported") == "false" and backup_job.get(ANDROID + "permission") == "android.permission.BIND_JOB_SERVICE")
receivers = app.findall("receiver")
by_name = {r.get(ANDROID + "name"): r for r in receivers}
boot, widget, copy = (by_name.get(n) for n in (".client.RecorderBootReceiver", ".ui.HistoryWidget", ".ui.HistoryWidget$CopyReceiver"))
check("only boot receiver is private and not direct-boot aware", boot is not None and
      boot.get(ANDROID + "exported") == "false" and boot.get(ANDROID + "directBootAware") != "true")
check("widget provider and its private copy receiver are the only other receivers", len(receivers) == 3 and len(by_name) == 3 and
      widget is not None and widget.get(ANDROID + "directBootAware") != "true" and
      [a.get(ANDROID + "name") for a in widget.findall("intent-filter/action")] == ["android.appwidget.action.APPWIDGET_UPDATE"] and
      [m.get(ANDROID + "name") for m in widget.findall("meta-data")] == ["android.appwidget.provider"] and
      copy is not None and copy.get(ANDROID + "exported") == "false" and copy.find("intent-filter") is None)
def intent_filters(element):
    """Every filter as sorted (actions, categories, data attributes), so the comparison is exact."""
    def names(f, tag): return tuple(sorted(e.get(ANDROID + "name", "") for e in f.findall(tag)))
    def data(f): return tuple(sorted(tuple(sorted((k.replace(ANDROID, ""), v) for k, v in e.attrib.items())) for e in f.findall("data")))
    return sorted((names(f, "action"), names(f, "category"), data(f)) for f in element.findall("intent-filter"))
activities = app.findall("activity")
declared = {a.get(ANDROID + "name"): a for a in activities}
DEFAULT, PLAIN_TEXT = ("android.intent.category.DEFAULT",), ((("mimeType", "text/plain"),),)
check("activities are exactly the launcher, text picker and share target with reviewed filters",
      len(activities) == 3 and not app.findall("activity-alias") and {n: intent_filters(a) for n, a in declared.items()} == {
          ".ui.MainActivity": [(("android.intent.action.MAIN",), ("android.intent.category.LAUNCHER",), ())],
          ".ui.PickerActivity": sorted([(("android.intent.action.PROCESS_TEXT",), DEFAULT, PLAIN_TEXT), (("app.klipino.QUICK_COPY",), DEFAULT, ())]),
          ".ui.ShareActivity": [(("android.intent.action.SEND",), DEFAULT, PLAIN_TEXT)]})
picker, share = declared.get(".ui.PickerActivity"), declared.get(".ui.ShareActivity")
check("picker and share target stay out of recents, in the caller's task, without permissions", all(
      a is not None and a.get(ANDROID + "excludeFromRecents") == "true" and a.get(ANDROID + "permission") is None and
      a.get(ANDROID + "launchMode") is None for a in (picker, share)) and
      picker.get(ANDROID + "taskAffinity") == "" and share.get(ANDROID + "taskAffinity") is None and
      share.get(ANDROID + "noHistory") == "true")
for element in [app, *app.findall("activity"), *services, *receivers]:
    name = element.get(ANDROID + "name", "")
    if name.startswith("."):
        path = MAIN / "java/app/klipino" / (name[1:].split("$")[0].replace(".", "/") + ".kt")
        check(f"manifest class exists: {name}", path.is_file())
for xml in sorted(MAIN.rglob("*.xml")):
    ET.parse(xml)
check("all source XML parses", True)

sources = list((MAIN / "java").rglob("*.kt")) + list((MAIN / "java").rglob("*.java"))
source = "\n".join(p.read_text(encoding="utf-8") for p in sources)
check("no unfinished production implementation markers", not re.search(r"\bTODO\s*\(|NotImplementedError|IMPLEMENT_ME|FIXME", source))
check("no runtime network client imports", not re.search(r"import\s+(java\.net|okhttp|io\.ktor|retrofit|com\.google\.firebase)\b", source))
check("no external process execution", not re.search(r"Runtime\.getRuntime\(\)\.exec|ProcessBuilder\(", source))
check("no Accessibility or keyboard components", "AccessibilityService" not in source and "InputMethodService" not in source)
check("no repeating clipboard polling mechanism", not re.search(r"Timer\(|scheduleAtFixedRate|while\s*\(true\)|Thread\.sleep", source))
privacy = text("app/src/main/java/app/klipino/ui/ScreenPrivacy.kt")
settings_page = text("app/src/main/java/app/klipino/ui/SettingsPage.kt")
check("screenshots are allowed by default and Block screenshots turns on one conditional window policy", "FLAG_SECURE" in privacy and
      "clearFlags" in privacy and 'flag("allow_screenshots", true)' in text("app/src/main/java/app/klipino/ui/AppSettings.kt") and
      "toggle(R.string.block_screenshots,!settings.allowScreenshots," in settings_page and "settings.allowScreenshots=!value" in settings_page and
      all("ScreenPrivacy.apply" in text("app/src/main/java/app/klipino/ui/" + name) for name in ["MainActivity.kt", "Ui.kt", "QuickCopyDialog.kt", "PickerActivity.kt"]))
check("tile uses immutable PendingIntent and unlock", "FLAG_IMMUTABLE" in text("app/src/main/java/app/klipino/ui/ClipboardTileService.kt") and "unlockAndRun" in source)
check("a repeated tile press reuses the Quick copy panel that is still opening", "quick?.get()?.takeIf { it.open }" in text("app/src/main/java/app/klipino/ui/ClipboardTileService.kt") and "val open get()=isShowing && !closed" in text("app/src/main/java/app/klipino/ui/QuickCopyDialog.kt"))
images = text("app/src/main/java/app/klipino/client/ImageStore.kt")
check("saved images follow Delete after, with its guard against a date set ahead",
      "wall-elapsed-bootWall>DAY_MS)Long.MIN_VALUE" in images and "partition { it.time>=cutoff }" in images and
      "ImageStore.maxAge(context,page.status.getInt(\"maxAgeDays\"))" in text("app/src/main/java/app/klipino/client/DaemonClient.kt"))
check("normal app uses private no-backup files", "noBackupFilesDir" in text("app/src/main/java/app/klipino/client/PrivateHistory.kt"))
check("shell does not truncate or chmod private files", not re.search(r"ftruncate|Os\.chmod|setLength\(", "\n".join(p.read_text(encoding="utf-8") for p in (MAIN / "java/app/klipino/daemon").glob("*.kt"))))
bridge = text("app/src/main/java/app/klipino/daemon/PlatformClipboardBridge.kt")
check("system callback UID and identity are checked", "getCallingUid() != 1000" in bridge and "clearCallingIdentity" in bridge and "restoreCallingIdentity" in bridge)
model = text("app/src/main/java/app/klipino/core/Model.kt")
check("sensitive text is saved unless the user turns on skipping it",
      "const val DEFAULT_CAPTURE_SENSITIVE = true" in model and "val captureSensitive: Boolean = DEFAULT_CAPTURE_SENSITIVE" in model and
      "toggle(R.string.skip_sensitive,!latest.getBoolean(\"captureSensitive\",DEFAULT_CAPTURE_SENSITIVE)," in settings_page and
      "if(value) { sensitiveState();action(Action.SENSITIVE_SKIP) } else saveSensitive(capture=true)" in settings_page and
      "SettingsPage.Action.SENSITIVE_SKIP->confirm(" in text("app/src/main/java/app/klipino/ui/MainActivity.kt") and
      "command({it.changeSensitivePolicy(capture=false)})" in text("app/src/main/java/app/klipino/ui/MainActivity.kt"))
check("sensitive skipping checked before text extraction", bridge.index("if (sensitive && !captureSensitive())") < bridge.index("val raw"))
check("clipboard source is not coerced through content providers", "coerceToText(" not in bridge and "getItemAt(0).text" in bridge)
shell_actions = text("app/src/main/java/app/klipino/daemon/ShellActions.kt")
image_provider_source = text("app/src/main/java/app/klipino/client/ImageProvider.kt")
check("copied images are opt-in, never sensitive and never read in the shell process",
      "if (!sensitive && wantImages())" in bridge and not re.search(r"InputStream|readBytes|\.read\(", shell_actions) and
      "ownAuthority }) return" in bridge and "minOf(clip.itemCount, MAX_COPIED_IMAGES)" in bridge)
image_store_source = text("app/src/main/java/app/klipino/client/ImageStore.kt")
check("saved images are streamed in authenticated chunks and never held whole in memory",
      "ChunkSealer(out,key(context),header,MAX_BYTES)" in image_store_source and "ChunkOpener(input,key(context),header,MAX_BYTES)" in image_store_source and
      not re.search(r"readBytes|ByteArrayOutputStream", image_store_source + image_provider_source))
check("only the recorder can hand an image to the image provider, and saved images are read-only",
      "Binder.getCallingUid()!=SHELL_UID)throw SecurityException" in image_provider_source and 'if(mode!="r")throw FileNotFoundException' in image_provider_source)
daemon = text("app/src/main/java/app/klipino/daemon/ClipboardUserService.kt")
aidl = text("app/src/main/aidl/app/klipino/ipc/IClipboardDaemon.aidl")
methods = re.findall(r"\b(?:Bundle|String|void)\s+(\w+)\([^;]*?\)\s*=\s*\d+\s*;", aidl)
check("all AIDL entrypoints implemented", all(re.search(r"override fun " + name + r"\(", daemon) for name in methods) and len(methods) == 41 and
      {"attachEncrypted", "attachJournaled", "setSensitivePolicy", "view", "importBatch", "deleteEntries", "moveEntry", "retentionPreview", "protectionPreview", "restoreSettings"}.issubset(methods))
for name in methods:
    if name == "destroy":
        continue
    start = daemon.index("override fun " + name + "(")
    body = daemon[start:]
    next_method = body.find("override fun ", len("override fun "))
    if next_method >= 0:
        body = body[:next_method]
    check(f"owner-UID guard on {name}", "requireOwner()" in body)
check("Shizuku destroy transaction matches documented constant", "destroy() = 16777114" in aidl)
check("helper watches Shizuku server rather than UI lifetime", "IBinder shizukuServer" in aidl and "server.linkToDeath" in daemon and "leaseAlive=false" in daemon)
check("replacement/unlinked private data is handled", "attachedFileIds!=incomingIds" in daemon and "st_nlink" in text("app/src/main/java/app/klipino/daemon/FdAccess.kt"))
check("daemon uses bounded queue", "ArrayBlockingQueue<Runnable>(256)" in daemon)
check("cancelled expiry deadlines are removed immediately", "ScheduledThreadPoolExecutor(1)" in daemon and "removeOnCancelPolicy=true" in daemon)
check("owner stop gates clipboard reads and serial commits", "if(!canRead())return" in bridge and
      "if(!ownerStop.check())" in daemon and "FLAG_STOPPED" in text("app/src/main/java/app/klipino/daemon/OwnerStopGuard.kt") and
      "REASON_USER_REQUESTED" in text("app/src/main/java/app/klipino/daemon/OwnerStopGuard.kt"))
check("recovery retries are bounded and user-stop gated", "longArrayOf(1000,3000,10_000)" in source and
      "mayRecover(options,boot" in source and re.search(r'putBoolean\("explicit_stop",\s*true\)', source) is not None)
check("quick tile uses the platform QS dialog without a task launch or overlay permission",
      "showDialog(dialog)" in source and "QuickCopyActivity" not in source and
      "android.service.quicksettings.ACTIVE_TILE" not in text("app/src/main/AndroidManifest.xml") and
      "SYSTEM_ALERT_WINDOW" not in permissions)
preview_source = text("app/src/main/java/app/klipino/core/SearchPreview.kt")
check("IPC history is paged", "count in 1..200" in daemon and "listPreview(" in daemon and "SearchPreview.snippet(text, query)" in preview_source and "maxLength:Int=180" in preview_source)
client_source = text("app/src/main/java/app/klipino/client/DaemonClient.kt")
live_page = client_source[client_source.find("fun livePage("):client_source.find("fun liveText(")]
check("sensitive text travels as a preview only when the app asks for it, never while the phone is locked and never to the widget",
      'if (sensitive && !shown) "" else' in preview_source and "listPreview(" in client_source and
      "flags and VIEW_SENSITIVE_TEXT!=0" in daemon and "!settings.hideSensitive && !locked" in client_source and
      "isKeyguardLocked!=false" in client_source and "if(pinnedOnly)VIEW_PINNED else 0,null)" in live_page and "flags(" not in live_page and
      "VIEW_SENSITIVE_TEXT" not in live_page.replace("Never with VIEW_SENSITIVE_TEXT", "") and
      "!it.sensitive" in text("app/src/main/java/app/klipino/ui/HistoryWidget.kt"))
check("self-test uses tested probe tracker", "ProbeTracker()" in daemon and "probe.match" in daemon)
build = text("app/build.gradle.kts")
check("compile and target API 37", "compileSdk = 37" in build and "targetSdk = 37" in build)
check("release is not marked debuggable", "isDebuggable = false" in build)
check("build pins Shizuku dependencies", build.count(":13.1.5") == 2)
check("the app is Klipino with the id app.klipino, and the former id is gone from its code",
      'applicationId = "app.klipino"' in build and 'namespace = "app.klipino"' in build and
      '<string name="app_name">Klipino</string>' in text("app/src/main/res/values/strings.xml") and
      not any("app.cliphistory" in p.read_text(encoding="utf-8") for d in ("main", "debug", "androidTest") for p in ROOT.glob(f"app/src/{d}/**/*") if p.is_file() and p.suffix in (".kt", ".java", ".aidl", ".xml")))
check("file-format constants keep the former name, so older backups, exports and stored files still open",
      '"ClipHistory slot"' in text("app/src/main/java/app/klipino/core/EncryptedSlot.kt") and
      'KEY_LABEL="ClipHistory images"' in text("app/src/main/java/app/klipino/client/ImageStore.kt") and
      'FORMAT_ID = "cliphistory-export"' in text("app/src/main/java/app/klipino/core/HistoryExport.kt") and
      'OLD_TEXT_HEADER = "ClipHistory export"' in text("app/src/main/java/app/klipino/core/HistoryExport.kt") and
      'EXTENSION = "chbackup"' in text("app/src/main/java/app/klipino/core/BackupCodec.kt"))
check("Windows script does not silently accept SDK licences", "--licenses" in text("tools/build-windows.ps1") and not re.search(r"yes\s*\||'y'\s*\|", text("tools/build-windows.ps1")))
check("Windows build gates actual APK signature and permissions", "apksigner.bat" in text("tools/build-windows.ps1") and "Unexpected permission in built APK" in text("tools/build-windows.ps1"))
for path in ("README.md", "START_HERE.md", "BUILDING.md", "DEVICE_TESTS.md", "SECURITY.md", "VERIFICATION.md", "LICENSE", "THIRD_PARTY_NOTICES.md", "docs/SOURCES.md", "BUILD_WINDOWS.cmd", "gradlew", "gradlew.bat"):
    check(f"delivery file: {path}", (ROOT / path).is_file())
if "--distribution" in sys.argv:
    check("no signing material distributed", not (ROOT / ".signing").exists())
check("APK includes full runtime notices", (MAIN / "assets/licenses/NOTICES.txt").is_file() and "Permission is hereby granted" in text("app/src/main/assets/licenses/NOTICES.txt") and "END OF TERMS AND CONDITIONS" in text("app/src/main/assets/licenses/NOTICES.txt"))
gpl = (ROOT / "LICENSE").read_bytes().replace(b"\r\n", b"\n")
notices = text("app/src/main/assets/licenses/NOTICES.txt")
notice = text("NOTICE") if (ROOT / "NOTICE").is_file() else ""
check("app licence is the official GPL-3.0 text, its LICENSES copy and the in-app notices match it, NOTICE carries the section 7 terms and AGENTS.md exists",
      hashlib.sha256(gpl).hexdigest() == "3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986" and
      (ROOT / "LICENSES/GPL-3.0-only.txt").read_bytes().replace(b"\r\n", b"\n") == gpl and
      gpl.decode("utf-8") in notices and notice != "" and notice in notices and
      "SPDX-License-Identifier: GPL-3.0-only" in notice and "ADDITIONAL TERMS UNDER SECTION 7" in notice and
      (ROOT / "AGENTS.md").is_file() and
      all("License: GPL-3.0-only" in text(f"fdroid/{d}/app.klipino.yml") for d in ("metadata", "submission")))
AUTHOR = "Saro Xizirnijad"
COPYRIGHT = f"Copyright (C) 2026 {AUTHOR} and Klipino contributors"
CREDIT = f"Based on Klipino by {AUTHOR}"
def flat(s: str) -> str:
    return " ".join(s.split())
check("the copyright line, the required credit and the author's full name are in NOTICE, the in-app notices, AGENTS.md, README.md, the About line and the F-Droid recipes",
      all(COPYRIGHT in flat(t) and CREDIT in flat(t) and f'in full, as "{AUTHOR}"' in flat(t) for t in (notice, notices)) and
      COPYRIGHT in text("AGENTS.md") and CREDIT in text("AGENTS.md") and COPYRIGHT in text("README.md") and CREDIT in text("README.md") and
      f"Klipino %1$s \u00b7 by {AUTHOR} \u00b7 GPL-3.0 license" in text("app/src/main/res/values/ui_strings.xml") and
      all(f"AuthorName: {AUTHOR}\n" in text(f"fdroid/{d}/app.klipino.yml") for d in ("metadata", "submission")))
# Released records (docs/release-*, the MIT text of 1.4.9 and earlier) and the website, which is checked on its own, keep what they said.
OLD_CREDIT = re.compile(r"Klipino\s+by\s+saroo98|saroo98\s+and\s+Klipino\s+contributors|Klipino [^\s\u00b7]+ \u00b7 by saroo98|AuthorName:\s*saroo98|copyright holder,\s+saroo98", re.I)
SKIP_DIRS = {".git", ".gradle", ".idea", ".tools", ".signing", "build", "website", "node_modules"}
stale = []
for folder, dirs, files in os.walk(ROOT):
    here = Path(folder)
    dirs[:] = [d for d in dirs if d not in SKIP_DIRS and not (here == ROOT / "docs" and d.startswith("release-"))]
    for name in files:
        path = here / name
        if path.suffix.lower() not in {".md", ".txt", ".xml", ".kt", ".java", ".py", ".yml", ".yaml", ".kts", ".html", ".json", ""}:
            continue
        try:
            body = path.read_text(encoding="utf-8")
        except (UnicodeDecodeError, OSError):
            continue
        if OLD_CREDIT.search(flat(body)):
            stale.append(path.relative_to(ROOT).as_posix())
check("no living file still credits the author as saroo98 instead of by full name" + (f": {', '.join(stale)}" if stale else ""), not stale)
art = json.loads(text("branding/asset-manifest.json"))["assets"]
art_bad = [a["destination"] for a in art if not (ROOT / a["destination"]).is_file() or
           hashlib.sha256((ROOT / a["destination"]).read_bytes()).hexdigest() != a["sha256"]]
check("every logo file listed in branding/asset-manifest.json is present with its recorded SHA-256" + (f": {', '.join(art_bad)}" if art_bad else ""),
      len(art) >= 20 and not art_bad)
# The slip of the logo used until 2026-12-19. Release records keep it; nothing that is shown today may.
OLD_MARK = "M6 1L12 2L10.8 10L4.8 9Z"
old_mark = []
for top in ("app/src", "branding", "website", "fastlane", "README.md"):
    for path in ([ROOT / top] if (ROOT / top).is_file() else (ROOT / top).rglob("*")):
        if path.is_file() and path.suffix.lower() in {".xml", ".svg", ".html", ".js", ".kt", ".md", ".json", ".css"} and OLD_MARK in path.read_text(encoding="utf-8", errors="replace"):
            old_mark.append(path.relative_to(ROOT).as_posix())
check("no app resource, branding file, website file or README still draws the old logo" + (f": {', '.join(old_mark)}" if old_mark else ""), not old_mark)
launcher = text("app/src/main/res/mipmap-anydpi/ic_launcher.xml")
check("the adaptive launcher icon has its own monochrome layer for themed icons",
      '<monochrome android:drawable="@drawable/ic_launcher_monochrome" />' in launcher and (MAIN / "res/drawable/ic_launcher_monochrome.xml").is_file() and
      '<foreground android:drawable="@drawable/ic_launcher_foreground" />' in launcher)
check("official Gradle wrapper is checksum pinned", "distributionSha256Sum=" in text("gradle/wrapper/gradle-wrapper.properties") and (ROOT / "gradle/wrapper/gradle-wrapper.jar").is_file())
UI = "app/src/main/java/app/klipino/ui/"
lock = text(UI + "AppLock.kt")
check("app lock is off by default, asks only Android's own unlock sheet and keeps its unlocked state in memory",
      'flag("app_lock", false)' in text(UI + "AppSettings.kt") and "BiometricPrompt" in lock and
      "BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL" in lock and "BIOMETRIC_WEAK" not in lock and
      "SharedPreferences" not in lock and "prefs" not in lock and "elapsedRealtime" in lock and "currentTimeMillis" not in lock)
check("every surface that shows saved text asks the app lock first",
      "checkLock()" in text(UI + "MainActivity.kt") and "AppLock.locked(this)" in text(UI + "PickerActivity.kt") and
      "AppLock.locked(this,settings)" in text(UI + "ClipboardTileService.kt") and text(UI + "HistoryWidget.kt").count("AppLock.enabled(") >= 4 and
      "AppLock.enabled(" in privacy)
check("chip colours travel in backups as an optional field under the same format version, and their sheet hides behind the app lock",
      "private const val VERSION: Byte = 1" in text("app/src/main/java/app/klipino/core/BackupCodec.kt") and
      "private const val VERSION_IMAGES: Byte = 2" in text("app/src/main/java/app/klipino/core/BackupCodec.kt") and
      "if (!colors.isEmpty)" in text("app/src/main/java/app/klipino/core/HistoryExport.kt") and
      '"chip_colors" -> colors = chipColors(value(0))' in text("app/src/main/java/app/klipino/core/HistoryExport.kt") and
      "ChipColorSheet(ui) { title,body -> track(ui.sheet(title,body)) }" in text(UI + "MainActivity.kt") and
      "ChipColorSheet(" not in text(UI + "EntryEditor.kt") + text(UI + "HistoryHome.kt"))
check("F-Droid build metadata is supplied", (ROOT / "fdroid/metadata/app.klipino.yml").is_file())
failed = [name for name, ok in results if not ok]
print(f"RESULT {len(results)-len(failed)}/{len(results)} static source checks passed")
print("Android build, merged-manifest, APK and physical-device tests are NOT implied by these checks.")
sys.exit(1 if failed else 0)
