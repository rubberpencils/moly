// The Worker behind trymoly.com. Cloudflare serves the static site (the
// pages in web/ and the signed rules, built into site/) by itself, without
// running this code. What reaches here: everything under /api/, and a
// request for a path that doesn't exist, unless it is a browser opening a
// page (Cloudflare answers that with 404.html itself).
import { Hono } from "hono";
import {
  countFromSender,
  countUnmailed,
  markEmailed,
  type StoredFeedback,
  saveFeedback,
  saveTelemetry,
} from "./db.ts";
import { feedbackMail, sendEmail } from "./email.ts";
import { MAX_BODY_BYTES, parseFeedback } from "./feedback.ts";
import { MAX_TELEMETRY_BYTES, parseTelemetry } from "./telemetry.ts";
import { minVersion } from "./version.ts";

const app = new Hono<{ Bindings: Env }>();

app.get("/api/health", (c) => c.json({ ok: true }));

// The oldest version of the app still allowed: a build older than this
// asks its user to update (Update.kt). The app keeps the last answer that
// was a version, so one it can't read (a 500) changes nothing there.
app.get("/api/min-version", (c) => {
  const version = minVersion(c.env.MIN_VERSION);
  if (version === null) return c.json({ error: "unavailable" }, 500);
  // Never from a cache: a number set too high by mistake has to be gone
  // from the next answer.
  c.header("Cache-Control", "no-store");
  return c.json({ minVersion: version });
});

/** The request's body as text, or null once it passes `max` bytes. */
async function bodyUpTo(request: Request, max: number): Promise<string | null> {
  if (Number(request.headers.get("content-length") ?? 0) > max) return null;
  if (request.body === null) return "";
  const chunks: Uint8Array[] = [];
  let size = 0;
  for await (const chunk of request.body) {
    size += chunk.byteLength;
    if (size > max) return null;
    chunks.push(chunk);
  }
  return new TextDecoder().decode(await new Blob(chunks).arrayBuffer());
}

/**
 * Mails the maintainer about a saved message, and marks it as mailed. It
 * runs after the app has its answer, with no one left to tell: a failure is
 * logged, never thrown.
 */
async function mailFeedback(env: Env, row: StoredFeedback): Promise<void> {
  if (!env.FEEDBACK_TO) {
    console.warn(
      JSON.stringify({
        event: "feedback_mail_skipped",
        id: row.id,
        reason: "FEEDBACK_TO is not set",
      }),
    );
    return;
  }
  try {
    const mail = feedbackMail(row, env.FEEDBACK_TO, {
      fromSender:
        row.senderId === null ? 0 : await countFromSender(env.DB, row.senderId),
      unmailed: await countUnmailed(env.DB, row.id),
    });
    try {
      await sendEmail(env.EMAIL, mail);
    } catch (error) {
      // The reply address is the one header a sender chooses, and the
      // likeliest thing to be refused. It is in the text too: without it
      // the maintainer still hears.
      if (!mail.replyTo) throw error;
      console.warn(
        JSON.stringify({
          event: "feedback_mail_retried_without_reply_to",
          id: row.id,
          error: String(error),
        }),
      );
      await sendEmail(env.EMAIL, { ...mail, replyTo: undefined });
    }
    await markEmailed(env.DB, row.id);
  } catch (error) {
    console.error(
      JSON.stringify({
        event: "feedback_mail_failed",
        id: row.id,
        error: String(error),
      }),
    );
  }
}

// Feedback from the app's info sheet: saved, then mailed to the maintainer.
// The app is answered as soon as the message is saved: it is safe then, and
// sending a mail takes seconds, which the person who wrote it would spend
// watching "Sending…". The mail goes out after the answer (`waitUntil` keeps
// the Worker running for it). One that fails changes nothing for the app:
// the row stays, with `emailed` still 0, and the next mail that does go out
// says how many didn't.
app.post("/api/feedback", async (c) => {
  if (
    !c.req.header("content-type")?.toLowerCase().startsWith("application/json")
  ) {
    return c.json({ error: "unsupported_media_type" }, 415);
  }
  const text = await bodyUpTo(c.req.raw, MAX_BODY_BYTES);
  if (text === null) return c.json({ error: "too_large" }, 413);
  let body: unknown;
  try {
    body = JSON.parse(text);
  } catch {
    return c.json({ error: "invalid", field: "body" }, 400);
  }
  const now = Date.now();
  const parsed = parseFeedback(body, now);
  if (!parsed.ok) return c.json({ error: "invalid", field: parsed.field }, 400);

  const country = (c.req.raw.cf?.country as string | undefined) ?? null;
  const row: StoredFeedback = {
    ...parsed.feedback,
    id: parsed.feedback.id ?? crypto.randomUUID(),
    receivedAt: new Date(now).toISOString(),
    country: country && /^[A-Z]{2}$/.test(country) ? country : null,
  };
  // Not saved means already here: the app is trying again after an answer
  // that was lost on the way. It has been saved and mailed (or not) once;
  // it is answered the same again, and not mailed twice.
  if (await saveFeedback(c.env.DB, row)) {
    c.executionCtx.waitUntil(mailFeedback(c.env, row));
  }
  return c.json({ id: row.id, receivedAt: row.receivedAt }, 201);
});

// A phone's usage counts for one finished day (src/telemetry.ts says what
// they are). The app sends a day until it hears a yes, and drops one it is
// told is invalid: so 400 is only for a report that will never be right.
app.post("/api/telemetry", async (c) => {
  if (
    !c.req.header("content-type")?.toLowerCase().startsWith("application/json")
  ) {
    return c.json({ error: "unsupported_media_type" }, 415);
  }
  const text = await bodyUpTo(c.req.raw, MAX_TELEMETRY_BYTES);
  if (text === null) return c.json({ error: "too_large" }, 413);
  let body: unknown;
  try {
    body = JSON.parse(text);
  } catch {
    return c.json({ error: "invalid", field: "body" }, 400);
  }
  const now = Date.now();
  const parsed = parseTelemetry(body, now);
  if (!parsed.ok) return c.json({ error: "invalid", field: parsed.field }, 400);

  const country = (c.req.raw.cf?.country as string | undefined) ?? null;
  await saveTelemetry(c.env.DB, {
    ...parsed.telemetry,
    receivedAt: new Date(now).toISOString(),
    country: country && /^[A-Z]{2}$/.test(country) ? country : null,
  });
  return c.json({ day: parsed.telemetry.day }, 201);
});

// An unknown API path answers in JSON, like the rest of the API.
app.all("/api/*", (c) => c.json({ error: "not_found" }, 404));

// Anything else is a page that doesn't exist: the static site answers with
// web/404.html and a 404 status (`not_found_handling` in wrangler.jsonc).
app.all("*", (c) => c.env.ASSETS.fetch(c.req.raw));

export default app;
