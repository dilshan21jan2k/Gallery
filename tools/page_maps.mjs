#!/usr/bin/env node
/* Draws the maps in the pictures for the page. The tests that draw the screens have no map of their own, so they ask here, and get
   the same map the app shows: the app's own style, drawn by MapLibre in a browser, with the data of OpenStreetMap from OpenFreeMap.

     npm install maplibre-gl playwright      once, in a folder of your own
     node tools/page_maps.mjs FOLDER         FOLDER is that folder; pieces of the map that were fetched stay in FOLDER/kept

   Listens on http://127.0.0.1:8031 until it is stopped: POST {style, lat, lon, zoom, w, h, density}, and a PNG comes back. */
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { createRequire } from "node:module";
import { join, resolve } from "node:path";

const folder = resolve(process.argv[2]);
const need = createRequire(join(folder, "package.json"));
const { chromium } = need("playwright");
const kept = join(folder, "kept");
mkdirSync(kept, { recursive: true });
const PORT = 8031, TILES = "https://tiles.openfreemap.org";
const newest = (await (await fetch(`${TILES}/planet`)).json()).tiles[0];

const browser = await chromium.launch({ args: ["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader"] });
const context = await browser.newContext();
const LOCAL = `http://127.0.0.1:${PORT}/lib/`;
await context.route(u => u.origin === TILES, async route => {
  let url = route.request().url();
  const at = url.match(/\/now\/(\d+)\/(\d+)\/(\d+)\.pbf/);
  if (at) url = newest.replace("{z}", at[1]).replace("{x}", at[2]).replace("{y}", at[3]);
  const file = join(kept, createHash("sha1").update(url).digest("hex"));
  if (!existsSync(file)) {
    for (let n = 0; ; n++) {
      const r = await fetch(url).catch(() => null);
      if (r && (r.ok || r.status === 204 || r.status === 404)) { writeFileSync(file, r.ok ? Buffer.from(await r.arrayBuffer()) : ""); break; }
      if (n === 4) return route.abort();
      await new Promise(go => setTimeout(go, 500 << n));
    }
  }
  await route.fulfill({ body: readFileSync(file), contentType: "application/x-protobuf", headers: { "Access-Control-Allow-Origin": "*" } });
});

const pages = new Map();
async function draw(q) {
  const key = JSON.stringify([q.style, q.w, q.h, q.density]);
  let page = pages.get(key);
  if (!page) {
    if (pages.size > 12) { const [old] = pages.keys(); await pages.get(old).close(); pages.delete(old); }
    page = await context.newPage();
    page.on("console", m => m.type() === "error" && console.error(m.text()));
    await page.setViewportSize({ width: q.w, height: q.h });
    await page.goto(`${LOCAL}start.html`);
    await page.evaluate(async q => {
      document.body.innerHTML = `<div id="m" style="position:fixed;inset:0;width:${q.w}px;height:${q.h}px"></div>`;
      const { Map } = await import("./maplibre-gl.mjs");
      window.map = new Map({ container: "m", style: JSON.parse(q.style), center: [q.lon, q.lat], zoom: q.zoom, pixelRatio: q.density, fadeDuration: 0, interactive: false, attributionControl: false, canvasContextAttributes: { preserveDrawingBuffer: true } });
      await new Promise(go => window.map.once("idle", go));
    }, q);
    pages.set(key, page);
  }
  const data = await page.evaluate(async q => {
    const map = window.map;
    const idle = new Promise(go => map.once("idle", go));
    map.jumpTo({ center: [q.lon, q.lat], zoom: q.zoom });
    map.triggerRepaint();
    await idle;
    return map.getCanvas().toDataURL("image/png");
  }, q);
  return Buffer.from(data.slice(data.indexOf(",") + 1), "base64");
}

let turn = Promise.resolve();
createServer((ask, answer) => {
  if (ask.method === "GET" && ask.url.startsWith("/lib/")) {
    const name = ask.url.slice(5).split("?")[0];
    if (name === "start.html") return answer.writeHead(200, { "Content-Type": "text/html" }).end('<!DOCTYPE html><link rel="stylesheet" href="maplibre-gl.css"><style>body{margin:0}</style><body>');
    if (!/^[\w.-]+$/.test(name)) return answer.writeHead(404).end();
    const file = join(folder, "node_modules/maplibre-gl/dist", name);
    if (!existsSync(file)) return answer.writeHead(404).end();
    return answer.writeHead(200, { "Content-Type": name.endsWith(".css") ? "text/css" : "text/javascript" }).end(readFileSync(file));
  }
  const parts = [];
  ask.on("data", d => parts.push(d)).on("end", () => {
    turn = turn.then(async () => {
      try { const b = await draw(JSON.parse(Buffer.concat(parts))); answer.writeHead(200, { "Content-Type": "image/png" }).end(b); }
      catch (e) { console.error(e); answer.writeHead(500).end(String(e)); }
    });
  });
}).listen(PORT, "127.0.0.1", () => console.log("ready"));
