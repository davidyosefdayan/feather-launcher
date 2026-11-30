// Saves the still pictures of the 3D phone listed in src/tour.ts to src/assets/renders/.
// Run again whenever a screenshot or the phone model changes: start `npm run dev`, then
// `npm run renders` (or `npm run renders http://localhost:4321`).
// Uses headless Chrome through its DevTools protocol, and sharp (installed with Astro).
import { spawn } from "node:child_process";
import { mkdtempSync, mkdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import sharp from "sharp";

const base = process.argv[2] ?? "http://localhost:4321";
const only = process.argv.slice(3);
const chromePath = process.env.CHROME ?? "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const chrome = spawn(chromePath, [
  "--headless=new", "--remote-debugging-port=9334", `--user-data-dir=${mkdtempSync(join(tmpdir(), "renders-"))}`,
  "--use-angle=swiftshader", "--enable-unsafe-swiftshader", "--ignore-gpu-blocklist", "about:blank",
], { stdio: "ignore" });

let ws;
for (let i = 0; i < 50 && !ws; i++) {
  try {
    const page = (await (await fetch("http://127.0.0.1:9334/json")).json()).find((t) => t.type === "page");
    if (page) ws = new WebSocket(page.webSocketDebuggerUrl);
  } catch {}
  if (!ws) await sleep(200);
}
await new Promise((r) => ws.addEventListener("open", r));
let id = 0;
const pending = new Map();
ws.addEventListener("message", (e) => {
  const m = JSON.parse(e.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m.result); pending.delete(m.id); }
});
const send = (method, params = {}) => new Promise((r) => { const i = ++id; pending.set(i, r); ws.send(JSON.stringify({ id: i, method, params })); });
const evaluate = async (expression) => (await send("Runtime.evaluate", { expression, returnByValue: true })).result.value;
// Opens a page and waits until that page (not the one before it) says it has drawn.
const open = async (url) => {
  await send("Page.navigate", { url });
  for (let i = 0; i < 100; i++) {
    if ((await evaluate("location.href + ' ' + document.title")) === `${url} ready`) break;
    await sleep(150);
  }
  await sleep(200);
};

// The frame is 80 x 150 mm around the phone, at 10 px per mm.
await send("Emulation.setDeviceMetricsOverride", { width: 400, height: 750, deviceScaleFactor: 2, mobile: false });
await send("Emulation.setDefaultBackgroundColorOverride", { color: { r: 0, g: 0, b: 0, a: 0 } });
await open(`${base}/render`);
const stills = JSON.parse(await evaluate("document.getElementById('c').dataset.stills"));
mkdirSync("src/assets/renders", { recursive: true });
for (const s of stills) {
  if (only.length && !only.includes(s.name)) continue;
  const q = new URLSearchParams({ shot: s.shot, rx: s.rx ?? 0, ry: s.ry ?? 0, rz: s.rz ?? 0, press: (s.press ?? []).join(",") });
  await open(`${base}/render?${q}`);
  const shot = await send("Page.captureScreenshot", { format: "png" });
  await sharp(Buffer.from(shot.data, "base64")).webp({ quality: 92, alphaQuality: 100, effort: 6 }).toFile(`src/assets/renders/${s.name}.webp`);
  console.log("saved", s.name);
}
ws.close();
chrome.kill();
