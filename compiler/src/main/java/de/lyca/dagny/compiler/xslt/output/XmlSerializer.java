// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.output;

/**
 * Compatibility alias for {@link de.lyca.dagny.runtime.serializer.XmlSerializer}.
 */
public class XmlSerializer extends de.lyca.dagny.runtime.serializer.XmlSerializer {

    public XmlSerializer(Appendable out) {
        super(out);
    }
}
