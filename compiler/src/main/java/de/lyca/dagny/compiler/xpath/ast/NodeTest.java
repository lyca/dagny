package de.lyca.dagny.compiler.xpath.ast;

/**
 * Marker interface for XPath node tests (name tests, kind tests, wildcards).
 */
public sealed interface NodeTest permits NameTest, WildcardTest, KindTest {
}
