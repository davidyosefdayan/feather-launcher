// featherlauncher.com/download sends the APK of the newest release (not pre-releases) on GitHub.
// featherlauncher.com/api/releases is GitHub's list of releases, which the app reads once a day.
// Both answers are cached for 10 minutes so GitHub's API is asked at most a few times an hour.
// Both are counted in Workers Analytics Engine (the STATS binding): no IP addresses, no IDs. See
// "What's counted" in README.md, and `npm run stats` to read the numbers.
// Everything else is the static site in dist/.

const CACHE_SECONDS = 600;
const LAST_SECONDS = 30 * 24 * 3600;

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname === "/download" || url.pathname === "/download/") return download(request, env, ctx, url);
    if (url.pathname === "/api/releases") return releases(request, env, ctx, url);
    return env.ASSETS.fetch(request);
  },
};

/** Records one row; never holds up or breaks the answer. Blob 1 says which kind of row it is. */
function count(env, blobs) {
  try {
    env.STATS?.writeDataPoint({ indexes: [blobs[0]], blobs: blobs.map((b) => String(b ?? "").slice(0, 40)), doubles: [1] });
  } catch {
    // Not counted: the answer still goes out.
  }
}

async function download(request, env, ctx, url) {
  // The country Cloudflare sees the request from, and the site the link was on (no full address).
  let from = "";
  try {
    from = new URL(request.headers.get("Referer") || "").hostname;
  } catch {}
  count(env, ["download", request.cf?.country, from]);

  const cache = caches.default;
  const key = new Request(`${url.origin}/download`);
  const cached = await cache.match(key);
  if (cached) return cached;

  const releases = `https://github.com/${env.REPO}/releases/latest`;
  // Only a file from this repository's own releases is ever sent or remembered.
  const ours = (link) => typeof link === "string" && link.startsWith(`https://github.com/${env.REPO}/releases/download/`) && link.endsWith(".apk");
  // The last APK link GitHub gave us, kept for 30 days. Only this Worker writes it: the key isn't a
  // page anyone can request, and nothing a visitor sends ends up in it.
  const lastKey = new Request(`${url.origin}/__last-apk`);
  let target = null;
  try {
    const res = await github(env, `https://api.github.com/repos/${env.REPO}/releases/latest`);
    if (res.ok) {
      const release = await res.json();
      const apk = (release.assets || []).find((a) => a.name.endsWith(".apk"));
      if (ours(apk?.browser_download_url)) target = apk.browser_download_url;
    }
  } catch {
    // GitHub didn't answer.
  }

  if (target) {
    const last = new Response(target, { headers: { "Cache-Control": `public, max-age=${LAST_SECONDS}` } });
    ctx.waitUntil(cache.put(lastKey, last));
  } else {
    // GitHub didn't answer (an outage, or its limit on unsigned requests): send the last APK it
    // gave, and only if there's none, the releases page, which still has the APK.
    const last = await cache.match(lastKey);
    const link = last ? await last.text() : null;
    target = ours(link) ? link : releases;
  }

  const response = new Response(null, {
    status: 302,
    headers: { Location: target, "Cache-Control": `public, max-age=${CACHE_SECONDS}` },
  });
  // Only cache a real APK link, so a GitHub hiccup isn't remembered for 10 minutes.
  if (target !== releases) ctx.waitUntil(cache.put(key, response.clone()));
  return response;
}

/**
 * The app's update check: the same JSON as GitHub's list of releases, so the app reads it the same
 * way. The app adds its version (v), whether it's a beta (beta=1), Android's SDK level (sdk), and
 * auto=1 for the once-a-day check or auto=0 for a press of Check for updates. When GitHub doesn't
 * answer this fails, and the app asks GitHub itself.
 */
async function releases(request, env, ctx, url) {
  const q = url.searchParams;
  count(env, ["check", q.get("v"), q.get("beta") === "1" ? "beta" : "release", q.get("sdk"), request.cf?.country,
    q.get("auto") === "1" ? "daily" : "manual"]);

  const cache = caches.default;
  const key = new Request(`${url.origin}/api/releases`);
  const cached = await cache.match(key);
  if (cached) return cached;

  let res;
  try {
    res = await github(env, `https://api.github.com/repos/${env.REPO}/releases?per_page=15`);
  } catch {}
  if (!res?.ok) return new Response("GitHub didn't answer", { status: 502, headers: { "Cache-Control": "no-store" } });

  const response = new Response(await res.text(), {
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": `public, max-age=${CACHE_SECONDS}` },
  });
  ctx.waitUntil(cache.put(key, response.clone()));
  return response;
}

// With a GITHUB_TOKEN secret (read-only, public repositories) GitHub allows 5,000 requests an hour
// for this site alone; without one, the 60 an hour it allows unsigned requests are shared with
// everything else on Cloudflare's addresses.
function github(env, url) {
  const headers = { "User-Agent": "featherlauncher.com", Accept: "application/vnd.github+json" };
  if (env.GITHUB_TOKEN) headers.Authorization = `Bearer ${env.GITHUB_TOKEN}`;
  return fetch(url, { headers });
}
