# Ultimate Player

Independent Android media player application with an owner-only Admin Catalog and a CloudStream-compatible provider/extension runtime.

- App display name: **Ultimate Player**
- Current app version declared in the Android project: **0.7.25** (versionCode 32)
- Package name: `com.manutech.universalplayer.clone`
- Android namespace: `com.manutech.universalstreamplayer`
- Android project: `stream-player/`
- App module: `stream-player/app/`
- CI: GitHub Actions only

## Architecture

Ultimate Player retains its own UI, branding, navigation, Cloudflare Admin Catalog, update system and Media3 playback engine. The provider runtime adds HTTPS extension repositories, SHA-256-verified `.cs3` installation, provider search, extractor stream resolution, subtitle handoff and a direct handoff into the Admin Catalog form.

The pinned CloudStream v4.9.1 API is built from the `cloudstream-upstream/` Git submodule. CloudStream's application UI, launcher, app identity and separate APK updater are not included.

Implementation details and current acceptance-test requirements are documented in [CLOUDSTREAM_RUNTIME_INTEGRATION.md](CLOUDSTREAM_RUNTIME_INTEGRATION.md).

## Licensing

The combined provider-runtime project is distributed under **GNU GPL-3.0-or-later**. See [LICENSE](LICENSE) and [licenses/CLOUDSTREAM-GPL-3.0.txt](licenses/CLOUDSTREAM-GPL-3.0.txt). The exact upstream source commit is pinned in the submodule. Preserve upstream notices and provide the corresponding source when distributing covered builds.

## Build and release safeguards

- Keep the package name, namespace and NOVA stable signing identity unchanged.
- Existing releases and APK assets must remain untouched.
- Runtime validation workflows build a signed APK artifact for testing only; they do not publish a GitHub Release.
- The CloudStream runtime integration remains on its feature branch and draft pull request until separately approved for merge/release.
- Do not change advertising SDKs as part of the provider runtime work.
