// Scan a list from a photo: a marker-on-whiteboard photo (tests/fixtures/marker-board.jpg: heading, "2x" far to the
// right of its item, uneven capitals) is picked through the system photo picker, read on the device by ML Kit, checked
// against the grocery dictionary, reviewed and added; then, signed in, the neater tests/fixtures/whiteboard-list.jpg,
// checked against the items now in the shopper's own dictionary. Better scan (Claude on the server) is off in the app
// (BuildConfig.BETTER_SCAN), so the review screen offers it neither signed out nor signed in. Build first, start the
// local stack, then:
//   ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/scan.mjs
import assert from 'node:assert/strict';
import path from 'node:path';
import {adb, control, installApp, screenText, launch, tapInPicker, nodes, pkg, shot, sleep, tap, typeText, waitFor, waitForControl} from './device.mjs';

const step = label => console.log(`- ${label}`);
const fixtures = path.join(import.meta.dirname, '..', '..', 'tests', 'fixtures');
const expected = [
  ['rodzynki', 1], ['MĄKA', 1], ['OLEJ', 1], ['JAJKA', 2], ['MASŁO', 1], ['CUKIER', 1], ['CYTRYNY', 1], ['POMIDORY', 1], ['CEBULA', 1],
];

/** The review screen's rows as [name, quantity], scrolling down until the "Add a line" row shows. */
export async function reviewRows(onPage = () => {}) {
  const rows = new Map();
  for (let page = 0; page < 6; page++) {
    const ns = nodes();
    onPage(ns);
    for (const node of ns.filter(n => /:id\/scan_name_\d+$|^scan_name_\d+$/.test(n.id))) {
      const index = node.id.match(/(\d+)$/)[1];
      rows.set(Number(index), [node.text, Number(control(`scan_qty_${index}`, ns)?.text ?? NaN)]);
    }
    if (control('scan_add_line', ns)) break;
    adb('shell', 'input', 'swipe', '540', '1700', '540', '900', '300');
    await sleep(600);
  }
  return [...rows.entries()].sort((a, b) => a[0] - b[0]).map(([, row]) => row);
}

/**
 * Pushes a fixture photo into the emulator's gallery as the newest, under a name of its own: the picker can offer a
 * gallery entry left from an earlier run's copy of the same name, which no longer opens.
 */
function putInGallery(name) {
  const target = `/sdcard/Pictures/scan-e2e-${Date.now()}-${name}`;
  adb('push', path.join(fixtures, name).replaceAll('\\', '/'), target);
  adb('shell', 'touch', target); // push keeps the PC's file time, and the picker sorts by it
  adb('shell', 'am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE', '-d', `file://${target}`);
}

/** The review rows, plus the indexes marked as corrected ("Read as …") and as unsure ("?"). */
async function reviewChecks() {
  const snapped = new Set();
  const unsure = new Set();
  const rows = await reviewRows(ns => {
    for (const n of ns) {
      const m = n.id.match(/scan_(snapped|unsure)_(\d+)$/);
      if (m) (m[1] === 'snapped' ? snapped : unsure).add(Number(m[2]));
    }
  });
  return {rows, snapped: [...snapped], unsure: [...unsure]};
}

/** Opens the scan menu, picks the newest photo in the system picker and waits for the review (or a failure). */
export async function scanNewestPhoto() {
  tap('scan');
  await waitForControl('scan_pick');
  tap('scan_pick');
  const isPhoto = n => n.desc.startsWith('Photo taken');
  const photo = (await waitFor('the photo picker', ns => ns.some(isPhoto), 15000)).find(isPhoto);
  tapInPicker(photo.bounds);
  await waitFor('the review screen', ns => !!control('scan_add', ns) || !!control('scan_failed', ns), 120000);
  assert.equal(control('scan_failed'), undefined, 'the photo was read');
}

async function home() {
  for (let i = 0; i < 6; i++) {
    const ns = nodes();
    if (control('title', ns)?.text === 'Groceries') return;
    if (control('back', ns)) tap('back', ns);
    else adb('shell', 'input', 'keyevent', 'KEYCODE_BACK');
    await sleep(500);
  }
  await waitFor('home', ns => control('title', ns)?.text === 'Groceries');
}

