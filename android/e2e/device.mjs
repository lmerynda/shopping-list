// adb + uiautomator helpers for the e2e scripts, modelled on Commander's android-app/e2e/device.mjs.
// Target device: ANDROID_SERIAL, or the only one attached. adb itself honours ANDROID_ADB_SERVER_PORT (this project's
// emulator, emulator-5580 on AVD "shoplist", is served by a private adb server on 5039).
// The emulator is the test device. The user's phone is a final check only: a physical device is refused unless ON_PHONE=1.
import {execFileSync, spawn} from 'node:child_process';
import {createHash} from 'node:crypto';
import {existsSync, mkdirSync, readFileSync, writeFileSync} from 'node:fs';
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
      enabled: /\benabled="true"/.test(n), checked: /\bchecked="true"/.test(n), selected: /\bselected="true"/.test(n),
      bounds: /bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/.exec(n)?.slice(1).map(Number),
    };
  });
}

// The e2e drives Groceries Dev only; the official app (com.lmerynda.shoppinglist) is never touched by tests.
export const pkg = 'com.lmerynda.shoppinglist.dev';
export const apk = path.join(import.meta.dirname, '..', 'app', 'build', 'outputs', 'apk', 'dev', 'debug', 'app-dev-debug.apk');
export const resultsDir = path.join(import.meta.dirname, 'results');
export const sleep = ms => new Promise(r => setTimeout(r, ms));
/** Errors adb gives while its server restarts or the device re-registers, as opposed to a failing command. */
export const isDeviceDropout = message => /device '?[\w.:-]*'? not found|device offline|no devices\/emulators found|cannot connect to daemon|daemon not running/i.test(message);

// Every call has a timeout: a hung guest (2026-11-26) made `adb shell` block for good, which stalled a run for 10 minutes.
// The 5039 adb server was restarted under a run the same day, and every device dropped until it found them again, so a
// dropout waits for the device and retries once.
export function adb(...args) {
  if (args[0] === 'shell' && args[1] === 'input') assertAppInFront(`input ${args.slice(2).join(' ')}`);
  return adbWithin(60000, ...args);
}

/**
 * Taps, keys and typing go to whatever is in front. On the phone the user took over mid-run (2026-11-26) and the test
 * typed into Chrome, so every input first checks that this app has focus. mFocusedApp, not mCurrentFocus: a menu or
 * dialog of the app is a window named "Pop-Up Window" without the package.
 */
export function assertAppInFront(action) {
  const focus = adbWithin(60000, 'shell', 'dumpsys window | grep -m1 mFocusedApp').trim();
  if (!focus.includes(pkg)) throw new Error(`${action}: app not in front, stopping (${focus})`);
}

/** Taps the system photo picker the app opened (a scan); refuses when anything else is in front, like [adb]. */
export function tapInPicker([x1, y1, x2, y2]) {
  const focus = adbWithin(60000, 'shell', 'dumpsys window | grep -m1 mFocusedApp').trim();
  if (!/photopicker|documentsui/.test(focus)) throw new Error(`picker tap: the photo picker is not in front, stopping (${focus})`);
  adbWithin(60000, 'shell', 'input', 'tap', String((x1 + x2) >> 1), String((y1 + y2) >> 1));
}

function adbWithin(timeout, ...args) {
  const run = () => execFileSync(adbPath, args, {encoding: 'utf8', timeout, stdio: ['ignore', 'pipe', 'pipe']});
  try {
    return run();
  } catch (error) {
    const message = `${error.message}\n${error.stderr ?? ''}`;
    if (!isDeviceDropout(message)) throw error;
    console.log(`  adb dropped the device (${message.split('\n').find(line => isDeviceDropout(line))?.trim()}); waiting for it`);
    execFileSync(adbPath, ['wait-for-device'], {timeout: 90000});
    return run();
  }
}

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
  // A long `input text` drops characters (81 typed, 53 arrived on 2026-11-26; 20-character pieces still lost some),
  // so long text goes in 8-character pieces, each one checked before the next.
  const before = control(id)?.text ?? '';
  for (let at = 0; at < text.length; at += 8) {
    adb('shell', 'input', 'text', encodeInputText(text.slice(at, at + 8)));
    const expected = before + text.slice(0, at + 8);
    if (text.length > 8) await waitFor(`${id} to show "${expected}"`, ns => control(id, ns)?.text === expected);
  }
  await waitFor(`${id} to show "${text}"`, ns => control(id, ns)?.text === text);
}

