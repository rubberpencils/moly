// The oldest allowed version as the app asks for it: a real HTTP request
// to the local server. The app relies on the shape: a 200 whose JSON has
// `minVersion`, a plain version (Storage.minVersionFrom).
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, inject, it } from "vitest";

const baseUrl = inject("baseUrl");
const server = resolve(fileURLToPath(import.meta.url), "..", "..", "..");

describe("GET /api/min-version", () => {
  it("answers the version set in wrangler.jsonc, as Update.kt asks", async () => {
    const response = await fetch(`${baseUrl}/api/min-version`, {
      headers: { "User-Agent": "Moly" },
    });
    expect(response.status).toBe(200);
    expect(response.headers.get("content-type")).toContain("application/json");
    expect(response.headers.get("cache-control")).toBe("no-store");

    const body = (await response.json()) as { minVersion: string };
    expect(body.minVersion).toMatch(/^\d+(\.\d+){0,3}$/);
    const config = readFileSync(resolve(server, "wrangler.jsonc"), "utf8");
    expect(body.minVersion).toBe(
      /"MIN_VERSION":\s*"([^"]*)"/.exec(config)?.[1],
    );
  });
});
