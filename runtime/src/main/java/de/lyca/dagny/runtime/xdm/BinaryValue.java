// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Immutable XDM value for {@code xs:hexBinary} and {@code xs:base64Binary}.
 */
public final class BinaryValue implements AtomicItem {

    private static final HexFormat UPPER_HEX = HexFormat.of().withUpperCase();
    private static final String B64_2EQ_PENULT = "AQgw";
    private static final String B64_1EQ_PENULT = "AEIMQUYcgkosw048";

    private final AtomicType type;
    private final byte[] bytes;

    private BinaryValue(AtomicType type, byte[] bytes) {
        if (type != AtomicType.HEX_BINARY && type != AtomicType.BASE64_BINARY) {
            throw new IllegalArgumentException("Invalid binary atomic type: " + type);
        }
        this.type = type;
        this.bytes = Objects.requireNonNull(bytes, "bytes must not be null");
    }

    public static BinaryValue ofHex(byte[] bytes) {
        return new BinaryValue(AtomicType.HEX_BINARY, bytes.clone());
    }

    public static BinaryValue ofBase64(byte[] bytes) {
        return new BinaryValue(AtomicType.BASE64_BINARY, bytes.clone());
    }

    public static BinaryValue parseHex(String raw) {
        if (raw == null) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:hexBinary: null");
        }
        String s = trimXmlWhitespace(raw);
        int len = s.length();
        if ((len & 1) != 0) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:hexBinary (odd length): " + raw);
        }
        byte[] decoded = new byte[len >>> 1];
        for (int i = 0; i < len; i += 2) {
            int hi = hexDigit(s.charAt(i));
            int lo = hexDigit(s.charAt(i + 1));
            if (hi < 0 || lo < 0) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:hexBinary character in: " + raw);
            }
            decoded[i >>> 1] = (byte) ((hi << 4) | lo);
        }
        return new BinaryValue(AtomicType.HEX_BINARY, decoded);
    }

    public static BinaryValue parseBase64(String raw) {
        if (raw == null) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:base64Binary: null");
        }
        StringBuilder cleaned = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (!isXmlWhitespace(c)) {
                cleaned.append(c);
            }
        }
        int len = cleaned.length();
        if (len == 0) {
            return new BinaryValue(AtomicType.BASE64_BINARY, new byte[0]);
        }
        if ((len & 3) != 0) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:base64Binary length (must be multiple of 4): " + raw);
        }
        int pad = 0;
        if (cleaned.charAt(len - 1) == '=') {
            pad++;
            if (cleaned.charAt(len - 2) == '=') {
                pad++;
            }
        }
        int dataEnd = len - pad;
        for (int i = 0; i < dataEnd; i++) {
            if (!isBase64DataChar(cleaned.charAt(i))) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:base64Binary character in: " + raw);
            }
        }
        if (pad == 2) {
            char c = cleaned.charAt(len - 3);
            if (B64_2EQ_PENULT.indexOf(c) < 0) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:base64Binary non-zero padding bits before '==': " + raw);
            }
        } else if (pad == 1) {
            char c = cleaned.charAt(len - 2);
            if (B64_1EQ_PENULT.indexOf(c) < 0) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:base64Binary non-zero padding bits before '=': " + raw);
            }
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(cleaned.toString());
            return new BinaryValue(AtomicType.BASE64_BINARY, decoded);
        } catch (IllegalArgumentException e) {
            throw new XsltDynamicError("FORG0001", "Invalid xs:base64Binary: " + raw, e);
        }
    }

    public BinaryValue toBase64Binary() {
        return type == AtomicType.BASE64_BINARY ? this : new BinaryValue(AtomicType.BASE64_BINARY, bytes);
    }

    public BinaryValue toHexBinary() {
        return type == AtomicType.HEX_BINARY ? this : new BinaryValue(AtomicType.HEX_BINARY, bytes);
    }

    public byte[] bytes() {
        return bytes.clone();
    }

    public int compareBytesUnsigned(BinaryValue other) {
        return Arrays.compareUnsigned(this.bytes, other.bytes);
    }

    @Override
    public AtomicType atomicType() {
        return type;
    }

    @Override
    public String stringValue() {
        if (type == AtomicType.HEX_BINARY) {
            return UPPER_HEX.formatHex(bytes);
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof BinaryValue other)) return false;
        return this.type == other.type && Arrays.equals(this.bytes, other.bytes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, Arrays.hashCode(bytes));
    }

    @Override
    public String toString() {
        return stringValue();
    }

    private static boolean isXmlWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private static String trimXmlWhitespace(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isXmlWhitespace(s.charAt(start))) start++;
        while (end > start && isXmlWhitespace(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    private static boolean isBase64DataChar(char c) {
        return (c >= 'A' && c <= 'Z')
                || (c >= 'a' && c <= 'z')
                || (c >= '0' && c <= '9')
                || c == '+'
                || c == '/';
    }
}
