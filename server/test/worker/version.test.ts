// GET /api/min-version inside workerd: the answer the app keeps.
import { env, exports } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import app from "../../src/index.ts";

const site = "https://trymoly.com";

describe("GET /api/min-version", () => {
  it("answers the configured version, never from a cache", async () => {
    const response = await exports.default.fetch(`${site}/api/min-version`);
    expect(response.status).toBe(200);
    expect(response.headers.get("content-type")).toContain("application/json");
    expect(response.headers.get("cache-control")).toBe("no-store");
    expect(await response.json()).toEqual({ minVersion: env.MIN_VERSION });
  });

  it("answers whatever the setting is raised to", async () => {
    const response = await app.fetch(new Request(`${site}/api/min-version`), {
      ...env,
      MIN_VERSION: "2.10.1",
    } as unknown as Env);
    expect(await response.json()).toEqual({ minVersion: "2.10.1" });
  });

  it.each(["", "v3", "soon", "2.9.0-beta"])(
    "is a 500 with no version in it when the setting is %j",
    async (setting) => {
      const response = await app.fetch(new Request(`${site}/api/min-version`), {
        ...env,
        MIN_VERSION: setting,
      } as unknown as Env);
      expect(response.status).toBe(500);
      expect(await response.json()).toEqual({ error: "unavailable" });
    },
  );

  it.each(["POST", "PUT", "DELETE"])("isn't there for %s", async (method) => {
    const response = await exports.default.fetch(`${site}/api/min-version`, {
      method,
    });
    expect(response.status).toBe(404);
    expect(await response.json()).toEqual({ error: "not_found" });
  });
});
