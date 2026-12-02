// featherlauncher.com/download sends the APK of the newest release (not pre-releases) on GitHub.
// The answer is cached for 10 minutes so GitHub's API is asked at most a few times an hour.
// Everything else is the static site in dist/.

const CACHE_SECONDS = 600;

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname !== "/download" && url.pathname !== "/download/") return env.ASSETS.fetch(request);

    const cache = caches.default;
    const key = new Request(`${url.origin}/download`);
    const cached = await cache.match(key);
    if (cached) return cached;

    const releases = `https://github.com/${env.REPO}/releases/latest`;
    let target = releases;
    try {
      const res = await fetch(`https://api.github.com/repos/${env.REPO}/releases/latest`, {
        headers: { "User-Agent": "featherlauncher.com", Accept: "application/vnd.github+json" },
      });
      if (res.ok) {
        const release = await res.json();
        const apk = (release.assets || []).find((a) => a.name.endsWith(".apk"));
        if (apk) target = apk.browser_download_url;
      }
    } catch {
      // GitHub didn't answer: the releases page still has the APK.
    }

    const response = new Response(null, {
      status: 302,
      headers: { Location: target, "Cache-Control": `public, max-age=${CACHE_SECONDS}` },
    });
    // Only cache a real APK link, so a GitHub hiccup isn't remembered for 10 minutes.
    if (target !== releases) ctx.waitUntil(cache.put(key, response.clone()));
    return response;
  },
};
