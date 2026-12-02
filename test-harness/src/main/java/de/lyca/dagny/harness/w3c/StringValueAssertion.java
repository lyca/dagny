// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.xdm.Sequence;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

record StringValueAssertion(String expected, boolean normalizeSpace, boolean xmlSerialization) implements ResultAssertion {
    public StringValueAssertion(String expected) { this(expected, false, false); }
    public StringValueAssertion(String expected, boolean normalizeSpace) { this(expected, normalizeSpace, false); }

    @Override
    public boolean matchesSuccess(String actualOutput) {
        if (actualOutput == null) return false;
        String a = actualOutput.replaceAll("\\r\\n", "\n");
        String e = expected.replaceAll("\\r\\n", "\n");
        if (a.startsWith("<?xml") && !e.startsWith("<?xml")) {
            int idx = a.indexOf("?>");
            if (idx != -1) {
                a = a.substring(idx + 2);
            }
        }
        if (normalizeSpace) {
            a = a.replaceAll("\\s+", " ").trim();
            e = e.replaceAll("\\s+", " ").trim();
        }
        if (a.equals(e)) return true;
        if (xmlSerialization) {
            String normA = a.replaceAll("<([a-zA-Z0-9_:-]+)((?:[^>\"']|\"[^\"]*\"|'[^']*')*)></\\1>", "<$1$2/>");
            if (normA.equals(e)) return true;
        }
        if (a.startsWith("<")) {
            try {
                DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
                dbf.setNamespaceAware(true);
                Document doc = dbf.newDocumentBuilder().parse(new InputSource(new StringReader(actualOutput)));
                String textVal = doc.getDocumentElement().getTextContent().replaceAll("\\r\\n", "\n");
                if (normalizeSpace) {
                    textVal = textVal.replaceAll("\\s+", " ").trim();
                }
                if (textVal.equals(e)) return true;
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (matchesSuccess(actualOutput)) return true;
        if (rawResult != null && !rawResult.isEmpty()) {
            String rawStr = rawResult.head().stringValue();
            String a = rawStr.replaceAll("\\r\\n", "\\n");
            String e = expected.replaceAll("\\r\\n", "\\n");
            if (normalizeSpace) {
                a = a.replaceAll("\\s+", " ").trim();
                e = e.replaceAll("\\s+", " ").trim();
            }
            return a.equals(e);
        }
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "String: \"" + (expected.length() > 40 ? expected.substring(0, 37) + "..." : expected) + "\"";
    }
}
