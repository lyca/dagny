package de.lyca.dagny.runtime.nodestore;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;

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
    void testOverflowGuardLocalName() throws Exception {
        NamePool pool = new NamePool();
        Field field = NamePool.class.getDeclaredField("nextLocalNameCode");
        field.setAccessible(true);
        AtomicInteger counter = (AtomicInteger) field.get(pool);
        counter.set(NamePool.MAX_LOCAL_NAME_CODE + 1);

        assertThatThrownBy(() -> pool.allocateLocalNameCode("overflowElem"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NamePool capacity exceeded");
    }

    @Test
    void testOverflowGuardUri() throws Exception {
        NamePool pool = new NamePool();
        Field field = NamePool.class.getDeclaredField("nextUriCode");
        field.setAccessible(true);
        AtomicInteger counter = (AtomicInteger) field.get(pool);
        counter.set(NamePool.MAX_URI_CODE + 1);

        assertThatThrownBy(() -> pool.allocateUriCode("http://overflow.org"))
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
}
