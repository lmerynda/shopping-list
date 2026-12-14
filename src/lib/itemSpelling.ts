import { normalizeItemName } from "./categories.js";

/**
 * Words a shopping list is made of, Polish and English, as a shopper writes them (singular and the usual plural).
 * The source of the dictionary: the Android app's copy (GROCERY_WORDS in domain/ScanVocabulary.kt) is checked against
 * this list by android/tools/gen-name-fixture.mjs and ItemSpellingFixtureTest.
 */
export const GROCERY_WORDS: readonly string[] = `
    jabłko jabłka gruszka gruszki banan banany pomarańcza pomarańcze mandarynki cytryna cytryny limonka limonki
    grejpfrut winogrona truskawki maliny borówki jagody wiśnie czereśnie śliwki brzoskwinie morele arbuz melon
    ananas kiwi awokado mango granat rodzynki daktyle figi orzechy migdały
    ziemniaki ziemniak marchew marchewka pietruszka seler por cebula cebule czosnek pomidor pomidory ogórek ogórki
    papryka sałata kapusta kalafior brokuł brokuły szpinak rzodkiewka rzodkiewki burak buraki dynia cukinia bakłażan
    fasola fasolka groszek kukurydza pieczarki grzyby koperek szczypiorek natka rukola kiełki
    mleko masło śmietana śmietanka jogurt jogurty kefir maślanka ser serek twaróg mozzarella parmezan feta jajka jajko
    chleb bułki bułka bagietka rogaliki tortilla drożdże
    mąka cukier sól pieprz olej oliwa ocet ryż makaron kasza płatki owsianka musli kakao kawa herbata miód dżem
    ketchup musztarda majonez sos przyprawy cynamon wanilia proszek soda żelatyna budyń kisiel czekolada ciastka
    herbatniki chipsy paluszki orzeszki
    mięso mięsa kurczak filet indyk wołowina wieprzowina schab boczek kiełbasa parówki szynka salami pasztet mielone
    ryba łosoś tuńczyk dorsz śledź krewetki
    woda sok soki napój piwo wino cola lemoniada
    lody mrożonki pizza pierogi
    papier ręczniki chusteczki mydło szampon pasta szczoteczka proszek płyn gąbki worki folia baterie
    apple apples banana bananas orange oranges lemon lemons lime grapes strawberries blueberries raspberries avocado
    avocados pear pears peach mango pineapple melon watermelon raisins nuts almonds
    potato potatoes carrot carrots onion onions garlic tomato tomatoes cucumber pepper peppers lettuce cabbage
    broccoli spinach mushrooms beans peas corn celery
    milk butter cream yogurt cheese eggs egg bread rolls bagels flour sugar salt oil rice pasta oats cereal coffee
    tea honey jam ketchup mustard mayonnaise chocolate cookies chips
    chicken beef pork ham bacon sausage sausages fish salmon tuna shrimp
    water juice beer wine soda
    soap shampoo toothpaste detergent tissues sponges batteries
`.trim().split(/\s+/);

// The Kotlin port works on UTF-16 code units with Java's character classes; these mirror them exactly.
const LETTER_OR_DIGIT = /[\p{L}\p{Nd}]/u;
const UPPERCASE = /\p{Uppercase}/u;
const LETTER = /\p{L}/u;
/** Java's `\S+` (Kotlin `Regex("""\S+""")`): only ASCII whitespace separates words, not NBSP or ideographic spaces. */
const WORD = /[^ \t\n\x0B\f\r]+/g;
/** Kotlin's `Char.isWhitespace` (what `String.trim()` drops): Unicode space separators and the ASCII controls. */
const KOTLIN_WHITESPACE = /[\p{Zs}\p{Zl}\p{Zp}\t\n\x0B\f\r\x1C-\x1F]/u;

/** A swap in a three-letter word changes two of its three letters: too much to call a typo. */
const TYPO_MIN_LENGTH = 4;

/** Lowercase, Polish letters as plain Latin (ą→a, ł→l, ż→z), letters and digits only: how two spellings compare. */
export function foldForMatch(text: string): string {
  const decomposed = text.toLowerCase().replaceAll("ł", "l").normalize("NFD");
  let out = "";
  for (let i = 0; i < decomposed.length; i++) {
    const unit = decomposed[i];
    if (LETTER_OR_DIGIT.test(unit)) out += unit;
  }
  return out;
}

/**
 * A name as suggestions compare it: `normalizeItemName` (trimmed, lowercase, one space per run) with Polish letters as
 * plain Latin (ą→a, ł→l, ó→o) and every other combining accent dropped. Unlike `foldForMatch` it keeps spaces,
 * punctuation and digits, so a query is still a prefix of the whole name and nothing looser. The Android port is
 * `foldForSuggestion` in domain/Suggestions.kt, checked against this by ItemSpellingFixtureTest.
 */
export function foldForSuggestion(name: string): string {
  return normalizeItemName(name).replaceAll("ł", "l").normalize("NFD").replace(/\p{M}/gu, "");
}

/**
 * Whether a suggestion fits what was typed: its folded name starts with the folded query ("mak", "mą" → "Mąka"), or
 * with the folded query in the spelling it would be saved in ("cukeir" → "Cukier"), so a typo the save corrects finds
 * the item it will become.
 */
