// The scan trial, step one: do the unread spots show the lines the phone missed? Free, and nothing leaves this PC.
// Each list is three files in a folder outside the repo, all under one name:
//   07.txt   what the list says, typed by its writer before seeing a reading: a line per item, "jajka 2x" for two
//   07.jpg   the photo
//   07.json  what the phone read and the rows its review opened with
//
//   npx tsx scripts/scan-trial.ts collect <folder> 07 [--dev]   copies photo and reading of the phone's last scan (adb)
//   npx tsx scripts/scan-trial.ts score <folder>                prints the table and what it leads to
//
// The app keeps only the last scan, so collect after every one. A photo picked from the phone's gallery stays there:
// collect then copies the reading and says so. Step two, Claude's paid reads, isn't built: it is only needed when the
// spots show under 90% of the missed lines on 20 lists.
import { execFileSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { foldForMatch, spellItemName } from "../src/lib/itemSpelling";

export type WrittenLine = { name: string; quantity: number };
/** A row of the phone's review, as the app records it (`rowsJson` in ScanReadingFile.kt). */
export type PhoneRow = WrittenLine | { unread: true };
export type Outcome = "right" | "wrong" | "lost";
export type ScoredLine = WrittenLine & { outcome: Outcome; spotShown: boolean; phone: WrittenLine | null };
export type Score = { lines: ScoredLine[]; missed: number; shown: number; falseSpots: number; invented: number };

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
  };
}

/** What the total leads to, as decided on 2026-12-21. */
export function verdict(lists: number, missed: number, shown: number): string {
  if (lists < LISTS_WANTED) return `${lists} of ${LISTS_WANTED} lists: too early to decide.`;
  if (missed < ENOUGH_MISSED) return `The phone missed fewer than ${ENOUGH_MISSED} lines in all: Claude stays switched off.`;
  if (shown >= ENOUGH_SHOWN * missed) return "The spots show 90% of the missed lines or more: Claude stays switched off.";
  return "The spots show under 90% of the missed lines: step two, Claude's paid reads, is worth its cost.";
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
    out.push(`  missed ${score.missed} of ${score.lines.length}, spots show ${score.shown}, false spots ${score.falseSpots}, invented items ${score.invented}`);
  }
  const sum = (pick: (score: Score) => number) => lists.reduce((total, { score }) => total + pick(score), 0);
  const missed = sum((score) => score.missed);
  const shown = sum((score) => score.shown);
  const share = missed ? ` (${Math.round((100 * shown) / missed)}%)` : "";
  out.push(`\nTotal: ${lists.length} ${lists.length === 1 ? "list" : "lists"}, ${sum((score) => score.lines.length)} lines, missed ${missed}, spots show ${shown}${share}, false spots ${sum((score) => score.falseSpots)}, invented items ${sum((score) => score.invented)}`);
  out.push(verdict(lists.length, missed, shown));
  return out.join("\n");
}

function scoreFolder(folder: string): string {
  const names = readdirSync(folder).filter((file) => file.endsWith(".json")).map((file) => file.slice(0, -5))
    .sort((a, b) => a.localeCompare(b, "en", { numeric: true }));
  if (names.length === 0) throw new Error(`No readings in ${folder}: collect some first`);
  return report(names.map((list) => {
    const text = path.join(folder, `${list}.txt`);
    if (!existsSync(text)) throw new Error(`${list}.json has no ${list}.txt saying what the list says`);
    const written = parseWritten(readFileSync(text, "utf8"));
    if (written.length === 0) throw new Error(`${list}.txt is empty`);
    const { rows } = JSON.parse(readFileSync(path.join(folder, `${list}.json`), "utf8")) as { rows?: PhoneRow[] };
    if (!rows) throw new Error(`${list}.json has no rows: it was read by an app from before the unread spots`);
    return { list, score: scoreList(written, rows) };
  }));
}

function collect(folder: string, list: string, app: string): string {
  const file = (extension: string) => path.join(folder, `${list}.${extension}`);
  if (!existsSync(file("txt"))) throw new Error(`First type what the list says into ${file("txt")}, a line per item, before looking at the reading`);
  if (existsSync(file("json"))) throw new Error(`${file("json")} is there already: pick another name`);
  const adb = process.env.ADB ?? "adb";
  const scans = `/sdcard/Android/data/${app}/files/scans`;
  const files = execFileSync(adb, ["shell", `ls ${scans}`], { encoding: "utf8" }).split(/\s+/).filter(Boolean);
  const reading = files.find((name) => name.endsWith(".json"));
  if (!reading) throw new Error(`${app} has no reading: scan the list first`);
  const pull = (name: string) => execFileSync(adb, ["exec-out", `cat ${scans}/${name}`], { maxBuffer: 64 * 1024 * 1024 });
  const json = pull(reading);
  const twin = readdirSync(folder).find((name) => name.endsWith(".json") && readFileSync(path.join(folder, name)).equals(json));
  if (twin) throw new Error(`The phone's last scan is ${twin} already: scan this list first`);
  const photo = files.find((name) => name === reading.replace(/\.json$/, ".jpg"));
  if (photo) writeFileSync(file("jpg"), pull(photo));
  writeFileSync(file("json"), json);
  return photo ? `Copied ${file("jpg")} and ${file("json")}`
    : `Copied ${file("json")}. The photo was picked from the phone's gallery and stays there: save it as ${file("jpg")} too.`;
}

function main(args: string[]): string {
  const [command, folder, list] = args.filter((arg) => !arg.startsWith("--"));
  if (!folder || !(command === "score" || (command === "collect" && list))) {
    throw new Error("Usage: npx tsx scripts/scan-trial.ts collect <folder> <name> [--dev] | score <folder>");
  }
  const inRepo = path.relative(fileURLToPath(new URL("..", import.meta.url)), path.resolve(folder));
  if (!inRepo.startsWith("..") && !path.isAbsolute(inRepo)) throw new Error("Keep the lists outside the repo: they are people's own photos");
  if (command === "score") return scoreFolder(folder);
  mkdirSync(folder, { recursive: true });
  return collect(folder, list, args.includes("--dev") ? "com.lmerynda.shoppinglist.dev" : "com.lmerynda.shoppinglist");
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    console.log(main(process.argv.slice(2)));
  } catch (error) {
    console.error(error instanceof Error ? error.message : error);
    process.exitCode = 1;
  }
}
