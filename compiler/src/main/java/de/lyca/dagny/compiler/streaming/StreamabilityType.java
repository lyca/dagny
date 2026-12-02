// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

/**
 * Encapsulates the posture and sweep of an expression during Streamability Analysis.
 */
public record StreamabilityType(StreamingPosture posture, StreamingSweep sweep) {

    public static final StreamabilityType GROUNDED_MOTIONLESS =
            new StreamabilityType(StreamingPosture.GROUNDED, StreamingSweep.MOTIONLESS);
    public static final StreamabilityType GROUNDED_CONSUMING =
            new StreamabilityType(StreamingPosture.GROUNDED, StreamingSweep.CONSUMING);
    public static final StreamabilityType STRIDING_CONSUMING =
            new StreamabilityType(StreamingPosture.STRIDING, StreamingSweep.CONSUMING);
    public static final StreamabilityType STRIDING_MOTIONLESS =
            new StreamabilityType(StreamingPosture.STRIDING, StreamingSweep.MOTIONLESS);
    public static final StreamabilityType CRAWLING =
            new StreamabilityType(StreamingPosture.CRAWLING, StreamingSweep.FREE_RANGING);
    public static final StreamabilityType CRAWLING_MOTIONLESS =
            new StreamabilityType(StreamingPosture.CRAWLING, StreamingSweep.MOTIONLESS);
    public static final StreamabilityType CLIMBING_MOTIONLESS =
            new StreamabilityType(StreamingPosture.CLIMBING, StreamingSweep.MOTIONLESS);
    public static final StreamabilityType CLIMBING_CONSUMING =
            new StreamabilityType(StreamingPosture.CLIMBING, StreamingSweep.CONSUMING);
    public static final StreamabilityType CLIMBING_FREE_RANGING =
            new StreamabilityType(StreamingPosture.CLIMBING, StreamingSweep.FREE_RANGING);
    public static final StreamabilityType ROAMING =
            new StreamabilityType(StreamingPosture.ROAMING, StreamingSweep.FREE_RANGING);

    public boolean isGrounded() {
        return posture instanceof StreamingPosture.Grounded;
    }

    public boolean isStriding() {
        return posture instanceof StreamingPosture.Striding;
    }

    public boolean isCrawling() {
        return posture instanceof StreamingPosture.Crawling;
    }

    public boolean isClimbing() {
        return posture instanceof StreamingPosture.Climbing;
    }

    public boolean isRoaming() {
        return posture instanceof StreamingPosture.Roaming;
    }

    public boolean isMotionless() {
        return sweep instanceof StreamingSweep.Motionless;
    }

    public boolean isConsuming() {
        return sweep instanceof StreamingSweep.Consuming;
    }
}
