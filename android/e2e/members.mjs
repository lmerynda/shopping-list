// e2e: the device user as a member of someone else's list, sign-in and settings error paths, and input boundaries.
// Needs the LOCAL stack (never Railway): npm run db:up && npm run dev:server, then build the app and run
//   ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/members.mjs
// The partner account is driven through the REST API, as the PWA would.
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {randomUUID} from 'node:crypto';
import {mkdtempSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import path from 'node:path';
import {DatabaseSync} from 'node:sqlite';
import {
  adb, enterCode, installApp, adbPath, clearText, control, controls, dropApiTunnel, launch, nodes, pkg, record, screenText, shot, sleep, tap, typeText, waitFor,
  waitForControl, waitForGone,
} from './device.mjs';

const API = 'http://127.0.0.1:4000';
const step = label => console.log(`- ${label}`);
const textOf = (id, ns = nodes()) => control(id, ns)?.text ?? '';
const texts = ns => ns.map(n => n.text).filter(Boolean);
const itemOrder = ns => ns.filter(n => /^item_/.test(n.id)).map(n => n.id.slice('item_'.length));

async function call(path, {token, method = 'GET', body} = {}) {
  const response = await fetch(API + path, {
    method,
    headers: {'Content-Type': 'application/json', ...(token ? {Authorization: `Bearer ${token}`} : {})},
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  if (!response.ok) throw new Error(`${method} ${path} -> ${response.status} ${text}`);
  return text ? JSON.parse(text) : undefined;
}

async function serverEventually(label, check, ms = 20000) {
  const end = Date.now() + ms;
  let last;
  while (Date.now() < end) {
    try { return await check(); } catch (error) { last = error; }
    await sleep(400);
  }
  throw new Error(`server never showed ${label}: ${last?.message}`);
}

/**
 * Runs a query on a copy of the app's Room database (debug builds allow run-as). A retail phone has no sqlite3 binary
 * (the e2e failed on one, 2026-11-26), so the files are copied off and queried here.
 */
function queryAppDb(sql) {
  const dir = mkdtempSync(path.join(tmpdir(), 'shopping-db-'));
  try {
    const files = adb('shell', 'run-as', pkg, 'ls', 'databases').split(/\s+/).filter(f => /^shopping\.db(-wal|-shm)?$/.test(f));
    for (const file of files) {
      const bytes = execFileSync(adbPath, ['exec-out', 'run-as', pkg, 'cat', `databases/${file}`], {maxBuffer: 64 * 1024 * 1024});
      writeFileSync(path.join(dir, file), bytes);
    }
    const db = new DatabaseSync(path.join(dir, 'shopping.db'));
    try {
      return db.prepare(sql).all();
    } finally {
      db.close();
    }
  } finally {
    rmSync(dir, {recursive: true, force: true});
  }
}

/** Lists and items the app still has to push. */
const dirtyRows = () => queryAppDb("SELECT 'list' AS kind, name FROM lists WHERE dirty = 1 UNION ALL SELECT 'item', name FROM items WHERE dirty = 1")
  .map(row => `${row.kind}|${row.name}`);

async function openList(name) {
  await waitForControl(`list_row_${name}`);
  tap(`list_row_${name}`);
  await waitFor(`list ${name}`, ns => textOf('title', ns) === name && !!control('add_item_field', ns));
}

async function goHome() {
  tap('back');
  await waitFor('home', ns => textOf('title', ns) === 'Groceries');
}

const health = await call('/health').catch(() => null);
assert.ok(health?.ok, `start the local server first (npm run dev:server); ${API}/health did not answer`);

const tag = Date.now();
const meEmail = `me${tag}@example.com`;
const partnerEmail = `partner${tag}@example.com`;
const partner = await call('/api/test/login', {method: 'POST', body: {email: partnerEmail, displayName: 'Partner'}});

step('fresh install, online');
adb('reverse', 'tcp:4000', 'tcp:4000');
installApp();
adb('shell', 'pm', 'clear', pkg);
launch();
await waitForControl('new_list');

step('new-list dialog: blank and 81-character names are refused, 80 is accepted');
tap('new_list');
await waitForControl('list_name');
await typeText('list_name', '   ');
assert.equal(control('create_list').enabled, false, 'blank name');
await clearText('list_name');
await typeText('list_name', 'L'.repeat(81));
assert.equal(control('create_list').enabled, false, '81 characters');
await clearText('list_name');
await typeText('list_name', 'L'.repeat(80));
assert.equal(control('create_list').enabled, true, '80 characters');
tap('cancel');
await waitForGone('list_name');
assert.ok(screenText().includes('No lists yet'), 'cancel creates nothing');

step('sign-in errors: an implausible email, then a wrong code, then change email');
tap('settings');
await waitForControl('sign_in');
assert.equal(textOf('account_name'), 'Not signed in');
tap('sign_in');
await typeText('display_name', 'Me');
await typeText('email', 'not-an-email');
assert.equal(control('send_code').enabled, false, 'send_code waits for a plausible email');
await clearText('email');
await typeText('email', meEmail);
tap('send_code');
let ns = await waitFor('the development code', n => /Development code: \w+/.test(textOf('dev_code', n)));
const code = textOf('dev_code', ns).replace('Development code: ', '');
assert.ok(texts(ns).includes('Enter the code sent to') && texts(ns).includes(meEmail), 'says where the code went');
await typeText('code', 'ZZZ');
assert.equal(control('verify').enabled, false, 'an incomplete code is not sent');
await enterCode('ZZZ'); // the 6th character submits
ns = await waitForControl('sign_in_error');
assert.equal(textOf('sign_in_error', ns), "That code didn't work. Check it and try again.");
shot('members-01-wrong-code');
tap('resend_code');
ns = await waitFor('a new code by resend', n => textOf('dev_code', n) !== `Development code: ${code}` && /Development code: \w+/.test(textOf('dev_code', n)));
assert.equal(textOf('code', ns), '', 'a resent code starts with an empty field');
assert.equal(control('sign_in_error', ns), undefined, 'and clears the error');
tap('change_email');
await waitFor('back on the email step', n => textOf('email', n) === meEmail && !!control('send_code', n));
tap('send_code');
ns = await waitFor('a fresh code', n => /Development code: \w+/.test(textOf('dev_code', n)));
assert.equal(textOf('code', ns), '', 'the wrong code from the first request is gone');
assert.equal(control('sign_in_error', ns), undefined, 'and so is its error');
shot('members-01b-fresh-code-empty');
await enterCode(textOf('dev_code', ns).replace('Development code: ', ''));
// A new account gets the server's starter list "Groceries"; being the only list, it opens by itself.
await waitFor('the starter list', n => textOf('title', n) === 'Groceries' && !!control('add_item_field', n), 15000);
await goHome();
assert.notEqual(code, '', 'a code was shown');
const me = await call('/api/test/login', {method: 'POST', body: {email: meEmail}});

step('settings: account name, share email validation, duplicates and mixed case, removal');
tap('settings');
ns = await waitForControl('share_email');
assert.equal(textOf('account_name', ns), 'Me');
// A malformed address isn't added; tapping Add says why (quietly while typing, before that).
const refusesAddress = async address => {
  await typeText('share_email', address);
  assert.ok(!screenText().includes('Enter a full email address'), 'no error while typing');
  tap('add_share_email');
  adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); // the keyboard covers the message under the field
  await waitFor(`the hint for ${address}`, n => screenText(n).includes('Enter a full email address, like ana@example.com'));
  assert.equal(control(`remove_${address}`), undefined, `${address} was not added`);
  await clearText('share_email');
};
await refusesAddress('nope@');
// The server's rule: a one-letter top-level domain is refused here too, so it never stalls sync.
await refusesAddress('ana@example.c');
await typeText('share_email', partnerEmail);
tap('add_share_email');
await waitForControl(`remove_${partnerEmail}`);
await typeText('share_email', partnerEmail.toUpperCase());
// The same address in another case is already there: the field says so and nothing is added.
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); // the keyboard covers the message under the field
await waitFor('already added', n => screenText(n).includes('Already added'));
assert.equal(control('add_share_email').enabled, false, 'a duplicate cannot be added');
await clearText('share_email');
await typeText('share_email', `extra${tag}@example.com`);
tap('add_share_email');
await waitForControl(`remove_extra${tag}@example.com`);
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); // closes the keyboard only, so every row is on screen
ns = await waitFor('both share rows', n => n.filter(x => /^remove_.+@/.test(x.id)).length >= 2);
assert.equal(controls(`remove_${partnerEmail}`, ns).length, 1, 'one row for the partner, whatever the case');
assert.equal(ns.filter(n => /^remove_.+@/.test(n.id)).length, 2, 'two share rows');
tap(`remove_extra${tag}@example.com`);
await waitForGone(`remove_extra${tag}@example.com`);
await waitForControl(`remove_${partnerEmail}`);
shot('members-02-share-settings');
await serverEventually('one default share', async () => {
  assert.deepEqual((await call('/api/share-settings', {token: me.token})).emails, [partnerEmail]);
});
tap('back');
await waitForControl('new_list');

