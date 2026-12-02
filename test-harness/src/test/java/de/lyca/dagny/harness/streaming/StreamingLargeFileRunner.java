// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.streaming;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.codegen.CompilerRuntimeBridge;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

/**
 * Runner invoked in a standalone JVM with strictly constrained heap (-Xmx64m).
 * Transforms large XML files (100MB+) via XSLT 3.0 streaming to verify O(1) heap consumption.
 */
public class StreamingLargeFileRunner {

    public static void main(String[] args) {
        try {
            if (args.length < 2) {
                System.err.println("Usage: StreamingLargeFileRunner <inputXmlPath> <outputXmlPath> [mode]");
                System.exit(1);
            }

            String inputXmlPath = args[0];
            String outputXmlPath = args[1];
            String mode = args.length > 2 ? args[2] : "streaming";

            if ("fulltree".equalsIgnoreCase(mode)) {
                // Negative control: attempt to load the entire large XML into memory (should OOM on -Xmx64m)
                System.out.println("FULLTREE_START: Attempting in-memory loading of " + inputXmlPath);
                XmlTreeLoader treeLoader = new XmlTreeLoader();
                FlatNodeStore store = treeLoader.load(java.nio.file.Path.of(inputXmlPath));
                System.out.println("FULLTREE_UNEXPECTED_SUCCESS: loaded " + store.nodeCount() + " nodes");
                System.exit(0);
                return;
            }

            CompilerRuntimeBridge.initialize();

            String xslt = """
                    <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                    xmlns:xs="http://www.w3.org/2001/XMLSchema">
                        <xsl:accumulator name="item-count" as="xs:integer" initial-value="0" streamable="yes">
                            <xsl:accumulator-rule match="item" select="$value + 1"/>
                        </xsl:accumulator>
                        <xsl:template match="/">
                            <xsl:source-document streamable="yes" href="%s">
                                <catalog-summary>
                                    <xsl:for-each select="catalog/item">
                                        <xsl:if test="position() mod 100000 = 0">
                                            <checkpoint index="{position()}" id="{@id}"/>
                                        </xsl:if>
                                    </xsl:for-each>
                                    <total-items><xsl:value-of select="accumulator-after('item-count')"/></total-items>
                                </catalog-summary>
                            </xsl:source-document>
                        </xsl:template>
                    </xsl:stylesheet>
                    """.formatted(new File(inputXmlPath).toURI().toString());

            XsltLoader xsltLoader = new XsltLoader();
            Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

            BytecodeCompiler compiler = new BytecodeCompiler();
            CompiledStylesheet compiled = compiler.compile(stylesheet);

            XmlTreeLoader xmlLoader = new XmlTreeLoader();
            FlatNodeStore dummyStore = xmlLoader.load(new StringReader("<root/>"));

            File outputFile = new File(outputXmlPath);
            File parentDir = outputFile.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                parentDir.mkdirs();
            }

            try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outputFile));
                 OutputStreamWriter osw = new OutputStreamWriter(bos, StandardCharsets.UTF_8)) {
                XmlSerializer serializer = new XmlSerializer(osw);
                compiled.transform(dummyStore, serializer);
                osw.flush();
            }

            long totalMem = Runtime.getRuntime().totalMemory();
            long freeMem = Runtime.getRuntime().freeMemory();
            long usedMem = totalMem - freeMem;

            System.out.println("STREAMING_SUCCESS: usedMemory=" + (usedMem / (1024 * 1024)) + "MB, totalMemory=" + (totalMem / (1024 * 1024)) + "MB");
            System.exit(0);
        } catch (Throwable t) {
            t.printStackTrace(System.err);
            System.exit(2);
        }
    }
}
