// Draws tests/fixtures/marker-board.jpg: a phone photo of a whiteboard list in black marker, like the ones shoppers
// scan. Uneven capitals, a heading ("ZAKUPY PL"), a quantity written far to the right of its item ("2x"), a note
// ("(!)"), an item the dictionary lacks ("BATERIE AA"), glare, the board's frame at the edge, a slight tilt, blur and
// noise. Deterministic (seeded). Also tests/fixtures/gap-board.jpg: the same board with nothing where MASŁO and POMIDORY
// stood. ML Kit then reads no line for CYTRYNY, now standing alone, either: one gap is a line really lost, one is only space.
//   node tests/fixtures/gen-marker-board.mjs   (draws with the installed Microsoft Edge and its Ink Free font, Windows)
import { chromium } from "playwright";
import { fileURLToPath } from "node:url";

let seed = 20261213;
const random = () => ((seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648);
const jitter = (spread) => (random() * 2 - 1) * spread;

// [text, x, y, size]: what is written and where (px on a 900 x 1200 photo).
const lines = [
  ["ZAKUPY PL", 250, 70, 50],
  ["rodzynki", 120, 190, 64],
  ["MĄKA", 130, 290, 70],
  ["OLEJ (!)", 120, 390, 70],
  ["JAJKA", 125, 490, 72],
  ["2x", 600, 478, 72],
  ["MASŁO", 120, 590, 72],
  ["CUKIER", 130, 690, 70],
  ["CYTRYNY", 115, 790, 70],
  ["POMIDORY", 125, 890, 68],
  ["CEBULA", 120, 990, 72],
  ["BATERIE AA", 115, 1090, 64], // not in the grocery dictionary: kept as read, marked unsure
];

const drawn = lines.map(([text, x, y, size]) => {
  let left = x;
  const drift = jitter(4); // the line wanders up or down as it goes
  return [...text].map((char, index) => {
    const s = size * (1 + jitter(0.12));
    const span = `<span style="left:${left.toFixed(1)}px;top:${(y + jitter(5) + drift * index).toFixed(1)}px;font-size:${s.toFixed(1)}px;` +
      `transform:rotate(${jitter(7).toFixed(1)}deg) scaleX(${(1 + jitter(0.15)).toFixed(2)})">${char === " " ? "&nbsp;" : char}</span>`;
    left += (char === " " ? 0.45 : /[a-ząęłóśźżćń]/.test(char) ? 0.5 : 0.62) * s + jitter(3);
    return span;
  }).join("");
});

const board = (letters) => `<!doctype html><html><body style="margin:0;width:900px;height:1200px;overflow:hidden;background:#8a8f94">
<div style="position:absolute;left:-30px;top:-40px;width:1000px;height:1300px;transform:rotate(-2.2deg);
  background:linear-gradient(100deg,#d9dcdf 0%,#eef0f1 35%,#e3e6e8 70%,#d4d8db 100%)">
  <div style="position:absolute;left:0;top:0;width:58px;height:100%;background:linear-gradient(90deg,#7d8389,#c9cdd1 55%,#9aa0a6)"></div>
  <div style="position:absolute;left:520px;top:260px;width:420px;height:300px;border-radius:50%;background:radial-gradient(#ffffff,rgba(255,255,255,0) 70%);opacity:.85"></div>
  <div style="position:absolute;left:640px;top:820px;width:300px;height:420px;border-radius:50%;background:radial-gradient(#fbfbfb,rgba(255,255,255,0) 70%);opacity:.7"></div>
  <div style="position:absolute;left:0;top:0;width:100%;height:100%;font-family:'Ink Free';color:#1d1f22;font-weight:bold;
    -webkit-text-stroke:1.4px #1d1f22;filter:blur(.7px)">
    <style>span{position:absolute;white-space:pre;transform-origin:50% 70%}</style>${letters}
  </div>
</div>
<svg style="position:absolute;inset:0" width="900" height="1200"><filter id="n"><feTurbulence type="fractalNoise" baseFrequency=".9" numOctaves="2" seed="7"/>
  <feColorMatrix values="0 0 0 0 .5  0 0 0 0 .5  0 0 0 0 .5  0 0 0 .22 0"/></filter><rect width="900" height="1200" filter="url(#n)"/></svg>
</body></html>`;

const browser = await chromium.launch({ channel: "msedge" });
const page = await browser.newPage({ viewport: { width: 900, height: 1200 } });
for (const [file, blank] of [["marker-board.jpg", []], ["gap-board.jpg", ["MASŁO", "POMIDORY"]]]) {
  await page.setContent(board(drawn.filter((_, index) => !blank.includes(lines[index][0])).join("")));
  const out = fileURLToPath(new URL(file, import.meta.url));
  await page.screenshot({ path: out, type: "jpeg", quality: 82 });
  console.log(`wrote ${out}`);
}
await browser.close();
