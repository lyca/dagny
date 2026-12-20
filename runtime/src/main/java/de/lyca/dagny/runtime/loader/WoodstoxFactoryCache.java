// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.loader;

import com.ctc.wstx.api.ReaderConfig;
import com.ctc.wstx.api.WstxInputProperties;
import com.ctc.wstx.stax.WstxInputFactory;
import com.ctc.wstx.util.SymbolTable;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import org.codehaus.stax2.XMLInputFactory2;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe, bounded registry of pre-configured, immutable Woodstox {@link XMLInputFactory2}
 * instances keyed by parsing {@link Mode} and {@link XmlSecurityPolicy}.
 *
 * <p>Returned factories are completely configured prior to publication and must never be
 * mutated after retrieval; Woodstox's {@code createXMLStreamReader(...)} is thread-safe
 * on an immutable factory.
 */
public final class WoodstoxFactoryCache {

    public enum Mode {
        TREE,
        STREAMING,
        FRAGMENT
    }

    static final int MAX_CUSTOM_ENTRIES = 64;

    private record CacheKey(Mode mode, XmlSecurityPolicy policy) {}

    private static final XMLInputFactory2 DEFAULT_TREE_FACTORY = createFactory(Mode.TREE, XmlSecurityPolicy.DEFAULT);
    private static final XMLInputFactory2 STRICT_TREE_FACTORY = createFactory(Mode.TREE, XmlSecurityPolicy.STRICT_SECURE);
    private static final XMLInputFactory2 DEFAULT_STREAMING_FACTORY = createFactory(Mode.STREAMING, XmlSecurityPolicy.DEFAULT);
    private static final XMLInputFactory2 STRICT_STREAMING_FACTORY = createFactory(Mode.STREAMING, XmlSecurityPolicy.STRICT_SECURE);
    private static final XMLInputFactory2 DEFAULT_FRAGMENT_FACTORY = createFactory(Mode.FRAGMENT, XmlSecurityPolicy.DEFAULT);
    private static final XMLInputFactory2 STRICT_FRAGMENT_FACTORY = createFactory(Mode.FRAGMENT, XmlSecurityPolicy.STRICT_SECURE);

    private static final ConcurrentHashMap<CacheKey, XMLInputFactory2> CUSTOM_CACHE = new ConcurrentHashMap<>();
    private static final AtomicInteger CUSTOM_CACHE_COUNT = new AtomicInteger();

    private WoodstoxFactoryCache() {}

    public static XMLInputFactory2 forTree(XmlSecurityPolicy policy) {
        return get(Mode.TREE, policy);
    }

    public static XMLInputFactory2 forStreaming(XmlSecurityPolicy policy) {
        return get(Mode.STREAMING, policy);
    }

    public static XMLInputFactory2 forFragment(XmlSecurityPolicy policy) {
        return get(Mode.FRAGMENT, policy);
    }

    public static XMLInputFactory2 get(Mode mode, XmlSecurityPolicy policy) {
        Objects.requireNonNull(mode, "mode must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        if (policy == XmlSecurityPolicy.DEFAULT || policy.equals(XmlSecurityPolicy.DEFAULT)) {
            return switch (mode) {
                case TREE -> DEFAULT_TREE_FACTORY;
                case STREAMING -> DEFAULT_STREAMING_FACTORY;
                case FRAGMENT -> DEFAULT_FRAGMENT_FACTORY;
            };
        }
        if (policy == XmlSecurityPolicy.STRICT_SECURE || policy.equals(XmlSecurityPolicy.STRICT_SECURE)) {
            return switch (mode) {
                case TREE -> STRICT_TREE_FACTORY;
                case STREAMING -> STRICT_STREAMING_FACTORY;
                case FRAGMENT -> STRICT_FRAGMENT_FACTORY;
            };
        }

        CacheKey key = new CacheKey(mode, policy);
        XMLInputFactory2 cached = CUSTOM_CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        XMLInputFactory2 created = createFactory(mode, policy);
        if (tryReserveSlot()) {
            XMLInputFactory2 raced = CUSTOM_CACHE.putIfAbsent(key, created);
            if (raced != null) {
                CUSTOM_CACHE_COUNT.decrementAndGet();
                return raced;
            }
        }
        return created;
    }

    static int customCacheSize() {
        return CUSTOM_CACHE.size();
    }

    private static boolean tryReserveSlot() {
        while (true) {
            int current = CUSTOM_CACHE_COUNT.get();
            if (current >= MAX_CUSTOM_ENTRIES) {
                return false;
            }
            if (CUSTOM_CACHE_COUNT.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    private static final class IsolatedSymbolWstxInputFactory extends WstxInputFactory {

        private static final int INITIAL_SYMBOL_TABLE_SIZE = 64;

        @Override
        public void updateSymbolTable(SymbolTable t) {
            // Intentionally no-op: avoids synchronized merge contention on reader close
            // and prevents unbounded root SymbolTable growth (up to 16K slots) that would
            // otherwise trigger huge SymbolTable.copyArrays() allocations on subsequent parses.
        }

        @Override
        public ReaderConfig createPrivateConfig() {
            return mConfig.createNonShared(new SymbolTable(true, INITIAL_SYMBOL_TABLE_SIZE));
        }
    }

    private static XMLInputFactory2 createFactory(Mode mode, XmlSecurityPolicy policy) {
        WstxInputFactory factory = new IsolatedSymbolWstxInputFactory();
        // Optimize for speed and direct buffer access (Woodstox DTD attribute-type parsing relies on interned symbols)
        factory.setProperty(XMLInputFactory2.P_INTERN_NAMES, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.P_INTERN_NS_URIS, Boolean.TRUE);
        factory.setProperty(WstxInputProperties.P_MAX_ATTRIBUTE_SIZE, policy.maxAttributeSize());
        if (mode == Mode.FRAGMENT) {
            factory.setProperty(WstxInputProperties.P_INPUT_PARSING_MODE, WstxInputProperties.PARSING_MODE_FRAGMENT);
            factory.setProperty(XMLInputFactory2.SUPPORT_DTD, Boolean.FALSE);
            factory.setProperty(XMLInputFactory2.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.FALSE);
        } else {
            if (mode == Mode.STREAMING) {
                factory.setProperty(XMLInputFactory2.IS_NAMESPACE_AWARE, Boolean.TRUE);
                factory.setProperty(XMLInputFactory2.IS_COALESCING, Boolean.TRUE);
            }
            factory.setProperty(XMLInputFactory2.IS_SUPPORTING_EXTERNAL_ENTITIES, policy.allowsAnyExternalDtd());
            factory.setProperty(XMLInputFactory2.SUPPORT_DTD, Boolean.TRUE);
            factory.setXMLResolver(DtdMetadata.createDtdResolver(policy));
            factory.setProperty(WstxInputProperties.P_MAX_ENTITY_COUNT, policy.maxEntityCount());
            factory.setProperty(WstxInputProperties.P_MAX_ENTITY_DEPTH, policy.maxEntityDepth());
        }
        return factory;
    }
}
