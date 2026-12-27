/**
 * Universal Player catalog admin + encrypted private playback API.
 * Deployment marker: private-playback-kv-v1.
 * Public catalog contains metadata and playbackConfigId only.
 * Private packages are AES-256-GCM encrypted in Workers KV.
 */
const OWNER = "BDM012395";
const REPO = "Universal-Player-Updates";
const PATH = "media-catalog/catalog.json";
const BRANCH = "main";
const ALLOWED_CATEGORIES = new Set(["movies", "videos", "series"]);
const MAX_PACKAGE_BYTES = 512 * 1024;

function json(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "access-control-allow-origin": "*",
    "access-control-allow-headers": "authorization, content-type",
    "access-control-allow-methods": "GET, PUT, DELETE, OPTIONS"
  }});
}
function encodeBase64Utf8(value) {
  const bytes = new TextEncoder().encode(value); let binary = "";
  for (let i=0;i<bytes.length;i+=0x8000) binary += String.fromCharCode(...bytes.subarray(i,i+0x8000));
  return btoa(binary);
}
function encodeBytes(bytes) { let binary=""; for(let i=0;i<bytes.length;i+=0x8000) binary+=String.fromCharCode(...bytes.subarray(i,i+0x8000)); return btoa(binary); }
function decodeBytes(value) { return Uint8Array.from(atob(value), c => c.charCodeAt(0)); }
function decodeBase64Utf8(value) {
  const binary = atob(value); const bytes = Uint8Array.from(binary, c => c.charCodeAt(0));
  return new TextDecoder().decode(bytes);
}
function hexBytes(hex) {
  if (!/^[0-9a-fA-F]{64}$/.test(hex || "")) throw new Error("PLAYBACK_ENCRYPTION_KEY must be exactly 64 hexadecimal characters.");
  return Uint8Array.from(hex.match(/.{2}/g), x => parseInt(x,16));
}
async function cryptoKey(env) {
  const secret = String(env.PLAYBACK_ENCRYPTION_KEY || "").trim();
  if (!secret) throw new Error("PLAYBACK_ENCRYPTION_KEY secret is missing.");
  // Accept the documented 64-character hex key as raw AES-256 material.
  // Also accept a securely generated passphrase/secret in other formats by
  // deriving a fixed 256-bit AES key with SHA-256. This avoids confusing
  // hex-format validation errors when Cloudflare stores a non-hex secret.
  const raw = /^[0-9a-fA-F]{64}$/.test(secret)
    ? hexBytes(secret)
    : new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(secret)));
  return crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["encrypt","decrypt"]);
}
async function encryptPackage(env, value) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const plain = new TextEncoder().encode(JSON.stringify(value));
  const encrypted = await crypto.subtle.encrypt({name:"AES-GCM",iv}, await cryptoKey(env), plain);
  return { v:1, alg:"A256GCM", iv:encodeBytes(iv), data:encodeBytes(new Uint8Array(encrypted)), updatedAt:new Date().toISOString() };
}
async function decryptPackage(env, record) {
  if (!record || record.v !== 1 || record.alg !== "A256GCM") throw new Error("Unsupported encrypted playback record.");
  const iv = decodeBytes(record.iv);
  const data = decodeBytes(record.data);
  const plain = await crypto.subtle.decrypt({name:"AES-GCM",iv}, await cryptoKey(env), data);
  return JSON.parse(new TextDecoder().decode(plain));
}
function validId(id) { return /^[A-Za-z0-9_-]{1,120}$/.test(id || ""); }
function validatePackage(input) {
  if (!input || typeof input !== "object" || Array.isArray(input)) throw new Error("Playback package must be a JSON object.");
  const url = String(input.url || input.streamUrl || "").trim();
  let parsed; try { parsed = new URL(url); } catch { throw new Error("Playback package needs a valid URL."); }
  if (!["http:","https:"].includes(parsed.protocol)) throw new Error("Only HTTP(S) media URLs are supported.");
  const bytes = new TextEncoder().encode(JSON.stringify(input)).length;
  if (bytes > MAX_PACKAGE_BYTES) throw new Error("Playback package exceeds 512 KB.");
}
function stripPrivateFields(input) {
  const catalog = JSON.parse(JSON.stringify(input));
  for (const group of catalog.categories || []) for (const item of group.items || []) {
    // New private records expose only a stable reference. Keep legacy items
    // untouched until they are migrated, so existing catalog playback survives.
    if (item.playbackConfigId) {
      delete item.streamUrl; delete item.url; delete item.uri;
      delete item.playbackPackage; delete item.package;
      delete item.headers; delete item.drm; delete item.clearKey; delete item.mimeType;
      item.playbackConfigId = String(item.playbackConfigId);
    }
  }
  return catalog;
}
function validateCatalog(input) {
  if (!input || input.schemaVersion !== 1 || !Array.isArray(input.categories)) throw new Error("Catalog must use schemaVersion 1 and a categories array.");
  const found = new Set();
  for (const group of input.categories) {
    if (!group || !ALLOWED_CATEGORIES.has(String(group.id || "").toLowerCase())) throw new Error("Only movies, videos and series categories are supported.");
    const id = String(group.id).toLowerCase(); if (found.has(id)) throw new Error("Duplicate category: " + id); found.add(id);
    if (!Array.isArray(group.items)) throw new Error("Category " + id + " must contain items[].");
    const ids = new Set();
    for (const item of group.items) {
      const itemId=String(item?.id||"").trim(), title=String(item?.title||"").trim();
      if (!itemId || !title) throw new Error("Each item needs an id and title.");
      if (ids.has(itemId)) throw new Error("Duplicate item id in " + id + ": " + itemId); ids.add(itemId);
      if (!item.playbackConfigId) {
        const stream=String(item.streamUrl||item.url||item.uri||"").trim();
        let parsed; try { parsed=new URL(stream); } catch { throw new Error("Missing private playback configuration for " + title); }
        if (!["http:","https:"].includes(parsed.protocol)) throw new Error("Invalid stream URL for " + title);
      }
    }
  }
  for (const required of ALLOWED_CATEGORIES) if (!found.has(required)) throw new Error("Missing required category: " + required);
}
async function githubRequest(env, method, body, targetPath = PATH) {
  const safePath = String(targetPath || "");
  if (![PATH, "sports.json", "iptv.m3u", "extra-iptv.m3u"].includes(safePath)) throw new Error("Catalog path is not allowed.");
  const url=`https://api.github.com/repos/${OWNER}/${REPO}/contents/${safePath}`;
  const headers={accept:"application/vnd.github+json",authorization:`Bearer ${env.GITHUB_TOKEN}`,"x-github-api-version":"2022-11-28","user-agent":"Universal-Player-Catalog-Admin"};
  const response=await fetch(url,{method,headers:{...headers,...(body?{"content-type":"application/json"}:{})},body:body?JSON.stringify(body):undefined});
  const payload=await response.json().catch(()=>({}));
  if(!response.ok) throw new Error(`GitHub API ${response.status}: ${payload.message||"request failed"}`);
  return payload;
}
function authorized(request, env) {
  return !!env.ADMIN_API_KEY && request.headers.get("authorization") === `Bearer ${env.ADMIN_API_KEY}`;
}
export default {
  async fetch(request, env) {
    if(request.method==="OPTIONS") return new Response(null,{status:204,headers:{"access-control-allow-origin":"*","access-control-allow-headers":"authorization, content-type","access-control-allow-methods":"GET, PUT, DELETE, OPTIONS"}});
    const url=new URL(request.url), path=url.pathname;
    if(path==="/v1/playback/" || path==="/v1/playback") return json({error:"Playback id required"},400);
    const playbackMatch=path.match(/^\/v1\/playback\/([A-Za-z0-9_-]{1,120})$/);
    const adminPlaybackMatch=path.match(/^\/v1\/admin\/playback\/([A-Za-z0-9_-]{1,120})$/);
    if(playbackMatch && request.method==="GET") {
      // Admin-only endpoint retained for trusted administration tools.
      if(!authorized(request,env)) return json({error:"Unauthorized"},401);
      if(!env.KV) return json({error:"KV binding is not configured."},503);
      try {
        const record=await env.KV.get("playback:"+playbackMatch[1],"json");
        if(!record) return json({error:"Playback configuration not found."},404);
        const playback=await decryptPackage(env,record);
        return json({id:playbackMatch[1],playback});
      } catch(error) { return json({error:String(error.message||error)},500); }
    }
    const viewerMatch=path.match(/^\/v1\/viewer\/playback\/([A-Za-z0-9_-]{1,120})$/);
    if(viewerMatch && request.method==="GET") {
      // Viewer access is limited to entries currently published and enabled in the public catalog.
      // No Admin API key is exposed to end users; unpublished/disabled IDs are denied.
      if(!env.KV) return json({error:"KV binding is not configured."},503);
      try {
        const catalogResponse=await fetch("https://raw.githubusercontent.com/BDM012395/Universal-Player-Updates/main/media-catalog/catalog.json",{cf:{cacheTtl:0,cacheEverything:false}});
        if(!catalogResponse.ok) return json({error:"Published catalog is unavailable."},503);
        const catalog=await catalogResponse.json();
        const id=viewerMatch[1];
        const published=(catalog.categories||[]).some(group=>(group.items||[]).some(item=>item && item.enabled!==false && String(item.playbackConfigId||"")===id));
        if(!published) return json({error:"This channel is not currently published or enabled."},404);
        const record=await env.KV.get("playback:"+id,"json");
        if(!record) return json({error:"Playback configuration not found."},404);
        const playback=await decryptPackage(env,record);
        return json({id,playback});
      } catch(error) { return json({error:String(error.message||error)},500); }
    }
    if(adminPlaybackMatch && ["PUT","DELETE"].includes(request.method)) {
      if(!authorized(request,env)) return json({error:"Unauthorized"},401);
      if(!env.KV) return json({error:"KV binding is not configured."},503);
      try {
        const id=adminPlaybackMatch[1];
        if(request.method==="DELETE") { await env.KV.delete("playback:"+id); return json({ok:true,deleted:id}); }
        const incoming=await request.json(); validatePackage(incoming);
        const record=await encryptPackage(env,incoming);
        await env.KV.put("playback:"+id,JSON.stringify(record),{metadata:{version:1}});
        return json({ok:true,id,encrypted:true});
      } catch(error) { return json({error:String(error.message||error)},400); }
    }
    const sourceMatch=path.match(/^\\/v1\\/admin\\/source\\/(sports|iptv|extra-iptv)$/);
    if(sourceMatch && ["GET","PUT"].includes(request.method)) {
      if(!env.ADMIN_API_KEY || !env.GITHUB_TOKEN) return json({error:"Worker secrets are not configured."},503);
      if(!authorized(request,env)) return json({error:"Unauthorized"},401);
      const source=sourceMatch[1];
      const sourcePath=source==="sports"?"sports.json":source==="iptv"?"iptv.m3u":"extra-iptv.m3u";
      try {
        if(request.method==="GET") {
          const file=await githubRequest(env,"GET",null,sourcePath);
          const content=decodeBase64Utf8(file.content.replace(/\\n/g,""));
          return json({path:sourcePath,sha:file.sha,content});
        }
        const incoming=await request.json();
        const content=String(incoming.content||"");
        if(!content.trim()) throw new Error("Catalog content cannot be empty.");
        if(source==="sports") {
          const parsed=JSON.parse(content);
          if(!parsed || !Array.isArray(parsed.items)) throw new Error("sports.json must contain items[].");
          for(const item of parsed.items) {
            if(!String(item.title||"").trim()) throw new Error("Every sports item needs a title.");
            const parsedUrl=new URL(String(item.url||""));
            if(!["http:","https:"].includes(parsedUrl.protocol)) throw new Error("Every sports item needs an HTTP(S) URL.");
            item.category="Live Sports";
          }
          parsed.updatedAt=new Date().toISOString().slice(0,10);
        } else if(!content.startsWith("#EXTM3U")) {
          throw new Error("Playlist must start with #EXTM3U.");
        }
        const current=await githubRequest(env,"GET",null,sourcePath);
        const saved=await githubRequest(env,"PUT",{message:"Admin: publish "+sourcePath,content:encodeBase64Utf8(content.endsWith("\\n")?content:content+"\\n"),sha:current.sha,branch:BRANCH},sourcePath);
        return json({ok:true,path:sourcePath,commit:saved.commit?.sha||null});
      } catch(error) { return json({error:String(error.message||error)},400); }
    }
    if(path!=="/v1/admin/catalog") return json({error:"Not found"},404);
    if(!env.ADMIN_API_KEY || !env.GITHUB_TOKEN) return json({error:"Worker secrets are not configured."},503);
    if(!authorized(request,env)) return json({error:"Unauthorized"},401);
    if(request.method==="GET") {
      try { const file=await githubRequest(env,"GET"); return json({catalog:JSON.parse(decodeBase64Utf8(file.content.replace(/\n/g,""))),sha:file.sha}); }
      catch(error) { return json({error:String(error.message||error)},502); }
    }
    if(request.method==="PUT") {
      try {
        const incoming=await request.json(); validateCatalog(incoming);
        const current=await githubRequest(env,"GET");
        const safe=stripPrivateFields(incoming);
        const content=encodeBase64Utf8(JSON.stringify({...safe,catalogVersion:Number(incoming.catalogVersion||0)+1,updatedAt:new Date().toISOString().slice(0,10)},null,2)+"\n");
        const saved=await githubRequest(env,"PUT",{message:"Admin: publish safe media catalog",content,sha:current.sha,branch:BRANCH});
        return json({ok:true,commit:saved.commit?.sha||null,path:PATH});
      } catch(error) { return json({error:String(error.message||error)},400); }
    }
    return json({error:"Method not allowed"},405);
  }
};
