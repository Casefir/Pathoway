# Pathoway

Standalone Quest app that builds patched APKs for Gorilla Tag fangames (Unity IL2CPP, arm64-v8a):

- **Load a mod menu library** — 4 pre-made menus (Essentials, Movement, Party, Full Kit) or a custom arm64 `.so`.
- **Checksum shield** — the untouched original APK is embedded in the patched APK and mirrored at runtime, so any
  checksum the game computes over its own APK (MD5, SHA-1, SHA-256, CRC32, size) returns the **original** checksum.
- **X button menu** — the injected GLES2 menu starts closed and opens when you press **X** on the left controller.
- **Original identity** — the original manifest, package name, version, label and resources are kept byte-identical. At runtime the original APK is mirrored, injected libraries are hidden from `/proc/self/maps`, `/proc/self/smaps` and `dl_iterate_phdr`, and the shield exports neutral symbol names. Only the signing certificate stays the Pathoway key (the original key is not available).
- **No root** — the patched APK loads the menu through a `libmain.so` wrapper.
- **ASCII terminal UI** — the app is pure ASCII text, with a boot animation, typing status line, blink/spin caret, pulsing title, press feedback and staggered section reveals.

Site: <https://casefir.github.io/Pathoway/>

## Files

| Path | What it is |
| --- | --- |
| `Pathoway.apk` | The app (signed, arm64, minSdk 29, targetSdk 34). |
| `mods/libpathoway_*.so` | Pre-made menu libraries (also bundled in the app and in `app/assets/libs/`). |
| `native/pathoway_main.c` | `libmain.so` wrapper: loads shield, preloads `libunity.so`/`libil2cpp.so`, forwards `JNI_OnLoad` to `libmain_orig.so`, then loads the menu so hooks cover the engine libraries. |
| `native/pathoway_shield.c` | Checksum mirror: GOT hooks on file APIs (app libraries only) + embedded original APK materialization. |
| `native/pathoway_menu.c` | Menu engine: `eglSwapBuffers` hook, GLES2 UI, X/stick/A input through IL2CPP, mods. Compiled with `-DPRESET_ID=0..3`. |
| `native/font_atlas.h` | 16x16 ASCII bitmap font atlas for the GLES2 menu. |
| `app/java/com/casefir/pathoway/` | `MainActivity` (UI), `Injector` (APK patching engine), `ApkSigner` (v2 signer), `PathowayProvider` (install/share URIs). |
| `app/assets/signing.p12` | Self-signed RSA-2048 key (alias/pass `pathoway`) used to sign patched APKs and `Pathoway.apk`. |
| `tools/test_engine.sh` | Desktop test for the engine + signer (synthetic fangame APK). |
| `index.html`, `logo.svg`, `.nojekyll` | GitHub Pages site. |

## Use

1. Install `Pathoway.apk` on the headset (SideQuest or browser).
2. Select the target APK: **Scan installed apps** (lists every installed app, games first; copies the APK
   of an already-installed app, even if it is not a Unity game), or **Pick an APK file**.
3. Select a mod menu library or **Load a custom .so library**.
4. Keep **Spoof APK checksum from the original file** on (recommended) and tap **BUILD PATCHED APK**.
   The patched APK is saved to `Download/Pathoway/<game>-pathoway.apk` and can be installed from the app.
5. Start the patched game and press **X** on the left controller to open the menu.

Menu controls: **X** open/close, **stick up/down** select row, **stick left/right** change slider, **A** toggle row.

## Mod menus

| Menu | Mods |
| --- | --- |
| Essentials | Speed Boost, Low Gravity, Freeze Time, FPS Unlock, Camera FOV |
| Movement | Speed Boost, Low Gravity, Long Arms, Camera FOV |
| Party | Tag All, Freeze Time, Low Gravity, Speed Boost, FPS Unlock |
| Full Kit | All seven: Speed, Gravity, Freeze, FPS, Tag All, Long Arms, Camera FOV |

Menu footer shows `IL2CPP: CONNECTED/NOT FOUND`, the input sources found (`INPUT`, `OVR`, `POLLER`) and the shield
status (`CHECKSUM MIRROR: ON ... SHA256 <first 16 hex>`).

## How the injection works (`Injector.java`)

1. Hashes the original APK file (SHA-256, MD5, CRC32, size) and checks the layout (`lib/arm64-v8a`, `libmain.so` or
   `libunity.so`). Rejects APKs that already have Pathoway.
