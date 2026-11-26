// node --test android/e2e/device.test.mjs   (no adb, no device)
import test from 'node:test';
import assert from 'node:assert/strict';
process.env.DEVICE_GUARD_TEST = '1';
const {chooseDevice, sdkRoot, parseDevices, encodeInputText, isDeviceDropout, parseNodes, unescapeXml} = await import('./device.mjs');

const phone = 'adb-66120DLDV002B5-KbpdsP._adb-tls-connect._tcp';

test('ANDROID_HOME is used only when adb exists there', () => {
  assert.equal(sdkRoot('D:\\Sdk', () => true), 'D:\\Sdk');
  assert.equal(sdkRoot('C:\\Users\\x\\AppData\\Local\\Android\\Sdk', () => false), 'F:\\Android\\Sdk');
  assert.equal(sdkRoot(undefined, () => true), 'F:\\Android\\Sdk');
  assert.equal(sdkRoot('', () => true), 'F:\\Android\\Sdk');
});

test('adb devices output: only devices in state "device"', () => {
  const out = `List of devices attached\r\n${phone}\tdevice\r\nemulator-5554\toffline\r\nemulator-5580\tdevice\r\nemulator-5582\tunauthorized\r\n\r\n`;
  assert.deepEqual(parseDevices(out), [phone, 'emulator-5580']);
  assert.deepEqual(parseDevices('List of devices attached\n\n'), []);
  assert.deepEqual(parseDevices(''), []);
});

test('the only attached emulator is used', () => {
  assert.equal(chooseDevice(['emulator-5580'], {}), 'emulator-5580');
});

test('a phone alone is refused without ON_PHONE', () => {
  assert.throws(() => chooseDevice([phone], {}), /physical phone.*emulator first.*ON_PHONE=1/);
  assert.throws(() => chooseDevice(['100.95.67.123:41234'], {onPhone: false}), /physical phone/);
});

test('a phone is used once the emulator proved the change (ON_PHONE=1)', () => {
  assert.equal(chooseDevice([phone], {onPhone: true}), phone);
});

test('an explicit serial wins, and is still guarded', () => {
  assert.equal(chooseDevice([phone, 'emulator-5554', 'emulator-5580'], {serial: 'emulator-5580'}), 'emulator-5580');
  assert.throws(() => chooseDevice([phone, 'emulator-5580'], {serial: phone}), /physical phone/);
});

test('a serial that is not attached is an error', () => {
  assert.throws(() => chooseDevice(['emulator-5554'], {serial: 'emulator-5580'}), /emulator-5580 is not attached \(attached: emulator-5554\)/);
  assert.throws(() => chooseDevice([], {serial: 'emulator-5580'}), /not attached \(attached: none\)/);
});

test('several devices without a serial, or none, is an error that says what to do', () => {
  assert.throws(() => chooseDevice([phone, 'emulator-5580'], {}), /Several devices attached.*ANDROID_SERIAL/);
  assert.throws(() => chooseDevice(['emulator-5554', 'emulator-5580'], {}), /Several devices attached/);
  assert.throws(() => chooseDevice([], {}), /No device attached: start the emulator/);
});

test('typed text: spaces become %s, shell characters are escaped, non-ASCII and % are refused', () => {
  assert.equal(encodeInputText('Milk'), 'Milk');
  assert.equal(encodeInputText('Ground beef'), 'Ground%sbeef');
  assert.equal(encodeInputText("Kid's (big) & co;"), "Kid\\'s%s\\(big\\)%s\\&%sco\\;");
  assert.equal(encodeInputText('x'.repeat(121)), 'x'.repeat(121));
  assert.throws(() => encodeInputText(''), /nothing to type/);
  assert.throws(() => encodeInputText('Jabłka'), /ASCII only/);
  assert.throws(() => encodeInputText('100%'), /%/);
});

test('a device dropping off adb is told apart from a failing command', () => {
  assert.ok(isDeviceDropout("adb.exe: device 'emulator-5582' not found"));
  assert.ok(isDeviceDropout('adb.exe: device offline'));
  assert.ok(isDeviceDropout('adb.exe: no devices/emulators found'));
  assert.ok(isDeviceDropout('* daemon not running; starting now at tcp:5039'));
  assert.ok(isDeviceDropout('cannot connect to daemon at tcp:5039'));
  assert.ok(!isDeviceDropout('Error: Command failed: adb shell uiautomator dump /sdcard/ui.xml'));
  assert.ok(!isDeviceDropout('Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]'));
  assert.ok(!isDeviceDropout(''));
});

test('uiautomator dump parsing', () => {
  const xml = `<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0">
    <node index="0" text="Private list &#183; 1 checked" resource-id="list_row_Weekend" class="android.view.View" content-desc="" checkable="false" checked="false" enabled="true" bounds="[0,10][100,90]" />
    <node index="1" text="" resource-id="dark_theme" content-desc="Dark theme" checkable="true" checked="true" enabled="false" bounds="[5,6][7,8]" /></hierarchy>`;
  const [row, toggle] = parseNodes(xml);
  assert.deepEqual(row, {id: 'list_row_Weekend', text: 'Private list · 1 checked', desc: '', enabled: true, checked: false, selected: false, bounds: [0, 10, 100, 90]});
  assert.deepEqual(toggle, {id: 'dark_theme', text: '', desc: 'Dark theme', enabled: false, checked: true, selected: false, bounds: [5, 6, 7, 8]});
  assert.deepEqual(parseNodes(''), []);
  assert.equal(unescapeXml('&quot;a&quot; &amp; &lt;b&gt; &#x17C;&apos;'), '"a" & <b> ż\'');
});
