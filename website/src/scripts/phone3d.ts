// A 3D keypad phone modelled on the TIQ M5: a 2.8" touchscreen under black glass, and a flat
// keypad of six rows with a square D-pad. Built from shapes, so nothing is downloaded but
// three.js. Sizes are millimetres, measured from photos of the phone.
import * as THREE from "three";
import { RoomEnvironment } from "three/examples/jsm/environments/RoomEnvironment.js";

export type Pose = { rx: number; ry: number; rz: number };
export type View = { zoom: number; cx: number; cy: number };
/** Keys held for a time, one after the other, then again from the start. */
// Keys pressed in turn, on a loop. A step that names a screen switches the phone to it as the step starts.
export type Presses = { keys: string[]; seconds: number; screen?: number; slow?: boolean }[];

/** How much of the scene the canvas height shows at zoom 1. The phone is 127.5 tall. */
export const VIEW_MM = 200;

const W = 52, H = 127.5, R = 9;
const DEPTH = 9.4, EDGE = 1.4; // flat sides with soft edges: 12.2 thick
const FRONT = DEPTH / 2 + EDGE;
const TOP = H / 2;
const RIM = 1.6; // body showing around the glass and keypad
const SCREEN_W = 43.2, SCREEN_H = 57.6;
const SCREEN_Y = TOP - 8.6 - SCREEN_H / 2;
const PAD_TOP = TOP - 8.6 - SCREEN_H - 5.9; // the glass ends here and the keys start
const PAD_BOTTOM = -TOP + 2.4;
const PAD_W = W - 2 * RIM, COL = PAD_W / 3, ROW = (PAD_TOP - PAD_BOTTOM) / 6;
const GAP = 0.3; // the grooves between keys
const KEY_UP = 0.3, TRAVEL = 0.27; // how far a key stands out, and how far it clicks in

type Radius = number | [number, number, number, number]; // or top left, top right, bottom right, bottom left

function roundedRect(w: number, h: number, r: Radius, x = 0, y = 0) {
  const [tl, tr, br, bl] = Array.isArray(r) ? r : [r, r, r, r];
  const s = new THREE.Shape();
  const l = x - w / 2, b = y - h / 2, rt = l + w, t = b + h;
  s.moveTo(l + bl, b);
  s.lineTo(rt - br, b); if (br) s.absarc(rt - br, b + br, br, -Math.PI / 2, 0, false);
  s.lineTo(rt, t - tr); if (tr) s.absarc(rt - tr, t - tr, tr, 0, Math.PI / 2, false);
  s.lineTo(l + tl, t); if (tl) s.absarc(l + tl, t - tl, tl, Math.PI / 2, Math.PI, false);
  s.lineTo(l, b + bl); if (bl) s.absarc(l + bl, b + bl, bl, Math.PI, Math.PI * 1.5, false);
  return s;
}
const inset = (r: Radius, by: number): Radius =>
  Array.isArray(r) ? (r.map((x) => Math.max(x - by, 0.05)) as [number, number, number, number]) : Math.max(r - by, 0.05);

/** A flat piece with softened edges whose top face is at z = 0. */
function tile(w: number, h: number, r: Radius, thick: number, edge: number, hole?: THREE.Shape) {
  const shape = roundedRect(w - 2 * edge, h - 2 * edge, inset(r, edge));
  if (hole) shape.holes.push(hole);
  const g = new THREE.ExtrudeGeometry(shape, { depth: thick - 2 * edge, bevelEnabled: true, bevelThickness: edge, bevelSize: edge, bevelSegments: 4, curveSegments: 20 });
  g.translate(0, 0, -(thick - edge));
  return g;
}

/** A key's legend, drawn at 25 px per millimetre on a canvas the size of the key. */
function legend(w: number, h: number, draw: (c: CanvasRenderingContext2D, mm: number) => void) {
  const mm = 25;
  const canvas = document.createElement("canvas");
  canvas.width = Math.round(w * mm); canvas.height = Math.round(h * mm);
  const c = canvas.getContext("2d")!;
  c.translate(canvas.width / 2, canvas.height / 2);
  c.fillStyle = c.strokeStyle = "#fff";
  c.lineCap = c.lineJoin = "round";
  draw(c, mm);
  const t = new THREE.CanvasTexture(canvas);
  t.colorSpace = THREE.SRGBColorSpace;
  t.anisotropy = 8;
  return t;
}

type Key = { part: THREE.Object3D; ink?: THREE.MeshBasicMaterial; face?: THREE.MeshPhysicalMaterial; at: number };

