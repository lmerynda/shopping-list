import { describe, expect, test } from "vitest";
import { GROCERY_WORDS, ItemSpelling, foldForMatch, foldForSuggestion, respellDictionary, spellItemName, suggestionMatches } from "../src/lib/itemSpelling";

describe("spellItemName", () => {
  test("words written without Polish letters take their Polish spelling in their own case", () => {
    expect(spellItemName("Maka")).toBe("Mąka");
    expect(spellItemName("MAKA")).toBe("MĄKA");
    expect(spellItemName("maka")).toBe("mąka");
    expect(spellItemName("MASLO")).toBe("MASŁO");
    expect(spellItemName("maslanka")).toBe("maślanka");
    expect(spellItemName("Sol")).toBe("Sól");
    expect(spellItemName("ZELATYNA")).toBe("ŻELATYNA");
    expect(spellItemName("Kawał miesa")).toBe("Kawał mięsa");
    expect(spellItemName("Mieso")).toBe("Mięso");
  });

  test("one swap of neighbouring letters in a word of four letters or more is fixed", () => {
    expect(spellItemName("Cukeir")).toBe("Cukier");
    expect(spellItemName("MLEOK")).toBe("MLEKO");
    expect(spellItemName("Pomidroy")).toBe("Pomidory");
    expect(spellItemName("Malso")).toBe("Masło");
    expect(spellItemName("Sre")).toBe("Sre"); // three letters: a swap is two of them
  });

  test("dictionary words, inflected words and unknown names stay as written", () => {
    for (const name of ["Mąka", "mLEKO", "CUKIER", "Ser", "Seler", "kasza", "kasze", "kawa", "ryby", "serki", "Mleczko", "Cebulka", "jabłek", "BATERIE AA", "Pampers 4", "2x", "", "   ", "Mąka, cukier", "牛乳"]) {
      expect(spellItemName(name)).toBe(name);
    }
  });

  test("each word of a longer name is spelled and the spacing kept; only ASCII whitespace separates words", () => {
    expect(spellItemName("MASLO  ROSLINNE")).toBe("MASŁO  ROSLINNE");
    expect(spellItemName("Maka tortowa\tCukeir")).toBe("Mąka tortowa\tCukier");
    // As in the Kotlin port (Java's \S): a no-break space joins two words into one that is no plain word.
    expect(spellItemName("Maka tortowa")).toBe("Maka tortowa");
  });

  test("a swap that fits two words takes neither; words that fold alike are neither taken", () => {
    expect(new ItemSpelling(["abdc"]).spell("abcd")).toBe("abdc");
    expect(new ItemSpelling(["abdc", "bacd"]).spell("abcd")).toBe("abcd");
    expect(new ItemSpelling(["łaska", "laska"]).spell("Laska")).toBe("Laska");
    expect(new ItemSpelling(["łaska"]).spell("LASKA")).toBe("ŁASKA");
  });

  test("spelling twice changes nothing more", () => {
    for (const word of GROCERY_WORDS) {
      const once = spellItemName(foldForMatch(word));
      expect(spellItemName(once)).toBe(once);
    }
  });
});

describe("respellDictionary", () => {
  test("entries are respelled and merged keeping the higher count and the latest use", () => {
    const entries = [
      { name: "Maka", normalizedName: "maka", useCount: 3, lastUsedAt: "2026-12-01T10:00:00.000Z" },
      { name: "Mąka", normalizedName: "mąka", useCount: 1, lastUsedAt: "2026-11-01T10:00:00.000Z" },
      { name: "Cukeir", normalizedName: "cukeir", useCount: 2, lastUsedAt: "2026-12-10T10:00:00.000Z" },
      { name: "Ser", normalizedName: "ser", useCount: 6, lastUsedAt: "2026-12-12T11:00:00.000Z" },
      { name: "Seler", normalizedName: "seler", useCount: 5, lastUsedAt: "2026-12-12T10:00:00.000Z" },
    ];
    const cleaned = respellDictionary(entries);
    expect(cleaned).toEqual([
      { name: "Mąka", normalizedName: "mąka", useCount: 3, lastUsedAt: "2026-12-01T10:00:00.000Z" },
      { name: "Cukier", normalizedName: "cukier", useCount: 2, lastUsedAt: "2026-12-10T10:00:00.000Z" },
      { name: "Ser", normalizedName: "ser", useCount: 6, lastUsedAt: "2026-12-12T11:00:00.000Z" },
      { name: "Seler", normalizedName: "seler", useCount: 5, lastUsedAt: "2026-12-12T10:00:00.000Z" },
    ]);
    expect(respellDictionary(cleaned)).toEqual(cleaned);
    expect(respellDictionary([])).toEqual([]);
  });
});

describe("suggestionMatches", () => {
  test("Polish letters and case fold on both sides of the prefix", () => {
    expect(suggestionMatches("mak", "Mąka")).toBe(true);
    expect(suggestionMatches("mą", "Mąka")).toBe(true);
    expect(suggestionMatches("MĄKA", "mąka")).toBe(true);
    expect(suggestionMatches("sol", "Sól")).toBe(true);
    expect(suggestionMatches("maslo", "Masło")).toBe(true);
    expect(suggestionMatches("łos", "ŁOSOŚ")).toBe(true);
    expect(suggestionMatches("zolty s", "Żółty ser")).toBe(true);
    expect(suggestionMatches("", "Mąka")).toBe(true);
  });

  test("a typo the save corrects finds the item it becomes", () => {
    expect(suggestionMatches("cukeir", "Cukier")).toBe(true);
    expect(suggestionMatches("CUKEIR", "Cukier")).toBe(true);
    expect(suggestionMatches("malso", "Masło")).toBe(true);
    expect(suggestionMatches("malso", "Masło roślinne")).toBe(true);
    expect(suggestionMatches("kawal miesa", "Kawał mięsa")).toBe(true);
    // Only a whole mistyped word is corrected, as on save: a partial one or an unknown word finds nothing new.
    expect(suggestionMatches("cuke", "Cukier")).toBe(false);
    expect(suggestionMatches("cukeir", "Cukierki")).toBe(true);
    expect(suggestionMatches("kawa", "Kawał mięsa")).toBe(true);
    expect(suggestionMatches("zzzq", "Cukier")).toBe(false);
  });

  test("it is still a prefix of the whole name, spaces and punctuation included", () => {
    expect(suggestionMatches("ka", "Mąka")).toBe(false);
    expect(suggestionMatches("makaa", "Mąka")).toBe(false);
    expect(suggestionMatches("sole", "Sól")).toBe(false);
    expect(suggestionMatches("zoltys", "Żółty ser")).toBe(false);
    expect(suggestionMatches("pampers4", "Pampers 4")).toBe(false);
  });

  test("the fold keeps spaces, digits and punctuation and drops only accents", () => {
    expect(foldForSuggestion("  Mąka   TORTOWA ")).toBe("maka tortowa");
    expect(foldForSuggestion("Żółć, łosoś 2x")).toBe("zolc, losos 2x");
    expect(foldForSuggestion("Crème fraîche")).toBe("creme fraiche");
    expect(foldForSuggestion("牛乳")).toBe("牛乳");
    expect(foldForSuggestion("")).toBe("");
  });
});