if (import.meta.main) {
  step('fresh install, the marker-board photo in the gallery');
  installApp();
  adb('shell', 'pm', 'clear', pkg);
  adb('shell', 'rm', '-f', '/sdcard/Pictures/whiteboard-list.jpg', '/sdcard/Pictures/marker-board.jpg', '/sdcard/Pictures/scan-e2e-*');
  putInGallery('marker-board.jpg');
  launch();

  step('a list to scan into');
  await waitForControl('new_list');
  tap('new_list');
  await waitForControl('list_name');
  await typeText('list_name', 'Zakupy');
  tap('create_list');
  await waitForControl('scan', 10000);

  step('scan the photo on the device (ML Kit)');
  await scanNewestPhoto();
  await waitFor('the subtitle', ns => control('subtitle', ns)?.text === 'Read on this phone');
  assert.equal(control('scan_better_card'), undefined, 'no better scan offered, signed out');
  shot('scan-01-review-phone');
  const {rows, snapped, unsure} = await reviewChecks();
  console.log('  ' + JSON.stringify(rows));
  // ML Kit misreads this handwriting (rodeynki, WAKA, wASŁO...); the dictionary check snaps each to the word, in the
  // board's case, and "2X" written far right still counts. The heading is gone; BATERIE AA, which the dictionary
  // lacks, stays as read and is marked for checking.
  assert.deepEqual(rows.slice(0, 9), expected, 'the board as written');
  assert.equal(rows.length, 10, 'and one more row');
  assert.ok(snapped.length >= 3, `misreadings corrected and shown as such: ${JSON.stringify(snapped)}`);
  assert.deepEqual(unsure, [9], 'only the last row is marked unsure');
  shot('scan-01b-review-unsure'); // scrolled to the end by reviewChecks

  step('one more JAJKA and back, then add them all');
  adb('shell', 'input', 'swipe', '540', '900', '540', '1700', '300');
  await sleep(600);
  const eggs = rows.findIndex(([n]) => n === 'JAJKA');
  tap(`scan_more_${eggs}`);
  await waitFor('JAJKA at 3', ns => control(`scan_qty_${eggs}`, ns)?.text === '3');
  tap(`scan_less_${eggs}`);
  await waitFor('JAJKA back at 2', ns => control(`scan_qty_${eggs}`, ns)?.text === '2');
  assert.ok(screenText().includes('Add 10 items'), 'the button counts ten');
  tap('scan_add');
  await waitFor('back on the list', ns => !!control('add_item_field', ns), 15000);
  await waitFor('ten to buy', ns => control('subtitle', ns)?.text?.startsWith('10 to buy'));
  adb('shell', 'input', 'swipe', '540', '1500', '540', '700', '300');
  await sleep(600);
  assert.ok(control('item_JAJKA x2'), 'JAJKA carries its quantity on the list');
  assert.ok(control('item_rodzynki') || (adb('shell', 'input', 'swipe', '540', '700', '540', '1500', '300'), await sleep(600), control('item_rodzynki')), 'rodzynki, corrected, on the list');
  shot('scan-02-list-after-phone-scan');

  step('signed in on the local stack (dev build test sign-in), the review still offers no better scan');
  const health = await fetch('http://127.0.0.1:4000/health').then(r => r.json()).catch(() => null);
  assert.ok(health?.ok, 'start the local server first (see the top of this file)');
  adb('reverse', 'tcp:4000', 'tcp:4000');
  await home();
  tap('settings');
  await waitForControl('sign_in');
  tap('sign_in');
  await typeText('display_name', 'Scanner');
  await typeText('email', `scan${Date.now()}@example.com`);
  adb('shell', 'input', 'keyevent', 'KEYCODE_ENTER');
  await waitFor('signed in', ns => ['Groceries', 'Zakupy'].includes(control('title', ns)?.text), 15000);
  await home();
  tap('new_list');
  await waitForControl('list_name');
  await typeText('list_name', 'Druga');
  tap('create_list');
  // With other lists there, a new list isn't opened by itself.
  await waitForControl('list_row_Druga');
  tap('list_row_Druga');
  await waitForControl('scan', 10000);
  putInGallery('whiteboard-list.jpg');
  await scanNewestPhoto();
  await waitFor('the subtitle', ns => control('subtitle', ns)?.text === 'Read on this phone');
  // Scrolls the whole review, so a better-scan card anywhere on it would have shown. The names snap to the shopper's
  // own items, spelled as they were added.
  const second = await reviewChecks();
  console.log('  ' + JSON.stringify(second.rows));
  assert.deepEqual(second.rows, expected, 'the neater board, as the same nine items');
  assert.deepEqual(second.unsure, [], 'nothing left unsure');
  for (let i = 0; i < 3; i++) {
    adb('shell', 'input', 'swipe', '540', '900', '540', '1700', '300'); // back to the top, where the card sat
    await sleep(400);
  }
  await waitForControl('scan_photo');
  assert.equal(control('scan_better_card'), undefined, 'no better scan offered, signed in');
  assert.equal(control('scan_better'), undefined, 'no better scan button, signed in');
  assert.ok(!/Claude|Better scan/i.test(screenText()), 'no mention of Claude or better scan');
  shot('scan-03-review-signed-in');
  tap('scan_add');
  await waitFor('back on the list', ns => !!control('add_item_field', ns), 15000);
  await waitFor('nine to buy', ns => /^9 to buy/.test(control('subtitle', ns)?.text ?? ''));
  shot('scan-04-list-signed-in');
  console.log('scan e2e passed');
}
