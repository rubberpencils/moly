// What a day's usage report from the app may hold (src/telemetry.ts).
import { describe, expect, it } from "vitest";
import {
  COUNTERS,
  FIRST_DAY,
  OLDEST_DAYS,
  parseTelemetry,
  SWITCHES,
  type Telemetry,
  utcDay,
} from "../../src/telemetry.ts";

// Noon UTC, a few weeks after the first day a report can be about.
const now = Date.UTC(2026, 11, 20, 12);
const dayMs = 24 * 60 * 60 * 1000;

/** Everything the app sends, as it sends it. */
const full = {
  senderId: "3F9A2B6C-1D4E-4F5A-8B7C-9D0E1F2A3B4C",
  day: "2026-12-19",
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

function parsed(body: unknown, at = now): Telemetry {
  const result = parseTelemetry(body, at);
  if (!result.ok) throw new Error(`refused: ${result.field}`);
  return result.telemetry;
}

function refused(body: unknown, at = now): string {
  const result = parseTelemetry(body, at);
  if (result.ok) throw new Error("accepted");
  return result.field;
}

describe("a day's report", () => {
  it("is kept as the app sent it, the id in lower case", () => {
    expect(parsed(full)).toEqual({
      ...full,
      senderId: "3f9a2b6c-1d4e-4f5a-8b7c-9d0e1f2a3b4c",
    });
  });

  it("needs only whose it is and which day: the rest is left out, counts 0", () => {
    const bare = parsed({ senderId: full.senderId, day: full.day });
    expect(bare.appVersion).toBeNull();
    expect(bare.installDay).toBeNull();
    expect(bare.installSource).toBeNull();
    expect(bare.strict).toBeNull();
    expect(bare.limitedApps).toBeNull();
    for (const name of SWITCHES) expect(bare[name]).toBeNull();
    for (const name of COUNTERS) expect(bare[name]).toBe(0);
  });

  it("is refused when it isn't an object", () => {
    for (const body of [null, "text", 7, [full]]) {
      expect(refused(body)).toBe("body");
    }
  });

  it("is refused without the sender's id, or with one that isn't an id", () => {
    for (const senderId of [undefined, null, "", "robin", 42, "3f9a2b6c"]) {
      expect(refused({ ...full, senderId })).toBe("senderId");
    }
  });
});

describe("the day a report is about", () => {
  it("is a date that exists, written year-month-day", () => {
    for (const day of [
      undefined,
      null,
      20261219,
      "",
      "19/12/2026",
      "2026-12-19T00:00:00Z",
      "2026-13-01",
      "2026-02-30",
      "2026-12-9",
    ]) {
      expect(refused({ ...full, day })).toBe("day");
    }
  });

  it("can be today in UTC, and not a day still to come", () => {
    expect(parsed({ ...full, day: "2026-12-20" }).day).toBe("2026-12-20");
    expect(refused({ ...full, day: "2026-12-21" })).toBe("day");
    expect(refused({ ...full, day: "2027-12-19" })).toBe("day");
  });

  it("is never before the first day anything was counted", () => {
    expect(FIRST_DAY).toBe("2026-12-06");
    expect(parsed({ ...full, day: "2026-12-06" }).day).toBe("2026-12-06");
    expect(refused({ ...full, day: "2026-12-05" })).toBe("day");
    expect(refused({ ...full, day: "2025-12-19" })).toBe("day");
  });

  it("is at most a year old", () => {
    const later = Date.UTC(2028, 5, 1, 12);
    const oldest = utcDay(later - OLDEST_DAYS * dayMs);
    const tooOld = utcDay(later - (OLDEST_DAYS + 1) * dayMs);
    expect(parsed({ ...full, day: oldest }, later).day).toBe(oldest);
    expect(refused({ ...full, day: tooOld }, later)).toBe("day");
  });
});

describe("what else a report says", () => {
  it("leaves out what makes no sense, and still takes the report", () => {
    const odd = parsed({
      ...full,
      installDay: "2031-01-01",
      appVersion: "x".repeat(41),
      appBuild: 0,
      androidSdk: "34",
      deviceMaker: 7,
      deviceModel: "   ",
      installSource: "apk",
      limitedApps: -1,
      strict: "pending",
      accessibility: 1,
      strictPass: "yes",
    });
    expect(odd.installDay).toBeNull();
    expect(odd.appVersion).toBeNull();
    expect(odd.appBuild).toBeNull();
    expect(odd.androidSdk).toBeNull();
    expect(odd.deviceMaker).toBeNull();
    expect(odd.deviceModel).toBeNull();
    expect(odd.installSource).toBeNull();
    expect(odd.limitedApps).toBeNull();
    expect(odd.strict).toBeNull();
    expect(odd.accessibility).toBeNull();
    expect(odd.strictPass).toBeNull();
    // What did make sense is kept.
    expect(odd.batteryExempt).toBe(true);
    expect(odd.walls).toBe(12);
  });

  it("takes an install day up to tomorrow in UTC: a phone ahead of it", () => {
    expect(parsed({ ...full, installDay: "2026-12-21" }).installDay).toBe(
      "2026-12-21",
    );
    expect(parsed({ ...full, installDay: "2026-12-22" }).installDay).toBeNull();
    expect(parsed({ ...full, installDay: "2019-12-31" }).installDay).toBeNull();
  });

  it("counts a number that can't be one as 0", () => {
    const odd = parsed({
      ...full,
      appOpens: -1,
      walls: 2.5,
      feedWalls: "5",
      passesUsed: 100_001,
      strictStarted: null,
    });
    expect(odd.appOpens).toBe(0);
    expect(odd.walls).toBe(0);
    expect(odd.feedWalls).toBe(0);
    expect(odd.passesUsed).toBe(0);
    expect(odd.strictStarted).toBe(0);
    expect(odd.strictEndedCode).toBe(1);
  });

  it("takes control characters out of text", () => {
    expect(
      parsed({ ...full, deviceModel: "CPH\n2401\u0000" }).deviceModel,
    ).toBe("CPH 2401");
  });

  it("never keeps a field it doesn't know", () => {
    const extra = parsed({ ...full, apps: ["com.example"], message: "hi" });
    expect(Object.keys(extra).sort()).toEqual(Object.keys(parsed(full)).sort());
  });
});