export async function createPhone(canvas: HTMLCanvasElement, screens: string[]) {
  await Promise.all([document.fonts?.load?.("300 100px Jura"), document.fonts?.load?.("400 40px Jura")]).catch(() => {});

  const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, alpha: true, powerPreference: "high-performance" });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.1;

  const scene = new THREE.Scene();
  scene.environment = new THREE.PMREMGenerator(renderer).fromScene(new RoomEnvironment(), 0.03).texture;
  scene.environmentIntensity = 0.5;

  const DISTANCE = 460;
  const camera = new THREE.PerspectiveCamera((2 * Math.atan(VIEW_MM / 2 / DISTANCE) * 180) / Math.PI, 1, 10, 2000);
  camera.position.set(0, 0, DISTANCE);

  const sun = new THREE.DirectionalLight(0xffffff, 1.5);
  sun.position.set(-160, 240, 300);
  const rimLight = new THREE.DirectionalLight(0xd6ecff, 1.5);
  rimLight.position.set(260, 20, -120);
  scene.add(sun, rimLight);

  const phone = new THREE.Group();
  scene.add(phone);

  // Body: matte black plastic.
  const plastic = new THREE.MeshPhysicalMaterial({ color: 0x0c0d0e, roughness: 0.56, metalness: 0.08, clearcoat: 0.3, clearcoatRoughness: 0.55 });
  const bodyGeo = new THREE.ExtrudeGeometry(roundedRect(W - 2 * EDGE, H - 2 * EDGE, R - EDGE), { depth: DEPTH, bevelEnabled: true, bevelThickness: EDGE, bevelSize: EDGE, bevelSegments: 8, curveSegments: 32 });
  bodyGeo.translate(0, 0, -DEPTH / 2);
  phone.add(new THREE.Mesh(bodyGeo, plastic));

  // A soft shadow behind the phone. It is part of the picture, so the page needs no CSS shadow
  // (a CSS shadow on a canvas this big is slow to draw on every frame).
  const pad = 14, px = 4;
  const sheet = document.createElement("canvas");
  sheet.width = (W + 2 * pad) * px; sheet.height = (H + 2 * pad) * px;
  const ink = sheet.getContext("2d")!;
  ink.shadowColor = "rgb(6, 30, 42)"; ink.shadowBlur = 6 * px; ink.shadowOffsetX = sheet.width;
  ink.beginPath(); ink.roundRect((pad + 2) * px - sheet.width, (pad + 2) * px, (W - 4) * px, (H - 4) * px, R * px); ink.fill();
  const shade = new THREE.Mesh(
    new THREE.PlaneGeometry(W + 2 * pad, H + 2 * pad),
    new THREE.MeshBasicMaterial({ map: new THREE.CanvasTexture(sheet), transparent: true, opacity: 0.34, depthWrite: false, toneMapped: false }),
  );
  shade.position.set(0, -4, -DEPTH / 2 - EDGE - 0.3);
  phone.add(shade);

  // Power key on the right side.
  const side = new THREE.Mesh(tile(1.9, 9, 0.9, 1.2, 0.3), plastic);
  side.rotation.y = Math.PI / 2;
  side.position.set(W / 2 + 0.3, 14, 0.4);
  phone.add(side);

  // Glass over the top of the front, down to where the keys start.
  const glassH = TOP - RIM - PAD_TOP;
  const glass = new THREE.Mesh(
    new THREE.ShapeGeometry(roundedRect(PAD_W, glassH, [R - RIM, R - RIM, 0, 0], 0, PAD_TOP + glassH / 2), 24),
    new THREE.MeshPhysicalMaterial({ color: 0x030404, roughness: 0.1, metalness: 0, clearcoat: 1, clearcoatRoughness: 0.04, envMapIntensity: 0.3 }),
  );
  glass.position.z = FRONT + 0.03;
  phone.add(glass);

  const flat = (shape: THREE.Shape, color: number, x: number, y: number, z = 0.06) => {
    const m = new THREE.Mesh(new THREE.ShapeGeometry(shape, 24), new THREE.MeshBasicMaterial({ color }));
    m.position.set(x, y, FRONT + z);
    phone.add(m);
    return m;
  };
  // Earpiece at the top edge, front camera on the left, sensor on the right.
  flat(roundedRect(8.4, 0.7, 0.35), 0x15171a, 0, TOP - 2.9);
  const lensRing = new THREE.Shape(); lensRing.absarc(0, 0, 1.15, 0, Math.PI * 2, false);
  flat(lensRing, 0x15181b, -W / 2 + 9.6, TOP - 5.3);
  const lens = new THREE.Shape(); lens.absarc(0, 0, 0.55, 0, Math.PI * 2, false);
  flat(lens, 0x1c2b3a, -W / 2 + 9.6, TOP - 5.3, 0.07);
  flat(roundedRect(2.8, 1.1, 0.55), 0x0e1012, 9.4, TOP - 5.3);

  // The screen: two layers, so one screenshot can fade into the next.
  const loader = new THREE.TextureLoader();
  const loaded: Promise<unknown>[] = [];
  const textures = screens.map((url) => {
    let t!: THREE.Texture;
    loaded.push(new Promise((done) => { t = loader.load(url, done, undefined, done); }));
    t.colorSpace = THREE.SRGBColorSpace;
    t.anisotropy = 8;
    return t;
  });
  const screenGeo = new THREE.ShapeGeometry(roundedRect(SCREEN_W, SCREEN_H, 0.9), 12);
  const uv = screenGeo.attributes.uv as THREE.BufferAttribute;
  for (let i = 0; i < uv.count; i++) uv.setXY(i, uv.getX(i) / SCREEN_W + 0.5, uv.getY(i) / SCREEN_H + 0.5);
  const under = new THREE.MeshBasicMaterial({ map: textures[0], toneMapped: false });
  const over = new THREE.MeshBasicMaterial({ map: textures[0], toneMapped: false, transparent: true, opacity: 0 });
  const underMesh = new THREE.Mesh(screenGeo, under), overMesh = new THREE.Mesh(screenGeo, over);
  underMesh.position.set(0, SCREEN_Y, FRONT + 0.05);
  overMesh.position.set(0, SCREEN_Y, FRONT + 0.06);
  phone.add(underMesh, overMesh);

  // Keypad: the grooves are a dark sheet, and each key is a flat tile standing just above it.
  const padH = PAD_TOP - PAD_BOTTOM;
  flat(roundedRect(PAD_W, padH, [0, 0, R - RIM, R - RIM]), 0x060708, 0, PAD_TOP - padH / 2, 0.02);
  const keyPlastic = new THREE.MeshPhysicalMaterial({ color: 0x101113, roughness: 0.68, metalness: 0.05, clearcoat: 0.15, clearcoatRoughness: 0.7 });
  const keys = new Map<string, Key>();
  const inkOff = new THREE.Color(0xdfe4e6), inkOn = new THREE.Color(0x5cc3e4);
  const faceOff = keyPlastic.color.clone(), faceOn = new THREE.Color(0x050506), glow = new THREE.Color(0x5cc3e4);

  const colX = (c: number) => (c - 1) * COL;
  const rowY = (r: number) => PAD_TOP - ROW * (r + 0.5);
  const corner = R - RIM - GAP / 2;

  function addKey(id: string | null, col: number, row: number, rows: number, r: Radius, draw?: (c: CanvasRenderingContext2D, mm: number) => void) {
    const w = COL - GAP, h = ROW * rows - GAP;
    const part = new THREE.Group();
    const face = keyPlastic.clone();
    part.add(new THREE.Mesh(tile(w, h, r, 0.9, 0.16), face));
    let ink: THREE.MeshBasicMaterial | undefined;
    if (draw) {
      ink = new THREE.MeshBasicMaterial({ map: legend(w, h, draw), transparent: true, toneMapped: false, color: inkOff });
      const m = new THREE.Mesh(new THREE.PlaneGeometry(w, h), ink);
      m.position.z = 0.02;
      part.add(m);
    }
    part.position.set(colX(col), PAD_TOP - ROW * (row + rows / 2), FRONT + KEY_UP);
    phone.add(part);
    if (id) keys.set(id, { part, ink, face, at: 0 });
    return part;
  }

  const line = 0.3; // legend stroke, mm
  const bar = (c: CanvasRenderingContext2D, mm: number) => { c.lineWidth = line * mm; c.beginPath(); c.moveTo(-1.5 * mm, 0); c.lineTo(1.5 * mm, 0); c.stroke(); };
  // A handset lying flat: a bar with both ends turned down. End has a dot under it.
  const handset = (hangUp: boolean) => (c: CanvasRenderingContext2D, mm: number) => {
    c.lineWidth = line * mm;
    const w = 1.75 * mm, top = -0.55 * mm, drop = 0.75 * mm, r = 0.45 * mm;
    c.beginPath();
    c.moveTo(-w, top + drop); c.lineTo(-w, top + r); c.arcTo(-w, top, -w + r, top, r);
    c.lineTo(w - r, top); c.arcTo(w, top, w, top + r, r); c.lineTo(w, top + drop);
    c.stroke();
    if (hangUp) { c.beginPath(); c.arc(0, top + 0.95 * mm, 0.3 * mm, 0, Math.PI * 2); c.stroke(); }
  };
  addKey("softl", 0, 0, 1, 0.5, bar);
  addKey("softr", 2, 0, 1, 0.5, bar);
  addKey("call", 0, 1, 1, 0.5, handset(false));
  addKey("end", 2, 1, 1, 0.5, handset(true));

  // The D-pad sits on the middle tile of the top two rows: a thin glossy ring around the OK key.
  addKey(null, 1, 0, 2, 0.5);
  const padY = PAD_TOP - ROW;
  const RING_X = 13.2, RING_Y = 12, RING_W = 1.4;
  const ring = new THREE.Group();
  const ringMat = new THREE.MeshPhysicalMaterial({ color: 0x0c0d0f, roughness: 0.22, metalness: 0.1, clearcoat: 1, clearcoatRoughness: 0.12 });
  ring.add(new THREE.Mesh(tile(RING_X, RING_Y, 3.1, 1.2, 0.3, roundedRect(RING_X - 2 * RING_W - 0.6, RING_Y - 2 * RING_W - 0.6, 1.7)), ringMat));
  ring.position.set(0, padY, FRONT + KEY_UP + 0.5);
  phone.add(ring);
  // A lit stroke on the side of the ring that's pressed.
  const band = RING_X / 2 - RING_W / 2 - 0.05, bandY = RING_Y / 2 - RING_W / 2 - 0.05;
  const arrows = new Map<string, { mat: THREE.MeshBasicMaterial; at: number }>();
  for (const [id, x, y, w, h] of [["right", band, 0, 0.55, 4.6], ["left", -band, 0, 0.55, 4.6], ["up", 0, bandY, 5, 0.55], ["down", 0, -bandY, 5, 0.55]] as const) {
    const mat = new THREE.MeshBasicMaterial({ color: 0x5cc3e4, transparent: true, opacity: 0, toneMapped: false, depthWrite: false });
    const m = new THREE.Mesh(new THREE.ShapeGeometry(roundedRect(w, h, 0.27), 12), mat);
    m.position.set(x, y, 0.02);
    ring.add(m);
    arrows.set(id, { mat, at: 0 });
  }
  const ok = new THREE.Group();
  const okFace = keyPlastic.clone();
  ok.add(new THREE.Mesh(tile(RING_X - 2 * RING_W - 0.25, RING_Y - 2 * RING_W - 0.25, 1.7, 1.1, 0.22), okFace));
  ok.position.set(0, padY, FRONT + KEY_UP + 0.22);
  phone.add(ok);
  keys.set("ok", { part: ok, face: okFace, at: 0 });

  // Number keys. The legends are thin and squared, with the letters small beside the number.
  const numbers: [string, string][] = [["1", ""], ["2", "ABC"], ["3", "DEF"], ["4", "GHI"], ["5", "JKL"], ["6", "MNO"], ["7", "PQRS"], ["8", "TUV"], ["9", "WXYZ"], ["*", ""], ["O", "_"], ["#", ""]]; // a capital O: this typeface puts a dot in its zero
  numbers.forEach(([n, letters], i) => {
    const col = i % 3, row = 2 + Math.floor(i / 3);
    const last = row === 5;
    const r: Radius = [0.5, 0.5, last && col === 2 ? corner : 0.5, last && col === 0 ? corner : 0.5];
    addKey(n === "O" ? "0" : n, col, row, 1, r, (c, mm) => {
      const big = `300 ${5.1 * mm}px Jura, Poppins, system-ui, sans-serif`, small = `400 ${1.7 * mm}px Jura, Poppins, system-ui, sans-serif`;
      c.textBaseline = "alphabetic";
      c.font = big;
      const nw = c.measureText(n).width;
      c.font = small;
      const lw = letters === "_" ? 1.5 * mm : letters ? c.measureText(letters).width : 0;
      const gap = letters ? 0.35 * mm : 0;
      const x = -(nw + gap + lw) / 2, base = 1.8 * mm;
      c.font = big;
      if (n === "*") {
        // Six arms, as on the phone.
        c.lineWidth = line * mm;
        for (let a = 0; a < 3; a++) {
          const dx = Math.sin((a * Math.PI) / 3) * 1.25 * mm, dy = Math.cos((a * Math.PI) / 3) * 1.25 * mm;
          c.beginPath(); c.moveTo(-dx, -dy); c.lineTo(dx, dy); c.stroke();
        }
        return;
      }
      c.fillText(n, x, base);
      if (letters === "_") {
        // The space mark beside 0.
        c.lineWidth = 0.22 * mm; c.beginPath();
        c.moveTo(x + nw + gap, base - 0.45 * mm); c.lineTo(x + nw + gap, base); c.lineTo(x + nw + gap + lw, base); c.lineTo(x + nw + gap + lw, base - 0.45 * mm);
        c.stroke();
      } else if (letters) {
        c.font = small; c.globalAlpha = 0.85;
        c.fillText(letters, x + nw + gap, base);
      }
    });
  });

  // State
  let shown = 0, fade = 1, speed = 3.5, idle = true, presses: Presses = [], clock = 0;
  const pose: Pose = { rx: 0, ry: 0, rz: 0 };
  const view: View = { zoom: 1, cx: 0.5, cy: 0.5 };
  const lean = { x: 0, y: 0 };

  /** Fades to another screenshot. A key press changes the screen at once; other changes take their time. */
  function setScreen(i: number, rate = 3.5) {
    if (i === shown || !textures[i]) return;
    speed = rate;
    under.map = textures[shown];
    over.map = textures[i];
    over.opacity = 0;
    shown = i; fade = 0;
  }
  function setPresses(next: Presses) {
    if (JSON.stringify(next) === JSON.stringify(presses)) return;
    presses = next; clock = 0;
  }
  const setPose = (p: Partial<Pose>) => { Object.assign(pose, p); };
  const setView = (v: Partial<View>) => { Object.assign(view, v); };
  const setIdle = (on: boolean) => { idle = on; };

  function step(): Presses[number] | undefined {
    const total = presses.reduce((sum, p) => sum + p.seconds, 0);
    if (!total) return;
    let t = clock % total;
    for (const p of presses) { if (t < p.seconds) return p; t -= p.seconds; }
  }

  function resize() {
    const w = canvas.clientWidth, h = canvas.clientHeight;
    renderer.setSize(w, h, false);
    camera.aspect = w / h;
  }

  function draw(down: string[], dt: number, now: number) {
    keys.forEach((k, id) => {
      k.at += ((down.includes(id) ? 1 : 0) - k.at) * Math.min(1, dt * 22);
      // OK goes in less: any further and it would sink under the tile it sits on.
      const rest = id === "ok" ? KEY_UP + 0.22 : KEY_UP, travel = id === "ok" ? 0.17 : TRAVEL;
      k.part.position.z = FRONT + rest - travel * k.at;
      k.ink?.color.copy(inkOff).lerp(inkOn, k.at);
      k.face?.color.copy(faceOff).lerp(faceOn, k.at * 0.6);
      // A pressed key lights up, so a press can be seen from across the page.
      k.face?.emissive.copy(glow).multiplyScalar(0.3 * k.at);
    });
    // An arrow press rocks the ring toward that arrow.
    const tx = (down.includes("down") ? 1 : down.includes("up") ? -1 : 0) * 0.075;
    const ty = (down.includes("right") ? 1 : down.includes("left") ? -1 : 0) * 0.075;
    lean.x += (tx - lean.x) * Math.min(1, dt * 22);
    lean.y += (ty - lean.y) * Math.min(1, dt * 22);
    ring.rotation.set(lean.x, lean.y, 0);
    arrows.forEach((a, id) => {
      a.at += ((down.includes(id) ? 1 : 0) - a.at) * Math.min(1, dt * 22);
      a.mat.opacity = 0.9 * a.at;
    });

    const t = idle ? now / 1000 : 0;
    phone.rotation.set(pose.rx + Math.sin(t * 0.7) * 0.012, pose.ry + Math.sin(t * 0.5) * 0.03, pose.rz);
    const w = canvas.clientWidth, h = canvas.clientHeight;
    camera.zoom = view.zoom;
    camera.setViewOffset(w, h, (0.5 - view.cx) * w, (0.5 - view.cy) * h, w, h);
    renderer.render(scene, camera);
  }

  let last = performance.now();
  function frame(now: number) {
    const dt = Math.min((now - last) / 1000, 0.05); last = now;
    clock += dt;
    const at = step();
    if (at?.screen !== undefined) setScreen(at.screen, at.slow ? 1.5 : 16);
    if (fade < 1) {
      fade = Math.min(1, fade + dt * speed);
      over.opacity = fade;
      if (fade === 1) { under.map = textures[shown]; over.opacity = 0; }
    }
    draw(at?.keys ?? [], dt, now);
  }

  /** One finished frame with these keys held down, for still pictures. */
  function still(down: string[]) {
    under.map = textures[shown]; over.opacity = 0; fade = 1;
    idle = false;
    draw(down, 1, 0);
  }

  resize();
  return { setScreen, setPresses, setPose, setView, setIdle, resize, frame, still, ready: () => Promise.all(loaded) };
}
