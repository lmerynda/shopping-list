// e2e step 1 (docs/native-app-plan.md): the app works with no server at all, and keeps everything across a restart.
// Build first (bash android/gradle.sh assembleDebug), then:
//   ANDROID_ADB_SERVER_PORT=5039 ANDROID_SERIAL=emulator-5580 node android/e2e/local.mjs
import assert from 'node:assert/strict';
import {
  adb, clearText, installApp, control, controls, dropApiTunnel, launch, nodes, pkg, screenText, shot, sleep, tap, typeText, waitFor, waitForControl, waitForGone,
} from './device.mjs';

const step = label => console.log(`- ${label}`);
const texts = ns => ns.map(n => n.text).filter(Boolean);
const count = (id, ns = nodes()) => controls(id, ns).length;
const textOf = (id, ns = nodes()) => control(id, ns)?.text ?? '';

async function addByTyping(name, submit = 'button') {
  await typeText('add_item_field', name);
  if (submit === 'button') tap('add_item_submit');
  else adb('shell', 'input', 'keyevent', 'KEYCODE_ENTER'); // the field's IME action (Done) adds too
  await waitFor('composer to clear', ns => control('add_item_field', ns)?.text === '');
}

async function openList(name) {
  await waitForControl(`list_row_${name}`);
  tap(`list_row_${name}`);
  await waitFor(`list ${name}`, ns => textOf('title', ns) === name && !!control('add_item_field', ns));
}

async function goHome() {
  tap('back');
  await waitFor('home', ns => textOf('title', ns) === 'Groceries');
}

step('fresh install, no server reachable');
dropApiTunnel();
installApp();
adb('shell', 'pm', 'clear', pkg);
launch();
// Nothing to buy: no "0 items to buy" subtitle.
await waitFor('empty home', ns => texts(ns).includes('No lists yet') && !control('subtitle', ns));
shot('01-home-empty');

step('create list "Weekend"; being the only list, it opens by itself');
tap('new_list');
await waitForControl('list_name');
assert.equal(control('create_list').enabled, false, 'Create list is disabled while the name is empty');
// The dialog says who will see the list: not signed in, nobody but this phone.
await waitFor('the sharing line', ns => textOf('new_list_sharing', ns) === 'Kept on this phone. Sign in to share lists.');
await typeText('list_name', 'Weekend');
shot('02-create-dialog');
tap('create_list');
await waitFor('Weekend opened', ns => textOf('title', ns) === 'Weekend' && textOf('empty_title', ns) === 'Add your first item');
assert.equal(control('subtitle'), undefined, 'a new list has no count yet');
shot('03-list-empty');

step('add Milk (button) and Bananas (keyboard action)');
await addByTyping('Milk');
await waitForControl('item_Milk');
await addByTyping('Bananas', 'enter');
await waitForControl('item_Bananas');

step('add "milk" again: still one Milk');
await addByTyping('milk');
await sleep(800);
let ns = nodes();
assert.equal(count('item_Milk', ns), 1, 'one Milk');
assert.equal(count('item_milk', ns), 0, 'no lowercase duplicate');
assert.equal(textOf('subtitle', ns), '2 to buy');

step('add an item through a suggestion chip');
await typeText('add_item_field', 'Eg');
await waitForControl('suggestion_Eggs');
shot('04-suggestions');
tap('suggestion_Eggs');
await waitForControl('item_Eggs');
ns = await waitFor('composer cleared', n => textOf('add_item_field', n) === '');
assert.equal(textOf('subtitle', ns), '3 to buy');
// Empty query: names already on the list are not offered (tapping one would do nothing); the catalog fills in.
const chips = ns.filter(n => n.id.startsWith('suggestion_')).map(n => n.id.toLowerCase());
assert.ok(chips.length > 0, 'catalog suggestions remain');
for (const name of ['milk', 'bananas', 'eggs']) assert.ok(!chips.includes(`suggestion_${name}`), `${name} is on the list, so not suggested`);
// Category order: Bananas (produce) before Milk and Eggs (dairy, by creation time).
const order = ns.filter(n => /^item_/.test(n.id)).map(n => n.id);
assert.deepEqual(order, ['item_Bananas', 'item_Milk', 'item_Eggs']);
shot('05-items');

step('mark Milk bought, open Checked, re-add it');
tap('bought_Milk');
await waitForGone('item_Milk');
ns = await waitForControl('checked_toggle');
assert.ok(screenText(ns).includes('Checked'), 'Checked section shown');
assert.equal(count('checked_Milk', ns), 0, 'Checked is collapsed by default');
tap('checked_toggle');
await waitForControl('checked_Milk');
shot('06-checked-open');
tap('readd_Milk');
await waitForControl('item_Milk');
await waitForGone('checked_toggle');

