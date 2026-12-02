// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

/**
 * XSLT 3.0 Sweep model for Streamability Analysis using Java 25 Sealed Interfaces and Records.
 */
public sealed interface StreamingSweep permits
        StreamingSweep.Motionless,
        StreamingSweep.Consuming,
        StreamingSweep.FreeRanging {

    record Motionless() implements StreamingSweep {}
    record Consuming() implements StreamingSweep {}
    record FreeRanging() implements StreamingSweep {}

    StreamingSweep MOTIONLESS = new Motionless();
    StreamingSweep CONSUMING = new Consuming();
    StreamingSweep FREE_RANGING = new FreeRanging();
}
