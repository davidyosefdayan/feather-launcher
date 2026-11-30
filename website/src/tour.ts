// What the keypad phone shows and does, in one place. The page, the live 3D phone and the still
// pictures of it (npm run renders) all read this.
import type { Pose, View } from "./scripts/phone3d";

// One moment of a demo: the keys held down, for how long, and (when the screen changes as the
// moment starts) which of the scene's screenshots shows from then on.
export type Beat = { keys: string[]; seconds: number; frame?: number };

export type Scene = {
  id: string;
  frames: string[]; // screenshots in src/assets/shots/keypad; the first shows when the scene starts
  pose: Pose;
  view: View; // on wide screens: how big the phone is and where its middle sits
  beats: Beat[]; // the demo, played on a loop while the scene is on screen
  still: { shot: string; held: string[] }; // the picture used where the live phone isn't
};
export type Step = Scene & { name: string; title: string; text: string; tint: string };

const rest = (seconds: number, frame?: number): Beat => ({ keys: [], seconds, frame });
// A key press: the screen changes as the key goes down.
const tap = (key: string, frame?: number): Beat[] => [{ keys: [key], seconds: 0.3, frame }, rest(0.42)];
// A held key: the screen changes when the hold has lasted long enough.
const hold = (key: string, frame: number, after: number): Beat[] => [{ keys: [key], seconds: 0.85 }, rest(after, frame)];

// Through the tour the whole phone stands on the right of the screen. This is its size on a
// 900px-high window; the page fits it to the window's real height (see standView in
// scripts/tour.ts and .step in global.css, which must agree).
const stand: View = { zoom: 1.34, cx: 0.7, cy: 0.545 };

// The hero: the phone lies back under the headline and runs off the bottom of the screen.
export const hero: Scene = {
  id: "hero", frames: ["home-light"], pose: { rx: -0.46, ry: 0, rz: 0 }, view: { zoom: 1.4, cx: 0.5, cy: 0.855 },
  beats: [], still: { shot: "home-light", held: [] },
};

export const steps: Step[] = [
  {
    id: "search", frames: ["home-light", "search-5", "search-53"], pose: { rx: -0.03, ry: -0.2, rz: 0.01 }, view: stand, tint: "#5aa9e6",
    beats: [rest(1.5, 0), ...tap("5", 1), ...tap("3", 2), rest(3.2)],
    still: { shot: "search-53", held: ["3"] },
    name: "Smart Search", title: "Search contacts and apps with T9",
    text: "Type a name on the number keys. Smart Search finds contacts, apps, settings and files, and you can call or text a contact from the results. Type a phone number to call it.",
  },
  {
    id: "keyboard", frames: ["kb-touch", "kb-1", "kb-2", "kb-3", "kb-4", "kb-5"], pose: { rx: -0.03, ry: 0.16, rz: -0.01 }, view: stand, tint: "#a9b8ff",
    beats: [rest(2, 0), ...tap("8", 1), ...tap("4", 2), ...tap("3", 3), ...tap("7", 4), ...tap("3", 5), rest(3)],
    still: { shot: "kb-5", held: ["3"] },
    name: "Feather Keyboard", title: "T9 and touch typing in one keyboard",
    text: "Type on the screen or on the number keys. Both type into the same word, with the same suggestions. Feather Keyboard has English, Hebrew and Yiddish.",
  },
  {
    id: "shortcuts", frames: ["home-light", "sc-call", "sc-app"], pose: { rx: -0.03, ry: -0.18, rz: 0.01 }, view: stand, tint: "#c9b1f5",
    beats: [rest(1.2, 0), ...hold("3", 1, 2.6), rest(1.2, 0), ...hold("2", 2, 2.6)],
    still: { shot: "shortcuts", held: [] },
    name: "Key shortcuts", title: "Open apps with the number keys",
    text: "Hold a number key to open an app or call a contact. You can add a shortcut to any key, for a press, a hold, a double press or two keys together.",
  },
  {
    id: "keypad", frames: ["dpad-1", "dpad-2", "dpad-3", "dpad-4", "dpad-menu"], pose: { rx: -0.03, ry: 0.14, rz: -0.01 }, view: stand, tint: "#5cc3e4",
    beats: [rest(1.3, 0), ...tap("right", 1), ...tap("right", 2), ...tap("down", 3), rest(0.3), ...hold("ok", 4, 2.8)],
    still: { shot: "dpad-4", held: ["ok"] },
    name: "Keypad", title: "Full D-pad navigation",
    text: "Every screen works with the arrow keys and OK. Hold OK on an app for more options. The touchscreen works too.",
  },
  {
    id: "zmanim", frames: ["home-light", "widgets"], pose: { rx: -0.03, ry: -0.16, rz: 0 }, view: stand, tint: "#f4c08a",
    beats: [rest(2.4, 0), ...hold("right", 1, 3.6), ...hold("left", 0, 0.2)],
    still: { shot: "widgets", held: [] },
    name: "Zmanim and weather", title: "Zmanim and weather built in",
    text: "The clock shows the Hebrew date, the parsha and the next zman. Add widgets for Zmanim, Weather, Agenda, Now playing and Notifications. The calendar has Yom Tov, fasts, Rosh Chodesh, the Omer and Daf Yomi.",
  },
];

// Still pictures of the phone for small screens and for the tiles further down. A pair of phones
// in one tile turn toward each other.
export type Still = { name: string; shot: string; rx?: number; ry?: number; rz?: number; press?: string[] };
const left = { rx: -0.03, ry: -0.32 }, right = { rx: -0.03, ry: 0.32 };
export const stills: Still[] = [
  { name: "hero", shot: hero.still.shot, ...hero.pose },
  { name: "hero-small", shot: "home-light", rx: -0.04, ry: -0.36, rz: 0.02 },
  ...steps.map((s) => ({ name: s.id, shot: s.still.shot, ...s.pose, press: s.still.held })),
  { name: "apps-tabs", shot: "apps", ...left },
  { name: "apps-all", shot: "apps-all", ...right },
  { name: "limits-locked", shot: "limits-locked", ...left },
  { name: "limits-block", shot: "limits-block", ...right },
  ...["shuffle", "home-dark", "filters"].map((shot) => ({ name: `front-${shot}`, shot })),
];
