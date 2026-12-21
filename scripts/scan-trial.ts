// What the phone gets wrong when it reads a written list, from the scans it keeps (the last 100 added to a list, each
// with its photo, the reading and the review as the shopper left it: `saveScanHistory` in ScanHistory.kt). Free, and
// nothing leaves this PC.
//
//   npx tsx scripts/scan-trial.ts collect <folder> [--dev]   copies the scans <folder> doesn't have yet (adb)
//   npx tsx scripts/scan-trial.ts score <folder>             every line, the totals, and the corrections by frequency
//
// What a list says is taken from the shopper's corrections, so a missed line they didn't notice isn't counted. For a
// stricter score, put what the list says beside a scan as scan-….txt, a line per item ("jajka 2x"), typed before
// looking at the reading: it then counts instead. The .json is also a fixture for ScanReadingsTest as it is.
//
// The totals decide on Claude's paid reads (step two of the trial, not built): only when the unread spots show under
// 90% of the missed lines on 20 lists.
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { foldForMatch, spellItemName } from "../src/lib/itemSpelling";

export type WrittenLine = { name: string; quantity: number };
/** A row the review opened with, as the app records it (`rowsJson` in ScanReadingFile.kt); "read" is the raw word. */
export type PhoneRow = (WrittenLine & { read?: string }) | { unread: true };
/** An entry of the review as it was added (`reviewJson` in ScanScreen.kt); "row" is the phone's row it came from. */
export type ReviewEntry = (WrittenLine & { row?: number }) | { row: number; unfilled: true };
export type Outcome = "right" | "wrong" | "lost";
export type ScoredLine = WrittenLine & { outcome: Outcome; spotShown: boolean; phone: (WrittenLine & { read?: string }) | null };
export type Score = {
  lines: ScoredLine[];
  missed: number;
  shown: number;
  falseSpots: number;
  /** Items the phone read that aren't on the list, or that the shopper removed. */
  invented: number;
  /** Spots left as they were: a missed line or an empty place, nobody said. */
  unanswered: number;
};

const LISTS_WANTED = 20;
const ENOUGH_MISSED = 10;
const ENOUGH_SHOWN = 0.9;

/** "jajka 2x", "jajka x2" and "2x jajka" are two; blank lines don't count. */
export function parseWritten(text: string): WrittenLine[] {
  return text.replace(/^\uFEFF/, "").split(/\r?\n/).map((line) => line.trim()).filter(Boolean).map((line) => {
    const match = /^(.*\S)\s+(?:(\d+)\s*[x×]|[x×]\s*(\d+))$/i.exec(line);
    if (match) return { name: match[1], quantity: Number(match[2] ?? match[3]) };
    const first = /^(\d+)\s*[x×]\s+(.*)$/i.exec(line);
    return first ? { name: first[2], quantity: Number(first[1]) } : { name: line, quantity: 1 };
  });
}

const fold = (name: string) => foldForMatch(spellItemName(name));

/** Share of letters two names have in common, in order: 1 for the same name. */
function likeness(a: string, b: string): number {
  let row = new Array<number>(b.length + 1).fill(0);
  for (const letter of a) {
    const next = [0];
    for (let j = 1; j <= b.length; j++) next[j] = letter === b[j - 1] ? row[j - 1] + 1 : Math.max(row[j], next[j - 1]);
    row = next;
  }
  return a.length + b.length === 0 ? 0 : (2 * row[b.length]) / (a.length + b.length);
}

/**
 * Lays the phone's rows along the written lines, both top to bottom, in the cheapest way: a line is right (same name
 * and quantity, Polish letters and case aside), wrong (a row stands where it is, but says something else) or lost. A
 * spot shows every line lost where it stands; a spot with none is false, an item without a line is invented.
 */
