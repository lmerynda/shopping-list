// adb + uiautomator helpers for the e2e scripts, modelled on Commander's android-app/e2e/device.mjs.
// Target device: ANDROID_SERIAL, or the only one attached. adb itself honours ANDROID_ADB_SERVER_PORT (this project's
// emulator, emulator-5580 on AVD "shoplist", is served by a private adb server on 5039).
// The emulator is the test device. The user's phone is a final check only: a physical device is refused unless ON_PHONE=1.
import {execFileSync} from 'node:child_process';
import {existsSync, mkdirSync, writeFileSync} from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';

/** ANDROID_HOME only when adb is really there: on this PC the default one points to a missing SDK. */
export function sdkRoot(androidHome, exists = existsSync) {
  return androidHome && exists(path.join(androidHome, 'platform-tools', 'adb.exe')) ? androidHome : 'F:\\Android\\Sdk';
}
export const adbPath = path.join(sdkRoot(process.env.ANDROID_HOME), 'platform-tools', 'adb.exe');

/** Serials of attached devices in state "device", from `adb devices` output. */
export function parseDevices(output) {
  return output.split('\n').slice(1).map(l => l.trim().split(/\s+/))
    .filter(([s, state]) => s && state === 'device').map(([s]) => s);
}

/** Pick the device and refuse a physical phone unless onPhone. Pure, so the rule is unit-tested. */
export function chooseDevice(attached, {serial, onPhone}) {
  const target = serial || (attached.length === 1 ? attached[0] : null);
  if (!target) {
    throw new Error(attached.length
      ? `Several devices attached (${attached.join(', ')}): set ANDROID_SERIAL, e.g. ANDROID_SERIAL=emulator-5580`
      : 'No device attached: start the emulator (AVD "shoplist", emulator-5580)');
  }
  if (!attached.includes(target)) throw new Error(`${target} is not attached (attached: ${attached.join(', ') || 'none'})`);
  if (!target.startsWith('emulator-') && !onPhone) {
    throw new Error(`${target} is a physical phone. Prove the change on the emulator first (ANDROID_SERIAL=emulator-5580), then rerun with ON_PHONE=1.`);
  }
  return target;
}

