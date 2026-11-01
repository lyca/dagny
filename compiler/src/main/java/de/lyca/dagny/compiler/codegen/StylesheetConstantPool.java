package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Constant pool managing pre-bound ASTs, patterns, and types for stylesheet bytecode generation.
 * Eliminates runtime ANTLR parsing by providing constants resolved via JVM ConstantDynamic.
 */
public final class StylesheetConstantPool {

    private final List<Object> constants = new ArrayList<>();
    private final Map<Object, Integer> indexMap = new HashMap<>();

    public int registerXPath(XPathNode ast) {
        return register(ast);
    }

    public int registerPattern(XPathNode pattern) {
        return register(pattern);
    }

    public int registerAvt(de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate avt) {
        return register(avt);
    }

    public int registerObject(Object obj) {
        return register(obj);
    }

    public int register(Object constant) {
        Objects.requireNonNull(constant, "Constant cannot be null");
        return indexMap.computeIfAbsent(constant, k -> {
            int index = constants.size();
            constants.add(k);
            return index;
        });
    }

    public List<Object> build() {
        return Collections.unmodifiableList(new ArrayList<>(constants));
    }

    public List<Object> getConstants() {
        return build();
    }

    public int size() {
        return constants.size();
    }

    public boolean isEmpty() {
        return constants.isEmpty();
    }
}