export function scoreList(written: WrittenLine[], rows: PhoneRow[]): Score {
  type Step = { cost: number; from: [number, number]; kind: "start" | "match" | "lost" | "shown" | "spot" | "invented" };
  // best[i][j]: i written lines and j rows behind. A spot row is passed first, then takes lost lines ("shown").
  const best: Step[][] = [];
  for (let i = 0; i <= written.length; i++) {
    best[i] = [];
    for (let j = 0; j <= rows.length; j++) {
      const options: Step[] = i + j === 0 ? [{ cost: 0, from: [0, 0], kind: "start" }] : [];
      const row = j > 0 ? rows[j - 1] : null;
      const spot = row !== null && "unread" in row;
      if (row) options.push({ cost: best[i][j - 1].cost + (spot ? 0.3 : 1), from: [i, j - 1], kind: spot ? "spot" : "invented" });
      if (i > 0) options.push({ cost: best[i - 1][j].cost + (spot ? 0.5 : 1), from: [i - 1, j], kind: spot ? "shown" : "lost" });
      if (i > 0 && row && !("unread" in row)) {
        const alike = likeness(fold(written[i - 1].name), fold(row.name));
        // A name with nothing in common still beats a line lost here and an item invented here.
        const cost = alike === 1 ? (row.quantity === written[i - 1].quantity ? 0 : 0.1) : 1.9 - alike;
        options.push({ cost: best[i - 1][j - 1].cost + cost, from: [i - 1, j - 1], kind: "match" });
      }
      best[i][j] = options.reduce((a, b) => (b.cost < a.cost ? b : a));
    }
  }
  const lines: ScoredLine[] = [];
  const spotsUsed = new Set<number>();
  let invented = 0;
  for (let [i, j] = [written.length, rows.length]; i + j > 0; [i, j] = best[i][j].from) {
    const { kind } = best[i][j];
    if (kind === "invented") invented++;
    if (kind === "shown") spotsUsed.add(j);
    if (kind === "shown" || kind === "lost") lines.unshift({ ...written[i - 1], outcome: "lost", spotShown: kind === "shown", phone: null });
    if (kind === "match") {
      const phone = rows[j - 1] as WrittenLine;
      const right = fold(phone.name) === fold(written[i - 1].name) && phone.quantity === written[i - 1].quantity;
      lines.unshift({ ...written[i - 1], outcome: right ? "right" : "wrong", spotShown: false, phone });
    }
  }
  const spots = rows.filter((row) => "unread" in row).length;
  return {
    lines,
    missed: lines.filter((line) => line.outcome !== "right").length,
    shown: lines.filter((line) => line.spotShown).length,
    falseSpots: spots - spotsUsed.size,
    invented,
    unanswered: 0,
  };
}

/** What the total leads to, as decided on 2026-12-21. */
export function verdict(lists: number, missed: number, shown: number): string {
  if (lists < LISTS_WANTED) return `${lists} of ${LISTS_WANTED} lists: too early to decide.`;
  if (missed < ENOUGH_MISSED) return `The phone missed fewer than ${ENOUGH_MISSED} lines in all: Claude stays switched off.`;
  if (shown >= ENOUGH_SHOWN * missed) return "The spots show 90% of the missed lines or more: Claude stays switched off.";
  return "The spots show under 90% of the missed lines: step two, Claude's paid reads, is worth its cost.";
}

/**
 * The same from the shopper's corrections: an item says which row it came from, so nothing has to be laid along. One
 * from an unread spot was lost and shown, one from no row lost without a sign, and a row nothing came from was removed.
 */
export function scoreReview(rows: PhoneRow[], review: ReviewEntry[]): Score {
  const lines: ScoredLine[] = [];
  let unanswered = 0;
  for (const entry of review) {
    if ("unfilled" in entry) {
      unanswered++;
      continue;
    }
    const { name, quantity } = entry;
    const row = entry.row === undefined ? null : rows[entry.row];
    if (!row || "unread" in row) {
      lines.push({ name, quantity, outcome: "lost", spotShown: row !== null, phone: null });
    } else {
      const right = fold(row.name) === fold(name) && row.quantity === quantity;
      lines.push({ name, quantity, outcome: right ? "right" : "wrong", spotShown: false, phone: row });
    }
  }
  const kept = new Set(review.map((entry) => entry.row));
  const removed = rows.filter((_, index) => !kept.has(index));
  return {
    lines,
    missed: lines.filter((line) => line.outcome !== "right").length,
    shown: lines.filter((line) => line.spotShown).length,
    falseSpots: removed.filter((row) => "unread" in row).length,
    invented: removed.filter((row) => !("unread" in row)).length,
    unanswered,
  };
}

/** What to improve, most frequent first: each misreading as "what the phone saw → what it says", each lost item. */
export function corrections(scores: Score[]): string[] {
  const counts = new Map<string, number>();
  for (const line of scores.flatMap((score) => score.lines)) {
    if (line.outcome === "right") continue;
    const said = show({ name: line.name.toLowerCase(), quantity: line.quantity });
    const what = line.phone ? `${show({ name: line.phone.read ?? line.phone.name, quantity: line.phone.quantity })} → ${said}` : `nothing → ${said}`;
    counts.set(what, (counts.get(what) ?? 0) + 1);
  }
  return [...counts].sort((a, b) => b[1] - a[1]).map(([what, count]) => `${String(count).padStart(3)}  ${what}`);
}

const show = ({ name, quantity }: WrittenLine) => (quantity > 1 ? `${name} ${quantity}x` : name);

