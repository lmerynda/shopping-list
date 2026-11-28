// e2e steps 2-6 (docs/native-app-plan.md): sign-in uploads local lists, live updates, offline edits that survive a
// restart and sync later, the last-edit-wins conflict rule, an owner's delete, and sign-out.
// Needs the LOCAL stack (never Railway): npm run db:up && npm run dev:server, then build the app and run
//   ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/sync.mjs
// The partner account is driven through the REST API, as the PWA would.
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {randomUUID} from 'node:crypto';
import {adb, clearText, installApp, screenText, control, dropApiTunnel, launch, nodes, pkg, shot, sleep, tap, typeText, waitFor, waitForControl, waitForGone} from './device.mjs';

const API = 'http://127.0.0.1:4000';
const step = label => console.log(`- ${label}`);
const textOf = (id, ns) => control(id, ns)?.text ?? '';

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

/** Polls the server until `check` passes (or throws the last failure). */
async function serverEventually(label, check, ms = 20000) {
  const end = Date.now() + ms;
  let last;
  while (Date.now() < end) {
    try { return await check(); } catch (error) { last = error; }
    await sleep(400);
  }
  throw new Error(`server never showed ${label}: ${last?.message}`);
}

const online = () => adb('reverse', 'tcp:4000', 'tcp:4000');
const relaunch = () => { adb('shell', 'am', 'force-stop', pkg); launch(); };
/**
 * Cuts the app off for real: dropping the tunnel leaves the app's open connections working, and a check-off made just
 * after reached the server through one (2026-11-26). So the app restarts too, and the Party list is reopened.
 */
async function offline() {
  dropApiTunnel();
  relaunch();
  await waitFor('Party', ns => textOf('title', ns) === 'Party' || !!control('list_row_Party', ns));
  if (!control('add_item_field')) await openList('Party');
  await waitForControl('add_item_field');
}

async function addItem(name) {
  await typeText('add_item_field', name);
  tap('add_item_submit');
  await waitForControl(`item_${name}`);
}

async function openList(name) {
  await waitForControl(`list_row_${name}`);
  tap(`list_row_${name}`);
  await waitFor(`list ${name}`, ns => textOf('title', ns) === name && !!control('add_item_field', ns));
}

async function home() {
  while (true) {
    const ns = await waitFor('a screen', () => true);
    if (textOf('title', ns) === 'Groceries') return;
    tap('back', ns);
    await sleep(400);
  }
}

const health = await call('/health').catch(() => null);
assert.ok(health?.ok, `start the local server first (npm run dev:server); ${API}/health did not answer`);

const tag = Date.now();
const ownerEmail = `owner${tag}@example.com`;
const wifeEmail = `wife${tag}@example.com`;
const wife = await call('/api/test/login', {method: 'POST', body: {email: wifeEmail, displayName: 'Wife'}});

step('offline first: fresh install, a list made with no server');
dropApiTunnel(); // before the app exists, so no connection to cut
installApp();
adb('shell', 'pm', 'clear', pkg);
launch();
await waitForControl('new_list');
tap('new_list');
await typeText('list_name', 'Weekend');
tap('create_list');
await waitFor('Weekend opened', ns => textOf('title', ns) === 'Weekend');
await addItem('Milk');
await addItem('Bananas');

step('sign in with the dev build test sign-in; the local list uploads');
online();
await home();
tap('settings');
await waitForControl('sign_in');
tap('sign_in');
await typeText('display_name', 'Owner');
await typeText('email', ownerEmail);
shot('sync-01-sign-in');
adb('shell', 'input', 'keyevent', 'KEYCODE_ENTER'); // the email field's Done action signs in; the keyboard can cover the button
await waitFor('home after sign-in', ns => textOf('title', ns) === 'Groceries' || textOf('title', ns) === 'Weekend', 15000);
const owner = await call('/api/test/login', {method: 'POST', body: {email: ownerEmail}});
const weekend = await serverEventually('Weekend with 2 items', async () => {
  const lists = await call('/api/lists', {token: owner.token});
  const found = lists.find(list => list.name === 'Weekend');
  assert.equal(found?.activeCount, 2);
  return found;
});
console.log(`  server has Weekend (${weekend.id}) with ${weekend.activeCount} items`);

step('default sharing set on the device reaches the server; a new list is shared');
await home();
tap('settings');
await waitForControl('share_email');
await typeText('share_email', wifeEmail);
shot('sync-02a-typing-share');
adb('shell', 'input', 'keyevent', 'KEYCODE_ENTER'); // the field's Done action adds the email
await waitForControl(`remove_${wifeEmail}`);
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); // closes the keyboard only
await sleep(600);
shot('sync-02-settings');
await serverEventually('the default share', async () => {
  assert.deepEqual((await call('/api/share-settings', {token: owner.token})).emails, [wifeEmail]);
});
tap('back');
await waitForControl('new_list');
tap('new_list');
await waitFor('the sharing line', ns => textOf('new_list_sharing', ns) === `Shared with ${wifeEmail}`);
await typeText('list_name', 'Party');
tap('create_list');
// Like the PWA, a new list opens by itself only when it is the only one.
await openList('Party');
await addItem('Chips');
const party = await serverEventually('Party shared with the partner', async () => {
  const found = (await call('/api/lists', {token: wife.token})).find(list => list.name === 'Party');
  assert.ok(found?.shared);
  assert.equal(found.activeCount, 1);
  return found;
});