/**
 * Empties a text field. Compose fields ignore KEYCODE_MOVE_END and a tap can leave the cursor anywhere, so it deletes
 * one character per position in both directions.
 */
export async function clearText(id) {
  const length = control(id)?.text.length ?? 0;
  tap(id);
  await sleep(300);
  // Two key events per character: a 121-character field took over the usual 60 s on a loaded emulator (2026-11-28).
  assertAppInFront(`clear ${id}`);
  adbWithin(60000 + length * 1000, 'shell', 'input', 'keyevent', ...Array(length).fill(['KEYCODE_DEL', 'KEYCODE_FORWARD_DEL']).flat());
  await waitFor(`${id} to be empty`, ns => control(id, ns)?.text === '');
}

/** App-only screenshots into e2e/results/: refuses when anything but the app is in front. */
export function shot(name) {
  assertAppInFront(`screenshot ${name}`);
  const file = path.join(resultsDir, name + '.png');
  writeFileSync(file, execFileSync(adbPath, ['exec-out', 'screencap', '-p']));
  console.log(`  shot ${path.relative(process.cwd(), file)}`);
}

/**
 * Starts a screen recording into e2e/results/<name>.mp4 for a flow a screenshot can't show (live updates, timing).
 * Returns the function that stops it and pulls the file. screenrecord stops by itself after 170 s.
 */
export function record(name) {
  const remote = `/sdcard/${name}.mp4`;
  const child = spawn(adbPath, ['shell', 'screenrecord', '--size', '540x1200', '--bit-rate', '2000000', '--time-limit', '170', remote],
    {stdio: 'ignore'});
  const exited = new Promise(resolve => child.once('exit', resolve));
  return async () => {
    adb('shell', 'pkill', '-INT', 'screenrecord');
    await Promise.race([exited, sleep(10000)]);
    await sleep(1000); // screenrecord finishes writing the file after its process is signalled
    const file = path.join(resultsDir, name + '.mp4');
    writeFileSync(file, execFileSync(adbPath, ['exec-out', 'cat', remote], {maxBuffer: 200 * 1024 * 1024}));
    adb('shell', 'rm', '-f', remote);
    console.log(`  recording ${path.relative(process.cwd(), file)}`);
  };
}

/**
 * Cuts the app off from the local API by removing only this project's tunnel. `adb reverse --remove-all` would also
 * drop other projects' tunnels on a shared device (the phone runs Commander's tests too).
 */
export function dropApiTunnel() {
  const open = adb('reverse', '--list');
  if (/\btcp:4000\b/.test(open)) adb('reverse', '--remove', 'tcp:4000');
}

/**
 * Installs the debug APK unless the device already has this exact build. On the phone every adb install raises a Play
 * Protect scan dialog that blocks until someone answers it, and the 28 MB copy over wireless debugging takes over a
 * minute (2026-11-26).
 */
export function installApp() {
  const local = createHash('sha256').update(readFileSync(apk)).digest('hex');
  const installed = adb('shell', `p=$(pm path ${pkg} | cut -d: -f2) && [ -n "$p" ] && sha256sum $p || true`).split(/\s/)[0];
  if (installed === local) {
    console.log('  this build is already installed');
    return;
  }
  adbWithin(300000, 'install', '-r', apk.replaceAll('\\', '/'));
}

export function launch() {
  adb('shell', 'am', 'start', '-W', '-n', `${pkg}/com.lmerynda.shoppinglist.MainActivity`);
}
