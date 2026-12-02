// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Immutable dynamic context containing execution-specific properties with fixed
 * timestamp and timezone per transformation.
 *
 * @param currentDateTime    Fixed execution date/time for fn:current-date-time().
 * @param implicitTimezone   Fixed timezone for fn:implicit-timezone().
 * @param baseUri            Dynamic base URI.
 * @param currentOutputUri   Current output URI for fn:current-output-uri().
 */
public record DynamicContext(
        OffsetDateTime currentDateTime,
        ZoneOffset implicitTimezone,
        String baseUri,
        String currentOutputUri
) {
    public DynamicContext {
        if (currentDateTime == null) {
            currentDateTime = OffsetDateTime.now();
        }
        if (implicitTimezone == null) {
            implicitTimezone = currentDateTime.getOffset();
        }
    }

    public static DynamicContext standard() {
        OffsetDateTime now = OffsetDateTime.now();
        return new DynamicContext(now, now.getOffset(), null, null);
    }

    public static DynamicContext of(OffsetDateTime currentDateTime, ZoneOffset implicitTimezone, String baseUri) {
        return new DynamicContext(currentDateTime, implicitTimezone, baseUri, null);
    }

    public DynamicContext withBaseUri(String newBaseUri) {
        return new DynamicContext(this.currentDateTime, this.implicitTimezone, newBaseUri, this.currentOutputUri);
    }

    public DynamicContext withCurrentOutputUri(String newOutputUri) {
        return new DynamicContext(this.currentDateTime, this.implicitTimezone, this.baseUri, newOutputUri);
    }

    public DynamicContext withCurrentDateTime(OffsetDateTime newCurrentDateTime) {
        return new DynamicContext(newCurrentDateTime, this.implicitTimezone, this.baseUri, this.currentOutputUri);
    }

    public DynamicContext withImplicitTimezone(ZoneOffset newImplicitTimezone) {
        return new DynamicContext(this.currentDateTime, newImplicitTimezone, this.baseUri, this.currentOutputUri);
    }
}
