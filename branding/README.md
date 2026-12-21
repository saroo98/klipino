# Klipino artwork

The Klipino logo, "Soft cascade": three rounded cards stepped down to the right, the newest in front. It replaced the earlier slip-and-holder symbol on 2026-12-19; the lettering is the outlined Klipino wordmark made on 2026-12-16. See `ARTWORK-PROVENANCE.md`. `asset-manifest.json` records the logo kit's digest and the hash of every file copied from it.

| Surface | Asset | Size / use |
| --- | --- | --- |
| Android launcher, round icon, splash, Settings and Recents | `app/src/main/res/mipmap-anydpi/ic_launcher.xml` | 108 dp adaptive icon: fixed green background (`@color/icon_background`), white mark 52 dp wide inside the 66 dp safe zone, so every mask leaves it whole. Android applies the mask. Android 12+ builds the splash screen from it. |
| Themed icon (Android 13+) | `app/src/main/res/drawable/ic_launcher_monochrome.xml` | Monochrome layer of the adaptive icon, the same shape as the foreground, kept separate so it can be tuned on its own. |
| Quick Settings tile, tile request and notifications | `app/src/main/res/drawable/ic_klipino_system.xml` | 24 dp solid white vector, redrawn on the pixel grid inside the 20 dp live area; Android tints it. |
| Welcome and Settings > About | Same adaptive launcher resource | 48 dp; adjacent accessible app name. No extra font or raster asset in the APK. |
| F-Droid catalog | `fastlane/metadata/android/en-US/images/icon.png` | 512 x 512 PNG, full-bleed square. |
| F-Droid feature graphic | `fastlane/metadata/android/en-US/images/featureGraphic.png` | 1024 x 500 PNG without alpha: mark and lettering on the page colour. |
| GitHub README | `klipino.svg`, `klipino-dark.svg` | Transparent outlined wordmarks, 46.45 x 16 units; light/dark selected with a picture element. |
| GitHub repository social preview | `social-preview.png` | 1280 x 640 PNG, prepared for repository Settings. It has to be uploaded there by hand. |
| Symbol alone | `symbol.svg` | The mark in black on a 16-unit grid, for one-colour use. |
| Favicons | `favicon.svg`, `favicon.ico` | The same files as in `website/`: the SVG is the mark in green, sage in dark mode; the ICO (16, 32, 48 px) is the round app icon, white on green, so it reads on light and dark tabs. |
| Website | `website/favicon.*`, `icon-*.png`, `apple-touch-icon.png`, `og.png`, the header mark in `index.html` and `404.html`, `K.LOGO` and the tile icon in `js/demo/icons.js` | `og.png` (1200 x 630) keeps its headline and screenshot with the new mark beside the name. |

Below 32 px use the pixel-fitted versions (the tile icon, the favicons), not the master mark scaled down. Functional Copy, Search and other action icons, and the Quick copy and New note shortcut icons, keep their own meaning.

The artwork files are licensed with the app (GPL-3.0-only from 1.5.0, MIT up to 1.4.9), but no rights under trademark law are granted in the name or logo: modified versions must use their own name and icon. See term (e) in `NOTICE`.

Artwork provenance is in `ARTWORK-PROVENANCE.md`. Inter lettering is outlined; the font binary is not included. Its source licence is retained in `LICENSES/Inter-OFL.txt`.