2. Patches the original checksum, package name and mirror size into the shield library's 1 KB `.pwaycfg` block
   (placeholder marker `PWAYCFG1|`).
3. Rewrites the APK zip:
   - `lib/arm64-v8a/libmain.so` → kept as `libmain_orig.so`; the wrapper is written as `libmain.so`.
   - adds `libpathoway_shield.so`, `libpathoway_menu.so` (the loaded lib), `assets/pathoway/info.txt`.
   - with the shield on: adds `assets/pathoway/original.apk` (STORED, uncompressed).
   - native libs are STORED and aligned to 16 KB; other entries keep their method; old `META-INF` v1 signatures drop.
4. Signs with APK Signature Scheme v2 (`ApkSigner.java`, RSA PKCS#1 v1.5 + SHA-256) using `signing.p12`.

## How the runtime shield works (`pathoway_shield.c`)

- Runs in the game process when the wrapper loads it, before Unity starts.
- Locates the installed APK (`/proc/self/maps`, `/data/app` scan) and copies `assets/pathoway/original.apk` out of
  the APK into the game's own cache (`/.unity_cache`) if it is not already there.
- Patches GOT slots in loaded app libraries (and `libjavacore`/`libopenjdk` for Java file reads) for `open`, `open64`,
  `openat`, `openat64`, `fopen`, `fopen64`, `stat`, `lstat`, `fstatat`, `fstatat64`, `access`, `faccessat`.
  Calls whose path is the game's `base.apk` are redirected to the original copy.
- Anti-detection: reads of `/proc/self/maps` and `/proc/self/smaps` from app libraries get a sanitized copy
  (`/.unity_map`) with all Pathoway entries (`libpathoway_*`, `libmain_orig.so`) removed; `dl_iterate_phdr` calls
  from app libraries skip the same modules.
- The shield exports neutral names (`unity_bridge_status()`, `unity_bridge_install()`) for the wrapper and the menu.

## Build

```bash
bash build.sh              # builds native libs, the 4 menus, and Pathoway.apk
bash tools/test_engine.sh  # desktop test: patch synthetic fangame APK, verify v2 signature, inspect entries
```

Requirements: `clang` with aarch64 target, Android build-tools (`aapt2`, `d8`, `zipalign`, `apksigner`),
`android.jar` (API 34), JDK (`javac`, `keytool`), Python 3 for the test script.

## Verification done

- `bash tools/test_engine.sh` passes:
  - patched synthetic fangame APK verifies with `apksigner verify` (v2 scheme, 1 signer, minSdk 29);
  - embedded original bytes equal the source; wrapper, menu and original `libmain.so` entries are correct;
  - shield config contains `pkg`, `sha256`, `md5`, `crc32`, `size`, `spoof=1`, `menu=...`;
  - native libs are STORED and 16 KB aligned; v1 signature files are removed;
  - shield-off mode embeds no original APK; APK without `libmain.so` gets the wrapper added; re-patching is rejected.
- `Pathoway.apk` builds, is v3-signed and verifies with `apksigner verify`.

## Limits (not tested on hardware)

- No Quest headset or Gorilla Tag fangame APK was available. The runtime parts — wrapper loading, shield
  materialization and GOT redirection, GLES2 menu rendering, X/stick/A input via IL2CPP, and the mods themselves —
  were **not run on a device**.
- The shield mirrors APK **file** checksums. It does not forge the signing certificate: games that check their own
  signature or certificate hash will see the Pathoway key instead of the original.
- Works only for Unity arm64 fangames with `libmain.so` (or `libunity.so`, best effort when `libmain.so` is missing)
  and, for mods, exported IL2CPP symbols.
- Installed apps with split APKs (base APK + split APKs) are patched from the base APK only. Split apps are
  not supported and may not install or run after patching.
- Installing a patched APK over the installed original fails on the signature check, because patched APKs
  use the Pathoway key. **REPLACE + INSTALL** removes the installed app first (its data is erased), then
  opens the installer.
- The menu hooks `eglSwapBuffers`; Vulkan-only games will not draw it.
- Tag All, Long Arms, Camera FOV and the X-button sources (legacy `UnityEngine.Input`, `OVRInput`,
  `ControllerInputPoller`) are best effort and depend on the game's classes and input setup.
- The mods use time scale, gravity, frame rate and generic object lookups (same approach as DBroot Mod Menu).
  Use only on fangames you own or have permission to modify.
