// Regenerates the fixtures the Kotlin port is tested against, from the TypeScript the PWA and server really run:
//  * android/app/src/test/resources/name-fixture.json from src/lib/categories.ts (normalized name, category);
//  * android/app/src/test/resources/spelling-fixture.json from src/lib/itemSpelling.ts (the dictionary's words, the
//    spelling of every case below, a dictionary respelled and merged, and how suggestions fold and match a query).
// Run from the repo root: npx tsx android/tools/gen-name-fixture.mjs
import {writeFileSync} from 'node:fs';
import path from 'node:path';
import {inferDefaultCategory, normalizeItemName} from '../../src/lib/categories.ts';
import {foldForMatch, foldForSuggestion, GROCERY_WORDS, respellDictionary, spellItemName, suggestionMatches} from '../../src/lib/itemSpelling.ts';

const resources = path.join(import.meta.dirname, '..', 'app', 'src', 'test', 'resources');

const names = [
  '', ' ', '   ', '\t\n', 'Milk', '  MILK  ', 'milk', 'Whole   milk', 'whole\tmilk\n2%', 'Jabłka', 'Ąmilk', 'ąmilk',
  'Mleko', 'Żółć', 'ŁOSOŚ', 'Crème fraîche', 'İstanbul tea', 'ß', 'Straße', '牛乳', 'Bananas', 'banana bread',
  'Bread crumbs', 'bread', 'Ice cream', 'ice-cream', 'Frozen pizza', 'Pizza', 'Toilet paper', 'Trash bags', 'trash bag',
  'Paper towels', 'Toothpaste', 'Vitamin D', 'Peanut butter', 'Butterfly', 'Eggs', 'egg', 'Teabags', 'tea', 'Olive oil',
  'Salmon fillet', 'Chicken_breast', 'chicken2', 'Apple juice', 'Grapes', 'grape', 'Potatoes', 'potato', 'Detergent',
  'Medicine', 'Bandages', 'Apples', 'Tomatoes', 'Vitamins', 'Eggshell paint', 'Onions', 'Sausages', 'Croissant', 'Muffin', 'Bagel', 'Bun', 'Rice', 'Coffee', 'Garlic', 'Spinach',
  ' Milk ', 'milk and　eggs', '﻿soap', 'x'.repeat(121),
];

const cases = names.map((name) => ({name, normalized: normalizeItemName(name), category: inferDefaultCategory(name)}));
writeFileSync(path.join(resources, 'name-fixture.json'), JSON.stringify(cases, null, 2) + '\n');
console.log(`wrote ${cases.length} name cases`);

// Hand-picked spellings: the rule's examples and its edges (case, spacing, punctuation, digits, Unicode spaces,
// non-ASCII, astral characters, inflected Polish words that must stay).
const spellingNames = [
  ...names,
  'Maka', 'MAKA', 'maka', 'mAKA', 'MaKa', 'mAka', 'MASLO', 'maslanka', 'Sol', 'SOL', 'sol', 'ZELATYNA', 'Smietana',
  'Cukeir', 'CUKEIR', 'cukeir', 'MLEOK', 'Pomidroy', 'Maslo', 'Malso', 'Mąka', 'mLEKO', 'CUKIER', 'Masło', 'Ser', 'Seler',
  'kasza', 'kawa', 'pasta', 'kasze', 'ryby', 'serki', 'Mleczko', 'Kawior', 'Cebulka', 'jabłek', 'ogórka', 'Banany', 'Sre',
  'BATERIE AA', 'Pampers 4', '2x', 'Mąka, cukier', 'MASLO  ROSLINNE', 'Maka tortowa', 'ser żółty', 'Maka\u00a0tortowa',
  'Maka\u3000tortowa', 'Maka\ttortowa\nCukeir', ' Maka ', '\u00a0Maka', 'Maka\u200b', 'ma\u0328ka', 'Maka-tortowa', "Maka'",
  'Maka2', 'Mąąka', 'Mkaa', 'aMka', 'Zelatyna', 'zelatyna', 'Zólty', 'Lososs', 'Losos', 'LOSOS', 'losos', 'Sledz',
  'Tunczyk', 'Drozdze', 'DROZDZE', 'Dzem', 'Miod', 'Ryz', 'Ryż', 'RYZ', 'Budyn', 'Mieso', 'Miesa', 'Kawał miesa', 'KAWAL MIESA', 'Wolowina', 'Platki', 'Plyn',
  'Gabki', 'Reczniki', 'Napoj', 'Mrozonki', 'Wisnie', 'Sliwki', 'Ogorek', 'Brokul', 'Salata', 'Kielki', 'Baklazan',
  'Proszek', 'Ketchup', 'Mango', 'Melon', 'Milk', 'Mlik', 'Imlk', 'Suagr', 'Sguar', 'Butetr', 'Chesee', 'Tomatoe',
  'İstanbul', 'Maka 𝐀', '𝐀Maka', 'MAKA mąka Maka', 'Maka   Cukeir   Sol', 'ǅaka', 'Ǆ', 'Ⓜaka',
];
const variants = new Set();
for (const word of new Set(GROCERY_WORDS)) {
  const folded = foldForMatch(word);
  variants.add(folded);
  variants.add(folded.toUpperCase());
  variants.add(folded[0].toUpperCase() + folded.slice(1));
  for (let at = 1; at < folded.length; at++) {
    variants.add(folded.slice(0, at - 1) + folded[at] + folded[at - 1] + folded.slice(at + 1));
  }
}
const spelled = [...new Set([...spellingNames, ...variants])].map((name) => [name, spellItemName(name)]);

