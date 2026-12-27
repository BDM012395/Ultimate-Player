# CloudStream Runtime Integration — Compatibility and Compliance Plan

## Scope approved for Ultimate Player

Ultimate Player remains an independent Android application. Its existing branding, home screen, navigation, Cloudflare catalog/admin tools, update system, and Media3 playback implementation are retained. This work adds only the provider/extension capabilities needed to browse repositories, install and update extensions, load provider APIs, resolve extractor links, and hand resolved streams to the existing Media3 player.

No CloudStream application UI, launcher, application identity, updater, or separate app is to be imported.

## Upstream baseline examined

- Upstream: https://github.com/recloudstream/cloudstream
- Release examined: **v4.9.1** (published 2026-11-09)
- Pinned source commit: `c92e0cf02eda0429fbb4b2fcea4b528cb65aa9fb` in the `cloudstream-upstream/` Git submodule.
- App dependency is pinned to `com.github.recloudstream.cloudstream:library-jvm:v4.9.1` so the app can retain its existing compileSdk 35 rather than consuming the Android AAR that requires compileSdk 37.
- License: GNU General Public License v3.0 (see `licenses/CLOUDSTREAM-GPL-3.0.txt`)
- Relevant upstream areas:
  - `library/src/commonMain/kotlin/com/lagradost/cloudstream3/plugins/BasePlugin.kt`
  - `library/src/commonMain/kotlin/com/lagradost/cloudstream3/plugins/CloudstreamPlugin.kt`
  - `app/src/main/java/com/lagradost/cloudstream3/plugins/Plugin.kt`
  - `app/src/main/java/com/lagradost/cloudstream3/plugins/PluginManager.kt`
  - `app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt`
  - `library/src/commonMain/kotlin/com/lagradost/cloudstream3/MainAPI.kt`
  - `library/src/commonMain/kotlin/com/lagradost/cloudstream3/utils/ExtractorApi.kt`

## Build compatibility finding

The current Ultimate Player Android project uses AGP 8.7.3, Kotlin 2.0.21, compileSdk 35, and Java 17. CloudStream v4.9.1's library build uses the Android Kotlin Multiplatform Library plugin from AGP 9.1.1, Kotlin 2.4.0, compileSdk 37, and a large multiplatform dependency catalog. Its app module also depends on CloudStream's shared and library modules and a broader runtime stack.

Therefore, simply copying PluginManager.kt or adding a DexClassLoader is not a working integration: provider bytecode references CloudStream API classes and methods that must exist with compatible binary signatures. A fake or partial API shim would cause extension load failures or runtime crashes.

## Implemented foundation on the isolated feature branch

- `ExtensionRepositoryClient.kt`: HTTPS-only repository and plugin-list retrieval, bounded response sizes, SHA-256-required package downloads, safe filenames, temporary staging, and verified install files with persisted hash sidecars.
- `ExtensionRuntime.kt`: verifies package hashes again before loading, reads the extension manifest, loads the extension class with Android `PathClassLoader`, supplies the Android plugin base class, registers providers, and exposes provider search and stream-resolution callbacks.
- `ExtensionsActivity.kt`: Ultimate Player-native repository management, extension installation, provider selection/search, stream selection, and handoff to the existing Media3 player.
- `MainActivity.kt` adds the Extensions & Providers drawer entry and loads verified installed extensions at startup.

These components are implementation work, not yet proof that every third-party extension is compatible. Real provider tests and playback verification remain mandatory.

## Required implementation stages

1. Establish a reproducible, pinned upstream API/runtime source baseline and its complete GPL notices.
2. Resolve the Gradle/toolchain and dependency strategy without changing the existing application ID, namespace, signing configuration, Media3 player, or current update/release files.
3. Implement the extension repository catalog and secure package download/update path, including manifest parsing, SHA-256 validation, safe filenames, and atomic installs.
4. Integrate the compatible Provider API, Extractor API, plugin lifecycle, and classloader; reject incompatible extensions with a clear diagnostic rather than crashing the app.
5. Add an Ultimate Player-native Extensions/Providers screen and provider search/results flow. Keep the existing app UI and player.
6. Connect resolved streams and headers/subtitles to the existing Media3 playback pipeline.
7. Add automated tests for repository parsing, hashes, install/update/rollback, plugin loading, provider discovery, and stream handoff.
8. Run GitHub Actions build and tests on this feature branch. Only after successful build, signing-certificate verification, and explicit release readiness checks should a release be considered.

## Non-negotiable safeguards

- Do not alter package name `com.manutech.universalplayer.clone` or namespace `com.manutech.universalstreamplayer`.
- Do not replace or bypass the NOVA stable signing key or existing update identity.
- Do not change or overwrite the existing v0.7.25 release or its APK.
- Do not import CloudStream's app UI or create a second CloudStream app.
- Do not publish an unsigned APK or claim provider compatibility before actual runtime tests.
- Do not add advertising SDK removals or changes as part of this work.
- Preserve upstream copyright and license notices. Distribute the corresponding source and required notices in accordance with GPL-3.0 when conveying covered builds.
