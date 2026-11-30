// Screenshots, renders of the 3D phone (npm run renders) and photos, by name. Screenshots come from the emulators: keypad/ is a 480x640
// keypad phone (Launcher_M5), touch/ a Pixel. Photos are free Unsplash photos (see credits).
import type { ImageMetadata } from "astro";

const pick = (files: Record<string, { default: ImageMetadata }>) =>
  Object.fromEntries(
    Object.entries(files).map(([path, mod]) => [path.split("/").pop()!.replace(/\.\w+$/, ""), mod.default]),
  );

export const keypad = pick(import.meta.glob("./assets/shots/keypad/*.png", { eager: true }));
export const touch = pick(import.meta.glob("./assets/shots/touch/*.png", { eager: true }));
export const renders = pick(import.meta.glob("./assets/renders/*.webp", { eager: true }));
export const photos = pick(import.meta.glob("./assets/photos/*.jpg", { eager: true }));
