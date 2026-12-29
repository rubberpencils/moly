// The home page's demo has to tell the truth about how a limit behaves: the
// same arithmetic as the app's rolling window, on the demo's own morning.
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { describe, expect, it } from "vitest";
import { repoDirs } from "../../scripts/build-site.ts";

type Uses = [number, number][];
type Demo = {
  LIMIT: number;
  WINDOW: number;
  DAY: { start: number; end: number };
  USES: Uses;
  usedAt(now: number, uses?: Uses): number;
  stateAt(
    now: number,
    uses?: Uses,
  ): { left: number; blocked: boolean; backIn: number };
  clock(minutes: number): string;
};

const file = join(repoDirs().web, "rolling-window.js");
const demo = (await import(
  /* @vite-ignore */ pathToFileURL(file).href
)) as Demo;
const at = (hour: number, minute = 0) => hour * 60 + minute;

describe("the rolling window", () => {
  const uses: Uses = [[at(8), at(8, 6)]];

  it("counts only what is inside it", () => {
    expect(demo.usedAt(at(7, 59), uses)).toBe(0);
    expect(demo.usedAt(at(8, 3), uses)).toBe(3);
    expect(demo.usedAt(at(9), uses)).toBe(6);
  });

  it("gives minutes back one by one as they leave", () => {
    expect(demo.usedAt(at(10), uses)).toBe(6);
    expect(demo.usedAt(at(10, 2), uses)).toBe(4);
    expect(demo.usedAt(at(10, 6), uses)).toBe(0);
  });
});

describe("the demo's morning", () => {
  it("starts with the whole allowance", () => {
    expect(demo.stateAt(demo.DAY.start)).toEqual({
      left: demo.LIMIT,
      blocked: false,
      backIn: 0,
    });
  });

  it("is blocked from 8:44, the time the page gives, until 10:01", () => {
    expect(demo.stateAt(at(8, 43)).left).toBe(1);
    expect(demo.stateAt(at(8, 44))).toEqual({
      left: 0,
      blocked: true,
      backIn: 77,
    });
    expect(demo.stateAt(at(10)).blocked).toBe(true);
    expect(demo.stateAt(at(10, 1))).toEqual({
      left: 1,
      blocked: false,
      backIn: 0,
    });
  });

  it("never uses the app while it is blocked, and stays inside the day", () => {
    for (const [from, to] of demo.USES) {
      expect(from).toBeGreaterThanOrEqual(demo.DAY.start);
      expect(to).toBeLessThanOrEqual(demo.DAY.end);
      for (let now = from; now < to; now++) {
        expect(demo.stateAt(now).blocked, demo.clock(now)).toBe(false);
      }
    }
  });
});

describe("the clock", () => {
  it.each([
    [at(8, 5), "8:05 AM"],
    [at(12), "12:00 PM"],
    [at(13, 30) + 0.7, "1:30 PM"],
  ])("reads %d as %s", (minutes, text) => {
    expect(demo.clock(minutes)).toBe(text);
  });
});
