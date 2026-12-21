// @vitest-environment node
import { describe, expect, test } from "vitest";
import { type PhoneRow, parseWritten, report, scoreList, verdict } from "../scripts/scan-trial";

const spot: PhoneRow = { unread: true };
const item = (name: string, quantity = 1): PhoneRow => ({ name, quantity });
const board = parseWritten("rodzynki\nmąka\nolej\njajka 2x\nmasło\ncukier\ncytryny\npomidory\ncebula\n");

describe("parseWritten", () => {
  test("a line per item, with its quantity before or after", () => {
    expect(parseWritten("\uFEFFjajka 2x\r\n\r\n  żółty ser x12 \n3x mąka\nMAX2\nmleko 3,2%")).toEqual([
      { name: "jajka", quantity: 2 }, { name: "żółty ser", quantity: 12 }, { name: "mąka", quantity: 3 },
      { name: "MAX2", quantity: 1 }, { name: "mleko 3,2%", quantity: 1 },
    ]);
    expect(parseWritten("")).toEqual([]);
  });
});

describe("scoreList", () => {
  test("the real board as the official app read it: 3 missed, 2 of them shown", () => {
    const score = scoreList(board, [
      item("rodzynki"), item("MĄKA"), item("OLEJ"), item("JAJKA"), spot, item("CUKIER"), item("CYTRYNY"), spot, item("CEBULA"),
    ]);
    expect(score).toMatchObject({ missed: 3, shown: 2, falseSpots: 0, invented: 0 });
    expect(score.lines.map((line) => line.outcome)).toEqual(["right", "right", "right", "wrong", "lost", "right", "right", "lost", "right"]);
    expect(score.lines[3].phone).toEqual({ name: "JAJKA", quantity: 1 });
  });

  test("the real board as the dev app read it: olej lost too, and shown", () => {
    const rows = [item("rodzynki"), item("MĄKA"), spot, item("JAJKA"), spot, item("CUKIER"), item("CYTRYNY"), spot, item("CEBULA")];
    expect(scoreList(board, rows)).toMatchObject({ missed: 4, shown: 3, falseSpots: 0, invented: 0 });
  });

  test("a spot where nothing is written is false, an item nobody wrote is invented, a lost end has no spot", () => {
    expect(scoreList(board.slice(0, 3), [item("rodzynki"), spot, item("mąka"), item("olej")])).toMatchObject({ missed: 0, falseSpots: 1, invented: 0 });
    expect(scoreList(board.slice(0, 2), [item("rodzynki"), item("mąka"), item("XYZ")])).toMatchObject({ missed: 0, invented: 1 });
    expect(scoreList(board.slice(0, 3), [item("mąka"), item("olej")])).toMatchObject({ missed: 1, shown: 0, falseSpots: 0 });
  });

  test("a spot shows every line lost where it stands", () => {
    expect(scoreList(board, [item("rodzynki"), item("mąka"), spot, item("cukier"), item("cytryny"), item("pomidory"), item("cebula")]))
      .toMatchObject({ missed: 3, shown: 3, falseSpots: 0 });
  });

  test("a misread name is wrong, not lost; Polish letters and case don't count", () => {
    const score = scoreList(parseWritten("MASŁO\nsos\ncukeir"), [item("maslo"), item("Sok"), item("Cukier")]);
    expect(score.lines.map((line) => line.outcome)).toEqual(["right", "wrong", "right"]);
    expect(score).toMatchObject({ missed: 1, shown: 0, invented: 0 });
  });

  test("nothing read, nothing written", () => {
    expect(scoreList(board, [])).toMatchObject({ missed: 9, shown: 0, falseSpots: 0 });
    expect(scoreList([], [spot, item("ser")])).toMatchObject({ missed: 0, falseSpots: 1, invented: 1 });
  });
});

test("the verdict follows the decided limits", () => {
  expect(verdict(19, 30, 30)).toContain("too early");
  expect(verdict(20, 9, 0)).toContain("fewer than 10");
  expect(verdict(20, 10, 9)).toContain("90% of the missed lines or more");
  expect(verdict(20, 100, 89)).toContain("under 90%");
});

test("the report prints each line and the total", () => {
  const text = report([{ list: "01", score: scoreList(board.slice(3, 5), [item("JAJKA"), spot]) }]);
  expect(text).toMatch(/jajka 2x +wrong: JAJKA +no spot/);
  expect(text).toMatch(/masło +lost +spot/);
  expect(text).toContain("Total: 1 lists, 2 lines, missed 2, spots show 1 (50%), false spots 0, invented items 0");
});
