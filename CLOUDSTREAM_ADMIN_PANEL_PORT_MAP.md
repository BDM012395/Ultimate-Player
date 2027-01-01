# CloudStream Admin Panel integration map

Status: source analysis only; no app integration or successful build is claimed.

## Preserved constraints
- Same repository and same Ultimate Player app; no second installable app.
- Keep applicationId `com.manutech.universalplayer.clone`, namespace `com.manutech.universalstreamplayer`, NOVA Stable signing identity, and the Cloudflare Worker/catalog contract.
- Keep v0.9.36 release/APK unchanged. Integration branch target is v0.9.42 / versionCode 83.
- Preserve CloudStream GPL-3.0 notices and corresponding source obligations.

## Verified Ultimate Player Admin source (tag v0.9.36)
File: `stream-player/app/src/main/java/com/manutech/universalstreamplayer/MainActivity.kt`
- `showAppDrawer()`: line 693.
- `importSeriesEpisodeBatch(...)`: line 1090.
- `showCatalogAdmin(prefill: JSONObject? = null)`: line 1163.
- `encryptAdminKey(...)` / `decryptAdminKey(...)`: lines 1196–1200.
- `adminSourceRequest(...)`: line 1246.
- The drawer/catalog manager exposes Cloudflare Admin Media Catalog.
- Incoming `ADD_TO_CATALOG` intents support a single prefill object and a bulk episode batch.

These methods are embedded in a large Activity and rely on its helpers, preferences, encryption key, and other catalog operations. They cannot safely be copied as a standalone file without extracting those dependencies.

## Verified CloudStream upstream
Pinned source: `f2ffe6a21b62d1e79ae0db31db7fe5cfa4eef57c`.
- Gradle modules: `:app`, `:shared`, `:library`, `:docs`, `:desktopApp`.
- Android entry Activity: `app/src/main/java/com/lagradost/cloudstream3/MainActivity.kt`.
- App initialization: `app/src/main/java/com/lagradost/cloudstream3/CloudStreamApp.kt`.
- MainActivity uses `NavHostFragment`, `NavController`, `BottomNavigationView`, and `NavigationRailView`.
- Bottom navigation and navigation rail are wired with `setupWithNavController(navController)` and `onNavDestinationSelected(...)`.

## Required implementation sequence
1. Reconcile Gradle roots, module names, version catalogs, and plugin versions so CloudStream becomes the single Android application module—not a second app. Preserve the Ultimate Player applicationId, namespace, signing, and versionCode 83.
2. Extract Admin API transport, encrypted credential storage, catalog models, and UI from the old Activity into a feature boundary. Preserve Cloudflare request/response formats and endpoint contract.
3. Port the Admin UI to a CloudStream-compatible Fragment/navigation destination and add its entry to CloudStream's existing navigation graph/menu.
4. Reconnect provider-to-catalog handoff, including prefilled movie/series metadata and bulk episode batches. Keep Save and Publish explicit; do not auto-publish.
5. Verify package/signing identity, install/update compatibility, provider loading, search, stream playback, admin login, catalog CRUD, bulk import, posters/metadata, and GitHub/Cloudflare publishing.
6. Run GitHub Actions build/tests/signing checks. Do not merge or publish until all required checks pass.

## Build risk
CloudStream upstream uses a newer Android Gradle Plugin/Kotlin/Compose toolchain and its own version catalog. Simply including its app folder as another Gradle project would create a second app, retain the wrong applicationId, and leave Admin unported. Gradle/module reconciliation is a prerequisite.

## Completion criteria
Only claim completion after the same Ultimate Player app launches with CloudStream's full native experience and integrated Admin Panel, installs under the preserved identity, passes GitHub Actions build/tests/signing checks, and the APK is verified. This map alone does not satisfy those criteria.