/** `adb shell input text` argument: spaces as %s, shell metacharacters escaped. ASCII only (adb can't type the rest). */
export function encodeInputText(text) {
  if (!text) throw new Error('nothing to type');
  if (!/^[\x20-\x7e]+$/.test(text)) throw new Error(`adb input text types printable ASCII only: ${JSON.stringify(text)}`);
  if (text.includes('%')) throw new Error('adb input text reads %s as a space, so % is not typed');
  return text.replace(/[\\'"`$&|;<>()*?~!#{}[\]]/g, c => '\\' + c).replace(/ /g, '%s');
}

/** Attribute values in a uiautomator dump are XML-escaped. */
export function unescapeXml(value) {
  return value.replace(/&(#x?[0-9a-f]+|amp|lt|gt|quot|apos);/gi, (_, e) => {
    if (e[0] === '#') return String.fromCodePoint(e[1].toLowerCase() === 'x' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10));
    return {amp: '&', lt: '<', gt: '>', quot: '"', apos: "'"}[e.toLowerCase()];
  });
}

/** Nodes of a uiautomator XML dump. */
export function parseNodes(xml) {
  return [...xml.matchAll(/<node [^>]*>/g)].map(([n]) => {
    const attr = name => unescapeXml(new RegExp(`\\b${name}="([^"]*)"`).exec(n)?.[1] ?? '');
    return {
      id: attr('resource-id'), text: attr('text'), desc: attr('content-desc'),
      enabled: /\benabled="true"/.test(n), checked: /\bchecked="true"/.test(n),
      bounds: /bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/.exec(n)?.slice(1).map(Number),
    };
  });
}

export const pkg = 'com.lmerynda.shoppinglist';
export const apk = path.join(import.meta.dirname, '..', 'app', 'build', 'outputs', 'apk', 'debug', 'app-debug.apk');
export const resultsDir = path.join(import.meta.dirname, 'results');
export const sleep = ms => new Promise(r => setTimeout(r, ms));
export const adb = (...args) => execFileSync(adbPath, args, {encoding: 'utf8'});

if (!process.env.DEVICE_GUARD_TEST) {
  process.env.ANDROID_SERIAL = chooseDevice(parseDevices(adb('devices')), {
    serial: process.env.ANDROID_SERIAL, onPhone: process.env.ON_PHONE === '1',
  });
  mkdirSync(resultsDir, {recursive: true});
  console.log(`device ${process.env.ANDROID_SERIAL} (adb server port ${process.env.ANDROID_ADB_SERVER_PORT || 5037})`);
}

// A failed dump ("null root node") leaves the previous ui.xml behind; reading it made a Commander test see an old
// screen (2026-11-24). So the file is deleted first, a failed dump is retried, and a screen that can't be read is empty.
export function nodes() {
  let xml = '';
  for (let attempt = 0; attempt < 3 && !xml.includes('<hierarchy'); attempt++) {
    adb('shell', 'rm', '-f', '/sdcard/ui.xml');
    let out = '';
    // The dump itself can die (exit 137) while the app is starting; that is a failed attempt, not a test failure.
    try { out = adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml'); } catch { continue; }
    if (!/dumped to/i.test(out)) continue;
    xml = adb('exec-out', 'cat', '/sdcard/ui.xml');
  }
  return parseNodes(xml);
}
export const screenText = (ns = nodes()) => ns.flatMap(n => [n.text, n.desc]).filter(Boolean).join(' | ');
export const controls = (id, ns = nodes()) => ns.filter(x => x.id === id || x.id.endsWith(':id/' + id));
export const control = (id, ns = nodes()) => controls(id, ns)[0];

/** Polls the screen until predicate(nodes) holds; the error shows the last screen. */
export async function waitFor(label, predicate, ms = 8000) {
  const end = Date.now() + ms;
  let last = [];
  while (Date.now() < end) {
    last = nodes();
    if (predicate(last)) return last;
    await sleep(250);
  }
  throw new Error(`Timed out waiting for ${label}. Screen: ${screenText(last)} | ids: ${last.map(n => n.id).filter(Boolean).join(', ')}`);
}
export const waitForControl = (id, ms) => waitFor(`control ${id}`, ns => !!control(id, ns), ms);
export const waitForGone = (id, ms) => waitFor(`${id} to disappear`, ns => !control(id, ns), ms);

export function tap(id, ns = nodes()) {
  const n = control(id, ns);
  assert.ok(n, `no control ${id}. Screen: ${screenText(ns)}`);
  assert.ok(n.enabled, `${id} disabled`);
  const [x1, y1, x2, y2] = n.bounds;
  adb('shell', 'input', 'tap', String((x1 + x2) >> 1), String((y1 + y2) >> 1));
}

/** Focuses a text field and types ASCII text into it (non-ASCII is covered by the JVM unit tests). */
export async function typeText(id, text) {
  tap(id);
  await sleep(300);
  adb('shell', 'input', 'text', encodeInputText(text));
  await waitFor(`${id} to show "${text}"`, ns => control(id, ns)?.text === text);
}

/** App-only screenshots into e2e/results/: refuses when anything but the app is in front. */
export function shot(name) {
  // mFocusedApp, not mCurrentFocus: a menu or dialog of the app is a window named "Pop-Up Window" without the package.
  const focus = adb('shell', 'dumpsys', 'window').match(/mFocusedApp=.*/)?.[0] ?? '';
  if (!focus.includes(pkg)) throw new Error(`screenshot ${name}: app not in front (${focus})`);
  const file = path.join(resultsDir, name + '.png');
  writeFileSync(file, execFileSync(adbPath, ['exec-out', 'screencap', '-p']));
  console.log(`  shot ${path.relative(process.cwd(), file)}`);
}

export function launch() {
  adb('shell', 'am', 'start', '-W', '-n', `${pkg}/.MainActivity`);
}
