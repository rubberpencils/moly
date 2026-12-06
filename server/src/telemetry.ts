// What a day's usage report from the app may hold, and the checks on it.
// Plain logic: no database, no network.

const DAY_MS = 24 * 60 * 60 * 1000;

/** A report is a few hundred bytes; this is room to spare. */
export const MAX_TELEMETRY_BYTES = 4 * 1024;

/**
 * No report is about a day before this one: the day the feature was
 * written (6 December 2026, 4:43 pm in India), before which no build
 * counted anything. So nobody can fill the table with a past that wasn't.
 */
export const FIRST_DAY = "2026-12-06";

/** A report may wait on a phone this long (the app keeps as many days: Storage.TELEMETRY_KEEP_DAYS). */
export const OLDEST_DAYS = 365;

/** More than anyone does in a day; past it a number is junk. */
const MAX_COUNT = 100_000;

export const COUNTERS = [
  "appOpens",
  "walls",
  "feedWalls",
  "passesUsed",
  "strictStarted",
  "strictEndedPlug",
  "strictEndedCooldown",
  "strictEndedCode",
  "strictEndedOther",
] as const;
export type Counter = (typeof COUNTERS)[number];

export const SWITCHES = [
  "accessibility",
  "batteryExempt",
  "usageAccess",
  "notifications",
  "shortsBlock",
  "reelsBlock",
  "strictPass",
] as const;
export type Switch = (typeof SWITCHES)[number];

/** One phone's one day, before the server adds its own fields. */
export type Telemetry = {
  senderId: string;
  /** The day the numbers are about, by the phone's calendar: 2026-12-06. */
  day: string;
  installDay: string | null;
  appVersion: string | null;
  appBuild: number | null;
  androidSdk: number | null;
  deviceMaker: string | null;
  deviceModel: string | null;
  installSource: "play" | "other" | null;
  limitedApps: number | null;
  strict: "off" | "plug" | "cooldown" | null;
} & Record<Switch, boolean | null> &
  Record<Counter, number>;

export type ParsedTelemetry =
  | { ok: true; telemetry: Telemetry }
  | { ok: false; field: string };

/** The UTC day `ms` falls in: 2026-12-06. */
export function utcDay(ms: number): string {
  return new Date(ms).toISOString().slice(0, 10);
}

/** A day that exists, written 2026-12-06; null for anything else (2026-02-30, 6/12/2026). */
function calendarDay(value: unknown): string | null {
  if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return null;
  }
  const ms = Date.parse(`${value}T00:00:00Z`);
  return Number.isNaN(ms) || utcDay(ms) !== value ? null : value;
}

function text(value: unknown, max: number): string | null {
  if (typeof value !== "string") return null;
  // biome-ignore lint/suspicious/noControlCharactersInRegex: removing them is the point
  const line = value.replace(/[\u0000-\u001f\u007f]+/g, " ").trim();
  return line === "" || line.length > max ? null : line;
}

function whole(value: unknown, min: number, max: number): number | null {
  return typeof value === "number" &&
    Number.isInteger(value) &&
    value >= min &&
    value <= max
    ? value
    : null;
}

function oneOf<T extends string>(
  value: unknown,
  options: readonly T[],
): T | null {
  return options.includes(value as T) ? (value as T) : null;
}

/**
 * Checks a report. Refused, naming the field: one that doesn't say whose
 * it is, or is about a day that can't be: not a date, before FIRST_DAY,
 * more than OLDEST_DAYS ago, or still to come. (A finished day is never
 * after today in UTC: the phone sends a day once its own calendar has
 * moved past it, and by then UTC has reached that day too.) The app drops
 * a refused day. Anything else that makes no sense is left out, and a
 * count that makes none is 0.
 */
export function parseTelemetry(body: unknown, now: number): ParsedTelemetry {
  if (typeof body !== "object" || body === null || Array.isArray(body)) {
    return { ok: false, field: "body" };
  }
  const input = body as Record<string, unknown>;

  const senderId =
    typeof input.senderId === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(
      input.senderId,
    )
      ? input.senderId.toLowerCase()
      : null;
  if (senderId === null) return { ok: false, field: "senderId" };

  const day = calendarDay(input.day);
  const today = utcDay(now);
  if (
    day === null ||
    day < FIRST_DAY ||
    day < utcDay(now - OLDEST_DAYS * DAY_MS) ||
    day > today
  ) {
    return { ok: false, field: "day" };
  }

  // Installed on a day that has been (a phone a day ahead of UTC included).
  const installed = calendarDay(input.installDay);
  const installDay =
    installed !== null &&
    installed >= "2020-01-01" &&
    installed <= utcDay(now + DAY_MS)
      ? installed
      : null;

  const telemetry = {
    senderId,
    day,
    installDay,
    appVersion: text(input.appVersion, 40),
    appBuild: whole(input.appBuild, 1, 1_000_000_000),
    androidSdk: whole(input.androidSdk, 1, 1000),
    deviceMaker: text(input.deviceMaker, 60),
    deviceModel: text(input.deviceModel, 60),
    installSource: oneOf(input.installSource, ["play", "other"] as const),
    limitedApps: whole(input.limitedApps, 0, 10_000),
    strict: oneOf(input.strict, ["off", "plug", "cooldown"] as const),
  } as Telemetry;
  for (const name of SWITCHES) {
    const value = input[name];
    telemetry[name] = typeof value === "boolean" ? value : null;
  }
  for (const name of COUNTERS) {
    telemetry[name] = whole(input[name], 0, MAX_COUNT) ?? 0;
  }
  return { ok: true, telemetry };
}
