package de.lyca.dagny.runtime.nodestore;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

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
    void testFingerprintMatching() {
        NamePool pool = new NamePool();

        int code1 = pool.allocate("ns1", "http://example.com/ns", "item");
        int code2 = pool.allocate("ns2", "http://example.com/ns", "item");

        assertThat(code1).isNotEqualTo(code2);
        assertThat(pool.getFingerprint(code1)).isEqualTo(pool.getFingerprint(code2));

        int queryFp = pool.getFingerprint("http://example.com/ns", "item");
        assertThat(pool.getFingerprint(code1)).isEqualTo(queryFp);
    }
}