const dictionaryInput = [
  {name: 'Maka', normalizedName: 'maka', useCount: 3, lastUsedAt: '2026-12-01T10:00:00.000Z'},
  {name: 'Mąka', normalizedName: 'mąka', useCount: 1, lastUsedAt: '2026-11-01T10:00:00.000Z'},
  {name: 'Cukeir', normalizedName: 'cukeir', useCount: 2, lastUsedAt: '2026-12-10T10:00:00.000Z'},
  {name: 'MASLO', normalizedName: 'maslo', useCount: 1, lastUsedAt: '2026-10-01T10:00:00.000Z'},
  {name: 'Masło', normalizedName: 'masło', useCount: 4, lastUsedAt: '2026-12-11T10:00:00.000Z'},
  {name: 'Seler', normalizedName: 'seler', useCount: 5, lastUsedAt: '2026-12-12T10:00:00.000Z'},
  {name: 'Ser', normalizedName: 'ser', useCount: 6, lastUsedAt: '2026-12-12T11:00:00.000Z'},
  {name: 'SOL', normalizedName: 'sol', useCount: 2, lastUsedAt: '2026-12-05T10:00:00.000Z'},
  {name: 'sol', normalizedName: 'sol ', useCount: 7, lastUsedAt: '2026-12-05T10:00:00.000Z'},
  {name: 'Cukeir', normalizedName: 'cukeir', useCount: 9, lastUsedAt: '2026-12-10T10:00:00.000Z'},
  {name: 'Zólty ser', normalizedName: 'zólty ser', useCount: 0, lastUsedAt: '2026-01-01T00:00:00.000Z'},
];
// Suggestion prefix matching: every name above folded, and each query below against names it must and must not find.
const suggestionFolds = [...new Set([...spellingNames, ...GROCERY_WORDS, ...GROCERY_WORDS.map((word) => word.toUpperCase())])]
  .map((name) => [name, foldForSuggestion(name)]);
const suggestionQueries = [
  "", " ", "mak", "MAK", "mą", "MĄ", "mąka", "maka", "ma k", "sol", "sól", "SÓL", "maslo", "masło", "MASLO", "masl", "łos",
  "losos", "zol", "żół", "zolty s", "zółty ser", "jabl", "jabłk", "ser", "sel", "a", "ą", "ka", "akm", "mąkaa", "x",
  "ı", "i", "istanbul", "cukeir", "CUKEIR", "cuke", "malso", "kawal miesa", "miesa", "kawa", "cre", "crème", "creme f", "ma\u0328", "\u0328", "2", "pampers 4", "牛", "𝐀",
];
const suggestionNames = ["Mąka", "Mąka tortowa", "Makaron", "Sól", "Solanka", "Masło", "Masło roślinne", "Maślanka", "Łosoś",
  "Żółty ser", "Jabłka", "Ser", "Seler", "Crème fraîche", "İstanbul tea", "Pampers 4", "牛乳", "𝐀Maka", "Milk", "Kasza", "Cukier", "Kawał mięsa", "Mięsa", "Kawa"];
const suggestionMatchCases = suggestionQueries.flatMap((query) =>
  suggestionNames.map((name) => [query, name, suggestionMatches(query, name)]));
const spelling = {
  words: GROCERY_WORDS,
  spelled,
  dictionary: {input: dictionaryInput, output: respellDictionary(dictionaryInput)},
  suggestionFolds,
  suggestionMatches: suggestionMatchCases,
};
// One spelling pair, and one suggestion match, per line keeps the file diffable.
const json = JSON.stringify(spelling, null, 1)
  .replace(/\[\n\s+("(?:[^"\\]|\\.)*"),\n\s+("(?:[^"\\]|\\.)*")\n\s+\]/g, '[$1, $2]')
  .replace(/\[\n\s+("(?:[^"\\]|\\.)*"),\n\s+("(?:[^"\\]|\\.)*"),\n\s+(true|false)\n\s+\]/g, '[$1, $2, $3]');
writeFileSync(path.join(resources, 'spelling-fixture.json'), json + '\n');
console.log(`wrote ${spelled.length} spelling cases, ${suggestionFolds.length} suggestion folds, ${suggestionMatchCases.length} suggestion matches`);
