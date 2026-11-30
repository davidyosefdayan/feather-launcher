# featherlauncher.com

The Feather Launcher website: one static page built with [Astro](https://astro.build), served by a
Cloudflare Worker with static assets (`wrangler.toml`, `worker.js`).

```sh
npm install
npm run dev       # http://localhost:4321
npm run preview   # the built site in the Worker, with /download working
npm run deploy    # build and deploy with wrangler (needs a Cloudflare login)
```

## /download

`featherlauncher.com/download` always sends the APK of the newest release on GitHub (not
pre-releases), so the link and QR code never need changing. The Worker asks GitHub's API at most
every 10 minutes; if GitHub doesn't answer, it sends people to the releases page.

## What's in it

- `src/pages/index.astro`: the page and its copy.
- `src/components/KeypadPhone.astro`: the keypad phone, drawn in CSS. Keys light up per step.
- `src/assets/shots/`: screenshots from the emulators. `keypad/` is the Launcher_M5 emulator
  (480x640, like a TIQ M5), `touch/` a Pixel. Same file name, same place on the page.
- `src/assets/photos/`: backgrounds, free photos under the Unsplash License (credited in the footer).
- `public/fonts/`: Poppins (SIL Open Font License, `OFL.txt`), the logo's typeface, for headings.
  Body text uses the phone's own font.

The page works without JavaScript. The script only switches the keypad phone's screen as the tour
scrolls; without it, each step shows its own screenshot. There are no cookies, analytics or
third-party requests.
