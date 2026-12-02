// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import org.junit.jupiter.api.Test;

class DateTimePictureFormatterTest {

    @Test
    void testFractionalSecondsTruncationAndDigitFamilies() {
        Sequence t = TimeValue.of("09:15:06.456");
        assertThat(DateTimeFunctions.formatTime(t, StringValue.of("[H]:[m]:[s].[f,1-1]"), null, null, null).head().stringValue())
                .isEqualTo("9:15:06.4");
        assertThat(DateTimeFunctions.formatTime(t, StringValue.of("[H]:[m]:[s].[f01]"), null, null, null).head().stringValue())
                .isEqualTo("9:15:06.45");
        assertThat(DateTimeFunctions.formatTime(t, StringValue.of("[f,*-2]"), null, null, null).head().stringValue())
                .isEqualTo("45");
        assertThat(DateTimeFunctions.formatTime(t, StringValue.of("[f\u0E50\u0E50\u0E50]"), null, null, null).head().stringValue())
                .isEqualTo("\u0E54\u0E55\u0E56");
        assertThat(DateTimeFunctions.formatTime(t, StringValue.of("[H\u0660]:[m\u0660]:[s\u0660\u0660]:[f\u0660\u0660\u0660]"), null, null, null).head().stringValue())
                .isEqualTo("\u0669:\u0661\u0665:\u0660\u0666:\u0664\u0665\u0666");
    }

    @Test
    void testRomanWidthGroupingSeparatorsAndIsoWeekOfMonth() {
        Sequence dt1004 = DateTimeValue.of("1004-01-01T12:00:00");
        assertThat(DateTimeFunctions.formatDateTime(dt1004, StringValue.of("[Yi,4-4]"), null, null, null).head().stringValue())
                .isEqualTo("miv ");

        Sequence d2012 = DateValue.of("2012-05-18");
        assertThat(DateTimeFunctions.formatDate(d2012, StringValue.of("[Y9;999]"), null, null, null).head().stringValue())
                .isEqualTo("2;012");
        assertThat(DateTimeFunctions.formatDate(d2012, StringValue.of("[Y9,99-9,*]"), null, null, null).head().stringValue())
                .isEqualTo("2,01-2");
        assertThat(DateTimeFunctions.formatDate(d2012, StringValue.of("[Y9999,25]"), null, null, null).head().stringValue())
                .isEqualTo("0000000000000000000002012");

        // ISO week within month on boundaries (Bug 21370)
        assertThat(DateTimeFunctions.formatDateTime(DateTimeValue.of("2006-01-01T12:00:00"), StringValue.of("[w]"), null, StringValue.of("ISO"), null).head().stringValue())
                .isEqualTo("5");
        assertThat(DateTimeFunctions.formatDateTime(DateTimeValue.of("2007-07-01T12:00:00"), StringValue.of("[w]"), null, StringValue.of("ISO"), null).head().stringValue())
                .isEqualTo("5");
        assertThat(DateTimeFunctions.formatDate(DateValue.of("2006-04-03"), StringValue.of("[w]"), null, StringValue.of("ISO"), null).head().stringValue())
                .isEqualTo("1");
    }

    @Test
    void testTimezoneFormatsMilitaryAndPlaceDst() {
        Sequence dUtc = DateValue.of("1985-03-01Z");
        assertThat(DateTimeFunctions.formatDate(dUtc, StringValue.of("[ZZ]"), null, null, null).head().stringValue())
                .isEqualTo("Z");
        assertThat(DateTimeFunctions.formatDate(DateValue.of("1987-12-13"), StringValue.of("[ZZ]"), null, null, null).head().stringValue())
                .isEqualTo("J");
        assertThat(DateTimeFunctions.formatDate(dUtc, StringValue.of("[z00]"), null, null, null).head().stringValue())
                .isEqualTo("GMT+00");
        assertThat(DateTimeFunctions.formatDate(dUtc, StringValue.of("[z00~00]"), null, null, null).head().stringValue())
                .isEqualTo("GMT+00~00");
        assertThat(DateTimeFunctions.formatDate(dUtc, StringValue.of("[Z999]"), null, null, null).head().stringValue())
                .isEqualTo("+000");
        assertThat(DateTimeFunctions.formatDate(dUtc, StringValue.of("[Z0t]"), null, null, null).head().stringValue())
                .isEqualTo("Z");

        Sequence dIst = DateValue.of("2012-05-18+05:30");
        assertThat(DateTimeFunctions.formatDate(dIst, StringValue.of("[Z\u0660\u0660:\u0660\u0660]"), null, null, null).head().stringValue())
                .isEqualTo("+\u0660\u0665:\u0663\u0660");
        assertThat(DateTimeFunctions.formatDate(dIst, StringValue.of("[Z\uD801\uDCA1:\uD801\uDCA0\uD801\uDCA1]"), null, null, null).head().stringValue())
                .isEqualTo("+\uD801\uDCA5:\uD801\uDCA3\uD801\uDCA0");

        Sequence winter = DateTimeValue.of("2015-02-15T12:00:00Z");
        Sequence summer = DateTimeValue.of("2015-08-15T12:00:00Z");
        assertThat(DateTimeFunctions.formatDateTime(winter, StringValue.of("[H01]:[m01] [ZN]"), StringValue.of("en"), null, StringValue.of("America/New_York")).head().stringValue())
                .isEqualTo("07:00 EST");
        assertThat(DateTimeFunctions.formatDateTime(summer, StringValue.of("[H01]:[m01] [ZN]"), StringValue.of("en"), null, StringValue.of("America/New_York")).head().stringValue())
                .isEqualTo("08:00 EDT");
        assertThat(DateTimeFunctions.formatDateTime(summer, StringValue.of("[H01]:[m01] [ZN]"), StringValue.of("en"), null, StringValue.of("Europe/Paris")).head().stringValue())
                .isEqualTo("14:00 CEST");
    }

    @Test
    void testCalendarAndPictureValidationErrors() {
        Sequence d = DateValue.of("2012-05-18");
        assertThatThrownBy(() -> DateTimeFunctions.formatDate(d, StringValue.of("[Y999#]"), null, null, null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOFD1340");
        assertThatThrownBy(() -> DateTimeFunctions.formatDate(d, StringValue.of("[Y##9#]"), null, null, null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOFD1340");
        assertThatThrownBy(() -> DateTimeFunctions.formatDate(d, StringValue.of("[M01]"), StringValue.of("en"), StringValue.of("Q{}ZODIAC"), null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOFD1340");
        assertThatThrownBy(() -> DateTimeFunctions.formatDate(d, StringValue.of("[M01]"), StringValue.of("en"), StringValue.of(":w"), null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOFD1340");
        assertThatThrownBy(() -> DateTimeFunctions.formatDate(d, StringValue.of("[H]"), StringValue.of("en"), null, null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOFD1350");
        assertThat(DateTimeFunctions.formatDate(d, StringValue.of("[M01]"), StringValue.of("en"), StringValue.of("Q{}ISO"), null).head().stringValue())
                .isEqualTo("05");
    }
}
