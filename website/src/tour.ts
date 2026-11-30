// What the keypad phone shows and does, in one place. The page, the live 3D phone and the still
// pictures of it (npm run renders) all read this.
import type { Pose, Presses, View } from "./scripts/phone3d";

export type Scene = {
  id: string;
  shot: string; // a screenshot in src/assets/shots/keypad
  pose: Pose;
  view: View; // on wide screens: how big the phone is and where its middle sits
  presses: Presses; // keys pressed in turn while this is on screen
  held: string[]; // keys shown pressed in the still picture
};
export type Step = Scene & { name: string; title: string; text: string; tint: string; keys?: string[]; keysNote?: string };

const tap = (key: string, seconds = 0.32): Presses[number][] => [{ keys: [key], seconds }, { keys: [], seconds: 0.26 }];
const rest = (seconds: number): Presses[number] => ({ keys: [], seconds });
// Two ways the tour frames the phone, on the right of the screen: close on the screen and the first
// rows of keys (the rest runs off the bottom), or the whole phone.
const near: View = { zoom: 1.6, cx: 0.7, cy: 0.645 };
const whole: View = { zoom: 1.34, cx: 0.7, cy: 0.545 };

// The hero: the phone lies back under the headline and runs off the bottom of the screen.
export const hero: Scene = {
  id: "hero", shot: "home-light", pose: { rx: -0.46, ry: 0, rz: 0 }, view: { zoom: 1.4, cx: 0.5, cy: 0.855 }, presses: [], held: [],
};

export const steps: Step[] = [
  {
    id: "home", shot: "home-light", pose: { rx: -0.03, ry: -0.3, rz: 0.02 }, view: near, presses: [], held: [], tint: "#8fcdf0",
    name: "Home screen", title: "Your day at a glance",
    text: "The clock shows the date, the Hebrew date and the parsha. Under the clock are the weather and the next zman. The home screen takes its colors from your wallpaper.",
  },
  {
    id: "search", shot: "search-contacts", pose: { rx: -0.03, ry: -0.12, rz: 0 }, view: near, tint: "#5aa9e6",
    presses: [...tap("5"), ...tap("3"), rest(1.6)], held: ["5", "3"],
    name: "Smart Search", title: "Search with the number keys",
    text: "Type a name with T9 to find contacts, apps, settings and files. Call or message a contact from the search results.",
    keys: ["5", "3"], keysNote: "finds Levi",
  },
  {
    id: "keyboard", shot: "keyboard-t9", pose: { rx: -0.03, ry: -0.2, rz: 0.01 }, view: whole, tint: "#a9b8ff",
    presses: [...tap("8"), ...tap("4"), ...tap("3"), ...tap("7"), ...tap("3"), rest(1.6)], held: ["8"],
    name: "Feather Keyboard", title: "T9 and touch typing in one keyboard",
    text: "Type with T9 on the number keys or by touch on the screen, with the same word suggestions. Feather Keyboard has English, Hebrew and Yiddish.",
    keys: ["#"], keysNote: "switches between T9, abc and 123",
  },
  {
    id: "shortcuts", shot: "shortcuts", pose: { rx: -0.03, ry: 0.16, rz: -0.01 }, view: near, tint: "#c9b1f5",
    presses: [rest(0.6), { keys: ["3"], seconds: 1.1 }, rest(1.6)], held: ["3"],
    name: "Key shortcuts", title: "Open apps with the number keys",
    text: "Hold a number to open an app or call someone. Add shortcuts to other keys too, for a press, a hold or a double press.",
    keys: ["Hold 3"], keysNote: "calls Mommy",
  },
  {
    id: "dial", shot: "dial", pose: { rx: -0.03, ry: 0.14, rz: -0.01 }, view: near, tint: "#6fd3a8",
    presses: [rest(0.8), { keys: ["call"], seconds: 0.5 }, rest(1.8)], held: ["call"],
    name: "Calls", title: "Call from the home screen",
    text: "Type a phone number on the home screen and press Call.",
  },
  {
    id: "zmanim", shot: "zmanim", pose: { rx: -0.03, ry: 0.1, rz: 0 }, view: near, presses: [], held: [], tint: "#f4c08a",
    name: "Zmanim", title: "Zmanim for your location",
    text: "Alos hashachar, netz, sof zman Shema, chatzos, plag hamincha and the rest of the day's zmanim. Feather also shows Yom Tov, fasts, Rosh Chodesh, the Omer and Daf Yomi.",
  },
  {
    id: "widgets", shot: "weather", pose: { rx: -0.03, ry: -0.26, rz: 0.02 }, view: near, presses: [], held: [], tint: "#8fcdf0",
    name: "Widgets", title: "Weather and zmanim on your home screen",
    text: "Add the Weather, Zmanim, Agenda, Now playing and Notifications widgets. Widgets take their colors from your wallpaper.",
  },
  {
    id: "keys", shot: "highlight", pose: { rx: -0.03, ry: -0.16, rz: 0 }, view: whole, tint: "#5cc3e4",
    presses: [...tap("right"), ...tap("down"), rest(0.3), ...tap("ok", 0.4), rest(1.4)], held: ["ok"],
    name: "Keypad", title: "Arrows and OK work on every screen",
    text: "Move with the arrows and press OK to open. Hold OK for more options. The touchscreen works too.",
  },
];

// Still pictures of the phone for the tiles further down, and for small screens.
export type Still = { name: string; shot: string; rx?: number; ry?: number; rz?: number; press?: string[] };
export const stills: Still[] = [
  { name: "hero", shot: hero.shot, ...hero.pose },
  { name: "hero-small", shot: "home-light", rx: -0.04, ry: -0.36, rz: 0.02 },
  ...steps.map((s) => ({ name: s.id, shot: s.shot, ...s.pose, press: s.held })),
  { name: "dark", shot: "home-dark", ry: 0.32, rx: -0.03 },
  { name: "light", shot: "home-light", ry: -0.32, rx: -0.03 },
  ...["wallpaper", "apps", "folder", "settings", "limits", "limits-detail", "filters", "shortcuts-more"].map((shot) => ({ name: `front-${shot}`, shot })),
];
