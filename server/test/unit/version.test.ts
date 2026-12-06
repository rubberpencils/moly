// The oldest allowed app version, as the server reads it from its setting.
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { minVersion } from "../../src/version.ts";

const server = resolve(fileURLToPath(import.meta.url), "..", "..", "..");

describe("minVersion", () => {
  it.each(["2.8.0", "2.10.0", "3", "2.9", "10.20.30.40"])(
    "%s is a version",
    (version) => {
      expect(minVersion(version)).toBe(version);
    },
  );

  it("drops the space around one", () => {
    expect(minVersion(" 2.9.0\n")).toBe("2.9.0");
  });

  it.each([
    "",
    "v2.9.0",
    "2.9.0-local",
    "2.9.",
    ".9",
    "2..9",
    "latest",
    "2.9.0.1.2",
    "1234567.0",
    undefined,
    null,
    29,
  ])("%j is not one", (value) => {
    expect(minVersion(value)).toBeNull();
  });
});

describe("MIN_VERSION in wrangler.jsonc", () => {
  it("is a version the app can read", () => {
    const config = readFileSync(resolve(server, "wrangler.jsonc"), "utf8");
    const set = /"MIN_VERSION":\s*"([^"]*)"/.exec(config);
    expect(set, "MIN_VERSION is not set").not.toBeNull();
    expect(minVersion(set?.[1])).toBe(set?.[1]);
  });
});
