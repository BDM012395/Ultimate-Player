import { readFile } from "node:fs/promises";
import assert from "node:assert/strict";
import test from "node:test";

const source = await readFile(new URL("../worker.js", import.meta.url), "utf8");
const workerModule = await import("data:text/javascript;base64," + Buffer.from(source).toString("base64"));
const worker = workerModule.default;

test("GitHub source GET and PUT work for all three catalog files", async () => {
  const files = new Map([
    ["sports.json", { sha: "sports-sha", content: Buffer.from(JSON.stringify({items:[{title:"Test match",url:"https://example.com/live.m3u8"}]})).toString("base64") }],
    ["iptv.m3u", { sha: "iptv-sha", content: Buffer.from("#EXTM3U\n#EXTINF:-1,Test channel\nhttps://example.com/live.m3u8\n").toString("base64") }],
    ["extra-iptv.m3u", { sha: "extra-sha", content: Buffer.from("#EXTM3U\n#EXTINF:-1,Extra channel\nhttps://example.com/extra.m3u8\n").toString("base64") }]
  ]);
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url, options = {}) => {
    const path = new URL(url).pathname.split("/contents/")[1];
    if (!files.has(path)) return new Response(JSON.stringify({message:"Not Found"}), {status:404});
    if ((options.method || "GET") === "PUT") {
      const body = JSON.parse(options.body);
      files.set(path, {sha:"updated-sha", content:body.content});
      return new Response(JSON.stringify({commit:{sha:"updated-commit"}}), {status:200});
    }
    return new Response(JSON.stringify(files.get(path)), {status:200});
  };
  try {
    const env = {ADMIN_API_KEY:"test-admin", GITHUB_TOKEN:"test-token"};
    const auth = {authorization:"Bearer test-admin"};
    for (const [source, path] of [["sports","sports.json"],["iptv","iptv.m3u"],["extra-iptv","extra-iptv.m3u"]]) {
      const get = await worker.fetch(new Request("https://worker.test/v1/admin/source/"+source,{headers:auth}),env);
      assert.equal(get.status,200,source+" GET");
      assert.equal((await get.json()).path,path);
      const content = source === "sports"
        ? JSON.stringify({items:[{title:"Updated",url:"https://example.com/new.m3u8"}]})
        : "#EXTM3U\n#EXTINF:-1,Updated\nhttps://example.com/new.m3u8\n";
      const put = await worker.fetch(new Request("https://worker.test/v1/admin/source/"+source,{method:"PUT",headers:{...auth,"content-type":"application/json"},body:JSON.stringify({content})}),env);
      assert.equal(put.status,200,source+" PUT");
      assert.equal((await put.json()).ok,true);
    }
    const missing = await worker.fetch(new Request("https://worker.test/v1/admin/source/missing",{headers:auth}),env);
    assert.equal(missing.status,404);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
