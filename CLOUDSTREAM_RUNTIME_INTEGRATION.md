# CloudStream Runtime Integration — Implementation and Verification

## Approved application architecture

Ultimate Player remains an independent Android application. Its existing branding, home screen, navigation, Cloudflare catalog/admin tools, update system, and Media3 playback implementation are retained. Only provider/extension capabilities are added: repository discovery, verified extension installation and updates, provider APIs, extractor APIs, and handing resolved stream URLs and headers to the existing Media3 player.

No CloudStream application UI, launcher, application identity, updater, or separate app is imported.

## Pinned upstream baseline

- Upstream source: https://github.com/recloudstream/cloudstream
- Release baseline: **v4.9.1 compatibility lineage; audited upstream snapshot is newer than the v4.9.1 tag**
- Exact pinned commit: `f2ffe6a21b62d1e79ae0db31db7fe5cfa4eef57c`
- The pinned snapshot is 53 commits ahead of the v4.9.1 stable tag; do not describe the submodule as an exact v4.9.1 source checkout.
- Source is included as the `cloudstream-upstream/` Git submodule.
- License: GNU General Public License v3.0; complete license text is in `licenses/CLOUDSTREAM-GPL-3.0.txt`.
- Runtime API module: `library`, published by its upstream build as `com.lagradost.api:library-android:1.0.1`.
- The Android target is required: it provides CloudStream's real Android `Context` bridge; the plain JVM target intentionally has a no-op context bridge.
- Android extension base: the corresponding `Plugin` base-class contract is supplied in Ultimate Player under `com.lagradost.cloudstream3.plugins.Plugin`; it extends the pinned upstream `BasePlugin`.

## Runtime implementation on this branch

- `ExtensionRepositoryClient.kt`: HTTPS-only repository and plugin-list retrieval, bounded response sizes, SHA-256-required package downloads, safe internal names, temporary staging, and verified installation with persisted hash sidecars.
- `ExtensionRuntime.kt`: re-verifies package hashes before loading, reads the extension manifest, uses Android `PathClassLoader`, checks the plugin base type, runs plugin lifecycle loading, exposes provider search, and collects extractor stream callbacks.
- `ExtensionsActivity.kt`: Ultimate Player-native repository management, extension installation, provider selection/search, stream selection, copy-URL action, and handoff to either the existing Media3 player or the Admin Catalog prefill form.
- `MainActivity.kt`: includes the Extensions & Providers drawer entry, loads installed extensions at startup, accepts resolved stream URLs/headers/DRM/subtitle tracks through its incoming-media path, and opens the Admin Catalog with title, stream package, MIME type, headers, and non-secret DRM metadata prefilled.
- Existing package name `com.manutech.universalplayer.clone`, namespace `com.manutech.universalstreamplayer`, version identity, NOVA signing setup, catalog, and player are retained.

## Build compatibility strategy

CloudStream v4.9.1 uses Kotlin 2.4.0, AGP 9.1.1, and a Gradle 9.4.1 wrapper. The app build has therefore been aligned to those compiler/plugin versions while retaining its existing application ID, namespace, target SDK 35, Media3 1.5.1 player, and NOVA signing environment.

The CI validation job checks out the exact CloudStream submodule commit, builds and publishes the upstream JVM API library to the runner's local Maven repository, and then builds Ultimate Player against that pinned API. This avoids depending on a JitPack prebuilt artifact and ensures the API used by the app is built from the included source. The CI image currently provides Android API 36, so the upstream library's compileSdk catalog value is overridden to 36 only in the ephemeral CI checkout; no upstream submodule source or committed upstream build file is modified.

## Runtime scope and compatibility boundary

The upstream source is used as the provider API/runtime reference, not as a drop-in CloudStream application shell. Ultimate Player currently supplies a deliberately small Android `Plugin` compatibility class and its own extension loader. App-shell facilities such as CloudStream video click actions and their UI/player dependencies are not automatically available to third-party extensions. Any future compatibility additions must include their complete dependency surface and lifecycle cleanup; adding isolated class-name shims is unsafe.

The current loader has a provider rollback cleanup path, but it is not a complete port of upstream `PluginManager` unload/update lifecycle. This is a known integration limitation to resolve and test before claiming full CloudStream runtime parity.

## Verification status and remaining acceptance tests

A previous validation attempt failed during the app build while using the old Gradle 8.9 / AGP 8.7.3 / Kotlin 2.0.21 toolchain and the remote JitPack dependency. The separate upstream API compilation workflow succeeded. The revised no-release validation workflow now builds the API locally and uses the matching toolchain; its result must be checked before claiming the Android app compiles.

Even a successful compile does not prove every third-party extension works. Before release, test on a real Android device:
1. Add the official extension repository and parse its plugin list.
2. Download a known API-v1 provider and verify its SHA-256.
3. Load it and confirm the provider registers without a classloader or binary API error.
4. Search for content and load a title.
5. Resolve one or more extractor streams, preserving stream headers/referer and loading provider subtitle URLs in Media3 (subtitle-specific request headers still require device validation).
6. Play a verified HLS and DASH result through Ultimate Player's existing Media3 player.
7. Restart the app and verify the installed extension is restored and still loads.
8. Verify updates and rollback do not corrupt the last known-good extension package.
9. Verify the produced APK package identity and NOVA signing certificate match the established stable app.

## Non-negotiable safeguards

- Do not alter package name `com.manutech.universalplayer.clone` or namespace `com.manutech.universalstreamplayer`.
- Do not replace or bypass the NOVA stable signing key or existing update identity.
- Do not change or overwrite existing releases or their APK assets.
- Do not import CloudStream's app UI or create a second CloudStream app.
- Do not publish an unsigned APK or claim provider compatibility before actual runtime tests.
- Do not change Start.io or any advertising SDK as part of this integration.
- Preserve upstream copyright and license notices. When conveying covered builds, distribute the corresponding source and required notices in accordance with GPL-3.0.
