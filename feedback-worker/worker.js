import { DurableObject } from "cloudflare:workers";

/**
 * Feather's Send feedback posts JSON here: { message, phone, android, feather, settings }.
 * Each one becomes an issue in a private repo, so the GitHub token never ships in the app.
 */
const MAX_MESSAGE = 5000;
const MAX_FIELD = 200;
const MAX_SETTINGS = 4000;
/** Real people send one or two; these only stop scripts. */
const PER_ADDRESS_HOUR = 10;
const PER_DAY = 300;
const HOUR = 3600_000;
const DAY = 24 * HOUR;

/** One counter for everyone, so the limits are exact. */
export class Limits extends DurableObject {
  async allow(ip) {
    const now = Date.now();
    const ipKey = `ip:${ip}:${Math.floor(now / HOUR)}`;
    const dayKey = `all:${Math.floor(now / DAY)}`;
    const counts = await this.ctx.storage.get([ipKey, dayKey]);
    const fromIp = counts.get(ipKey) ?? 0;
    const today = counts.get(dayKey) ?? 0;
    if (fromIp >= PER_ADDRESS_HOUR || today >= PER_DAY) return false;
    await this.ctx.storage.put({ [ipKey]: fromIp + 1, [dayKey]: today + 1 });
    if ((await this.ctx.storage.getAlarm()) == null) await this.ctx.storage.setAlarm(now + DAY);
    return true;
  }

  /** Once a day, drops the counts of hours and days that are over. */
  async alarm() {
    const now = Date.now();
    const keys = [...(await this.ctx.storage.list()).keys()];
    const old = keys.filter((key) => {
      const bucket = Number(key.split(":").pop());
      return key.startsWith("ip:") ? bucket < Math.floor(now / HOUR) : bucket < Math.floor(now / DAY);
    });
    for (let i = 0; i < old.length; i += 128) await this.ctx.storage.delete(old.slice(i, i + 128));
    if (keys.length > old.length) await this.ctx.storage.setAlarm(now + DAY);
  }
}

export default {
  async fetch(request, env) {
    if (request.method !== "POST") return reply(405, "Send feedback with POST.");
    let body;
    try {
      body = await request.json();
    } catch {
      return reply(400, "Not JSON.");
    }
    const text = (value, max) => (typeof value === "string" ? value.trim().slice(0, max) : "");
    // The app stops typing at this length; a longer one is turned away, never cut short.
    const message = typeof body.message === "string" ? body.message.trim() : "";
    if (!message) return reply(400, "The message is empty.");
    if (message.length > MAX_MESSAGE) return reply(400, "The message is too long.");
    const phone = text(body.phone, MAX_FIELD);
    const android = text(body.android, MAX_FIELD);
    const feather = text(body.feather, MAX_FIELD);
    const settings = text(body.settings, MAX_SETTINGS);

    const ip = request.headers.get("CF-Connecting-IP") || "unknown";
    const limits = env.LIMITS.get(env.LIMITS.idFromName("all"));
    if (!(await limits.allow(ip))) return reply(429, "Too many messages. Try again later.");

    const firstLine = message.split("\n")[0];
    const title = (firstLine.length > 70 ? firstLine.slice(0, 67) + "…" : firstLine).replaceAll("@", "@\u200b");
    const issue = [
      quote(message),
      "",
      "| | |",
      "|---|---|",
      `| Phone | ${cell(phone)} |`,
      `| Android | ${cell(android)} |`,
      `| Feather | ${cell(feather)} |`,
      settings ? `\n<details><summary>Feather settings</summary>\n\n\`\`\`\n${settings.replaceAll("```", "'''")}\n\`\`\`\n</details>` : "",
    ].join("\n");

    const res = await fetch(`https://api.github.com/repos/${env.REPO}/issues`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${env.GITHUB_TOKEN}`,
        Accept: "application/vnd.github+json",
        "User-Agent": "feather-feedback-worker",
        "X-GitHub-Api-Version": "2022-11-28",
      },
      body: JSON.stringify({ title, body: issue, labels: ["feedback"] }),
    });
    if (!res.ok) {
      console.log("GitHub said", res.status, await res.text());
      return reply(502, "Couldn't file the feedback.");
    }
    return reply(201, "Sent.");
  },
};

/** What people typed, quoted so it can't turn into headings, mentions or links that ping anyone. */
function quote(text) {
  return text
    .replaceAll("@", "@​")
    .split("\n")
    .map((line) => "> " + line)
    .join("\n");
}

function cell(value) {
  return (value || "Unknown").replaceAll("|", "/").replaceAll("\n", " ").replaceAll("@", "@​");
}

function reply(status, text) {
  return new Response(JSON.stringify({ ok: status < 300, message: text }), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}