step('live: the partner adds an item through the API; it appears on the device');
const started = Date.now();
await call(`/api/lists/${party.id}/items`, {token: wife.token, method: 'POST', body: {id: randomUUID(), name: 'Dip'}});
// One uiautomator read of the screen takes 1 to 3 s on the emulator (2.8 s on 2026-11-26, which failed this check at
// 3.7 s), so the time is taken at the start of the read that found Dip: the app had it on screen within that time
// plus the read itself.
let liveMs;
for (const end = started + 10000; liveMs === undefined && Date.now() < end;) {
  const readStart = Date.now();
  const seen = !!control('item_Dip', nodes());
  if (seen) liveMs = readStart - started;
  console.log(`  read at ${readStart - started} ms took ${Date.now() - readStart} ms: Dip ${seen ? 'on screen' : 'not yet'}`);
}
assert.ok(liveMs !== undefined, 'Dip never appeared');
assert.ok(liveMs < 3000, `live update took over ${liveMs} ms`);
shot('sync-03-live');

step('offline edits survive a restart and sync when the connection returns');
await offline();
tap('bought_Chips');
await waitForGone('item_Chips');
await addItem('Salsa');
relaunch();
await waitForControl('add_item_field', 15000).catch(async () => openList('Party'));
await waitFor('Party after relaunch', ns => textOf('title', ns) === 'Party' || !!control('list_row_Party', ns));
if (!control('add_item_field')) await openList('Party');
await waitForControl('item_Salsa');
assert.ok(!control('item_Chips'), 'Chips stays checked after the restart');
shot('sync-04-offline');
let wifeView = await call(`/api/lists/${party.id}`, {token: wife.token});
assert.ok(!wifeView.activeItems.some(item => item.name === 'Salsa'), 'nothing reached the server while offline');
online();
relaunch();
await serverEventually('the offline edits', async () => {
  const state = await call(`/api/lists/${party.id}`, {token: wife.token});
  assert.deepEqual(state.activeItems.map(item => item.name).sort(), ['Dip', 'Salsa']);
  assert.deepEqual(state.completedItems.map(item => item.name), ['Chips']);
});

step('conflict: an older offline check-off loses to a newer online re-add');
await waitFor('Party', ns => textOf('title', ns) === 'Party' || !!control('list_row_Party', ns));
if (!control('add_item_field')) await openList('Party');
await offline();
tap('bought_Dip');
await waitForGone('item_Dip');
await sleep(1500);
wifeView = await call(`/api/lists/${party.id}`, {token: wife.token});
const dip = wifeView.activeItems.find(item => item.name === 'Dip');
await call(`/api/items/${dip.id}`, {token: wife.token, method: 'PATCH', body: {status: 'active', name: 'Dip'}});
online();
relaunch();
await waitFor('Party', ns => textOf('title', ns) === 'Party' || !!control('list_row_Party', ns));
if (!control('add_item_field')) await openList('Party');
await waitForControl('item_Dip', 15000);
await serverEventually('Dip still active on the server', async () => {
  const state = await call(`/api/lists/${party.id}`, {token: wife.token});
  assert.ok(state.activeItems.some(item => item.name === 'Dip'));
});
shot('sync-05-conflict');

step("the owner deletes the shared list on the device; it disappears for the partner");
tap('menu');
await waitForControl('delete_list');
tap('delete_list');
await waitForControl('confirm_delete');
tap('confirm_delete');
await waitForControl('list_row_Weekend');
await serverEventually('Party gone for the partner', async () => {
  assert.ok(!(await call('/api/lists', {token: wife.token})).some(list => list.name === 'Party'));
});

step('a lost session keeps the data; signing in again syncs what was made meanwhile');
execFileSync('docker', ['exec', 'shopping-list-postgres', 'psql', '-U', 'shopping', '-d', 'shopping_list', '-c', 'DELETE FROM sessions']);
await openList('Weekend');
await addItem('Bread');
tap('back');
// Home says sync is paused, without a trip to Settings.
await waitFor('sync paused on home', ns => !!control('sync_status', ns) && ns.some(n => n.text === 'Sync paused') && ns.some(n => n.text === 'Sign in again'), 15000);
shot('sync-06a-home-sync-paused');
tap('settings');
await waitForControl('session_lost', 15000);
shot('sync-06-session-lost');
tap('sign_in');
// Recovery is for the same account: another one would replace this phone's data, the unsynced Bread included.
await waitFor('email prefilled', ns => textOf('email', ns) === ownerEmail);
assert.ok(screenText().includes(`Sign in again with ${ownerEmail}`), 'names the account to sign in with');
await clearText('email');
await typeText('email', `someone.else${Date.now()}@example.com`);
adb('shell', 'input', 'keyevent', 'KEYCODE_ENTER'); // the email field's Done action signs in; the keyboard can cover the button
const refused = await waitForControl('sign_in_error');
assert.equal(textOf('sign_in_error', refused), `This phone's lists belong to ${ownerEmail}. Choose that account, or sign out in Settings to switch.`);
shot('sync-06b-other-account-refused');
await clearText('email');
await typeText('email', ownerEmail);
adb('shell', 'input', 'keyevent', 'KEYCODE_ENTER'); // the email field's Done action signs in; the keyboard can cover the button
await waitForControl('new_list', 15000);
const ownerAgain = await call('/api/test/login', {method: 'POST', body: {email: ownerEmail}});
await serverEventually('Bread after signing in again', async () => {
  const state = await call(`/api/lists/${weekend.id}`, {token: ownerAgain.token});
  assert.ok(state.activeItems.some(item => item.name === 'Bread'));
});

step('sign out asks first, then clears the device');
tap('settings');
await waitForControl('sign_out');
tap('sign_out');
await waitFor('sign-out confirm', ns => textOf('sign_out_message', ns) === 'Your lists stay in your account and leave this phone until you sign in again.');
tap('confirm_sign_out');
await waitFor('empty home', ns => (ns.some(n => n.text === 'No lists yet')), 10000);
shot('sync-07-signed-out');

console.log('sync e2e passed');
