# Universal Player Catalog Admin Worker

This is a separate, authenticated Cloudflare Worker gateway for editing the existing media catalog. It writes only to `BDM012395/Universal-Player-Updates:media-catalog/catalog.json`, which the current public catalog reader already consumes.

## Cloudflare Worker secrets

Configure these as **Worker secrets**, not plain variables:

- `ADMIN_API_KEY`: a long random admin-only bearer key (32+ random bytes).
- `GITHUB_TOKEN`: a fine-grained GitHub token limited to the `Universal-Player-Updates` repository with Contents: Read and write.

Deploy `worker.js` as a separate Worker (do not replace the existing `universal-player-media-catalog` Worker). Bind the secrets above. The admin endpoint is:

`https://<new-worker-host>/v1/admin/catalog`

## API

- `GET /v1/admin/catalog` — returns the current JSON catalog.
- `PUT /v1/admin/catalog` — validates and publishes a complete schemaVersion 1 media catalog.
- `GET /v1/admin/source/sports` and `PUT /v1/admin/source/sports` — read and publish `sports.json`.
- `GET /v1/admin/source/iptv` and `PUT /v1/admin/source/iptv` — read and publish `iptv.m3u`.
- `GET /v1/admin/source/extra-iptv` and `PUT /v1/admin/source/extra-iptv` — read and publish `extra-iptv.m3u`.
- `PUT /v1/admin/playback/:id` — encrypts and stores a private playback package.
- `GET /v1/playback/:id` — decrypts and returns a package only after `Authorization: Bearer <ADMIN_API_KEY>` succeeds.
- All catalog and private playback operations require `Authorization: Bearer <ADMIN_API_KEY>`. Never expose this key in a public APK or public repository.

The source routes are allow-listed to the three GitHub files above. Sports writes validate the JSON `items[]` structure and HTTP(S) URLs; playlist writes require `#EXTM3U`. The Android Admin app uses the same runtime-entered Admin API key and this Worker keeps the GitHub token server-side. The Worker preserves the existing three category IDs: `movies`, `videos`, and `series`. Items require `id`, `title`, and an HTTP(S) stream URL in `streamUrl`, `url`, or `uri`. Existing optional playback metadata fields are retained when supplied.

## Security and rollout

- Never place `ADMIN_API_KEY` or `GITHUB_TOKEN` in Android source, resources, build config, or APK.
- The Android Admin UI must ask the owner for the admin key at runtime and send it only over HTTPS. For production, store it using Android Keystore-backed encryption and provide a logout/clear-credentials action.
- Deploy and test this Worker before enabling Publish in the Android app.
- This Worker is additive. The existing public read Worker and User APK remain unchanged.


## Private playback access change

Private playback GET now requires the same admin bearer key as package upload. The owner-only Admin APK prompts for the key when a private catalog item is played and sends it over HTTPS; the key is not saved in the app. This protects encrypted KV records from unauthenticated retrieval, but it is an owner/admin access model, not a public-user entitlement system. Do not ship the admin key in a separate public User APK. A future public app needs a real user-authentication/authorization service and short-lived playback grants.
