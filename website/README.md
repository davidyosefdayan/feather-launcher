# featherlauncher.com

The Feather Launcher website: one static page built with [Astro](https://astro.build), served by a
Cloudflare Worker with static assets (`wrangler.toml`, `worker.js`).

```sh
npm install
npm run dev       # http://localhost:4321
npm run preview   # the built site in the Worker, with /download working
npm run deploy    # build and deploy with wrangler (needs a Cloudflare login)
npm run stats     # downloads and phones using Feather, last 30 days (see Numbers)
```

## /download

`featherlauncher.com/download` always sends the APK of the newest release on GitHub (not
pre-releases), so the link and QR code never need changing. The Worker asks GitHub's API at most
every 10 minutes. If GitHub doesn't answer, it sends the last APK GitHub gave it (kept for 30 days), and
only if it has none, the releases page. It only ever sends or keeps a file from this repository's
releases. With a `GITHUB_TOKEN` secret (`npx wrangler secret put GITHUB_TOKEN`, a fine-grained token
with no permissions beyond reading public repositories) GitHub allows the site 5,000 requests an hour
instead of sharing 60 with everything else on Cloudflare.

## /api/releases

The app's once-a-day update check. It returns GitHub's list of releases (the same JSON as
`api.github.com/repos/davidyosefdayan/feather-launcher/releases?per_page=15`), cached for 10
minutes. When GitHub doesn't answer it fails, and the app asks GitHub itself.

## Numbers

Three things are counted, all without cookies, IP addresses or IDs:

- **Visits** to the site: Cloudflare Web Analytics, turned on for featherlauncher.com in Cloudflare
  (automatic setup: Cloudflare adds its script itself, so the site has none). Read them in Cloudflare's
  dashboard: Analytics > Web analytics > featherlauncher.com.
- **Downloads**: each press of `/download`, with the country and the site the link was on.
- **Phones using Feather**: each update check on `/api/releases`, with the Feather version, release
  or beta, Android's SDK level, the country, and whether it's the once-a-day check or a press of
  **Check for updates**. Feather Dev and test builds aren't counted.

Downloads and update checks go to Workers Analytics Engine (dataset `feather_stats`, binding
`STATS` in `wrangler.toml`; it keeps 3 months). To read them:

```sh
npm run stats
```

It prints, for the last 30 days, downloads per day, by country and by referring site; phones
checking in per day, by Feather version and by Android version; and GitHub's download count for
each release's APK. A phone checks about once a day, so phones per day is close to the number of
phones in use that day (a phone that's off or offline all day isn't in it).

It needs a Cloudflare API token that can read analytics: in Cloudflare's dashboard, My Profile >
API Tokens > Create Token > Create Custom Token, permission Account > Account Analytics > Read.
Put it in `website/.env` (not in git):

```sh
CLOUDFLARE_API_TOKEN=...
```

Without one it prints only GitHub's numbers.

## What's in it

- `src/pages/index.astro`: the page and its copy.
- `src/tour.ts`: what the keypad phone shows in the hero and in each step of the tour: its
  screenshots, its angle and size, the words, and a short demo (which keys are pressed, for how
  long, and which screenshot each press brings up). The page, the 3D phone and its still pictures
  all read it.
- `src/scripts/phone3d.ts`: the keypad phone, a 3D model in [three.js](https://threejs.org) (MIT)
  shaped like a TIQ M5. Its keys press in.
- `src/pages/render.astro`: one picture of that phone on a clear background, with any screenshot
  on it and at any angle (`/render?shot=home-light&ry=-0.3&press=5`, in `npm run dev` only). Use
  it for pictures of Feather on a phone anywhere else, such as the README or a release.
- `src/scripts/tour.ts`: on wide screens, keeps the 3D phone on screen and moves it as the page
  scrolls.
- `src/assets/shots/keypad/`: screenshots from the Launcher_M5 emulator (480x640, like a TIQ M5).
- `src/assets/renders/`: still pictures of the 3D phone, one per entry in `stills` in `src/tour.ts`.
- `src/assets/photos/`: backgrounds, free photos under the Unsplash License (credited in the footer).
- `public/og.png`: the picture shown when someone shares a link to the site (1200x630), made from the hero still.
- `public/fonts/`: Poppins, the logo's typeface, for headings, and Jura for the legends on the 3D
  phone's keys. Both are under the SIL Open Font License (`OFL-Poppins.txt`, `OFL-Jura.txt`). Body
  text uses the device's own font.

## After changing a screenshot or the phone

The still pictures are made from the 3D phone, so make them again:

```sh
npm run dev                                  # in one terminal
npm run renders http://localhost:4321        # in another; needs Google Chrome
```

Add names to make only some of them: `npm run renders http://localhost:4321 hero dark`.

## Without JavaScript, and on small screens

The page works without JavaScript. Phones, keypad browsers, browsers without WebGL and people who
ask for less motion get the still pictures, and never download three.js. There are no cookies.
The only third-party request is Cloudflare's visit counter (see Numbers), which the page doesn't
need.
