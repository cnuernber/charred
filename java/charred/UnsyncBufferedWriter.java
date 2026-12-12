package charred;


import java.io.IOException;
import java.io.Writer;


/**
 * Unsynchronized buffered writer.  java.io.BufferedWriter and StringWriter take a lock
 * on every call which dominates the cost of writing small json tokens.
 */
public final class UnsyncBufferedWriter extends Writer {
  static final char[] HEX = "0123456789abcdef".toCharArray();
  static final char[] DIGIT_TENS = new char[100];
  static final char[] DIGIT_ONES = new char[100];
  static {
    for (int i = 0; i < 100; ++i) {
      DIGIT_TENS[i] = (char)('0' + (i / 10));
      DIGIT_ONES[i] = (char)('0' + (i % 10));
    }
  }

  final Writer w;
  final char[] buf;
  int pos;

  public UnsyncBufferedWriter(Writer _w, int bufsize) {
    w = _w;
    buf = new char[Math.max(bufsize, 64)];
    pos = 0;
  }
  public UnsyncBufferedWriter(Writer _w) {
    this(_w, 8192);
  }

  final void flushBuffer() throws IOException {
    if (pos > 0) {
      w.write(buf, 0, pos);
      pos = 0;
    }
  }

  public final void write(int c) throws IOException {
    if (pos == buf.length)
      flushBuffer();
    buf[pos++] = (char)c;
  }

  public final void write(char[] data, int off, int len) throws IOException {
    if (len > buf.length - pos) {
      flushBuffer();
      if (len > buf.length) {
        w.write(data, off, len);
        return;
      }
    }
    System.arraycopy(data, off, buf, pos, len);
    pos += len;
  }

  public final void write(String data, int off, int len) throws IOException {
    if (len > buf.length - pos) {
      flushBuffer();
      if (len > buf.length) {
        w.write(data, off, len);
        return;
      }
    }
    data.getChars(off, off + len, buf, pos);
    pos += len;
  }

  public final void write(String data) throws IOException {
    write(data, 0, data.length());
  }

  public final void writeCharSequence(CharSequence data, int start, int end) throws IOException {
    if (data instanceof String) {
      write((String)data, start, end - start);
      return;
    }
    for (int i = start; i < end; ++i) {
      write(data.charAt(i));
    }
  }

  public final void writeQuoted(String data) throws IOException {
    final int len = data.length();
    if (len + 2 <= buf.length - pos) {
      final char[] b = buf;
      int p = pos;
      b[p++] = '"';
      data.getChars(0, len, b, p);
      p += len;
      b[p++] = '"';
      pos = p;
    } else {
      write('"');
      write(data, 0, len);
      write('"');
    }
  }

  public final void writeNull() throws IOException {
    if (buf.length - pos < 4)
      flushBuffer();
    final char[] b = buf;
    int p = pos;
    b[p] = 'n';
    b[p + 1] = 'u';
    b[p + 2] = 'l';
    b[p + 3] = 'l';
    pos = p + 4;
  }

  public final void writeTrue() throws IOException {
    if (buf.length - pos < 4)
      flushBuffer();
    final char[] b = buf;
    int p = pos;
    b[p] = 't';
    b[p + 1] = 'r';
    b[p + 2] = 'u';
    b[p + 3] = 'e';
    pos = p + 4;
  }

  public final void writeFalse() throws IOException {
    if (buf.length - pos < 5)
      flushBuffer();
    final char[] b = buf;
    int p = pos;
    b[p] = 'f';
    b[p + 1] = 'a';
    b[p + 2] = 'l';
    b[p + 3] = 's';
    b[p + 4] = 'e';
    pos = p + 5;
  }

  public final void writeColonSpace() throws IOException {
    if (buf.length - pos < 2)
      flushBuffer();
    final char[] b = buf;
    int p = pos;
    b[p] = ':';
    b[p + 1] = ' ';
    pos = p + 2;
  }

  public final void writeEscape(char c) throws IOException {
    if (buf.length - pos < 2)
      flushBuffer();
    final char[] b = buf;
    int p = pos;
    b[p] = '\\';
    b[p + 1] = c;
    pos = p + 2;
  }

  public final void writeHexEscape(char c) throws IOException {
    if (buf.length - pos < 6)
      flushBuffer();
    final char[] b = buf;
    int p = pos;
    b[p] = '\\';
    b[p + 1] = 'u';
    b[p + 2] = HEX[(c >> 12) & 0xF];
    b[p + 3] = HEX[(c >> 8) & 0xF];
    b[p + 4] = HEX[(c >> 4) & 0xF];
    b[p + 5] = HEX[c & 0xF];
    pos = p + 6;
  }

  private static int longStringSize(long v) {
    long p = 10L;
    for (int i = 1; i < 19; ++i) {
      if (v < p)
        return i;
      p = 10L * p;
    }
    return 19;
  }

  //Long.MIN_VALUE has 20 characters.
  public final void writeLong(long v) throws IOException {
    if (v >= 0L && v < 10L) {
      write('0' + (int)v);
      return;
    }
    if (v == Long.MIN_VALUE) {
      write("-9223372036854775808");
      return;
    }
    if (buf.length - pos < 20)
      flushBuffer();
    final char[] b = buf;
    int p = pos;
    if (v < 0L) {
      b[p++] = '-';
      v = -v;
    }
    int idx = p + longStringSize(v);
    pos = idx;
    while (v >= 100L) {
      final long q = v / 100L;
      final int r = (int)(v - q * 100L);
      v = q;
      b[--idx] = DIGIT_ONES[r];
      b[--idx] = DIGIT_TENS[r];
    }
    final int iv = (int)v;
    if (iv >= 10) {
      b[--idx] = DIGIT_ONES[iv];
      b[--idx] = DIGIT_TENS[iv];
    } else {
      b[--idx] = (char)('0' + iv);
    }
  }

  public final void flush() throws IOException {
    flushBuffer();
    w.flush();
  }

  public final void close() throws IOException {
    flushBuffer();
    w.close();
  }
}
