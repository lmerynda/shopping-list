// Scan a list from a photo: the whiteboard fixture (tests/fixtures/whiteboard-list.jpg) is picked through the system
// photo picker, read on the device by ML Kit, reviewed and added; then, signed in, the same photo goes through better
// scan (the server reads it with Claude). Build first, start the local stack, then:
//   ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/scan.mjs
// Without an ANTHROPIC_API_KEY, run the server against the stub Claude API (scripts/stub-claude.mjs, which says how);
// its answer is canned, so the better-scan score then proves the wiring, not the model.
import assert from 'node:assert/strict';
import path from 'node:path';
import {adb, clearText, control, installApp, screenText, launch, tapInPicker, nodes, pkg, shot, sleep, tap, typeText, waitFor, waitForControl} from './device.mjs';

const step = label => console.log(`- ${label}`);
const fixture = path.join(import.meta.dirname, '..', '..', 'tests', 'fixtures', 'whiteboard-list.jpg');
const expected = [
  ['rodzynki', 1], ['MĄKA', 1], ['OLEJ', 1], ['JAJKA', 2], ['MASŁO', 1], ['CUKIER', 1], ['CYTRYNY', 1], ['POMIDORY', 1], ['CEBULA', 1],
];

/** The review screen's rows as [name, quantity], scrolling down until the "Add a line" row shows. */
export async function reviewRows() {
  const rows = new Map();
  for (let page = 0; page < 6; page++) {
    const ns = nodes();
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

export function compare(rows) {
  const right = expected.filter(([name, quantity]) => rows.some(([n, q]) => n === name && q === quantity)).length;
  const extra = rows.filter(([n, q]) => !expected.some(([name, quantity]) => n === name && q === quantity));
  console.log(`  read ${rows.length} rows, ${right}/9 right${extra.length ? `, not on the board as read: ${JSON.stringify(extra)}` : ''}`);
  return {right, extra};
}

if (import.meta.main) {
  step('fresh install, the whiteboard photo in the gallery');
  installApp();
  adb('shell', 'pm', 'clear', pkg);
  adb('shell', 'rm', '-f', '/sdcard/Pictures/whiteboard-list.jpg');
  adb('push', fixture.replaceAll('\\', '/'), '/sdcard/Pictures/whiteboard-list.jpg');
  adb('shell', 'am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE', '-d', 'file:///sdcard/Pictures/whiteboard-list.jpg');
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
  shot('scan-01-review-phone');
  const rows = await reviewRows();
  console.log('  ' + JSON.stringify(rows));
  compare(rows); // how well the model read the handwriting: reported, not asserted (it is the model's, not the app's)
  // The app's part: one row per line, the note gone, the count read as a quantity.
  assert.equal(rows.length, 9, 'one row per written line, no note-only rows');
  assert.ok(rows.some(([n, q]) => n === 'OLEJ' && q === 1), 'OLEJ without its (!)');
  assert.ok(rows.some(([n, q]) => n === 'JAJKA' && q === 2), 'JAJKA 2x read as two');
  assert.ok(rows.every(([n]) => !n.includes('(') && !n.includes('!')), 'no notes left in names');

  step('fix a misread name in the review, one more JAJKA, then add them all');
  const misread = rows.findIndex(([n]) => n !== 'rodzynki' && /^ro/.test(n));
  if (misread >= 0) {
    adb('shell', 'input', 'swipe', '540', '900', '540', '1700', '300');
    await sleep(600);
    await clearText(`scan_name_${misread}`);
    await typeText(`scan_name_${misread}`, 'rodzynki');
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); // the keyboard
    await sleep(500);
  }
  const eggs = rows.findIndex(([n]) => n === 'JAJKA');
  tap(`scan_more_${eggs}`);
  await waitFor('JAJKA at 3', ns => control(`scan_qty_${eggs}`, ns)?.text === '3');
  tap(`scan_less_${eggs}`);
  await waitFor('JAJKA back at 2', ns => control(`scan_qty_${eggs}`, ns)?.text === '2');
  assert.ok(screenText().includes('Add 9 items'), 'the button counts nine');
  tap('scan_add');
  await waitFor('back on the list', ns => !!control('add_item_field', ns), 15000);
  await waitFor('nine to buy', ns => control('subtitle', ns)?.text?.startsWith('9 to buy'));
  adb('shell', 'input', 'swipe', '540', '1500', '540', '700', '300');
  await sleep(600);
  assert.ok(control('item_JAJKA x2'), 'JAJKA carries its quantity on the list');
  if (misread >= 0) assert.ok(control('item_rodzynki') || (adb('shell', 'input', 'swipe', '540', '700', '540', '1500', '300'), await sleep(600), control('item_rodzynki')), 'the fixed name was added');
  shot('scan-02-list-after-phone-scan');

  step('better scan needs an account: sign in with the dev build test sign-in on the local stack');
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

  step('scan the same photo, then better scan it');
  await scanNewestPhoto();
  await waitFor('better scan offered', ns => !!control('scan_better', ns));
  shot('scan-03-better-scan-offered');
  tap('scan_better');
  await waitFor('the better scan', ns => control('subtitle', ns)?.text === 'Read by Claude', 150000);
  await waitFor('the card gone', ns => !control('scan_better_card', ns));
  shot('scan-04-review-claude');
  const better = await reviewRows();
  console.log('  ' + JSON.stringify(better));
  compare(better);
  assert.ok(better.some(([n, q]) => n === 'OLEJ' && q === 1), 'OLEJ without its (!)');
  assert.ok(better.some(([n, q]) => n === 'JAJKA' && q === 2), 'JAJKA as two');
  assert.ok(better.every(([n]) => !n.includes('(') && !n.includes('!')), 'no notes left in names');
  adb('shell', 'input', 'swipe', '540', '900', '540', '1700', '300');
  tap('scan_add');
  await waitFor('back on the list', ns => !!control('add_item_field', ns), 15000);
  await waitFor('nine to buy', ns => /^9 to buy/.test(control('subtitle', ns)?.text ?? ''));
  shot('scan-05-list-after-better-scan');
  console.log('scan e2e passed');
}
