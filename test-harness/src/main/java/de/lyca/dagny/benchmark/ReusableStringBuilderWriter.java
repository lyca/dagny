// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import java.io.Writer;

/**
 * Unsynchronized reusable {@link Writer} backed by a {@link StringBuilder}.
 *
 * <p>Avoids the {@code synchronized StringBuffer} lock and per-invocation buffer allocation noise
 * introduced by {@link java.io.StringWriter} in single-threaded, multi-threaded, virtual-thread,
 * and {@code -prof gc} JMH benchmarks.
 */
final class ReusableStringBuilderWriter extends Writer {

    private final StringBuilder buffer;

    ReusableStringBuilderWriter(int initialCapacity) {
        this.buffer = new StringBuilder(initialCapacity);
    }

    void reset() {
        buffer.setLength(0);
    }

    int length() {
        return buffer.length();
    }

    @Override
    public void write(int c) {
        buffer.append((char) c);
    }

    @Override
    public void write(char[] cbuf, int off, int len) {
        buffer.append(cbuf, off, len);
    }

    @Override
    public void write(String str) {
        buffer.append(str);
    }

    @Override
    public void write(String str, int off, int len) {
        buffer.append(str, off, off + len);
    }

    @Override
    public Writer append(CharSequence csq) {
        buffer.append(csq);
        return this;
    }

    @Override
    public Writer append(CharSequence csq, int start, int end) {
        buffer.append(csq, start, end);
        return this;
    }

    @Override
    public Writer append(char c) {
        buffer.append(c);
        return this;
    }

    @Override
    public void flush() {
        // no-op
    }

    @Override
    public void close() {
        // no-op: intentionally reusable across benchmark invocations
    }

    @Override
    public String toString() {
        return buffer.toString();
    }
}
