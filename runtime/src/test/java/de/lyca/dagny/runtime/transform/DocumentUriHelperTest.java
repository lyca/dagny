// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringWriter;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentUriHelperTest {

    @Test
    void resolvesIriWithSpacesAndRejectsBackslashes(@TempDir Path tempDir) throws Exception {
        Path subDir = tempDir.resolve("dir with space");
        Files.createDirectories(subDir);
        Path docFile = subDir.resolve("sample.xml");
        Files.writeString(docFile, "<doc num=\"1\"/>");

        URI baseUri = tempDir.resolve("style.xsl").toUri();
        URI resolved = DocumentUriHelper.resolveDocumentUri(baseUri, "dir with space/sample.xml");
        assertThat(Path.of(resolved)).isEqualTo(docFile);

        assertThatThrownBy(() -> DocumentUriHelper.resolveDocumentUri(baseUri, "dir\\sample.xml"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FODC0005");
    }

    @Test
    void enforcesStringTypeOnDocAndDocAvailable() {
        assertThatThrownBy(() -> ContextFunctionRuntimeHelper.fnDoc(null, null, IntegerValue.of(2)))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> ContextFunctionRuntimeHelper.fnDocAvailable(null, null, IntegerValue.of(2)))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThat(ContextFunctionRuntimeHelper.fnDoc(null, null, Sequence.empty())).isEqualTo(Sequence.empty());
        assertThat(ContextFunctionRuntimeHelper.fnDocAvailable(null, null, Sequence.empty()))
                .isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void resolvesFragmentIdentifierInFnDocument(@TempDir Path tempDir) throws Exception {
        Path xmlFile = tempDir.resolve("ids.xml");
        Files.writeString(xmlFile, """
                <!DOCTYPE root [
                  <!ELEMENT root (item*)>
                  <!ELEMENT item EMPTY>
                  <!ATTLIST item id ID #REQUIRED>
                ]>
                <root><item id="a"/><item id="b"/></root>
                """);

        FlatNodeStore store = new XmlTreeLoader().load(xmlFile, null);
        NodeItem docRoot = NodeItem.of(store, store.getDocumentNode());
        Controller ctrl = new Controller();

        Sequence matchB = ContextFunctionRuntimeHelper.fnDocument2(ctrl, store, StringValue.of("#b"), docRoot);
        assertThat(matchB).isInstanceOf(NodeItem.class);
        assertThat(((NodeItem) matchB).localName()).isEqualTo("item");

        Sequence missing = ContextFunctionRuntimeHelper.fnDocument2(ctrl, store, StringValue.of("#none"), docRoot);
        assertThat(missing.isEmpty()).isTrue();

        Sequence both = ContextFunctionRuntimeHelper.fnDocument2(
                ctrl, store, Sequence.of(StringValue.of("ids.xml#a"), StringValue.of("#b")), docRoot);
        assertThat(both.size()).isEqualTo(2);

        assertThatThrownBy(() -> ContextFunctionRuntimeHelper.fnDocument2(ctrl, store, StringValue.of("#123456"), docRoot))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE1160");
    }

    @Test
    void tryScopeBufferInheritsTemporaryOutputState() {
        Controller ctrl = new Controller();
        XmlSerializer primary = new XmlSerializer(new StringWriter());
        assertThat(primary.isTemporaryOutputState()).isFalse();

        XmlSerializer tryInPrimary = TryScopeManager.enterTryScope(ctrl, primary, true);
        assertThat(tryInPrimary.isTemporaryOutputState()).isFalse();
        TryScopeManager.commitTryScope(ctrl);

        CaptureSerializer temp = new CaptureSerializer(true);
        assertThat(temp.isTemporaryOutputState()).isTrue();
        XmlSerializer tryInTemp = TryScopeManager.enterTryScope(ctrl, temp, true);
        assertThat(tryInTemp.isTemporaryOutputState()).isTrue();
        TryScopeManager.commitTryScope(ctrl);
    }
}
