// A day's usage report as the app sends it: a real HTTP request to the
// local server, then the row looked for in the server's database file.
// The app relies on the answers: a 2xx and it forgets the day, a 400 and
// it drops it, anything else and it tries again later (Storage.telemetrySent).
import { execFileSync } from "node:child_process";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, inject, it } from "vitest";

const baseUrl = inject("baseUrl");
const state = inject("serverState");
const server = resolve(fileURLToPath(import.meta.url), "..", "..", "..");

function send(body: unknown, headers: Record<string, string> = {}) {
  return fetch(`${baseUrl}/api/telemetry`, {
    method: "POST",
    // What Telemetry.kt sends.
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "User-Agent": "Moly",
      ...headers,
    },
    body: typeof body === "string" ? body : JSON.stringify(body),
  });
}

/** Rows of the server's database, read from its file. */
function query(sql: string): Record<string, unknown>[] {
  const out = execFileSync(
    resolve(server, "node_modules", ".bin", "wrangler"),
    [
      "d1",
      "execute",
      "moly",
      "--local",
      "--persist-to",
      state,
      "--json",
      "--command",
      sql,
    ],
    { cwd: server, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] },
  );
  return JSON.parse(out)[0].results;
}

const today = new Date().toISOString().slice(0, 10);
const report = {
  senderId: crypto.randomUUID(),
  day: today,
  installDay: "2026-11-14",
  appVersion: "2.9.0",
  appBuild: 31,
  androidSdk: 34,
  deviceMaker: "OnePlus",
  deviceModel: "CPH2401",
  installSource: "play",
  accessibility: true,
  batteryExempt: true,
  usageAccess: false,
  notifications: true,
  limitedApps: 4,
  shortsBlock: true,
  reelsBlock: false,
  strict: "plug",
  strictPass: false,
  appOpens: 3,
  walls: 12,
  feedWalls: 5,
  passesUsed: 0,
  strictStarted: 1,
  strictEndedPlug: 1,
  strictEndedCooldown: 0,
  strictEndedCode: 0,
  strictEndedOther: 0,
};

describe("a day's report sent to the local server", () => {
  it("is answered with a 201 and saved; sent again, it is one row still", async () => {
    const response = await send(report);
    expect(response.status).toBe(201);
    expect(response.headers.get("content-type")).toContain("application/json");
    expect(await response.json()).toEqual({ day: today });

    expect((await send({ ...report, walls: 13 })).status).toBe(201);
    const saved = query(
      `SELECT * FROM telemetry_daily WHERE sender_id = '${report.senderId}'`,
    );
    expect(saved).toHaveLength(1);
    expect(saved[0]).toMatchObject({
      day: today,
      install_day: "2026-11-14",
      app_version: "2.9.0",
      device_maker: "OnePlus",
      device_model: "CPH2401",
      install_source: "play",
      accessibility: 1,
      usage_access: 0,
      limited_apps: 4,
      strict: "plug",
      walls: 13,
      strict_ended_plug: 1,
    });
  });

  it("refuses a day that can't be with a 400, in JSON, saving nothing", async () => {
    const senderId = crypto.randomUUID();
    const old = await send({ ...report, senderId, day: "2026-12-05" });
    expect(old.status).toBe(400);
    expect(await old.json()).toEqual({ error: "invalid", field: "day" });

    const ahead = await send({ ...report, senderId, day: "2999-01-01" });
    expect(ahead.status).toBe(400);

    const notJson = await send("day=today", { "Content-Type": "text/plain" });
    expect(notJson.status).toBe(415);

    expect(
      query(`SELECT day FROM telemetry_daily WHERE sender_id = '${senderId}'`),
    ).toHaveLength(0);
  });

  it("is only there to be posted to", async () => {
    const response = await fetch(`${baseUrl}/api/telemetry`, {
      headers: { "Sec-Fetch-Mode": "navigate", Accept: "text/html" },
    });
    expect(response.status).toBe(404);
    expect(await response.json()).toEqual({ error: "not_found" });
  });
});
