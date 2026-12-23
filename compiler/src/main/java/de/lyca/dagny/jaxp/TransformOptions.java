// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.xslt.loader.PackageRegistry;
import de.lyca.dagny.runtime.collation.CollationResolver;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.transform.MessageListener;

import java.util.Objects;

/**
 * Immutable per-transformation processor configuration passed to {@link DagnyTransformer}.
 */
public record TransformOptions(
        String defaultLanguage,
        CollationResolver collationResolver,
        ResultDocumentHandler resultDocumentHandler,
        MessageListener messageListener,
        boolean assertionsEnabled,
        boolean dynamicEvaluationEnabled,
        boolean streamingEnabled,
        boolean backwardsCompatibilityEnabled,
        boolean namespaceAxisEnabled,
        Integer initialContextNode,
        NodeStore initialSourceStore,
        int initialSourceNode,
        String initialDocumentUri,
        boolean rawDeliveryFormat,
        PackageRegistry packageRegistry,
        boolean strictBytecodeOnly,
        XmlSecurityPolicy securityPolicy
) {

    public static final TransformOptions DEFAULT = new TransformOptions(
            null,
            null,
            null,
            null,
            true,
            true,
            true,
            true,
            true,
            null,
            null,
            -1,
            null,
            false,
            null,
            false,
            XmlSecurityPolicy.DEFAULT
    );

    public TransformOptions {
        securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
    }

    public static TransformOptions defaultOptions() {
        return DEFAULT;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static final class Builder {
        private String defaultLanguage;
        private CollationResolver collationResolver;
        private ResultDocumentHandler resultDocumentHandler;
        private MessageListener messageListener;
        private boolean assertionsEnabled = true;
        private boolean dynamicEvaluationEnabled = true;
        private boolean streamingEnabled = true;
        private boolean backwardsCompatibilityEnabled = true;
        private boolean namespaceAxisEnabled = true;
        private Integer initialContextNode;
        private NodeStore initialSourceStore;
        private int initialSourceNode = -1;
        private String initialDocumentUri;
        private boolean rawDeliveryFormat;
        private PackageRegistry packageRegistry;
        private boolean strictBytecodeOnly;
        private XmlSecurityPolicy securityPolicy = XmlSecurityPolicy.DEFAULT;

        public Builder() {}

        private Builder(TransformOptions source) {
            this.defaultLanguage = source.defaultLanguage();
            this.collationResolver = source.collationResolver();
            this.resultDocumentHandler = source.resultDocumentHandler();
            this.messageListener = source.messageListener();
            this.assertionsEnabled = source.assertionsEnabled();
            this.dynamicEvaluationEnabled = source.dynamicEvaluationEnabled();
            this.streamingEnabled = source.streamingEnabled();
            this.backwardsCompatibilityEnabled = source.backwardsCompatibilityEnabled();
            this.namespaceAxisEnabled = source.namespaceAxisEnabled();
            this.initialContextNode = source.initialContextNode();
            this.initialSourceStore = source.initialSourceStore();
            this.initialSourceNode = source.initialSourceNode();
            this.initialDocumentUri = source.initialDocumentUri();
            this.rawDeliveryFormat = source.rawDeliveryFormat();
            this.packageRegistry = source.packageRegistry();
            this.strictBytecodeOnly = source.strictBytecodeOnly();
            this.securityPolicy = source.securityPolicy();
        }

        public Builder defaultLanguage(String defaultLanguage) {
            this.defaultLanguage = defaultLanguage;
            return this;
        }

        public Builder collationResolver(CollationResolver collationResolver) {
            this.collationResolver = collationResolver;
            return this;
        }

        public Builder resultDocumentHandler(ResultDocumentHandler resultDocumentHandler) {
            this.resultDocumentHandler = resultDocumentHandler;
            return this;
        }

        public Builder messageListener(MessageListener messageListener) {
            this.messageListener = messageListener;
            return this;
        }

        public Builder assertionsEnabled(boolean assertionsEnabled) {
            this.assertionsEnabled = assertionsEnabled;
            return this;
        }

        public Builder dynamicEvaluationEnabled(boolean dynamicEvaluationEnabled) {
            this.dynamicEvaluationEnabled = dynamicEvaluationEnabled;
            return this;
        }

        public Builder streamingEnabled(boolean streamingEnabled) {
            this.streamingEnabled = streamingEnabled;
            return this;
        }

        public Builder backwardsCompatibilityEnabled(boolean backwardsCompatibilityEnabled) {
            this.backwardsCompatibilityEnabled = backwardsCompatibilityEnabled;
            return this;
        }

        public Builder namespaceAxisEnabled(boolean namespaceAxisEnabled) {
            this.namespaceAxisEnabled = namespaceAxisEnabled;
            return this;
        }

        public Builder initialContextNode(Integer initialContextNode) {
            this.initialContextNode = initialContextNode;
            return this;
        }

        public Builder initialSourceNode(NodeStore store, int nodeId) {
            this.initialSourceStore = store;
            this.initialSourceNode = nodeId;
            return this;
        }

        public Builder initialDocumentUri(String initialDocumentUri) {
            this.initialDocumentUri = initialDocumentUri;
            return this;
        }

        public Builder rawDeliveryFormat(boolean rawDeliveryFormat) {
            this.rawDeliveryFormat = rawDeliveryFormat;
            return this;
        }

        public Builder packageRegistry(PackageRegistry packageRegistry) {
            this.packageRegistry = packageRegistry != null ? packageRegistry.snapshot() : null;
            return this;
        }

        public Builder strictBytecodeOnly(boolean strictBytecodeOnly) {
            this.strictBytecodeOnly = strictBytecodeOnly;
            return this;
        }

        public Builder securityPolicy(XmlSecurityPolicy securityPolicy) {
            this.securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
            return this;
        }

        public TransformOptions build() {
            return new TransformOptions(
                    defaultLanguage,
                    collationResolver,
                    resultDocumentHandler,
                    messageListener,
                    assertionsEnabled,
                    dynamicEvaluationEnabled,
                    streamingEnabled,
                    backwardsCompatibilityEnabled,
                    namespaceAxisEnabled,
                    initialContextNode,
                    initialSourceStore,
                    initialSourceNode,
                    initialDocumentUri,
                    rawDeliveryFormat,
                    packageRegistry,
                    strictBytecodeOnly,
                    securityPolicy
            );
        }
    }
}
