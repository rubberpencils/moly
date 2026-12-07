// The oldest version of the app still allowed, as GET /api/min-version
// answers it. The app reads the answer with Storage.minVersionFrom and
// compares it with its own version (Storage.tooOld).

/** Up to four numbers with dots between: "2.9.0". No suffix, no "v". */
const VERSION = /^\d{1,6}(\.\d{1,6}){0,3}$/;

/** `configured` (the MIN_VERSION setting) if it is a plain version, else null. */
export function minVersion(configured: unknown): string | null {
  if (typeof configured !== "string") return null;
  const version = configured.trim();
  return VERSION.test(version) ? version : null;
}