export function suggestionMatches(query: string, name: string): boolean {
  const folded = foldForSuggestion(name);
  return folded.startsWith(foldForSuggestion(query)) || folded.startsWith(foldForSuggestion(spellItemName(query)));
}

function upperShare(text: string): number {
  let letters = 0;
  let upper = 0;
  for (let i = 0; i < text.length; i++) {
    const unit = text[i];
    if (!LETTER.test(unit)) continue;
    letters++;
    if (UPPERCASE.test(unit)) upper++;
  }
  return letters === 0 ? 0 : upper / letters;
}

function kotlinTrim(text: string): string {
  let start = 0;
  let end = text.length;
  while (start < end && KOTLIN_WHITESPACE.test(text[start])) start++;
  while (end > start && KOTLIN_WHITESPACE.test(text[end - 1])) end--;
  return text.slice(start, end);
}

/** `word` in the case `read` was written in: capitals ("CUKIER"), a capital first ("Cukier"), or lowercase. */
export function inCaseOf(read: string, word: string): string {
  if (upperShare(read) >= 0.5) return word.toUpperCase();
  const first = kotlinTrim(read)[0];
  if (first !== undefined && UPPERCASE.test(first)) {
    const lower = word.toLowerCase();
    return lower.length ? lower[0].toUpperCase() + lower.slice(1) : lower;
  }
  return word.toLowerCase();
}

/**
 * The spelling an item name is kept in: each word that is a GROCERY_WORDS word written without its Polish letters
 * ("Maka" → "Mąka", "MASLO" → "MASŁO", "maslanka" → "maślanka") or with two neighbouring letters swapped ("Cukeir" →
 * "Cukier") takes the dictionary word's spelling, in the case it was written in. Everything else stays as written.
 *
 * The bar for a typo is one swap of neighbouring letters in a word of four letters or more, and nothing looser. A swap
 * rarely makes another real word, while one changed, lost or added letter is how Polish inflects: "kasze", "ryby",
 * "serki", "Seler" are words of their own. A word that is itself in the dictionary is never changed, so two distinct
 * dictionary words never merge ("Ser" and "Seler"); a name near no dictionary word is kept as written; and when a swap
 * fits two dictionary words neither is taken.
 */
export class ItemSpelling {
  /** Folded word → its spelling, or null when two dictionary words fold alike with different letters. */
  private readonly byFold = new Map<string, string | null>();

  constructor(words: readonly string[] = GROCERY_WORDS) {
    const spellings = new Map<string, Set<string>>();
    for (const word of words) {
      const key = foldForMatch(word);
      if (!spellings.has(key)) spellings.set(key, new Set());
      spellings.get(key)!.add(word.toLowerCase());
    }
    for (const [key, set] of spellings) this.byFold.set(key, set.size === 1 ? [...set][0] : null);
  }

  spell(name: string): string {
    return name.replace(WORD, (word) => this.spellWord(word));
  }

  private spellWord(word: string): string {
    const folded = foldForMatch(word);
    if (folded.length !== word.length) return word; // digits, hyphens or apostrophes: not a plain word
    if (this.byFold.has(folded)) {
      const known = this.byFold.get(folded);
      if (known == null) return word;
      return known === word.toLowerCase() ? word : inCaseOf(word, known);
    }
    if (folded.length < TYPO_MIN_LENGTH) return word;
    const fixes = new Set<string>();
    for (let at = 1; at < folded.length; at++) {
      if (folded[at] === folded[at - 1]) continue;
      const swapped = folded.slice(0, at - 1) + folded[at] + folded[at - 1] + folded.slice(at + 1);
      const fix = this.byFold.get(swapped);
      if (fix != null) fixes.add(fix);
    }
    return fixes.size === 1 ? inCaseOf(word, [...fixes][0]) : word;
  }
}

const DEFAULT_SPELLING = new ItemSpelling();

/** `name` in the dictionary's spelling where it is plainly a dictionary word mistyped; see ItemSpelling. */
export function spellItemName(name: string): string {
  return DEFAULT_SPELLING.spell(name);
}

export type DictionaryEntry = { name: string; normalizedName: string; useCount: number; lastUsedAt: string };

/**
 * The item dictionary with every name in its spellItemName spelling, one entry per normalized name: entries that now
 * share a name merge, keeping the higher use count and the latest use (ISO strings, compared as text), under the
 * spelling of an entry already spelled so, or else of the most recently used one. Entries already spelled so come
 * back unchanged, so running it again changes nothing. Groups keep the order their first entry had.
 */
export function respellDictionary(entries: readonly DictionaryEntry[]): DictionaryEntry[] {
  const groups = new Map<string, DictionaryEntry[]>();
  for (const entry of entries) {
    const key = normalizeItemName(spellItemName(entry.name));
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key)!.push(entry);
  }
  return [...groups].map(([key, group]) => {
    const spelled = group.find((entry) => entry.normalizedName === key && spellItemName(entry.name) === entry.name);
    const latest = group.reduce((best, entry) => (entry.lastUsedAt > best.lastUsedAt ? entry : best));
    return {
      name: spelled?.name ?? spellItemName(latest.name),
      normalizedName: key,
      useCount: Math.max(...group.map((entry) => entry.useCount)),
      lastUsedAt: latest.lastUsedAt,
    };
  });
}
