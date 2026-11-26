// Regenerates android/app/src/test/resources/name-fixture.json from the TypeScript in src/lib/categories.ts,
// so the Kotlin port is tested against what the PWA and server really do.
// Run from the repo root: npx tsx android/tools/gen-name-fixture.mjs
import {writeFileSync} from 'node:fs';
import path from 'node:path';
import {inferDefaultCategory, normalizeItemName} from '../../src/lib/categories.ts';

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
const out = path.join(import.meta.dirname, '..', 'app', 'src', 'test', 'resources', 'name-fixture.json');
writeFileSync(out, JSON.stringify(cases, null, 2) + '\n');
console.log(`wrote ${cases.length} cases to ${out}`);