export function report(lists: Array<{ list: string; score: Score }>): string {
  const out: string[] = [];
  for (const { list, score } of lists) {
    out.push(`\n${list}`);
    for (const line of score.lines) {
      const phone = line.outcome === "wrong" ? `wrong: ${show(line.phone!)}` : line.outcome;
      out.push(`  ${show(line).padEnd(24)} ${phone.padEnd(28)} ${line.outcome === "right" ? "" : line.spotShown ? "spot" : "no spot"}`.trimEnd());
    }
    out.push(`  missed ${score.missed} of ${score.lines.length}, spots show ${score.shown}, false spots ${score.falseSpots}, not on the list ${score.invented}, spots unanswered ${score.unanswered}`);
  }
  const sum = (pick: (score: Score) => number) => lists.reduce((total, { score }) => total + pick(score), 0);
  const missed = sum((score) => score.missed);
  const shown = sum((score) => score.shown);
  const share = missed ? ` (${Math.round((100 * shown) / missed)}%)` : "";
  out.push(`\nTotal: ${lists.length} ${lists.length === 1 ? "list" : "lists"}, ${sum((score) => score.lines.length)} lines, missed ${missed}, spots show ${shown}${share}, false spots ${sum((score) => score.falseSpots)}, not on the list ${sum((score) => score.invented)}, spots unanswered ${sum((score) => score.unanswered)}`);
  out.push(verdict(lists.length, missed, shown));
  const wrong = corrections(lists.map(({ score }) => score));
  if (wrong.length > 0) out.push("\nWhat the phone got wrong:", ...wrong);
  return out.join("\n");
}

function scoreFolder(folder: string): string {
  const names = readdirSync(folder).filter((file) => file.endsWith(".json")).map((file) => file.slice(0, -5))
    .sort((a, b) => a.localeCompare(b, "en", { numeric: true }));
  if (names.length === 0) throw new Error(`No readings in ${folder}: collect some first`);
  const lists = names.map((list) => {
    const { rows, review } = JSON.parse(readFileSync(path.join(folder, `${list}.json`), "utf8")) as { rows?: PhoneRow[]; review?: ReviewEntry[] };
    if (!rows) throw new Error(`${list}.json has no rows: it isn't a scan the app kept`);
    const text = path.join(folder, `${list}.txt`);
    if (existsSync(text)) {
      const written = parseWritten(readFileSync(text, "utf8"));
      if (written.length === 0) throw new Error(`${list}.txt is empty`);
      return { list, typed: true, score: scoreList(written, rows) };
    }
    if (!review) throw new Error(`${list}.json has no review and there is no ${list}.txt saying what the list says`);
    return { list, typed: false, score: scoreReview(rows, review) };
  });
  const corrected = lists.filter(({ typed }) => !typed).length;
  const note = corrected ? `\n\n${corrected} of ${lists.length} judged by the shopper's corrections: a missed line they didn't notice isn't counted.` : "";
  return report(lists) + note;
}

function collect(folder: string, app: string): string {
  const adb = process.env.ADB ?? "adb";
  const history = `/sdcard/Android/data/${app}/files/scan-history`;
  const files = execFileSync(adb, ["shell", `ls ${history} 2>/dev/null || true`], { encoding: "utf8" }).split(/\s+/).filter(Boolean);
  const scans = files.filter((name) => /^scan-\d+\.json$/.test(name));
  if (scans.length === 0) throw new Error(`${app} has kept no scans yet: scan a list and add its items first`);
  const fresh = scans.filter((name) => !existsSync(path.join(folder, name)));
  const pull = (name: string) => execFileSync(adb, ["exec-out", `cat ${history}/${name}`], { maxBuffer: 64 * 1024 * 1024 });
  for (const reading of fresh) {
    const photo = reading.replace(/\.json$/, ".jpg");
    // The reading last: what is there is complete, and a run cut short is picked up by the next.
    const json = pull(reading);
    JSON.parse(json.toString("utf8"));
    writeFileSync(path.join(folder, photo), pull(photo));
    writeFileSync(path.join(folder, reading), json);
  }
  return `${fresh.length} new, ${scans.length - fresh.length} already in ${folder}`;
}

function main(args: string[]): string {
  const [command, folder] = args.filter((arg) => !arg.startsWith("--"));
  if (!folder || !(command === "score" || command === "collect")) {
    throw new Error("Usage: npx tsx scripts/scan-trial.ts collect <folder> [--dev] | score <folder>");
  }
  const inRepo = path.relative(fileURLToPath(new URL("..", import.meta.url)), path.resolve(folder));
  if (!inRepo.startsWith("..") && !path.isAbsolute(inRepo)) throw new Error("Keep the lists outside the repo: they are people's own photos");
  if (command === "score") return scoreFolder(folder);
  mkdirSync(folder, { recursive: true });
  return collect(folder, args.includes("--dev") ? "com.lmerynda.shoppinglist.dev" : "com.lmerynda.shoppinglist");
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    console.log(main(process.argv.slice(2)));
  } catch (error) {
    console.error(error instanceof Error ? error.message : error);
    process.exitCode = 1;
  }
}
