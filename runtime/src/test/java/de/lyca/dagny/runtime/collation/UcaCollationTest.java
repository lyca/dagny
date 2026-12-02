// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
                    .isInstanceOf(XsltDynamicError.class)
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
}