step("the partner's shared list appears live on home, with non-ASCII names from the server");
const stopRecording = record('members-live-sync');
await call('/api/share-settings', {token: partner.token, method: 'PUT', body: {emails: [meEmail]}});
const listId = randomUUID();
const started = Date.now();
await call('/api/lists', {token: partner.token, method: 'POST', body: {id: listId, name: 'Partner list'}});
const names = ['Jabłka', 'Żółty ser', 'Crème fraîche', 'Item 2', 'Item 10', 'Item 1'];
for (const name of names) {
  await call(`/api/lists/${listId}/items`, {token: partner.token, method: 'POST', body: {id: randomUUID(), name}});
}
ns = await waitFor('Partner list with 6 items', n => textOf('list_detail_Partner list', n) === '6 to buy · Shared by Partner', 8000);
console.log(`  on home ${Date.now() - started} ms after the partner created it`);
await openList('Partner list');
ns = await waitFor('six items', n => itemOrder(n).length === 6);
assert.equal(textOf('subtitle', ns), '6 to buy · Shared by Partner');
console.log(`  order: ${itemOrder(ns).join(', ')}`);
assert.deepEqual([...itemOrder(ns)].sort(), [...names].sort(), 'every name arrives intact');
// Within a category the order is creation time, not text: "Item 10" stays between "Item 2" and "Item 1".
assert.deepEqual(itemOrder(ns).filter(name => name.startsWith('Item ')), ['Item 2', 'Item 10', 'Item 1']);
shot('members-03-partner-list');

