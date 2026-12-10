// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.grouping.GroupingRuntime.GroupRecord;
import de.lyca.dagny.runtime.transform.XdmKeyIndex;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayList;
import java.util.List;

/**
 * Canonical XDM-compliant hash bucket index for O(1) amortized lookup in
 * {@code xsl:for-each-group group-by} while preserving order of first appearance.
 */
final class GroupingKeyIndex {

    private final XdmKeyIndex<GroupRecord> index;

    GroupingKeyIndex(Collation collation) {
        this.index = new XdmKeyIndex<>(collation, true);
    }

    List<GroupRecord> groups() {
        return index.values();
    }

    GroupRecord findOrCreateSingle(Item item) {
        return index.findOrComputeSingle(item, key -> new GroupRecord(Sequence.of(key), new ArrayList<>(4)));
    }

    GroupRecord findOrCreateComposite(Sequence keySeq) {
        return index.findOrComputeComposite(keySeq, seq -> new GroupRecord(seq, new ArrayList<>(4)));
    }
}
