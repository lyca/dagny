// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

/**
 * XSLT 3.0 Posture model for Streamability Analysis using Java 25 Sealed Interfaces and Records.
 */
public sealed interface StreamingPosture permits
        StreamingPosture.Grounded,
        StreamingPosture.Striding,
        StreamingPosture.Crawling,
        StreamingPosture.Climbing,
        StreamingPosture.Roaming {

    record Grounded() implements StreamingPosture {}
    record Striding() implements StreamingPosture {}
    record Crawling() implements StreamingPosture {}
    record Climbing() implements StreamingPosture {}
    record Roaming() implements StreamingPosture {}

    StreamingPosture GROUNDED = new Grounded();
    StreamingPosture STRIDING = new Striding();
    StreamingPosture CRAWLING = new Crawling();
    StreamingPosture CLIMBING = new Climbing();
    StreamingPosture ROAMING = new Roaming();
}
