// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.streaming.StreamingFallbackPolicy;
import de.lyca.dagny.runtime.collation.CollationResolver;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.xdm.Sequence;

import javax.xml.transform.URIResolver;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable stylesheet compilation options passed through the XSLT loader pipeline.
 */
public record CompileOptions(
        Map<String, Sequence> staticParameters,
        URIResolver uriResolver,
        StreamingFallbackPolicy streamingFallbackPolicy,
        CollationResolver collationResolver,
        XmlSecurityPolicy securityPolicy
) {
    public static final CompileOptions DEFAULT = new CompileOptions(
            Map.of(),
            null,
            StreamingFallbackPolicy.STRICT,
            null,
            XmlSecurityPolicy.DEFAULT
    );

    public CompileOptions {
        if (staticParameters == null || staticParameters.isEmpty()) {
            staticParameters = Map.of();
        } else {
            Map<String, Sequence> copy = new HashMap<>(staticParameters.size());
            for (var entry : staticParameters.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    copy.put(entry.getKey(), entry.getValue());
                }
            }
            staticParameters = copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
        }
        streamingFallbackPolicy = Objects.requireNonNullElse(
                streamingFallbackPolicy, StreamingFallbackPolicy.STRICT);
        securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder()
                .staticParameters(staticParameters)
                .uriResolver(uriResolver)
                .streamingFallbackPolicy(streamingFallbackPolicy)
                .collationResolver(collationResolver)
                .securityPolicy(securityPolicy);
    }

    public static final class Builder {
        private Map<String, Sequence> staticParameters = Map.of();
        private URIResolver uriResolver;
        private StreamingFallbackPolicy streamingFallbackPolicy = StreamingFallbackPolicy.STRICT;
        private CollationResolver collationResolver;
        private XmlSecurityPolicy securityPolicy = XmlSecurityPolicy.DEFAULT;

        private Builder() {}

        public Builder staticParameters(Map<String, Sequence> staticParameters) {
            this.staticParameters = staticParameters != null ? staticParameters : Map.of();
            return this;
        }

        public Builder uriResolver(URIResolver uriResolver) {
            this.uriResolver = uriResolver;
            return this;
        }

        public Builder streamingFallbackPolicy(StreamingFallbackPolicy streamingFallbackPolicy) {
            this.streamingFallbackPolicy = Objects.requireNonNullElse(
                    streamingFallbackPolicy, StreamingFallbackPolicy.STRICT);
            return this;
        }

        public Builder collationResolver(CollationResolver collationResolver) {
            this.collationResolver = collationResolver;
            return this;
        }

        public Builder securityPolicy(XmlSecurityPolicy securityPolicy) {
            this.securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
            return this;
        }

        public CompileOptions build() {
            return new CompileOptions(staticParameters, uriResolver, streamingFallbackPolicy, collationResolver, securityPolicy);
        }
    }
}
