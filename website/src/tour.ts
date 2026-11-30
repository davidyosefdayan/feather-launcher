// What the keypad phone shows and does, in one place. The page, the live 3D phone and the still
// pictures of it (npm run renders) all read this.
import type { Pose, View } from "./scripts/phone3d";

// One moment of a demo: the keys held down, for how long, and (when the screen changes as the
// moment starts) which of the scene's screenshots shows from then on. `slow` fades to it.
export type Beat = { keys: string[]; seconds: number; frame?: number; slow?: boolean };

export type Scene = {
  id: string;
  frames: string[]; // screenshots in src/assets/shots/keypad; the first shows when the scene starts
  pose: Pose; // how the phone is turned
  view: View; // on wide screens: how big the phone is and where its middle sits
  beats: Beat[]; // the demo, played on a loop while the scene is on screen
  still: { shot: string; held: string[] }; // the picture used where the live phone isn't
};
// `night` turns the page dark while the step is on.
export type Step = Scene & { name: string; title: string; text: string; tint: string; night?: boolean };

const rest = (seconds: number, frame?: number): Beat => ({ keys: [], seconds, frame });
// A key press: the screen changes as the key goes down.
const tap = (key: string, frame?: number, gap = 0.3): Beat[] => [{ keys: [key], seconds: 0.24, frame }, rest(gap)];
// A held key: the screen changes when the hold has lasted long enough.
const hold = (key: string, frame: number, after: number): Beat[] => [{ keys: [key], seconds: 0.7 }, rest(after, frame)];

// The whole phone standing on the right of the screen. `.step .still` in global.css uses the same
// numbers for the still pictures on wide screens.
const stand: View = { zoom: 1.3, cx: 0.7, cy: 0.534 };

// The hero: the phone lies back under the headline and runs off the bottom of the screen.
export const hero: Scene = {
  id: "hero", frames: ["home-light"], pose: { rx: -0.46, ry: 0, rz: 0 }, view: { zoom: 1.4, cx: 0.5, cy: 0.855 },
  beats: [], still: { shot: "home-light", held: [] },
};

// Each step looks at the phone its own way, to suit what it shows. Each demo starts on a screen
// that already shows what the step is about, and its first key goes down as soon as the step is
// on, so someone scrolling past still sees it.
export const steps: Step[] = [
  {
    // The whole phone, so the keys being pressed and the results are both in view.
    id: "search", frames: ["search-5", "search-53"], pose: { rx: -0.03, ry: -0.2, rz: 0.01 }, view: stand, tint: "#5aa9e6",
    beats: [{ keys: ["5"], seconds: 0.24, frame: 0 }, rest(0.4), ...tap("3", 1), rest(2.6)],
    still: { shot: "search-53", held: ["3"] },
    name: "Smart Search", title: "Search contacts and apps with T9",
    text: "Type a name on the number keys. Smart Search finds contacts, apps, settings and files, and you can call or text a contact from the results. Type a phone number to call it.",
  },
  {
    // Lying back, as it is held for typing.
    id: "keyboard", frames: ["kb-touch", "kb-1", "kb-2", "kb-3", "kb-4", "kb-5"], pose: { rx: -0.52, ry: 0.2, rz: -0.09 }, view: { zoom: 1.45, cx: 0.7, cy: 0.525 }, tint: "#a9b8ff",
    beats: [rest(0.8, 0), ...tap("8", 1, 0.16), ...tap("4", 2, 0.16), ...tap("3", 3, 0.16), ...tap("7", 4, 0.16), ...tap("3", 5), rest(2.4)],
    still: { shot: "kb-5", held: ["3"] },
    name: "Feather Keyboard", title: "T9 and touch typing in one keyboard",
    text: "Type on the screen or on the number keys. Both type into the same word, with the same suggestions. Feather Keyboard has English, Hebrew and Yiddish.",
  },
  {
    // Close on the screen, to read it.
    id: "zmanim", frames: ["widgets", "home-light"], pose: { rx: -0.02, ry: -0.1, rz: 0 }, view: { zoom: 1.95, cx: 0.7, cy: 0.777 }, tint: "#f4c08a",
    beats: [rest(3.4, 0), ...hold("left", 1, 1.6), ...hold("right", 0, 0)],
    still: { shot: "widgets", held: [] },
    name: "Zmanim and weather", title: "Zmanim and weather built in",
    text: "The clock shows the Hebrew date, the parsha and the next zman. Add widgets for Zmanim, Weather, Agenda, Now playing and Notifications. The calendar has Yom Tov, fasts, Rosh Chodesh, the Omer and Daf Yomi.",
  },
  {
    // Turned a little, so a held key can be seen going in and the screen can still be read.
    // Hold 4 opens KolVids Music, hold 3 calls a contact.
    id: "shortcuts", frames: ["home-light", "sc-app", "sc-call"], pose: { rx: -0.14, ry: -0.3, rz: 0.03 }, view: { zoom: 1.5, cx: 0.7, cy: 0.64 }, tint: "#c9b1f5",
    beats: [rest(0.2, 0), ...hold("4", 1, 2.4), rest(0.6, 0), ...hold("3", 2, 2.4), rest(0.4, 0)],
    still: { shot: "shortcuts", held: [] },
    name: "Key shortcuts", title: "Open apps with the number keys",
    text: "Hold a number key to open an app or call a contact. You can add a shortcut to any key, for a press, a hold, a double press or two keys together.",
  },
  {
    // Low and close on the D-pad, with the screen above it.
    id: "keypad", frames: ["dpad-1", "dpad-2", "dpad-3", "dpad-4", "dpad-menu"], pose: { rx: -0.38, ry: 0.28, rz: -0.04 }, view: { zoom: 1.7, cx: 0.7, cy: 0.62 }, tint: "#5cc3e4",
    beats: [rest(0.3, 0), ...tap("right", 1), ...tap("right", 2), ...tap("down", 3), rest(0.2), ...hold("ok", 4, 2.4)],
    still: { shot: "dpad-4", held: ["ok"] },
    name: "Keypad", title: "Full D-pad navigation",
    text: "Every screen works with the arrow keys and OK. Hold OK on an app for more options. The touchscreen works too.",
  },
  {
    // The whole phone again, and the page goes dark with it.
    id: "dark", frames: ["home-dark", "home-light"], pose: { rx: -0.03, ry: 0.22, rz: -0.01 }, view: stand, tint: "#5cc3e4", night: true,
    beats: [{ ...rest(4.2, 0), slow: true }, { ...rest(2.4, 1), slow: true }],
    still: { shot: "home-dark", held: [] },
    name: "Dark mode", title: "Dark mode with dark icons",
    text: "Dark mode dims your wallpaper and turns the icons dark. It can match your phone, and it can have its own wallpaper.",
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
  { name: "wallpaper-shuffle", shot: "shuffle", ...left },
  { name: "wallpaper-picker", shot: "wallpapers", ...right },
  { name: "limits-locked", shot: "limits-locked", ...left },
  { name: "limits-block", shot: "limits-block", ...right },
  { name: "front-filters", shot: "filters" },
];
