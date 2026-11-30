// The hero and the tour on wide screens: one 3D phone stays on the stage while the page scrolls.
// It stands up and moves to the right after the hero, then for each step it turns a little, shows
// that step's screens and presses its keys. The words for each step are on the stage too, so they
// hold still while their step is on. Small screens, keypad browsers, browsers without WebGL and
// people who ask for less motion keep the still pictures that are already on the page, and never
// download three.js.

import type { Pose, Presses, View } from "./phone3d";

type Scene = { pose: Pose; view: View; presses: Presses; screen: number };

const clamp = (x: number, a = 0, b = 1) => Math.min(b, Math.max(a, x));
const smooth = (a: number, b: number, x: number) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
const mix = (a: number, b: number, t: number) => a + (b - a) * t;

// How the phone stands through the tour: as tall as the window allows under the header, on the
// right. `.step .still` in global.css places the still pictures with the same sums.
const HEADER = 92, PHONE_MM = 127.5, VIEW_MM = 200;
function standView(): View {
  const room = 0.97 * innerHeight - HEADER;
  return { zoom: (room / innerHeight) * (VIEW_MM / PHONE_MM), cx: 0.7, cy: (HEADER + room / 2) / innerHeight };
}

function webgl() {
  try { return !!document.createElement("canvas").getContext("webgl2"); } catch { return false; }
}

export async function startTour() {
  const show = document.querySelector<HTMLElement>(".show");
  const canvas = show?.querySelector<HTMLCanvasElement>("canvas.gl");
  // The same test as the wide layout in global.css.
  const wide = matchMedia("(min-width: 900px) and (min-height: 600px) and (min-aspect-ratio: 5/4)");
  if (!show || !canvas || !wide.matches || matchMedia("(prefers-reduced-motion: reduce)").matches || !webgl()) return;

  const scenes: Scene[] = JSON.parse(show.dataset.tour!);
  const acts = [...show.querySelectorAll<HTMLElement>(".act")];
  const hero = acts[0].querySelector<HTMLElement>(".hero-copy")!;
  const copies = acts.slice(1).map((act) => act.querySelector<HTMLElement>(".copy")!);
  const words = show.querySelector<HTMLElement>(".words")!;
  const washes = [...show.querySelectorAll<HTMLElement>(".wash > div")];
  const rail = show.querySelector<HTMLElement>(".rail");
  const marks = rail ? [...rail.querySelectorAll("a")] : [];
  const last = scenes.length - 1;

  const { createPhone } = await import("./phone3d");
  const phone = await createPhone(canvas, JSON.parse(show.dataset.screens!));
  await phone.ready();

  let stand = standView();
  const view = (i: number) => (i === 0 ? scenes[0].view : stand);
  // Styles are only written when they change, so a still page costs nothing.
  const written = new Map<HTMLElement, string>();
  const write = (el: HTMLElement, opacity: number, shift?: number) => {
    const key = `${opacity.toFixed(3)} ${shift?.toFixed(1)}`;
    if (written.get(el) === key) return;
    written.set(el, key);
    el.style.opacity = opacity.toFixed(3);
    el.style.visibility = opacity > 0.004 ? "visible" : "hidden";
    if (shift !== undefined) el.style.setProperty("--shift", `${shift.toFixed(1)}px`);
  };

  let current = -1;
  const place = () => {
    const height = acts[0].offsetHeight;
    const f = clamp(-show.getBoundingClientRect().top / height, 0, last);

    // The phone rests on each part and moves in the stretch between two parts.
    const i = Math.min(Math.floor(f), last - 1), t = smooth(0.16, 0.84, f - i);
    const a = scenes[i], b = scenes[i + 1], from = view(i), to = view(i + 1);
    phone.setPose({ rx: mix(a.pose.rx, b.pose.rx, t), ry: mix(a.pose.ry, b.pose.ry, t), rz: mix(a.pose.rz, b.pose.rz, t) });
    phone.setView({ zoom: mix(from.zoom, to.zoom, t), cx: mix(from.cx, to.cx, t), cy: mix(from.cy, to.cy, t) });
    washes.forEach((wash, j) => write(wash, j === i ? 1 - t : j === i + 1 ? t : 0));

    const n = Math.round(f);
    phone.setPresses(Math.abs(f - n) < 0.22 ? scenes[n].presses : []);
    if (n !== current) {
      current = n;
      phone.setScreen(scenes[n].screen);
      marks.forEach((m, j) => m.classList.toggle("cur", j === n - 1));
    }
    rail?.classList.toggle("on", f > 0.6);

    // The hero's words leave with the page. Each step's words stay put while their step is on,
    // then drift off and fade as the next step's words come up.
    write(hero, 1 - smooth(0.03, 0.3, f));
    copies.forEach((copy, j) => {
      const d = j + 1 - f, x = Math.abs(d);
      write(copy, 1 - smooth(0.2, 0.47, x), Math.sign(d) * 0.5 * Math.min(x, 1) ** 2 * height);
    });
  };

  const live = () => wide.matches;
  let running = false, visible = true;
  const loop = (now: number) => {
    if (!live() || !visible) { running = false; return; }
    place();
    phone.frame(now);
    requestAnimationFrame(loop);
  };
  const start = () => { if (!running && live() && visible) { running = true; requestAnimationFrame(loop); } };
  const fit = () => { stand = standView(); phone.resize(); };
  const setLive = () => {
    const on = live();
    show.classList.toggle("live", on);
    written.clear();
    // On the stage the words don't move with the page. Off it, they go back into their steps.
    copies.forEach((copy, j) => {
      if (on) words.append(copy); else acts[j + 1].prepend(copy);
      if (!on) { copy.style.opacity = copy.style.visibility = ""; copy.style.removeProperty("--shift"); }
    });
    if (!on) { hero.style.opacity = hero.style.visibility = ""; return; }
    fit();
    place();
    start();
  };

  new IntersectionObserver(([entry]) => { visible = entry.isIntersecting; start(); }).observe(show);
  addEventListener("resize", () => { if (live()) fit(); });
  wide.addEventListener("change", setLive);

  // Draw the hero's phone out of sight first: the first frames are slow (the shaders are built
  // then), and the still picture stays up meanwhile. Then the live phone takes the picture's place.
  // The two are drawn in the same spot, so the change doesn't show.
  phone.resize();
  phone.setPose(scenes[0].pose);
  phone.setView(scenes[0].view);
  for (let n = 0; n < 3; n++) {
    phone.frame(performance.now());
    await new Promise(requestAnimationFrame);
  }
  setLive();
  phone.frame(performance.now());
}
