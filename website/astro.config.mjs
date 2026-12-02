// featherlauncher.com: a static Astro site, served by the Cloudflare Worker in worker.js.
import { defineConfig } from "astro/config";

export default defineConfig({
  site: "https://featherlauncher.com",
  build: { inlineStylesheets: "always" },
  compressHTML: true,
  devToolbar: { enabled: false },
});
