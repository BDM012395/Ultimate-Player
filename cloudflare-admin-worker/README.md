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
- `PUT /v1/admin/catalog` — validates and publishes a complete schemaVersion 1 catalog.
- Both require `Authorization: Bearer <ADMIN_API_KEY>`.

The Worker preserves the existing three category IDs: `movies`, `videos`, and `series`. Items require `id`, `title`, and an HTTP(S) stream URL in `streamUrl`, `url`, or `uri`. Existing optional playback metadata fields are retained when supplied.

## Security and rollout

- Never place `ADMIN_API_KEY` or `GITHUB_TOKEN` in Android source, resources, build config, or APK.
- The Android Admin UI must ask the owner for the admin key at runtime and send it only over HTTPS. For production, store it using Android Keystore-backed encryption and provide a logout/clear-credentials action.
- Deploy and test this Worker before enabling Publish in the Android app.
- This Worker is additive. The existing public read Worker and User APK remain unchanged.