step('mark Bananas bought');
tap('bought_Bananas');
await waitForGone('item_Bananas');
// Checked stays open once opened, also when it empties and comes back (the PWA's completedOpen does the same).
ns = await waitForControl('checked_Bananas');
assert.equal(textOf('subtitle', ns), '2 to buy');
shot('07-list-final');

step('the chip of a checked item puts that item back, never a second one');
// A chip tap after a check-off used to add a new Bananas, and an Undo then left two to buy.
tap('suggestion_Bananas');
ns = await waitForControl('item_Bananas');
assert.equal(count('item_Bananas', ns), 1, 'one Bananas to buy');
assert.equal(count('checked_Bananas', ns), 0, 'and none left in Checked');
tap('bought_Bananas');
await waitForControl('checked_Bananas');

step('home shows the counts');
await goHome();
ns = await waitFor('Weekend row', n => textOf('list_detail_Weekend', n) === '2 to buy · 1 checked');
assert.equal(control('subtitle', ns), undefined, 'with one list its row says the count');
shot('08-home');

step('create a second list with an item of its own, and delete it through the menu');
tap('new_list');
await waitForControl('list_name');
await typeText('list_name', 'Temp');
tap('create_list');
await waitForControl('list_row_Temp'); // the only-list auto-open happens once per app start, so home stays
await openList('Temp');
await addByTyping('Kumquats'); // not in the catalog, and on no other list
await waitForControl('item_Kumquats');
tap('menu');
await waitForControl('delete_list');
shot('09-menu');
tap('delete_list');
ns = await waitForControl('confirm_delete');
assert.ok(screenText(ns).includes('Delete “Temp”?'), 'confirm title');
assert.ok(screenText(ns).includes('This list and every item in it will be permanently deleted.'));
shot('10-confirm-delete');
tap('confirm_delete');
await waitFor('home without Temp', n => textOf('title', n) === 'Groceries' && !control('list_row_Temp', n) && !!control('list_row_Weekend', n));

step("the deleted list's item is still suggested: every added name stays in the dictionary");
await openList('Weekend');
await typeText('add_item_field', 'Kum');
ns = await waitForControl('suggestion_Kumquats');
assert.deepEqual(ns.filter(n => n.id.startsWith('suggestion_')).map(n => n.id), ['suggestion_Kumquats']);
shot('10b-dictionary-after-delete');
await clearText('add_item_field');
await goHome();

step('settings: not signed in, sign-in screen, theme choice');
// Until a theme is chosen the app follows the device's dark mode (the phone runs dark, the emulator light).
const systemDark = /Night mode: yes/.test(adb('shell', 'cmd', 'uimode', 'night'));
const opposite = systemDark ? 'theme_light' : 'theme_dark';
const isSelected = (id, ns) => !!(control(id, ns)?.selected || control(id, ns)?.checked);
tap('settings');
ns = await waitForControl('theme_system');
assert.ok(texts(ns).includes('Not signed in'));
assert.ok(isSelected('theme_system', ns), 'follows the system until a theme is chosen');
tap('sign_in');
await waitFor('sign-in screen', n => textOf('title', n) === 'Sign in' && !!control('email', n));
tap('back');
await waitForControl('theme_system');
tap(opposite);
await waitFor('the other theme chosen', n => isSelected(opposite, n) && !isSelected('theme_system', n));
shot('11-settings-theme');
tap('back');
await waitForControl('list_row_Weekend');
shot('12-home-other-theme');

step('force-stop and relaunch: everything is as left');
adb('shell', 'am', 'force-stop', pkg);
launch();
ns = await waitFor('Weekend reopened by itself', n => textOf('title', n) === 'Weekend' && !!control('item_Milk', n));
assert.deepEqual(ns.filter(n => /^item_/.test(n.id)).map(n => n.id), ['item_Milk', 'item_Eggs']);
assert.equal(count('checked_Bananas', ns), 0, 'Checked starts collapsed');
assert.equal(textOf('subtitle', ns), '2 to buy');
tap('checked_toggle');
await waitForControl('checked_Bananas');
shot('13-relaunch-list');
await goHome();
ns = nodes();
assert.equal(count('list_row_Temp', ns), 0, 'deleted list stays gone');
assert.equal(ns.filter(n => n.id.startsWith('list_row_')).length, 1);
assert.equal(control('subtitle', ns), undefined, 'with one list its row says the count');
tap('settings');
ns = await waitForControl('theme_system');
assert.ok(isSelected(opposite, ns), 'the chosen theme persisted');
shot('14a-settings-persisted');
tap('theme_system'); // back to following the system, for the suites after this one
await waitFor('system theme again', n => isSelected('theme_system', n));
tap('back');
await waitForControl('list_row_Weekend');
shot('14-relaunch-home');

console.log('local e2e passed');
