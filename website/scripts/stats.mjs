// npm run stats: downloads, phones checking for updates, and GitHub's APK download counts, for the
// last 30 days. Reads Workers Analytics Engine (what worker.js counts) with a Cloudflare API token
// that has "Account Analytics: Read", in CLOUDFLARE_API_TOKEN or in website/.env (see README.md).

const REPO = "davidyosefdayan/feather-launcher";
const DATASET = "feather_stats";
const DAYS = 30;
try {
  process.loadEnvFile(new URL("../.env", import.meta.url));
} catch {}
const token = process.env.CLOUDFLARE_API_TOKEN;

async function cloudflare(path, init) {
  const res = await fetch(`https://api.cloudflare.com/client/v4${path}`, {
    ...init,
    headers: { Authorization: `Bearer ${token}`, ...(init?.headers || {}) },
  });
  if (!res.ok) throw new Error(`Cloudflare said ${res.status}: ${(await res.text()).slice(0, 300)}`);
  return res;
}

async function accountId() {
  if (process.env.CLOUDFLARE_ACCOUNT_ID) return process.env.CLOUDFLARE_ACCOUNT_ID;
  const { result } = await (await cloudflare("/accounts")).json();
  if (!result?.length) throw new Error("The token can't see any account. Set CLOUDFLARE_ACCOUNT_ID.");
  return result[0].id;
}

/** Runs one query; rows come back as objects. Each row stands for _sample_interval real ones. */
async function sql(account, query) {
  const res = await cloudflare(`/accounts/${account}/analytics_engine/sql`, { method: "POST", body: query });
  return (await res.json()).data;
}

const since = `timestamp > NOW() - INTERVAL '${DAYS}' DAY`;
const day = `toStartOfInterval(timestamp, INTERVAL '1' DAY)`;

function table(title, rows, columns) {
  console.log(`\n${title}`);
  if (!rows.length) return console.log("  (none yet)");
  const cells = rows.map((r) => columns.map(([key, , fmt]) => (fmt ? fmt(r[key]) : String(r[key] ?? "") || "-")));
  const widths = columns.map(([, label], i) => Math.max(label.length, ...cells.map((c) => c[i].length)));
  const line = (c) => "  " + c.map((v, i) => (i === c.length - 1 ? v.padStart(widths[i]) : v.padEnd(widths[i]))).join("  ");
  console.log(line(columns.map(([, label]) => label)));
  cells.forEach((c) => console.log(line(c)));
}

const date = (v) => String(v).slice(0, 10);

async function analytics() {
  if (!token) {
    console.log("No CLOUDFLARE_API_TOKEN, so only GitHub's numbers. See website/README.md (Numbers) to add one.");
    return;
  }
  const account = await accountId();
  const q = (query) => sql(account, query);

  table(`Downloads from featherlauncher.com/download, per day (last ${DAYS} days)`,
    await q(`SELECT ${day} AS day, SUM(_sample_interval) AS n FROM ${DATASET}
      WHERE blob1 = 'download' AND ${since} GROUP BY day ORDER BY day`),
    [["day", "Day", date], ["n", "Downloads"]]);

  table("Downloads by country",
    await q(`SELECT blob2 AS country, SUM(_sample_interval) AS n FROM ${DATASET}
      WHERE blob1 = 'download' AND ${since} GROUP BY country ORDER BY n DESC LIMIT 30`),
    [["country", "Country"], ["n", "Downloads"]]);

  table("Downloads by the site the link was on",
    await q(`SELECT blob3 AS site, SUM(_sample_interval) AS n FROM ${DATASET}
      WHERE blob1 = 'download' AND ${since} GROUP BY site ORDER BY n DESC LIMIT 20`),
    [["site", "Site (- is none)"], ["n", "Downloads"]]);

  table("Phones checking for updates, per day (the once-a-day check; each phone counts once a day)",
    await q(`SELECT ${day} AS day, SUM(_sample_interval) AS n FROM ${DATASET}
      WHERE blob1 = 'check' AND blob6 = 'daily' AND ${since} GROUP BY day ORDER BY day`),
    [["day", "Day", date], ["n", "Phones"]]);

  table("Phones per day by Feather version",
    await q(`SELECT ${day} AS day, blob2 AS version, blob3 AS kind, SUM(_sample_interval) AS n FROM ${DATASET}
      WHERE blob1 = 'check' AND blob6 = 'daily' AND ${since} GROUP BY day, version, kind ORDER BY day, n DESC`),
    [["day", "Day", date], ["version", "Version"], ["kind", "Release or beta"], ["n", "Phones"]]);

  table("Phones per day by Android version (SDK level: 30 is Android 11, 31 is 12, 33 is 13...)",
    await q(`SELECT ${day} AS day, blob4 AS sdk, SUM(_sample_interval) AS n FROM ${DATASET}
      WHERE blob1 = 'check' AND blob6 = 'daily' AND ${since} GROUP BY day, sdk ORDER BY day, n DESC`),
    [["day", "Day", date], ["sdk", "SDK"], ["n", "Phones"]]);

  table("Phones by country (daily checks over the whole period)",
    await q(`SELECT blob5 AS country, SUM(_sample_interval) AS n FROM ${DATASET}
      WHERE blob1 = 'check' AND blob6 = 'daily' AND ${since} GROUP BY country ORDER BY n DESC LIMIT 30`),
    [["country", "Country"], ["n", "Checks"]]);

  table("Check for updates presses, per day (not in the counts above)",
    await q(`SELECT ${day} AS day, SUM(_sample_interval) AS n FROM ${DATASET}
      WHERE blob1 = 'check' AND blob6 = 'manual' AND ${since} GROUP BY day ORDER BY day`),
    [["day", "Day", date], ["n", "Presses"]]);
}

async function github() {
  const res = await fetch(`https://api.github.com/repos/${REPO}/releases?per_page=100`, {
    headers: { "User-Agent": "feather-stats", Accept: "application/vnd.github+json" },
  });
  if (!res.ok) throw new Error(`GitHub said ${res.status}`);
  const rows = (await res.json()).map((r) => ({
    release: r.tag_name === "beta" ? r.name.replace("Feather Launcher ", "") : r.tag_name,
    date: (r.published_at || "").slice(0, 10),
    n: (r.assets || []).filter((a) => a.name.endsWith(".apk")).reduce((sum, a) => sum + a.download_count, 0),
  }));
  table("APK downloads on GitHub, per release, since it came out (includes the app's own updates and /download)",
    rows, [["release", "Release"], ["date", "Published"], ["n", "Downloads"]]);
}

try {
  await analytics();
  await github();
} catch (e) {
  console.error(`\n${e.message}`);
  process.exit(1);
}
