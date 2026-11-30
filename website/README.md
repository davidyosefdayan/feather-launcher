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
ask for less motion get the still pictures, and never download three.js. There are no cookies,
analytics or third-party requests.
