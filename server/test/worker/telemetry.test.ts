// POST /api/telemetry inside workerd, with a database of its own (the
// tables from migrations/, test/worker/apply-migrations.ts).
import { env } from "cloudflare:workers";
import { beforeEach, describe, expect, it } from "vitest";
import app from "../../src/index.ts";
import { MAX_TELEMETRY_BYTES, utcDay } from "../../src/telemetry.ts";

const url = "https://trymoly.com/api/telemetry";
const today = utcDay(Date.now());

const full = {
  senderId: "3f9a2b6c-1d4e-4f5a-8b7c-9d0e1f2a3b4c",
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
  strict: "cooldown",
  strictPass: true,
  appOpens: 3,
  walls: 12,
  feedWalls: 5,
  passesUsed: 1,
  strictStarted: 1,
  strictEndedPlug: 0,
  strictEndedCooldown: 0,
  strictEndedCode: 1,
  strictEndedOther: 0,
};

function post(body: unknown, headers: Record<string, string> = {}) {
  return app.request(
    new Request(url, {
      method: "POST",
      headers: { "content-type": "application/json", ...headers },
      body: typeof body === "string" ? body : JSON.stringify(body),
    }),
    undefined,
    env,
  );
}

async function rows(): Promise<Record<string, unknown>[]> {
  const all = await env.DB.prepare(
    "SELECT * FROM telemetry_daily ORDER BY sender_id, day",
  ).all<Record<string, unknown>>();
  return all.results;
}

beforeEach(async () => {
  await env.DB.exec("DELETE FROM telemetry_daily");
});

describe("POST /api/telemetry", () => {
  it("saves a phone's day, every column", async () => {
    const before = Date.now();
    const res = await post(full);
    expect(res.status).toBe(201);
    expect(await res.json()).toEqual({ day: today });

    const [row, ...others] = await rows();
    expect(others).toEqual([]);
    const { received_at, ...rest } = row as { received_at: string };
    expect(Date.parse(received_at)).toBeGreaterThanOrEqual(before);
    expect(rest).toEqual({
      sender_id: full.senderId,
      day: today,
      install_day: "2026-11-14",
      app_version: "2.9.0",
      app_build: 31,
      android_sdk: 34,
      device_maker: "OnePlus",
      device_model: "CPH2401",
      install_source: "play",
      // The tests' requests come from nowhere Cloudflare knows.
      country: null,
      accessibility: 1,
      battery_exempt: 1,
      usage_access: 0,
      notifications: 1,
      limited_apps: 4,
      shorts_block: 1,
      reels_block: 0,
      strict: "cooldown",
      strict_pass: 1,
      app_opens: 3,
      walls: 12,
      feed_walls: 5,
      passes_used: 1,
      strict_started: 1,
      strict_ended_plug: 0,
      strict_ended_cooldown: 0,
      strict_ended_code: 1,
      strict_ended_other: 0,
    });
  });

  it("replaces a day sent again: the counts aren't added up", async () => {
    expect((await post(full)).status).toBe(201);
    // The same report, its first answer lost on the way.
    expect((await post(full)).status).toBe(201);
    let all = await rows();
    expect(all).toHaveLength(1);
    expect(all[0]?.walls).toBe(12);

    // And one that says something else for that day wins whole.
    const again = { ...full, walls: 2, appVersion: "2.9.1", strict: "off" };
    expect((await post(again)).status).toBe(201);
    all = await rows();
    expect(all).toHaveLength(1);
    expect(all[0]).toMatchObject({
      walls: 2,
      app_version: "2.9.1",
      strict: "off",
      feed_walls: 5,
    });
  });

  it("keeps a row for each day, and for each phone", async () => {
    const other = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
    await post(full);
    await post({ ...full, senderId: other, walls: 1 });
    const all = await rows();
    expect(all.map((row) => [row.sender_id, row.walls])).toEqual([
      [full.senderId, 12],
      [other, 1],
    ]);
  });

  it("saves a report that says only whose day it is", async () => {
    const res = await post({ senderId: full.senderId, day: today });
    expect(res.status).toBe(201);
    expect((await rows())[0]).toMatchObject({
      app_version: null,
      accessibility: null,
      strict: null,
      walls: 0,
      strict_ended_code: 0,
    });
  });

  it("refuses a report about a day that can't be, and saves nothing", async () => {
    for (const day of ["2026-12-05", "2999-01-01", "yesterday", undefined]) {
      const res = await post({ ...full, day });
      expect(res.status).toBe(400);
      expect(await res.json()).toEqual({ error: "invalid", field: "day" });
    }
    const res = await post({ ...full, senderId: "someone" });
    expect(res.status).toBe(400);
    expect(await res.json()).toEqual({ error: "invalid", field: "senderId" });
    expect(await rows()).toEqual([]);
  });

  it("refuses what isn't JSON, and what is too big", async () => {
    expect((await post("{not json")).status).toBe(400);
    expect((await post(full, { "content-type": "text/plain" })).status).toBe(
      415,
    );
    const big = await post({
      ...full,
      padding: "x".repeat(MAX_TELEMETRY_BYTES),
    });
    expect(big.status).toBe(413);
    expect(await big.json()).toEqual({ error: "too_large" });
    expect(await rows()).toEqual([]);
  });
});
