-- Usage counts from the app (POST /api/telemetry): one row for each phone
-- for each day it was used, sent on a later day. Counts and switches only:
-- never which apps, never anything on screen. A second report for the
-- same phone and day replaces the first (a retry whose answer was lost).
CREATE TABLE telemetry_daily (
  sender_id             TEXT NOT NULL,   -- the random id the app made up once (feedback.sender_id is the same one)
  day                   TEXT NOT NULL,   -- the day the numbers are about, by the phone's calendar: 2026-12-06
  received_at           TEXT NOT NULL,   -- UTC, ISO 8601: when the report came, a day or more later
  install_day           TEXT,            -- the day the app was installed, by the phone's calendar
  app_version           TEXT,
  app_build             INTEGER,
  android_sdk           INTEGER,
  device_maker          TEXT,
  device_model          TEXT,
  install_source        TEXT CHECK (install_source IN ('play', 'other')),
  country               TEXT,            -- two letters, from Cloudflare
  -- How the app is set up, as it was when the report was sent. 0 or 1.
  accessibility         INTEGER,
  battery_exempt        INTEGER,
  usage_access          INTEGER,
  notifications         INTEGER,
  limited_apps          INTEGER,         -- how many apps have a limit
  shorts_block          INTEGER,
  reels_block           INTEGER,
  strict                TEXT CHECK (strict IN ('off', 'plug', 'cooldown')),
  strict_pass           INTEGER,
  -- What happened that day.
  app_opens             INTEGER NOT NULL DEFAULT 0,
  walls                 INTEGER NOT NULL DEFAULT 0,   -- times a limit's wall came up
  feed_walls            INTEGER NOT NULL DEFAULT 0,   -- times a Shorts or Reels wall came up
  passes_used           INTEGER NOT NULL DEFAULT 0,
  strict_started        INTEGER NOT NULL DEFAULT 0,
  strict_ended_plug     INTEGER NOT NULL DEFAULT 0,
  strict_ended_cooldown INTEGER NOT NULL DEFAULT 0,
  strict_ended_code     INTEGER NOT NULL DEFAULT 0,   -- by a code from support
  strict_ended_other    INTEGER NOT NULL DEFAULT 0,   -- safe mode, adb
  PRIMARY KEY (sender_id, day)
);
-- "Who was active on this day": the question asked most.
CREATE INDEX telemetry_daily_day ON telemetry_daily (day);
