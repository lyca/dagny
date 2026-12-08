// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

final class SequenceAndQNameFunctions {

    private SequenceAndQNameFunctions() {
    }

    static Sequence count(Sequence seq) {
        if (seq == null) return IntegerValue.ZERO;
        if (seq instanceof RangeSequence rs) {
            return NumericOperations.toIntegerItem(rs.exactCount());
        }
        return IntegerValue.of(seq.size());
    }

    static Sequence empty(Sequence seq) {
        return BooleanValue.of(seq == null || seq.isEmpty());
    }

    static Sequence exists(Sequence seq) {
        return BooleanValue.of(seq != null && !seq.isEmpty());
    }

    static Sequence head(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        return seq.head();
    }

    private static double requireSubsequenceDouble(Sequence argSeq, String argName) {
        if (argSeq == null || argSeq.isEmpty()) {
            if (NumericOperations.isBackwardsCompatible()) return Double.NaN;
            throw new TypeError("XPTY0004", "fn:subsequence " + argName + " must be a single xs:double");
        }
        if (argSeq.size() != 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new TypeError("XPTY0004", "fn:subsequence " + argName + " must be a single xs:double");
        }
        Item item = argSeq.head();
        if (item instanceof DoubleValue dv) return dv.value();
        if (item instanceof FloatValue fv) return fv.value();
        if (item instanceof IntegerItem iv) return iv.asDouble();
        if (item instanceof DecimalValue dv) return dv.asDouble();
        if (item instanceof UntypedAtomic || item instanceof XdmNode || NumericOperations.isBackwardsCompatible()) {
            if (item instanceof BooleanValue bv) return bv.asBoolean() ? 1.0 : 0.0;
            String raw = item.stringValue().trim();
            if ("INF".equals(raw) || "+INF".equals(raw)) return Double.POSITIVE_INFINITY;
            if ("-INF".equals(raw)) return Double.NEGATIVE_INFINITY;
            if ("NaN".equals(raw)) return Double.NaN;
            try {
                return Double.parseDouble(raw);
            } catch (NumberFormatException e) {
                if (NumericOperations.isBackwardsCompatible()) return Double.NaN;
                throw new DynamicError("FORG0001", "Cannot convert " + raw + " to xs:double in fn:subsequence", e);
            }
        }
        throw new TypeError("XPTY0004", "fn:subsequence " + argName + " must be numeric, got " + item.getClass().getSimpleName());
    }

    static Sequence subsequence(Sequence seq, Sequence startSeq) {
        double dStart = requireSubsequenceDouble(startSeq, "startingLoc");
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        if (Double.isNaN(dStart)) {
            return Sequence.empty();
        }
        if (dStart == Double.NEGATIVE_INFINITY) {
            return seq;
        }
        if (dStart == Double.POSITIVE_INFINITY) {
            return Sequence.empty();
        }
        long start = Math.round(dStart);
        if (seq instanceof RangeSequence rs) {
            if (start <= 1) return rs;
            BigInteger sliceStart = BigInteger.valueOf(rs.start()).add(BigInteger.valueOf(start - 1));
            BigInteger rsEnd = BigInteger.valueOf(rs.end());
            if (sliceStart.compareTo(rsEnd) > 0) return Sequence.empty();
            return RangeSequence.of(sliceStart.longValueExact(), rsEnd.longValueExact());
        }
        int size = seq.size();
        if (start > size) return Sequence.empty();
        if (start <= 1) return seq;
        Sequence.Builder builder = Sequence.builder();
        for (int i = (int) (start - 1); i < size; i++) {
            builder.add(seq.itemAt(i));
        }
        return builder.build();
    }

    static Sequence reverse(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        int size = seq.size();
        Sequence.Builder builder = Sequence.builder();
        for (int i = size - 1; i >= 0; i--) {
            builder.add(seq.itemAt(i));
        }
        return builder.build();
    }

    static Sequence subsequence(Sequence seq, Sequence startSeq, Sequence lenSeq) {
        double dStart = requireSubsequenceDouble(startSeq, "startingLoc");
        double dLen = requireSubsequenceDouble(lenSeq, "length");
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        if (Double.isNaN(dStart) || Double.isNaN(dLen) || dLen <= 0) {
            return Sequence.empty();
        }
        if (dStart == Double.POSITIVE_INFINITY || (dStart == Double.NEGATIVE_INFINITY && dLen == Double.POSITIVE_INFINITY)) {
            return Sequence.empty();
        }
        long start = Math.round(dStart);
        long len = dLen == Double.POSITIVE_INFINITY ? Long.MAX_VALUE : Math.round(dLen);
        if (seq instanceof RangeSequence rs) {
            BigInteger bStart = BigInteger.valueOf(start);
            BigInteger firstPos = bStart.max(BigInteger.ONE);
            BigInteger rsStart = BigInteger.valueOf(rs.start());
            BigInteger rsEnd = BigInteger.valueOf(rs.end());
            BigInteger sliceStart = rsStart.add(firstPos.subtract(BigInteger.ONE));
            BigInteger sliceEnd;
            if (dLen == Double.POSITIVE_INFINITY) {
                sliceEnd = rsEnd;
            } else {
                BigInteger bEndIncl = bStart.add(BigInteger.valueOf(len)).subtract(BigInteger.ONE);
                if (bEndIncl.compareTo(BigInteger.ONE) < 0) return Sequence.empty();
                sliceEnd = rsStart.add(bEndIncl.subtract(BigInteger.ONE)).min(rsEnd);
            }
            if (sliceStart.compareTo(sliceEnd) > 0) return Sequence.empty();
            return RangeSequence.of(sliceStart.longValueExact(), sliceEnd.longValueExact());
        }
        int size = seq.size();
        if (start > size) return Sequence.empty();
        int fromIdx = (int) Math.max(0L, start - 1);
        int toIdx = size;
        if (dLen != Double.POSITIVE_INFINITY) {
            BigInteger endExcl = BigInteger.valueOf(start).add(BigInteger.valueOf(len));
            if (endExcl.compareTo(BigInteger.ONE) <= 0) return Sequence.empty();
            toIdx = endExcl.compareTo(BigInteger.valueOf(size + 1L)) >= 0 ? size : endExcl.intValue() - 1;
        }
        if (fromIdx >= toIdx) return Sequence.empty();
        Sequence.Builder builder = Sequence.builder();
        for (int i = fromIdx; i < toIdx; i++) {
            builder.add(seq.itemAt(i));
        }
        return builder.build();
    }