step('a member has no list menu: deleting is the only list action, and only the owner may');
assert.equal(control('menu', ns), undefined, 'no menu for a member');

step('the member checks off Jabłka; the partner sees it completed');
tap('bought_Jabłka');
await waitForGone('item_Jabłka');
await serverEventually('Jabłka completed', async () => {
  const state = await call(`/api/lists/${listId}`, {token: partner.token});
  assert.deepEqual(state.completedItems.map(item => item.name), ['Jabłka']);
});

step("the partner checks off Item 10 and re-adds Jabłka; both show up live");
let state = await call(`/api/lists/${listId}`, {token: partner.token});
const item10 = state.activeItems.find(item => item.name === 'Item 10');
const jablka = state.completedItems.find(item => item.name === 'Jabłka');
await call(`/api/items/${item10.id}`, {token: partner.token, method: 'PATCH', body: {status: 'completed'}});
await call(`/api/items/${jablka.id}`, {token: partner.token, method: 'PATCH', body: {status: 'active'}});
ns = await waitFor('Item 10 checked and Jabłka back', n => !control('item_Item 10', n) && !!control('item_Jabłka', n), 5000);
tap('checked_toggle');
await waitForControl('checked_Item 10');
shot('members-04-live-both-ways');
await stopRecording();

step('item boundaries: blank and 121 characters are refused, 120 is added and synced in full');
await typeText('add_item_field', '   ');
assert.equal(control('add_item_submit').enabled, false, 'blank item');
await clearText('add_item_field');
const long = 'X'.repeat(119);
await typeText('add_item_field', long + 'YZ');
assert.equal(control('add_item_submit').enabled, false, '121 characters');
await clearText('add_item_field');
await typeText('add_item_field', long + 'Y');
tap('add_item_submit');
await waitFor('composer cleared', n => textOf('add_item_field', n) === '');
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); // closes the keyboard, which covers the new row
await waitForControl(`item_${long}Y`);
await serverEventually('the 120-character item', async () => {
  const s = await call(`/api/lists/${listId}`, {token: partner.token});
  assert.ok(s.activeItems.some(item => item.name === long + 'Y'));
});

