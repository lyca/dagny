// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ClassUnloadingTest {

    @Test
    @DisplayName("5.2 1,000 dynamically compiled hidden classes are collected and unloaded by GC with stable Metaspace")
    void testHiddenClassUnloading() throws Exception {
        String xsltTemplate = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out id="%d"><xsl:value-of select="'Item-' || %d"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore store = xmlLoader.load(new StringReader(xml));

        final int COUNT = 1000;
        List<WeakReference<Class<?>>> weakClassRefs = new ArrayList<>(COUNT);
        BytecodeCompiler compiler = new BytecodeCompiler();
        XsltLoader loader = new XsltLoader();

        MemoryPoolMXBean metaspacePool = ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(p -> p.getName().toLowerCase().contains("metaspace"))
                .findFirst()
                .orElse(null);

        // Pre-warm / baseline
        System.gc();
        long metaspaceBefore = metaspacePool != null ? metaspacePool.getUsage().getUsed() : 0;

        for (int i = 0; i < COUNT; i++) {
            Stylesheet stylesheet = loader.load(new StringReader(xsltTemplate.formatted(i, i)));
            CompiledStylesheet compiled = compiler.compile(stylesheet);

            // Execute the compiled stylesheet to fully exercise class initialization and runtime helpers
            StringWriter sw = new StringWriter();
            XmlSerializer serializer = new XmlSerializer(sw);
            compiled.transform(store, serializer);
            assertThat(sw.toString()).contains("<out id=\"" + i + "\">Item-" + i + "</out>");

            // Track the hidden class via WeakReference
            weakClassRefs.add(new WeakReference<>(compiled.getClass()));
            // 'compiled' goes out of scope and is eligible for collection
        }

        // Trigger garbage collection to reclaim hidden classes
        long clearedCount = 0;
        for (int attempt = 0; attempt < 25; attempt++) {
            System.gc();
            Thread.sleep(50);
            clearedCount = weakClassRefs.stream().filter(ref -> ref.get() == null).count();
            if (clearedCount >= COUNT * 0.95) {
                break;
            }
        }

        assertThat(clearedCount)
                .as("At least 95%% of dynamically generated hidden classes must be unloaded by GC")
                .isGreaterThanOrEqualTo((long) (COUNT * 0.95));

        if (metaspacePool != null) {
            long metaspaceAfter = metaspacePool.getUsage().getUsed();
            // Metaspace should remain stable and bounded; not leaking 1000 classes worth of memory
            // Even with JVM internal metadata overhead, the difference should not exceed 10 MB.
            long metaspaceDiffMb = (metaspaceAfter - metaspaceBefore) / (1024 * 1024);
            assertThat(metaspaceDiffMb)
                    .as("Metaspace growth should remain bounded under 10 MB after unloading 1,000 hidden classes")
                    .isLessThan(10);
        }
    }
}
