// The hero and the tour on wide screens: one 3D phone stays on the stage while the page scrolls.
// It turns and comes closer from one part to the next, shows that part's screen and presses its
// keys, and the words for each part wait at the left while their part is on. Small screens, keypad
// browsers, browsers without WebGL and people who ask for less motion keep the still pictures
// that are already on the page, and never download three.js.

import type { Pose, Presses, View } from "./phone3d";

type Scene = { pose: Pose; view: View; presses: Presses; tint: string; screen: number };

const clamp = (x: number, a = 0, b = 1) => Math.min(b, Math.max(a, x));
const smooth = (a: number, b: number, x: number) => { const t = clamp((x - a) / (b - a)); return t * t * (3 - 2 * t); };
const mix = (a: number, b: number, t: number) => a + (b - a) * t;
const rgb = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));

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
  const tints = scenes.map((s) => rgb(s.tint));
  const acts = [...show.querySelectorAll<HTMLElement>(".act")];
  const copies = acts.map((a) => a.querySelector<HTMLElement>(".hero-copy, .copy")!);
  const stage = show.querySelector<HTMLElement>(".stage")!;
  const rail = show.querySelector<HTMLElement>(".rail");
  const marks = rail ? [...rail.querySelectorAll("a")] : [];
  const last = scenes.length - 1;

  const { createPhone } = await import("./phone3d");
  const phone = await createPhone(canvas, JSON.parse(show.dataset.screens!));
  await phone.ready();

  let current = -1;
  const place = () => {
    const height = acts[0].offsetHeight;
    const f = clamp(-show.getBoundingClientRect().top / height, 0, last);

    // The phone rests on each part and moves in the stretch between two parts.
    const i = Math.min(Math.floor(f), last - 1), t = smooth(0.16, 0.84, f - i);
    const a = scenes[i], b = scenes[i + 1];
    phone.setPose({ rx: mix(a.pose.rx, b.pose.rx, t), ry: mix(a.pose.ry, b.pose.ry, t), rz: mix(a.pose.rz, b.pose.rz, t) });
    const cx = mix(a.view.cx, b.view.cx, t), cy = mix(a.view.cy, b.view.cy, t);
    phone.setView({ zoom: mix(a.view.zoom, b.view.zoom, t), cx, cy });
    stage.style.setProperty("--cx", cx.toFixed(4));
    stage.style.setProperty("--cy", cy.toFixed(4));
    stage.style.setProperty("--rgb", tints[i].map((c, k) => Math.round(mix(c, tints[i + 1][k], t))).join(" "));

    const n = Math.round(f);
    phone.setPresses(Math.abs(f - n) < 0.22 ? scenes[n].presses : []);
    if (n !== current) {
      current = n;
      phone.setScreen(scenes[n].screen);
      marks.forEach((m, j) => m.classList.toggle("cur", j === n - 1));
    }
    rail?.classList.toggle("on", f > 0.6);

    // The hero's words leave with the page. Each step's words wait near the middle of the screen
    // while their step is on, and move off as the next step's words come in.
    copies.forEach((copy, j) => {
      const d = j - f, x = Math.abs(d);
      const seen = j === 0 ? 1 - smooth(0.03, 0.3, f) : 1 - smooth(0.2, 0.47, x);
      copy.style.opacity = seen.toFixed(3);
      copy.style.visibility = seen > 0.004 ? "visible" : "hidden";
      // Words that are out of sight stay where the page put them, so they never stretch the page.
      if (j > 0) copy.style.setProperty("--shift", x < 1 ? `${((Math.sign(d) * 0.55 * x * x - d) * height).toFixed(1)}px` : "0px");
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
  const setLive = () => {
    show.classList.toggle("live", live());
    if (live()) { phone.resize(); start(); return; }
    copies.forEach((copy) => { copy.style.opacity = copy.style.visibility = ""; copy.style.removeProperty("--shift"); });
  };

  new IntersectionObserver(([entry]) => { visible = entry.isIntersecting; start(); }).observe(show);
  addEventListener("resize", () => { if (live()) phone.resize(); });
  wide.addEventListener("change", setLive);

  // Let the still picture finish coming in before the live phone takes its place.
  setTimeout(() => {
    place();
    phone.frame(performance.now());
    setLive();
  }, Math.max(0, 1400 - performance.now()));
}
