// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NamePoolTest {

    @Test
    void testSystemPoolPredefinedNames() {
        NamePool pool = NamePool.getDefault();

        assertThat(pool.getLocalName(NamePool.HTML_DIV)).isEqualTo("div");
        assertThat(pool.getUri(NamePool.HTML_DIV)).isEqualTo(NamePool.NS_NONE);

        assertThat(pool.getLocalName(NamePool.XSL_TEMPLATE)).isEqualTo("template");
        assertThat(pool.getUri(NamePool.XSL_TEMPLATE)).isEqualTo(NamePool.NS_XSLT);
        assertThat(pool.getPrefix(NamePool.XSL_TEMPLATE)).isEqualTo("xsl");
        assertThat(pool.getQName(NamePool.XSL_TEMPLATE)).isEqualTo("xsl:template");

        assertThat(pool.getLocalName(NamePool.XS_STRING)).isEqualTo("string");
        assertThat(pool.getUri(NamePool.XS_STRING)).isEqualTo(NamePool.NS_XML_SCHEMA);
    }

    @Test
    void testDynamicAllocation() {
        NamePool pool = new NamePool();

        int code1 = pool.allocate("my", "http://example.com/ns", "item");
        int code2 = pool.allocate("my", "http://example.com/ns", "item");

        assertThat(code1).isGreaterThanOrEqualTo(NamePool.DYNAMIC_BASE);
        assertThat(code2).isEqualTo(code1);

        assertThat(pool.getLocalName(code1)).isEqualTo("item");
        assertThat(pool.getUri(code1)).isEqualTo("http://example.com/ns");
        assertThat(pool.getPrefix(code1)).isEqualTo("my");
        assertThat(pool.getQName(code1)).isEqualTo("my:item");

        int codeUnqualified = pool.allocate("book");
        assertThat(pool.getLocalName(codeUnqualified)).isEqualTo("book");
        assertThat(pool.getUri(codeUnqualified)).isEqualTo("");
        assertThat(pool.getPrefix(codeUnqualified)).isEqualTo("");
        assertThat(pool.getQName(codeUnqualified)).isEqualTo("book");
    }

    @Test
    void testFingerprintMatchingAndBitPacking() {
        NamePool pool = new NamePool();

        int code1 = pool.allocate("ns1", "http://example.com/ns", "item");
        int code2 = pool.allocate("ns2", "http://example.com/ns", "item");

        assertThat(code1).isNotEqualTo(code2);
        assertThat(pool.getFingerprint(code1)).isEqualTo(pool.getFingerprint(code2));

        int queryFp = pool.getFingerprint("http://example.com/ns", "item");
        assertThat(pool.getFingerprint(code1)).isEqualTo(queryFp);

        int uCode = pool.getUriCode(code1);
        int lCode = pool.getLocalNameCode(code1);
        int expectedFp = (uCode << 20) | (lCode & 0xFFFFF);
        assertThat(queryFp).isEqualTo(expectedFp);
    }

    @Test
    void testArrayBackedLookupsByCode() {
        NamePool pool = new NamePool();

        int code = pool.allocate("pref", "http://example.com/test", "element");
        int uCode = pool.getUriCode(code);
        int pCode = pool.getPrefixCode(code);
        int lCode = pool.getLocalNameCode(code);

        assertThat(pool.getUriByCode(uCode)).isEqualTo("http://example.com/test");
        assertThat(pool.getPrefixByCode(pCode)).isEqualTo("pref");
        assertThat(pool.getLocalNameByCode(lCode)).isEqualTo("element");

        assertThat(pool.getUriByCode(-1)).isNull();
        assertThat(pool.getPrefixByCode(-1)).isNull();
        assertThat(pool.getLocalNameByCode(-1)).isNull();
        assertThat(pool.getUriByCode(999999)).isNull();
    }

    @Test
    void testCopyOnGrow() {
        NamePool pool = new NamePool();

        // Allocate more than initial 2048 capacity to verify array growth
        for (int i = 0; i < 3000; i++) {
            int code = pool.allocate("p" + i, "http://example.com/ns/" + i, "elem" + i);
            assertThat(pool.getLocalName(code)).isEqualTo("elem" + i);
            assertThat(pool.getPrefix(code)).isEqualTo("p" + i);
            assertThat(pool.getUri(code)).isEqualTo("http://example.com/ns/" + i);
        }
    }

    @Test
    void testPrefixAndUriArrayGrowth() {
        NamePool pool = new NamePool();

        // Initial capacity for uriArray and prefixArray is 64; allocate 150 to force growth multiple times
        int count = 150;
        int[] pCodes = new int[count];
        int[] uCodes = new int[count];

        for (int i = 0; i < count; i++) {
            String prefix = "pfx" + i;
            String uri = "http://example.org/ns/" + i;
            pCodes[i] = pool.allocatePrefixCode(prefix);
            uCodes[i] = pool.allocateUriCode(uri);
        }

        for (int i = 0; i < count; i++) {
            assertThat(pool.getPrefixByCode(pCodes[i])).isEqualTo("pfx" + i);
            assertThat(pool.getUriByCode(uCodes[i])).isEqualTo("http://example.org/ns/" + i);
        }
    }

    @Test
    void testOverflowGuardLocalName() throws Exception {
        NamePool pool = new NamePool();
        Field field = NamePool.class.getDeclaredField("nextLocalNameCode");
        field.setAccessible(true);
        field.setInt(pool, NamePool.MAX_LOCAL_NAME_CODE + 1);

        assertThatThrownBy(() -> pool.allocateLocalNameCode("overflowElem"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NamePool capacity exceeded");
    }

    @Test
    void testOverflowGuardUri() throws Exception {
        NamePool pool = new NamePool();
        Field field = NamePool.class.getDeclaredField("nextUriCode");
        field.setAccessible(true);
        field.setInt(pool, NamePool.MAX_URI_CODE + 1);

        assertThatThrownBy(() -> pool.allocateUriCode("http://overflow.org"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NamePool capacity exceeded");
    }

    @Test
    void testOverflowGuardPrefix() throws Exception {
        NamePool pool = new NamePool();
        Field field = NamePool.class.getDeclaredField("nextPrefixCode");
        field.setAccessible(true);
        field.setInt(pool, NamePool.MAX_PREFIX_CODE + 1);

        assertThatThrownBy(() -> pool.allocatePrefixCode("overflowPrefix"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NamePool capacity exceeded");
    }

    @Test
    void testOverflowGuardGetFingerprintDynamic() throws Exception {
        NamePool pool = new NamePool();
        Field fieldUri = NamePool.class.getDeclaredField("nextUriCode");
        fieldUri.setAccessible(true);
        fieldUri.setInt(pool, NamePool.MAX_URI_CODE + 1);

        assertThatThrownBy(() -> pool.getFingerprint("http://overflow-uri.org", "normalName"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NamePool capacity exceeded");
    }

    @Test
    void testQNameEntryOverflowGuard() {
        NamePool.QNameEntry entry = new NamePool.QNameEntry(1, NamePool.MAX_URI_CODE + 1, 1, "p", "u", "l");
        assertThatThrownBy(entry::fingerprint)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NamePool capacity exceeded: cannot pack fingerprint");
    }

    @Test
    void testConcurrentAllocation() throws Exception {
        NamePool pool = new NamePool();
        int threads = 8;
        int itemsPerThread = 250;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int threadId = t;
                tasks.add(() -> {
                    for (int i = 0; i < itemsPerThread; i++) {
                        String prefix = "p_" + threadId + "_" + i;
                        String uri = "http://concurrent.example.org/" + threadId + "/" + i;
                        String local = "elem_" + threadId + "_" + i;
                        int code = pool.allocate(prefix, uri, local);
                        assertThat(pool.getLocalName(code)).isEqualTo(local);
                        assertThat(pool.getUri(code)).isEqualTo(uri);
                        assertThat(pool.getPrefix(code)).isEqualTo(prefix);
                        assertThat(pool.getQName(code)).isEqualTo(prefix + ":" + local);
                    }
                    return null;
                });
            }
            List<Future<Void>> futures = executor.invokeAll(tasks);
            for (Future<Void> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void testChildPoolInheritsPredefinedNamesAndPrefixes() {
        NamePool child = NamePool.getDefault().createChildPool();
        assertThat(child.getParent()).isSameAs(NamePool.getDefault());

        assertThat(child.getLocalName(NamePool.HTML_DIV)).isEqualTo("div");
        assertThat(child.getUri(NamePool.HTML_DIV)).isEqualTo(NamePool.NS_NONE);

        assertThat(child.getLocalName(NamePool.XSL_TEMPLATE)).isEqualTo("template");
        assertThat(child.getUri(NamePool.XSL_TEMPLATE)).isEqualTo(NamePool.NS_XSLT);
        assertThat(child.getPrefix(NamePool.XSL_TEMPLATE)).isEqualTo("xsl");
        assertThat(child.getQName(NamePool.XSL_TEMPLATE)).isEqualTo("xsl:template");

        assertThat(child.getLocalName(NamePool.XS_STRING)).isEqualTo("string");
        assertThat(child.getUri(NamePool.XS_STRING)).isEqualTo(NamePool.NS_XML_SCHEMA);
        assertThat(child.getPrefixByCode(3)).isEqualTo("xsl");
        assertThat(child.getUriByCode(NamePool.URI_XSLT)).isEqualTo(NamePool.NS_XSLT);
    }

    @Test
    void testChildPoolDynamicAllocationIsolation() {
        NamePool parent = new NamePool();
        NamePool child = parent.createChildPool();

        int code = child.allocate("foo", "http://example.com/foo", "bar");
        assertThat(code).isGreaterThanOrEqualTo(NamePool.DYNAMIC_BASE);

        assertThat(child.getLocalName(code)).isEqualTo("bar");
        assertThat(child.getUri(code)).isEqualTo("http://example.com/foo");
        assertThat(child.getPrefix(code)).isEqualTo("foo");
        assertThat(child.getQName(code)).isEqualTo("foo:bar");

        // Isolation: parent pool must NOT contain child-allocated dynamic entries
        assertThat(parent.getEntry(code)).isNull();
        int uCode = child.getUriCode(code);
        assertThat(parent.getUriByCode(uCode)).isNull();
    }

    @Test
    void testChildPoolReusesParentDynamicEntries() {
        NamePool parent = new NamePool();
        int parentCode = parent.allocate("p1", "http://example.com/p1", "elem1");

        NamePool child = parent.createChildPool();
        int childCode = child.allocate("p1", "http://example.com/p1", "elem1");

        assertThat(childCode).isEqualTo(parentCode);
        assertThat(child.getLocalName(childCode)).isEqualTo("elem1");
        assertThat(child.getUri(childCode)).isEqualTo("http://example.com/p1");
    }

    @Test
    void testTwoTierFingerprints() {
        NamePool parent = new NamePool();
        NamePool child = parent.createChildPool();

        int parentFp = parent.getFingerprint(NamePool.NS_XSLT, "template");
        int childFp = child.getFingerprint(NamePool.NS_XSLT, "template");
        assertThat(childFp).isEqualTo(parentFp);
        assertThat(child.getFingerprint(NamePool.XSL_TEMPLATE)).isEqualTo(parent.getFingerprint(NamePool.XSL_TEMPLATE));
    }

    @Test
    void testReadOnlyFindLookupsDoNotMutatePool() {
        NamePool parent = new NamePool();
        int parentNameCode = parent.allocate("p", "http://example.com/parent", "shared");
        NamePool child = parent.createChildPool();
        int childNameCode = child.allocate("c", "http://example.com/child", "localOnly");

        assertThat(child.findUriCode("")).isEqualTo(NamePool.URI_NONE);
        assertThat(child.findUriCode(null)).isEqualTo(NamePool.URI_NONE);
        assertThat(child.findUriCode("http://example.com/missing")).isEqualTo(-1);
        assertThat(child.findLocalNameCode(null)).isEqualTo(-1);
        assertThat(child.findLocalNameCode("neverAllocated")).isEqualTo(-1);
        assertThat(child.findFingerprint("http://example.com/missing", "neverAllocated")).isEqualTo(-1);
        assertThat(child.findFingerprint("http://example.com/child", "neverAllocated")).isEqualTo(-1);
        assertThat(child.findFingerprint("http://example.com/missing", "localOnly")).isEqualTo(-1);
        assertThat(child.findFingerprint("", null)).isEqualTo(-1);

        // Parent must not see child-only entries, child sees both parent and own entries
        assertThat(parent.findUriCode("http://example.com/child")).isEqualTo(-1);
        assertThat(parent.findLocalNameCode("localOnly")).isEqualTo(-1);
        assertThat(child.findFingerprint("http://example.com/parent", "shared"))
                .isEqualTo(parent.getFingerprint(parentNameCode));
        assertThat(child.findFingerprint("http://example.com/child", "localOnly"))
                .isEqualTo(child.getFingerprint(childNameCode));
        assertThat(child.findUriCode("http://example.com/child"))
                .isEqualTo(child.getUriCode(childNameCode));
        assertThat(child.findLocalNameCode("localOnly"))
                .isEqualTo(child.getLocalNameCode(childNameCode));

        // Subsequent queries still return -1 (nothing was allocated by find*)
        assertThat(child.findUriCode("http://example.com/missing")).isEqualTo(-1);
        assertThat(child.findLocalNameCode("neverAllocated")).isEqualTo(-1);
    }

    @Test
    void testFreezeSnapshotFlattensParentAndRejectsMutations() {
        NamePool parent = new NamePool();
        int parentCode = parent.allocate("p", "http://example.com/parent", "sharedElem");

        NamePool child = parent.createChildPool();
        int childCode = child.allocate("c", "http://example.com/child", "compiledElem");

        assertThat(child.isFrozen()).isFalse();
        child.freeze();
        assertThat(child.isFrozen()).isTrue();
        child.freeze(); // idempotent

        assertThat(child.getLocalName(parentCode)).isEqualTo("sharedElem");
        assertThat(child.getUri(parentCode)).isEqualTo("http://example.com/parent");
        assertThat(child.getLocalName(childCode)).isEqualTo("compiledElem");
        assertThat(child.getUri(childCode)).isEqualTo("http://example.com/child");
        assertThat(child.findFingerprint("http://example.com/parent", "sharedElem"))
                .isEqualTo(parent.getFingerprint(parentCode));
        assertThat(child.findFingerprint("http://example.com/child", "compiledElem"))
                .isEqualTo(child.getFingerprint(childCode));
        assertThat(child.findOrAllocateUnqualified("neverSeen")).isEqualTo(NamePool.NULL_NAME);

        assertThatThrownBy(() -> child.allocate("x", "http://example.com/new", "newElem"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> child.allocateUriCode("http://example.com/new"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> child.allocateLocalNameCode("newElem"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> NamePool.getDefault().freeze())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void testTransformOverlayIsUnsharedAndDoesNotPolluteFrozenParent() {
        NamePool base = new NamePool().createChildPool();
        int baseCode = base.allocate("b", "http://example.com/base", "baseElem");
        base.freeze();

        NamePool overlay1 = base.createTransformOverlay();
        NamePool overlay2 = base.createTransformOverlay();

        assertThat(overlay1.isUnshared()).isTrue();
        assertThat(overlay1.isFrozen()).isFalse();
        assertThat(overlay1.isDescendantOf(base)).isTrue();

        int dyn1 = overlay1.allocate("d1", "http://example.com/dyn1", "dynElem1");
        int dyn2 = overlay2.allocate("d2", "http://example.com/dyn2", "dynElem2");

        assertThat(overlay1.getEntry(baseCode)).isEqualTo(base.getEntry(baseCode));
        assertThat(overlay1.getLocalName(dyn1)).isEqualTo("dynElem1");
        assertThat(overlay2.getLocalName(dyn2)).isEqualTo("dynElem2");
        assertThat(overlay1.findLocalNameCode("dynElem2")).isEqualTo(-1);
        assertThat(base.findLocalNameCode("dynElem1")).isEqualTo(-1);
        assertThat(base.findUriCode("http://example.com/dyn1")).isEqualTo(-1);
    }

    @Test
    void testFingerprintRemappingTable() {
        NamePool source = new NamePool();
        int srcMatched = source.allocate("s", "http://example.com/ns", "widget");
        int srcUnmatched = source.allocate("s", "http://example.com/other", "unknown");

        NamePool target = new NamePool().createChildPool();
        int tgtMatched = target.allocate("t", "http://example.com/ns", "widget");
        target.freeze();

        FingerprintRemappingTable table = new FingerprintRemappingTable(source, target);
        int expectedFp = target.getFingerprint(tgtMatched);
        assertThat(table.remap(source.getFingerprint(srcMatched))).isEqualTo(expectedFp);
        assertThat(table.remap(source.getFingerprint(srcMatched))).isEqualTo(expectedFp);
        assertThat(table.remap(source.getFingerprint(srcUnmatched))).isEqualTo(-1);
        assertThat(table.remap(-1)).isEqualTo(-1);
    }

    @Test
    void testTransformOverlayGrowsBeyondSmallInitialCapacityWithoutMutatingFrozenParent() {
        NamePool base = new NamePool().createChildPool();
        int staticCode = base.allocate("root");
        base.freeze();

        NamePool overlay = base.createTransformOverlay();
        int[] codes = new int[96];
        for (int i = 0; i < codes.length; i++) {
            codes[i] = overlay.allocate("ovp" + (i % 12), "urn:ovdyn:" + (i % 12), "overlay_dyn_" + i);
        }

        assertThat(overlay.getLocalName(staticCode)).isEqualTo("root");
        for (int i = 0; i < codes.length; i++) {
            assertThat(overlay.getLocalName(codes[i])).isEqualTo("overlay_dyn_" + i);
            assertThat(overlay.getPrefix(codes[i])).isEqualTo("ovp" + (i % 12));
            assertThat(overlay.getUri(codes[i])).isEqualTo("urn:ovdyn:" + (i % 12));
            assertThat(overlay.allocate("ovp" + (i % 12), "urn:ovdyn:" + (i % 12), "overlay_dyn_" + i)).isEqualTo(codes[i]);
            assertThat(base.findLocalNameCode("overlay_dyn_" + i)).isEqualTo(-1);
        }
    }
}
