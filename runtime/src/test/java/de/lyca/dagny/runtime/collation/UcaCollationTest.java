// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.error.DynamicError;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class UcaCollationTest {

    private static Collation uca(String query) {
        return new UcaCollation("http://www.w3.org/2013/collation/UCA?" + query);
    }

    @Test
    void numericAndNamedStrengths() {
        assertThat(uca("lang=en;strength=primary;fallback=no").compare("abc", "aBC")).isZero();
        assertThat(uca("lang=en;strength=1;fallback=no").compare("abc", "aBC")).isZero();
        assertThat(uca("lang=en;strength=secondary;fallback=no").compare("abc", "aBC")).isZero();
        assertThat(uca("lang=en;strength=2;fallback=no").compare("abc", "aBC")).isZero();
        assertThat(uca("lang=en;strength=tertiary;fallback=no").compare("abc", "aBC")).isEqualTo(-1);
        assertThat(uca("lang=en;strength=3;fallback=no").compare("abc", "aBC")).isEqualTo(-1);
        assertThat(uca("lang=en;strength=4;fallback=no").compare("abc", "aBC")).isEqualTo(-1);
        assertThat(uca("lang=en;strength=5;fallback=no").compare("abc", "aBC")).isEqualTo(-1);
    }

    @Test
    void alternateShiftedAndNonIgnorable() {
        assertThat(uca("strength=primary").compare("abc123", "ABC 123")).isNotZero();
        for (int s = 1; s <= 3; s++) {
            assertThat(uca("lang=en;strength=" + s + ";alternate=shifted;fallback=no").compare("a-bc", "abc"))
                    .isZero();
        }
        for (int s = 4; s <= 5; s++) {
            assertThat(uca("lang=en;strength=" + s + ";alternate=shifted;fallback=no").compare("a-bc", "abc"))
                    .isEqualTo(-1);
        }
    }

    @Test
    void backwardsAndFrenchLocales() {
        assertThat(uca("lang=en;strength=secondary;fallback=no").compare("pêche", "péché")).isEqualTo(1);
        assertThat(uca("lang=en;strength=secondary;backwards=yes;fallback=no").compare("pêche", "péché")).isEqualTo(-1);
        assertThat(uca("strength=secondary;lang=fr;fallback=no").compare("pêche", "péché")).isEqualTo(1);
        assertThat(uca("strength=secondary;lang=fr-CA;fallback=no").compare("pêche", "péché")).isEqualTo(-1);
        assertThat(uca("strength=secondary;lang=fr-CA;backwards=no;fallback=no").compare("pêche", "péché")).isEqualTo(1);
    }

    @Test
    void caseLevelAndCaseFirst() {
        assertThat(uca("lang=en;strength=primary;caseLevel=yes;fallback=no").compare("Epee", "épee")).isEqualTo(1);
        assertThat(uca("lang=en;strength=primary;caseLevel=no;fallback=no").compare("Epee", "épee")).isZero();
        assertThat(uca("lang=en;strength=primary;caseLevel=yes;fallback=no").compare("Epee", "Épee")).isZero();
        assertThat(uca("lang=en;strength=secondary;caseLevel=yes;fallback=no").compare("Epee", "épee")).isEqualTo(-1);
        assertThat(uca("lang=en;caseFirst=upper;fallback=no").compare("ab", "Ab")).isEqualTo(1);
        assertThat(uca("lang=en;caseFirst=lower;fallback=no").compare("ab", "Ab")).isEqualTo(-1);
    }

    @Test
    void numericSorting() {
        assertThat(uca("lang=en;numeric=yes;fallback=no").compare("ab1a", "ab12a")).isEqualTo(-1);
        assertThat(uca("lang=en;numeric=yes;fallback=no").compare("ab2a", "ab12a")).isEqualTo(-1);
        assertThat(uca("lang=en;numeric=no;fallback=no").compare("ab1a", "ab12a")).isEqualTo(1);
    }

    @Test
    void reorderCodesAndValidation() {
        assertThat(uca("lang=en;strength=primary;reorder=punct,digit;fallback=no").compare(".123", "123")).isEqualTo(-1);
        assertThat(uca("lang=en;strength=primary;reorder=digit,punct;fallback=no").compare(".123", "123")).isEqualTo(1);
        assertThat(uca("lang=en;strength=primary;reorder=space,digit;fallback=no").compare(" 123", "123")).isEqualTo(-1);
        assertThat(uca("lang=en;strength=primary;reorder=digit,space;fallback=no").compare(" 123", "123")).isEqualTo(1);
        assertThat(uca("lang=en;strength=primary;reorder=currency,digit;fallback=no").compare("£123", "123")).isEqualTo(-1);
        assertThat(uca("lang=en;strength=primary;reorder=digit,currency;fallback=no").compare("£123", "123")).isEqualTo(1);
        assertThat(uca("lang=en;strength=primary;reorder=Latn,digit;fallback=no").compare("a123", "123")).isEqualTo(-1);
        assertThat(uca("lang=en;strength=primary;reorder=digit,Latn;fallback=no").compare("a123", "123")).isEqualTo(1);
    }

    @Test
    void strictFallbackRejectsUnknownParametersAndValues() {
        for (String query : new String[]{
                "fallback=no;keyword=unknown",
                "fallback=no;strength=unknown",
                "fallback=no;alternate=unknown",
                "fallback=no;backwards=unknown",
                "fallback=no;normalization=unknown",
                "fallback=no;caseLevel=unknown",
                "fallback=no;caseFirst=unknown",
                "fallback=no;numeric=unknown",
                "version=96.5;fallback=no",
                "fallback=no;reorder=Z,digit"
        }) {
            assertThatThrownBy(() -> uca(query))
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("FOCH0002");
        }

        // Lax fallback ignores unknown parameters/values
        assertThat(uca("keyword=unknown").compare("abc", "def")).isEqualTo(-1);
        assertThat(uca("version=unknown").compare("abc", "xyz")).isEqualTo(-1);
        assertThat(uca("fallback=unknown").compare("abc", "aBC")).isEqualTo(-1);
    }

    @Test
    void collationKeysMatchCompareSemantics() {
        Collation primary = uca("strength=primary");
        assertThat(Arrays.equals(primary.getCollationKey("abc123"), primary.getCollationKey("ABC123"))).isTrue();
        assertThat(Arrays.equals(primary.getCollationKey("abc123"), primary.getCollationKey("áBC123"))).isTrue();
        assertThat(Arrays.equals(primary.getCollationKey("abc123"), primary.getCollationKey("ABC 123"))).isFalse();

        Collation shifted = uca("strength=tertiary;alternate=shifted");
        assertThat(shifted.contains("a-bc", "abc")).isTrue();
        assertThat(shifted.substringAfter("a-bc-d", "abc")).isEqualTo("-d");
    }

    @Test
    void lazyLevelBuffersAndNormalizationFastPathHandleAllStrengthsAndEdgeCases() {
        String[] queries = {
                "lang=en;strength=primary;fallback=no",
                "lang=en;strength=primary;caseLevel=yes;fallback=no",
                "lang=de;strength=secondary;fallback=no",
                "lang=en;strength=secondary;caseLevel=yes;fallback=no",
                "lang=en;strength=tertiary;fallback=no",
                "lang=en;strength=quaternary;alternate=shifted;fallback=no",
                "lang=en;strength=identical;normalization=yes;fallback=no",
                "lang=en;strength=secondary;normalization=yes;fallback=no"
        };
        String[] inputs = {
                "",
                "plainAscii",
                "PlainASCII",
                "\u0301",
                "e\u0301",
                "\u00e9",
                "Straße-01",
                "Strasse-01",
                "😀test",
                "😀Test"
        };
        for (String q : queries) {
            Collation c = uca(q);
            for (String a : inputs) {
                byte[] ka = c.getCollationKey(a);
                assertThat(ka).isNotNull();
                for (String b : inputs) {
                    byte[] kb = c.getCollationKey(b);
                    int keyCmp = Integer.signum(Arrays.compareUnsigned(ka, kb));
                    assertThat(c.compare(a, b))
                            .as("key vs compare mismatch for %s: '%s' vs '%s'", q, a, b)
                            .isEqualTo(keyCmp);
                }
            }
        }

        // Primary without caseLevel must not contain any 0x00 level separator byte
        Collation primaryOnly = uca("lang=en;strength=primary;caseLevel=no;fallback=no");
        byte[] primaryKey = primaryOnly.getCollationKey("HelloWorld");
        for (byte b : primaryKey) {
            assertThat(b).isNotZero();
        }

        // Normalization=yes: ASCII fast path and NFD/NFC equivalence
        Collation normIdentical = uca("lang=en;strength=identical;normalization=yes;fallback=no");
        assertThat(normIdentical.compare("abc", "abc")).isZero();
        assertThat(normIdentical.compare("caf\u00e9", "cafe\u0301")).isZero();
        assertThat(normIdentical.compare("abc", "abd")).isEqualTo(-1);
    }

    @Test
    void substringMatchingAcrossAllStrengthsAndCaseOptions() {
        Collation primary = uca("lang=en;strength=primary;fallback=no");
        assertThat(primary.contains("Café", "afe")).isTrue();
        assertThat(primary.startsWith("Éclair", "ec")).isTrue();
        assertThat(primary.endsWith("Café", "FE")).isTrue();
        assertThat(primary.substringBefore("Café!", "FE")).isEqualTo("Ca");
        assertThat(primary.substringAfter("Café!", "FE")).isEqualTo("!");
        assertThat(primary.indexOf("Café!", "FE")).isEqualTo(2);

        Collation secondary = uca("lang=en;strength=secondary;fallback=no");
        assertThat(secondary.contains("Café", "afe")).isFalse();
        assertThat(secondary.contains("Café", "AFÉ")).isTrue();
        assertThat(secondary.substringBefore("Café!", "FÉ")).isEqualTo("Ca");
        assertThat(secondary.substringAfter("Café!", "FÉ")).isEqualTo("!");

        Collation tertiary = uca("lang=en;strength=tertiary;fallback=no");
        assertThat(tertiary.contains("Café", "AFÉ")).isFalse();
        assertThat(tertiary.contains("Café", "afé")).isTrue();

        Collation caseLevel = uca("lang=en;strength=primary;caseLevel=yes;fallback=no");
        assertThat(caseLevel.contains("xÉpeey", "Epee")).isTrue();
        assertThat(caseLevel.contains("xépeey", "Epee")).isFalse();
        assertThat(caseLevel.substringBefore("xÉpeey", "Epee")).isEqualTo("x");
        assertThat(caseLevel.substringAfter("xÉpeey", "Epee")).isEqualTo("y");

        Collation caseFirstUpper = uca("lang=en;strength=tertiary;caseFirst=upper;fallback=no");
        assertThat(caseFirstUpper.contains("aBc", "Bc")).isTrue();
        assertThat(caseFirstUpper.contains("aBc", "bc")).isFalse();

        Collation identical = uca("lang=en;strength=identical;fallback=no");
        assertThat(identical.contains("Café", "afé")).isTrue();
        assertThat(identical.contains("Café", "afe\u0301")).isFalse();
        assertThat(identical.startsWith("Café", "Ca")).isTrue();
        assertThat(identical.endsWith("Café", "fé")).isTrue();
    }

    @Test
    void substringMatchingWithAlternateShiftedBlankedAndIgnorables() {
        Collation shifted3 = uca("lang=en;strength=tertiary;alternate=shifted;fallback=no");
        assertThat(shifted3.contains("-a-b-c-", "abc")).isTrue();
        assertThat(shifted3.startsWith("-a-bc", "abc")).isTrue();
        assertThat(shifted3.endsWith("a-bc-", "abc")).isTrue();
        assertThat(shifted3.substringBefore("x-abc", "abc")).isEqualTo("x");
        assertThat(shifted3.substringAfter("a-bc-d", "abc")).isEqualTo("-d");
        assertThat(shifted3.indexOf("x-abc", "abc")).isEqualTo(1);
        // Ignorable-only needle behaves like empty string per F&O 3.1
        assertThat(shifted3.contains("abc", "-")).isTrue();
        assertThat(shifted3.startsWith("abc", "-")).isTrue();
        assertThat(shifted3.endsWith("abc", "-")).isTrue();
        assertThat(shifted3.substringBefore("abc", "-")).isEqualTo("");
        assertThat(shifted3.substringAfter("abc", "-")).isEqualTo("abc");
        assertThat(shifted3.indexOf("abc", "-")).isEqualTo(0);

        Collation shifted4 = uca("lang=en;strength=quaternary;alternate=shifted;fallback=no");
        assertThat(shifted4.contains("a-bc", "abc")).isFalse();
        assertThat(shifted4.startsWith("-abc", "abc")).isFalse();
        assertThat(shifted4.endsWith("abc-", "abc")).isFalse();
        assertThat(shifted4.substringBefore("x-abc", "abc")).isEqualTo("x-");
        assertThat(shifted4.contains("a-bc", "-")).isTrue();
        assertThat(shifted4.substringBefore("a-bc", "-")).isEqualTo("a");
        assertThat(shifted4.substringAfter("a-bc", "-")).isEqualTo("bc");
        assertThat(shifted4.contains("abc", "-")).isFalse();

        Collation blanked4 = uca("lang=en;strength=quaternary;alternate=blanked;fallback=no");
        assertThat(blanked4.contains("a-bc", "abc")).isTrue();
        assertThat(blanked4.startsWith("-abc", "abc")).isTrue();
        assertThat(blanked4.endsWith("abc-", "abc")).isTrue();
        assertThat(blanked4.substringAfter("a-bc-d", "abc")).isEqualTo("-d");
    }

    @Test
    void substringMatchingWithBackwardsAndNormalization() {
        Collation backwards = uca("lang=fr-CA;strength=secondary;backwards=yes;fallback=no");
        assertThat(backwards.contains("xxpêcheyy", "PÊCHE")).isTrue();
        assertThat(backwards.contains("xxpêcheyy", "péché")).isFalse();
        assertThat(backwards.substringBefore("xxpêcheyy", "PÊCHE")).isEqualTo("xx");
        assertThat(backwards.substringAfter("xxpêcheyy", "PÊCHE")).isEqualTo("yy");

        Collation normSec = uca("lang=en;strength=secondary;normalization=yes;fallback=no");
        assertThat(normSec.contains("caf\u00e9!", "fe\u0301")).isTrue();
        assertThat(normSec.substringBefore("caf\u00e9!", "fe\u0301")).isEqualTo("ca");
        assertThat(normSec.substringAfter("caf\u00e9!", "fe\u0301")).isEqualTo("!");
        assertThat(normSec.indexOf("caf\u00e9!", "fe\u0301")).isEqualTo(2);

        assertThat(normSec.contains("cafe\u0301!", "f\u00e9")).isTrue();
        assertThat(normSec.substringBefore("cafe\u0301!", "f\u00e9")).isEqualTo("ca");
        assertThat(normSec.substringAfter("cafe\u0301!", "f\u0301")).isEqualTo("");
        assertThat(normSec.substringAfter("cafe\u0301!", "f\u00e9")).isEqualTo("!");

        // Precomposed é cannot be split to match plain "fe" at secondary strength
        assertThat(normSec.contains("caf\u00e9!", "fe")).isFalse();
        // Decomposed e + \u0301 has a char boundary after 'e'
        assertThat(normSec.contains("cafe\u0301!", "fe")).isTrue();
        assertThat(normSec.substringAfter("cafe\u0301!", "fe")).isEqualTo("\u0301!");

        // Canonical reordering of combining marks (U+0301 ccc=230, U+0323 ccc=220)
        assertThat(normSec.contains("xa\u0301\u0323y", "a\u0323\u0301")).isTrue();
        assertThat(normSec.substringBefore("xa\u0301\u0323y", "a\u0323\u0301")).isEqualTo("x");
        assertThat(normSec.substringAfter("xa\u0301\u0323y", "a\u0323\u0301")).isEqualTo("y");

        // Identical strength + normalization=yes
        Collation normId = uca("lang=en;strength=identical;normalization=yes;fallback=no");
        assertThat(normId.contains("caf\u00e9!", "fe\u0301")).isTrue();
        assertThat(normId.substringBefore("caf\u00e9!", "fe\u0301")).isEqualTo("ca");
        assertThat(normId.substringAfter("caf\u00e9!", "fe\u0301")).isEqualTo("!");
        assertThat(normId.startsWith("caf\u00e9!", "cafe\u0301")).isTrue();
        assertThat(normId.endsWith("cafe\u0301", "f\u00e9")).isTrue();
    }

    @Test
    void substringMatchingWithExpansionsContractionsAndNumericRuns() {
        // Expansion: German ß <-> ss at primary/secondary strength
        Collation deSec = uca("lang=de;strength=secondary;fallback=no");
        assertThat(deSec.compare("ß", "ss")).isZero();
        assertThat(deSec.contains("Straße", "ss")).isTrue();
        assertThat(deSec.substringBefore("Straße", "ss")).isEqualTo("Stra");
        assertThat(deSec.substringAfter("Straße", "ss")).isEqualTo("e");
        assertThat(deSec.contains("Strasse", "ß")).isTrue();
        assertThat(deSec.substringBefore("Strasse", "ß")).isEqualTo("Stra");
        assertThat(deSec.substringAfter("Strasse", "ß")).isEqualTo("e");
        assertThat(deSec.startsWith("Sstrasse", "ß")).isTrue();
        assertThat(deSec.endsWith("Strass", "ß")).isTrue();
        // Indivisible expansion cannot be split mid-character
        assertThat(deSec.contains("traße", "s")).isFalse();

        // Contraction: Czech "ch" is a single collation unit
        Collation csPrim = uca("lang=cs;strength=primary;fallback=no");
        assertThat(csPrim.contains("achar", "ch")).isTrue();
        assertThat(csPrim.substringBefore("achar", "ch")).isEqualTo("a");
        assertThat(csPrim.substringAfter("achar", "ch")).isEqualTo("ar");
        assertThat(csPrim.contains("achar", "c")).isFalse();
        assertThat(csPrim.contains("achar", "h")).isFalse();

        // Numeric runs (numeric=yes)
        Collation num = uca("lang=en;numeric=yes;fallback=no");
        assertThat(num.contains("item0012x", "12")).isTrue();
        assertThat(num.substringBefore("item0012x", "12")).isEqualTo("item");
        assertThat(num.substringAfter("item0012x", "12")).isEqualTo("x");
        assertThat(num.contains("a123b", "23")).isTrue();
        assertThat(num.substringBefore("a123b", "23")).isEqualTo("a1");
        assertThat(num.substringAfter("a123b", "23")).isEqualTo("b");
        assertThat(num.contains("a123b", "23b")).isTrue();
        assertThat(num.substringBefore("a123b", "23b")).isEqualTo("a1");
        assertThat(num.contains("a123b", "a12")).isTrue();
        assertThat(num.substringAfter("a123b", "a12")).isEqualTo("3b");
        assertThat(num.contains("a005b", "5")).isTrue();
        assertThat(num.substringBefore("a005b", "5")).isEqualTo("a");
        assertThat(num.startsWith("00123a", "12")).isTrue();
        assertThat(num.startsWith("00123a", "0")).isTrue();
        assertThat(num.startsWith("123a", "0")).isFalse();
        assertThat(num.endsWith("a123", "23")).isTrue();
        assertThat(num.endsWith("a1200", "0")).isTrue();
        assertThat(num.endsWith("a123", "0")).isFalse();
    }

    @Test
    void differentialEquivalenceAgainstBruteForceOracle() {
        String[] queries = {
                "lang=en;strength=primary;fallback=no",
                "lang=en;strength=secondary;fallback=no",
                "lang=en;strength=tertiary;fallback=no",
                "lang=en;strength=quaternary;fallback=no",
                "lang=en;strength=identical;fallback=no",
                "lang=en;strength=primary;caseLevel=yes;fallback=no",
                "lang=en;strength=tertiary;alternate=shifted;fallback=no",
                "lang=en;strength=quaternary;alternate=shifted;fallback=no",
                "lang=en;strength=quaternary;alternate=blanked;fallback=no",
                "lang=fr-CA;strength=secondary;backwards=yes;fallback=no",
                "lang=en;strength=secondary;normalization=yes;fallback=no",
                "lang=en;numeric=yes;fallback=no"
        };
        String[] sources = {
                "", "a", "abc", "a-bc-d", "-a-b-", "x-abc", "caf\u00e9!", "cafe\u0301!",
                "e\u0301\u0302x", "a0012b", "a123b", "000", "A-b-C", "Straße", "Strasse"
        };
        String[] needles = {
                "", "a", "A", "ab", "abc", "fe", "f\u00e9", "fe\u0301", "\u0301",
                "12", "012", "23", "23b", "a12", "0", "ss", "ß", "b-c"
        };

        for (String q : queries) {
            Collation c = uca(q);
            for (String src : sources) {
                for (String sub : needles) {
                    boolean ignorableNeedle = !sub.isEmpty() && c.compare("", sub) == 0;
                    if (ignorableNeedle) {
                        assertThat(c.contains(src, sub)).as("ignorable contains %s src=%s sub=%s", q, src, sub).isTrue();
                        assertThat(c.startsWith(src, sub)).as("ignorable startsWith %s src=%s sub=%s", q, src, sub).isTrue();
                        assertThat(c.endsWith(src, sub)).as("ignorable endsWith %s src=%s sub=%s", q, src, sub).isTrue();
                        continue;
                    }
                    int[] oracle = bruteForceFind(c, src, sub);
                    assertThat(c.contains(src, sub))
                            .as("contains %s src=%s sub=%s", q, src, sub)
                            .isEqualTo(oracle != null);
                    assertThat(c.startsWith(src, sub))
                            .as("startsWith %s src=%s sub=%s", q, src, sub)
                            .isEqualTo(bruteForceStartsWith(c, src, sub));
                    assertThat(c.endsWith(src, sub))
                            .as("endsWith %s src=%s sub=%s", q, src, sub)
                            .isEqualTo(bruteForceEndsWith(c, src, sub));
                    String expectedBefore = (oracle == null || sub.isEmpty() || src.isEmpty())
                            ? "" : src.substring(0, oracle[0]);
                    String expectedAfter = src.isEmpty() ? ""
                            : (sub.isEmpty() ? src : (oracle == null ? "" : src.substring(oracle[1])));
                    int expectedIdx = sub.isEmpty() ? 0 : (oracle == null ? -1 : oracle[0]);
                    assertThat(c.substringBefore(src, sub))
                            .as("substringBefore %s src=%s sub=%s", q, src, sub)
                            .isEqualTo(expectedBefore);
                    assertThat(c.substringAfter(src, sub))
                            .as("substringAfter %s src=%s sub=%s", q, src, sub)
                            .isEqualTo(expectedAfter);
                    assertThat(c.indexOf(src, sub))
                            .as("indexOf %s src=%s sub=%s", q, src, sub)
                            .isEqualTo(expectedIdx);
                }
            }
        }
    }

    @Test
    void linearPerformanceNoCubicBlowupOn4000CharStrings() {
        String base4k = "ab".repeat(2000);
        String withEndMatch = "ab".repeat(1995) + "XYZneedle";
        String adversarialCase = "A".repeat(4000);
        String adversarialNeed = "a".repeat(2000);
        String hyphens4k = "-".repeat(4000);
        String hyphens1k = "-".repeat(1000);

        Collation primary = uca("lang=en;strength=primary;fallback=no");
        Collation tertiary = uca("lang=en;strength=tertiary;fallback=no");
        Collation shifted3 = uca("lang=en;strength=tertiary;alternate=shifted;fallback=no");
        Collation shifted4 = uca("lang=en;strength=quaternary;alternate=shifted;fallback=no");
        Collation numeric = uca("lang=en;numeric=yes;fallback=no");

        // Warmup JIT so C1/C2 compiles the hot collation-unit loops before timing
        String warmStr = "ab".repeat(100) + "XYZneedle";
        for (int w = 0; w < 5; w++) {
            primary.contains(warmStr, "xyzneedle");
            tertiary.contains("A".repeat(100), "a".repeat(50));
            shifted3.contains(warmStr, "X-Y-Z-needle");
            shifted4.contains("-".repeat(100), "-".repeat(20));
            numeric.contains("x123".repeat(25) + "y9999", "9999");
        }

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            long t0 = System.nanoTime();
            // Primary: no match & end match on 4000-char strings
            assertThat(primary.contains(base4k, "xyzneedle")).isFalse();
            assertThat(primary.contains(withEndMatch, "xyzneedle")).isTrue();
            assertThat(primary.startsWith(base4k, "ab".repeat(10))).isTrue();
            assertThat(primary.startsWith(base4k, "xyz")).isFalse();
            assertThat(primary.endsWith(withEndMatch, "xyzneedle")).isTrue();
            assertThat(primary.endsWith(base4k, "xyz")).isFalse();
            assertThat(primary.substringBefore(withEndMatch, "xyzneedle")).hasSize(3990);
            assertThat(primary.substringAfter(withEndMatch, "xyzneedle")).isEmpty();
            assertThat(primary.indexOf(withEndMatch, "xyzneedle")).isEqualTo(3990);
            long primaryMs = (System.nanoTime() - t0) / 1_000_000L;
            assertThat(primaryMs).as("All primary 4000-char operations must complete in < 500ms").isLessThan(500L);

            long t1 = System.nanoTime();
            // Adversarial L1-identical / L3-different 4000-char string (would be O(N*M) with L1-only KMP)
            assertThat(tertiary.contains(adversarialCase, adversarialNeed)).isFalse();
            // Shifted & quaternary 4000-char strings
            assertThat(shifted3.contains(withEndMatch, "X-Y-Z-needle")).isTrue();
            assertThat(shifted4.contains(hyphens4k, hyphens1k)).isTrue();
            assertThat(shifted4.contains(hyphens4k, hyphens1k + "!")).isFalse();
            // Numeric 4000-char string
            String num4k = "x123".repeat(999) + "y9999";
            assertThat(numeric.contains(num4k, "9999")).isTrue();
            assertThat(numeric.contains(num4k, "8888")).isFalse();
            long specialMs = (System.nanoTime() - t1) / 1_000_000L;
            assertThat(specialMs).as("Adversarial/shifted/numeric 4000-char operations must complete in < 500ms")
                    .isLessThan(500L);
        });
    }

    @Test
    void concurrentVirtualThreadsBuildKeysAndMatchWithoutLocking() throws Exception {
        Collation shifted = uca("lang=en;strength=secondary;alternate=shifted;fallback=no");
        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Void>> futures = new ArrayList<>();
            for (int t = 0; t < 32; t++) {
                final int id = t;
                futures.add(exec.submit(() -> {
                    String src = "prefix-" + "ab-".repeat(100) + "Target" + id + "-suffix";
                    String needle = "target" + id;
                    assertThat(shifted.contains(src, needle)).isTrue();
                    assertThat(shifted.substringAfter(src, needle)).isEqualTo("-suffix");
                    assertThat(shifted.getCollationKey(src)).isNotEmpty();
                    return null;
                }));
            }
            for (Future<Void> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        }
    }

    private static int[] bruteForceFind(Collation c, String source, String substring) {
        if (substring.isEmpty()) return new int[]{0, 0};
        if (source.isEmpty()) return null;
        int len = source.length();
        for (int start = 0; start < len; ) {
            int step = Character.charCount(source.codePointAt(start));
            for (int end = start + step; end <= len; ) {
                if (c.compare(source.substring(start, end), substring) == 0) {
                    return new int[]{start, end};
                }
                if (end == len) break;
                end += Character.charCount(source.codePointAt(end));
            }
            start += step;
        }
        return null;
    }

    private static boolean bruteForceStartsWith(Collation c, String source, String prefix) {
        if (prefix.isEmpty()) return true;
        if (source.isEmpty()) return false;
        int len = source.length();
        for (int end = 0; end < len; ) {
            end += Character.charCount(source.codePointAt(end));
            if (c.compare(source.substring(0, end), prefix) == 0) return true;
        }
        return false;
    }

    private static boolean bruteForceEndsWith(Collation c, String source, String suffix) {
        if (suffix.isEmpty()) return true;
        if (source.isEmpty()) return false;
        int len = source.length();
        for (int start = 0; start < len; ) {
            if (c.compare(source.substring(start), suffix) == 0) return true;
            start += Character.charCount(source.codePointAt(start));
        }
        return false;
    }
}