    static Sequence tail(Sequence seq) {
        if (seq == null || seq.size() <= 1) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        for (int i = 1; i < seq.size(); i++) {
            builder.add(seq.itemAt(i));
        }
        return builder.build();
    }

    static String requireStringOrUntyped(Sequence seq) {
        if (seq == null || seq.isEmpty()) return "";
        if (seq.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new TypeError("XPTY0004", "Expected at most one item for string argument");
        }
        Item item = seq.head();
        if (item instanceof StringValue sv) return sv.stringValue();
        if (item instanceof AnyUriValue auv) return auv.stringValue();
        if (item instanceof UntypedAtomic ua) return ua.stringValue();
        if (item instanceof DoeStringValue dsv) return dsv.stringValue();
        if (item instanceof XdmNode ni) return ni.stringValue();
        if (NumericOperations.isBackwardsCompatible()) {
            return item.stringValue();
        }
        throw new TypeError("XPTY0004", "Expected xs:string or xs:untypedAtomic, but got " + item.getClass().getSimpleName());
    }

    static Sequence localNameFromQName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof QNameValue qv) {
            return StringValue.of(qv.localName());
        }
        throw new TypeError("XPTY0004", "Expected xs:QName, but got " + head.getClass().getSimpleName());
    }

    static Sequence namespaceUriFromQName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof QNameValue qv) {
            return AnyUriValue.of(qv.namespaceUri());
        }
        throw new TypeError("XPTY0004", "Expected xs:QName, but got " + head.getClass().getSimpleName());
    }

    static Sequence prefixFromQName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof QNameValue qv) {
            String prefix = qv.prefix();
            if (prefix == null || prefix.isEmpty()) {
                return Sequence.empty();
            }
            return StringValue.of(prefix);
        }
        throw new TypeError("XPTY0004", "Expected xs:QName, but got " + head.getClass().getSimpleName());
    }

    static double toDouble(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Double.NaN;
        Item item = seq.head();
        if (item instanceof DoubleValue dv) return dv.value();
        if (item instanceof FloatValue fv) return fv.value();
        if (item instanceof IntegerItem iv) return iv.asDouble();
        if (item instanceof DecimalValue dv) return dv.asDouble();
        if (item instanceof BooleanValue bv) return bv.asBoolean() ? 1.0 : 0.0;
        String s = item.stringValue().trim();
        if ("INF".equals(s) || "+INF".equals(s)) return Double.POSITIVE_INFINITY;
        if ("-INF".equals(s)) return Double.NEGATIVE_INFINITY;
        if ("NaN".equals(s)) return Double.NaN;
        try {
            return Double.parseDouble(s);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    static Sequence zeroOrOne(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        SequenceIterator it = seq.iterate();
        Item first = it.next();
        if (it.hasNext()) {
            throw new DynamicError("FORG0003", "fn:zero-or-one called with a sequence of more than one item");
        }
        return first;
    }

    static Sequence oneOrMore(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            throw new DynamicError("FORG0004", "fn:one-or-more called with an empty sequence");
        }
        return seq;
    }

    static Sequence exactlyOne(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            throw new DynamicError("FORG0005", "fn:exactly-one called with an empty sequence");
        }
        SequenceIterator it = seq.iterate();
        Item first = it.next();
        if (it.hasNext()) {
            throw new DynamicError("FORG0005", "fn:exactly-one called with a sequence of more than one item");
        }
        return first;
    }

    static Sequence unordered(Sequence seq) {
        return seq != null ? seq : Sequence.empty();
    }

    static Sequence apply(Sequence fnSeq, Sequence arraySeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new TypeError("XPTY0004", "First argument to fn:apply must be a function item");
        }
        if (arraySeq == null || arraySeq.size() != 1 || !(arraySeq.head() instanceof ArrayItem arr)) {
            throw new TypeError("XPTY0004", "Second argument to fn:apply must be an array");
        }
        if (arr.arrayLength() != fn.arity()) {
            throw new DynamicError("FOAP0001", "Array size (" + arr.arrayLength() + ") does not match function arity (" + fn.arity() + ")");
        }
        List<Sequence> args = new ArrayList<>(arr.arrayLength());
        for (int i = 1; i <= arr.arrayLength(); i++) {
            args.add(arr.get(i));
        }
        return fn.invoke(args);
    }
}
