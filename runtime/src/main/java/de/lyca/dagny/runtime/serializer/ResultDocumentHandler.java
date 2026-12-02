// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import java.io.IOException;

public interface ResultDocumentHandler {
    XmlSerializer openResultDocument(String href, OutputProperties properties) throws IOException;
    void closeResultDocument(String href, XmlSerializer serializer) throws IOException;
    default void discardResultDocument(String href) throws IOException {}
}
