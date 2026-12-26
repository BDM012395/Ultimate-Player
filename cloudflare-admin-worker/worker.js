/**
 * Universal Player Media Catalog Admin API
 *
 * Deploy as a separate Cloudflare Worker. This is a write-only admin gateway:
 * - Admin requests require Authorization: Bearer <ADMIN_API_KEY>.
 * - GitHub token stays in Worker secrets, never in the Android APK.
 * - Writes the canonical JSON consumed by the existing media-catalog reader.
 */
const OWNER = "BDM012395";
const REPO = "Universal-Player-Updates";
const PATH = "media-catalog/catalog.json";
const BRANCH = "main";
const ALLOWED_CATEGORIES = new Set(["movies", "videos", "series"]);

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "access-control-allow-origin": "*",
      "access-control-allow-headers": "authorization, content-type",
      "access-control-allow-methods": "GET, PUT, OPTIONS",
    },
  });
}

function encodeBase64Utf8(value) {
  const bytes = new TextEncoder().encode(value);
  let binary = "";
  const chunkSize = 0x8000;
  for (let offset = 0; offset < bytes.length; offset += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(offset, offset + chunkSize));
  }
  return btoa(binary);
}

function validateCatalog(input) {
  if (!input || input.schemaVersion !== 1 || !Array.isArray(input.categories)) {
    throw new Error("Catalog must use schemaVersion 1 and a categories array.");
  }
  const found = new Set();
  for (const group of input.categories) {
    if (!group || !ALLOWED_CATEGORIES.has(String(group.id || "").toLowerCase())) {
      throw new Error("Only movies, videos and series categories are supported.");
    }
    const id = String(group.id).toLowerCase();
    if (found.has(id)) throw new Error("Duplicate category: " + id);
    found.add(id);
    if (!Array.isArray(group.items)) throw new Error("Category " + id + " must contain items[].");
    const itemIds = new Set();
    for (const item of group.items) {
      if (!item || typeof item !== "object") throw new Error("Invalid catalog item.");
      const itemId = String(item.id || "").trim();
      const title = String(item.title || "").trim();
      const stream = String(item.streamUrl || item.url || item.uri || "").trim();
      let parsed;
      try { parsed = new URL(stream); } catch { throw new Error("Invalid stream URL for " + title); }
      if (!itemId || !title || !["http:", "https:"].includes(parsed.protocol)) {
        throw new Error("Each item needs an id, title and HTTP(S) stream URL.");
      }
      if (itemIds.has(itemId)) throw new Error("Duplicate item id in " + id + ": " + itemId);
      itemIds.add(itemId);
    }
  }
  for (const required of ALLOWED_CATEGORIES) {
    if (!found.has(required)) throw new Error("Missing required category: " + required);
  }
}

async function githubRequest(env, method, body) {
  const url = `https://api.github.com/repos/${OWNER}/${REPO}/contents/${PATH}`;
  const headers = {
    "accept": "application/vnd.github+json",
    "authorization": `Bearer ${env.GITHUB_TOKEN}`,
    "x-github-api-version": "2022-11-28",
    "user-agent": "Universal-Player-Catalog-Admin",
  };
  const response = await fetch(url, {
    method,
    headers: { ...headers, ...(body ? { "content-type": "application/json" } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const payload = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(`GitHub API ${response.status}: ${payload.message || "request failed"}`);
  return payload;
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: {
      "access-control-allow-origin": "*",
      "access-control-allow-headers": "authorization, content-type",
      "access-control-allow-methods": "GET, PUT, OPTIONS",
    }});
    const url = new URL(request.url);
    if (url.pathname !== "/v1/admin/catalog") return json({ error: "Not found" }, 404);
    if (!env.ADMIN_API_KEY || !env.GITHUB_TOKEN) return json({ error: "Worker secrets are not configured." }, 503);
    const auth = request.headers.get("authorization") || "";
    if (auth !== `Bearer ${env.ADMIN_API_KEY}`) return json({ error: "Unauthorized" }, 401);

    if (request.method === "GET") {
      try {
        const file = await githubRequest(env, "GET");
        const decoded = atob(file.content.replace(/\n/g, ""));
        const bytes = Uint8Array.from(decoded, c => c.charCodeAt(0));
        return json({ catalog: JSON.parse(new TextDecoder().decode(bytes)), sha: file.sha });
      } catch (error) { return json({ error: String(error.message || error) }, 502); }
    }

    if (request.method === "PUT") {
      try {
        const incoming = await request.json();
        validateCatalog(incoming);
        const current = await githubRequest(env, "GET");
        const content = encodeBase64Utf8(JSON.stringify({
          ...incoming,
          catalogVersion: Number(incoming.catalogVersion || 0) + 1,
          updatedAt: new Date().toISOString().slice(0, 10),
        }, null, 2) + "\n");
        const saved = await githubRequest(env, "PUT", {
          message: "Admin: publish media catalog",
          content,
          sha: current.sha,
          branch: BRANCH,
        });
        return json({ ok: true, commit: saved.commit?.sha || null, path: PATH });
      } catch (error) { return json({ error: String(error.message || error) }, 400); }
    }
    return json({ error: "Method not allowed" }, 405);
  },
};
