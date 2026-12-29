// The home page's rolling-window demo: a morning with a limit of 10 minutes
// in any 2 hours. The slider moves the time; the window moves with it, and
// minutes used come back as they slide out of its far end.
// Times are minutes since midnight. Tested in server/test/unit/rolling-window.test.ts.

export const LIMIT = 10;
export const WINDOW = 120;
export const DAY = { start: 7 * 60 + 30, end: 14 * 60 + 30 };
/** When the app was on screen: [from, to]. */
export const USES = [
  [8 * 60, 8 * 60 + 6],
  [8 * 60 + 40, 8 * 60 + 44],
  [10 * 60 + 10, 10 * 60 + 16],
  [12 * 60 + 30, 12 * 60 + 35],
];

/** Minutes used in the window that ends at `now`. */
export function usedAt(now, uses = USES) {
  return uses.reduce((sum, [from, to]) => {
    const overlap = Math.min(to, now) - Math.max(from, now - WINDOW);
    return sum + Math.max(0, overlap);
  }, 0);
}

/** Whole minutes left at `now`, and how long until some are, if none. */
export function stateAt(now, uses = USES) {
  const left = Math.max(0, LIMIT - Math.ceil(usedAt(now, uses) - 1e-9));
  if (left > 0) return { left, blocked: false, backIn: 0 };
  let backIn = 1;
  while (LIMIT - Math.ceil(usedAt(now + backIn, uses) - 1e-9) <= 0) backIn++;
  return { left, blocked: true, backIn };
}

/** 525 -> "8:45 AM". */
export function clock(minutes) {
  const hour = Math.floor(minutes / 60);
  const minute = String(Math.floor(minutes % 60)).padStart(2, "0");
  return `${hour % 12 || 12}:${minute} ${hour < 12 ? "AM" : "PM"}`;
}

const minutesText = (n) => `${n} ${n === 1 ? "minute" : "minutes"}`;

function start(root) {
  const find = (name) => root.querySelector(`[data-demo="${name}"]`);
  const slider = find("time");
  const play = find("play");
  const track = find("track");
  const percent = (minutes) =>
    `${((minutes - DAY.start) / (DAY.end - DAY.start)) * 100}%`;
  const width = (minutes) => `${(minutes / (DAY.end - DAY.start)) * 100}%`;

  const bars = USES.map(([from, to]) => {
    const bar = document.createElement("i");
    bar.className = "demo__use";
    bar.style.left = percent(from);
    bar.style.width = width(to - from);
    track.append(bar);
    return { bar, from, to };
  });

  let now = 9 * 60;
  function draw() {
    const { left, blocked, backIn } = stateAt(now);
    // The window can start before the strip does.
    const from = Math.max(DAY.start, now - WINDOW);
    find("window").style.left = percent(from);
    find("window").style.width = width(now - from);
    for (const { bar, from: began, to } of bars) {
      bar.style.width = width(Math.max(0, Math.min(to, now) - began));
      bar.classList.toggle("demo__use--old", to <= now - WINDOW);
    }
    root.classList.toggle("demo--blocked", blocked);
    find("clock").textContent = clock(now);
    find("left").textContent = left;
    find("unit").textContent = left === 1 ? "minute left" : "minutes left";
    find("status").textContent = blocked
      ? `Blocked. Back in ${minutesText(backIn)}.`
      : "Open. Use them when you like.";
    slider.value = String(Math.floor(now));
    slider.setAttribute(
      "aria-valuetext",
      `${clock(now)}, ${minutesText(left)} left${blocked ? ", blocked" : ""}`,
    );
  }

  let playing = false;
  let visible = false;
  let last = 0;
  function frame(at) {
    if (!playing || !visible) return;
    // 22 minutes a second: the strip takes about 20 seconds.
    now += (Math.min(at - last, 100) / 1000) * 22;
    last = at;
    if (now > DAY.end) now = DAY.start;
    draw();
    requestAnimationFrame(frame);
  }
  function run() {
    last = performance.now();
    requestAnimationFrame(frame);
  }
  function setPlaying(on) {
    playing = on;
    play.textContent = on ? "Pause" : "Play";
    if (on && visible) run();
  }

  slider.min = String(DAY.start);
  slider.max = String(DAY.end);
  slider.addEventListener("input", () => {
    setPlaying(false);
    now = Number(slider.value);
    draw();
  });
  play.addEventListener("click", () => setPlaying(!playing));
  new IntersectionObserver(([entry]) => {
    const was = visible;
    visible = entry.isIntersecting;
    if (visible && !was && playing) run();
  }).observe(root);

  root.hidden = false;
  draw();
  setPlaying(!matchMedia("(prefers-reduced-motion: reduce)").matches);
}

if (typeof document !== "undefined") {
  const root = document.getElementById("demo");
  if (root) start(root);
}