step("the partner deletes their list; it leaves the member's screen");
await call(`/api/lists/${listId}`, {token: partner.token, method: 'DELETE'});
await waitFor('home without Partner list', n => textOf('title', n) === 'Groceries' && !control('list_row_Partner list', n), 8000);
// And says why the open list closed.
await waitFor('the deleted-by-owner message', n => screenText(n).includes('“Partner list” was deleted by its owner'), 6000);
shot('members-05-partner-deleted');

step('once synced, nothing is left unsynced on the device');
console.log(`  dirty right after the delete: ${JSON.stringify(dirtyRows())}`);
await serverEventually('no dirty rows', async () => assert.deepEqual(dirtyRows(), []), 10000);

step('sign out with an unsynced offline edit asks first: cancel keeps it, confirm clears the device and the dictionary');
dropApiTunnel();
await openList('Groceries');
await typeText('add_item_field', 'Offline only');
tap('add_item_submit');
await waitFor('composer cleared', n => textOf('add_item_field', n) === '');
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); // keyboard
await waitForControl('item_Offline only');
assert.ok(queryAppDb('SELECT displayName FROM item_history').some(row => row.displayName === 'Offline only'), 'added names enter the dictionary');
await goHome();
tap('settings');
await waitForControl('sign_out');
tap('sign_out');
ns = await waitForControl('confirm_sign_out');
assert.ok(screenText(ns).includes("1 change hasn't synced yet and will be lost."), screenText(ns));
assert.ok(texts(ns).includes('Sign out anyway'), 'the confirm says what it costs');
shot('members-06-sign-out-confirm');
tap('cancel');
await waitForGone('confirm_sign_out');
assert.equal(textOf('account_name'), 'Me', 'still signed in after cancelling');
tap('sign_out');
await waitForControl('confirm_sign_out');
tap('confirm_sign_out');
await waitFor('signed out to an empty home', n => n.some(x => x.text === 'No lists yet'), 10000);
// The item dictionary belongs to the account and goes with it ("Offline only" was in it a moment ago).
assert.deepEqual(queryAppDb('SELECT displayName FROM item_history'), [], 'sign-out empties the dictionary');
adb('reverse', 'tcp:4000', 'tcp:4000');

step('signing in again in the same app run stays on the sign-in screen');
// The sign-in screen kept its "signed in" state from the first visit and sent the second straight home (2026-11-26).
tap('settings');
await waitForControl('sign_in');
tap('sign_in');
await waitFor('sign-in screen', n => textOf('title', n) === 'Sign in' && !!control('email', n));
await sleep(2500);
ns = nodes();
assert.equal(textOf('title', ns), 'Sign in', 'still on the sign-in screen');
assert.ok(control('send_code', ns), 'at the email step, not the code step');
tap('back');
await waitForControl('sign_in');
await goHome();

console.log('members e2e passed');
