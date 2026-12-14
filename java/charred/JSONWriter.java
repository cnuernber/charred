package charred;


import java.io.Writer;
import java.io.IOException;
import java.io.Flushable;
import java.math.BigInteger;
import java.math.BigDecimal;
import java.util.Iterator;
import java.util.function.BiConsumer;
import java.util.function.Function;

import java.util.List;
import java.util.Map;
import clojure.lang.AFn;
import clojure.lang.IKVReduce;
import clojure.lang.Ratio;
import clojure.lang.Util;


public class JSONWriter implements AutoCloseable, Flushable {
  int indent;
  //All output goes through this unsynchronized buffer - w is the same object.
  public final Writer w;
  final UnsyncBufferedWriter bw;
  public final boolean escapeJSSep;
  public final boolean escapeSlash;
  public final boolean escapeUnicode;
  public final String indentStr;
  public final BiConsumer<JSONWriter,Object> objConsumer;
  final CharBuffer charBuffer;
  private KVMapWriter kvMapWriter;
  public JSONWriter(Writer _w,
		    boolean _escapeJSSep,
		    boolean _escapeSlash,
		    boolean _escapeUnicode,
		    String _indentStr,
		    BiConsumer<JSONWriter,Object> _objConsumer) {
    bw = _w instanceof UnsyncBufferedWriter ? (UnsyncBufferedWriter)_w : new UnsyncBufferedWriter(_w);
    w = bw;
    indent = 0;
    charBuffer = new CharBuffer();
    escapeJSSep = _escapeJSSep;
    escapeSlash = _escapeSlash;
    escapeUnicode = _escapeUnicode;
    indentStr = _indentStr != null && _indentStr.length() != 0 ? _indentStr : null;
    objConsumer = _objConsumer;
  }
  public int indent() { return indent; }
  public void indent(int i) { indent = i; }
  public CharBuffer charBuffer() { charBuffer.clear(); return charBuffer; }
  public static void escape(final CharBuffer cb, final char data) {
    cb.append('\\');
    cb.append(data);
  }
  static final char[] HEX = "0123456789abcdef".toCharArray();
  public static void toHexString(final CharBuffer cb, final char data) {
    escape(cb, 'u');
    cb.append(HEX[(data >> 12) & 0xF]);
    cb.append(HEX[(data >> 8) & 0xF]);
    cb.append(HEX[(data >> 4) & 0xF]);
    cb.append(HEX[data & 0xF]);
  }
  public static void writeBuffer(Writer w, CharBuffer b) throws IOException {
    w.write(b.buffer(), 0, b.length());
  }
  public static boolean isJSSep(final char data) {
    return data == 8232 || data == 8233;
  }
  public void writeStringFallback(CharBuffer cb, CharSequence data) throws IOException {
    final int dlen = data.length();
    for (int idx = 0; idx < dlen; ++idx ) {
      final char cdata = data.charAt(idx);
      switch(cdata) {
      case '\\':
      case '"':
	escape(cb,cdata);
	break;
      case '/':
	if (escapeSlash)
	  escape(cb,cdata);
	else
	  cb.append(cdata);
	break;
      case '\f': escape(cb,'f'); break;
      case '\n': escape(cb, 'n'); break;
      case '\r': escape(cb, 'r'); break;
      case '\b': escape(cb, 'b'); break;
      case '\t': escape(cb, 't'); break;
      default:
	if (cdata < 32 ||
	    (escapeJSSep && isJSSep(cdata))) {
	  toHexString(cb, cdata);
	} else if (escapeUnicode && (cdata >= 128)) {
	  toHexString(cb,cdata);
	} else {
	  cb.append(cdata);
	}
	break;
      }
    }
  }

  public void writeString(CharSequence data) throws IOException {
    final int dlen = data.length();
    final boolean escSlash = escapeSlash;
    final boolean escUni = escapeUnicode;
    final boolean escJS = escapeJSSep;
    int idx = 0;

    while (idx < dlen) {
      final char c = data.charAt(idx);
      if (c < 128) {
        if (c < 32 || c == '"' || c == '\\' || (escSlash && c == '/'))
          break;
      } else if (escUni || (escJS && (c == 8232 || c == 8233))) {
        break;
      }
      ++idx;
    }

    final UnsyncBufferedWriter writer = bw;
    //Common case - nothing to escape so write the string straight through.
    if (idx == dlen) {
      if (data instanceof String) {
        writer.writeQuoted((String)data);
      } else {
        writer.write('"');
        writer.writeCharSequence(data, 0, dlen);
        writer.write('"');
      }
      return;
    }
    writer.write('"');
    if (idx > 0)
      writer.writeCharSequence(data, 0, idx);
    int runStart = idx;
    for (; idx < dlen; ++idx) {
      final char c = data.charAt(idx);
      if (c < 128) {
        if (c >= 32 && c != '"' && c != '\\' && !(escSlash && c == '/'))
          continue;
      } else if (!escUni && !(escJS && (c == 8232 || c == 8233))) {
        continue;
      }
      if (idx > runStart)
        writer.writeCharSequence(data, runStart, idx);
      switch (c) {
      case '\\':
      case '"':
      case '/':
        writer.writeEscape(c);
        break;
      case '\f': writer.writeEscape('f'); break;
      case '\n': writer.writeEscape('n'); break;
      case '\r': writer.writeEscape('r'); break;
      case '\b': writer.writeEscape('b'); break;
      case '\t': writer.writeEscape('t'); break;
      default:
        writer.writeHexEscape(c);
        break;
      }
      runStart = idx + 1;
    }
    if (dlen > runStart)
      writer.writeCharSequence(data, runStart, dlen);
    writer.write('"');
  }

  public void writeNumber(Number n) throws Exception {
    if (n instanceof Long || n instanceof Integer || n instanceof Short || n instanceof Byte) {
      bw.writeLong(n.longValue());
      return;
    }
    if (n instanceof Double || n instanceof Ratio) {
      DoubleEncoder.write(bw, n.doubleValue());
      return;
    }
    if (n instanceof Float) {
      final Float dn = (Float)n;
      if (!Float.isFinite(dn)) {
	if (Float.isNaN(dn))
	  throw new CharredException("JSON encoding error - NAN detected");
	else
	  throw new CharredException("JSON encoding error - +/-INF detected");
      }
    }
    w.write(n.toString());
  }

  public void writeIndent() throws Exception {
    if (indent == 0 || indentStr == null)
      return;
    if (indent == 1)
      bw.write(indentStr);
    else {
      for(int idx = 0; idx < indent; ++idx)
	bw.write(indentStr);
    }
  }
  public void writeObject(Object obj) throws Exception {
    final BiConsumer<JSONWriter,Object> consumer = objConsumer;
    if (obj instanceof String) {
      writeString((String)obj);
    } else if (obj instanceof Number) {
      writeNumber((Number)obj);
    } else if (obj == null) {
      bw.writeNull();
    }
    else if (obj instanceof Boolean) {
      if ((Boolean)obj)
	bw.writeTrue();
      else
	bw.writeFalse();
    } else {
      //We bail here to the consumer so we can do things like stringify keywords and such.
      //Thus we accept a very small hit to perf in the case where that isn't necessary.
      consumer.accept(this,obj);
    }
  }
  public void writeArray(Iterator<Object> iter) throws Exception {
    ++indent;
    bw.write('[');
    boolean first = true;
    for(boolean c = iter.hasNext(); c; c = iter.hasNext() ) {
      if(!first)
	bw.write(',');
      first = false;
      writeObject(iter.next());
    }
    bw.write(']');
    --indent;
  }
  public void writeList(List<?> list) throws Exception {
    ++indent;
    bw.write('[');
    final int n = list.size();
    for (int i = 0; i < n; ++i) {
      if (i != 0)
	bw.write(',');
      writeObject(list.get(i));
    }
    bw.write(']');
    --indent;
  }
  public void writeMap(Iterator<Map.Entry> iter) throws Exception {
    writeMap(iter, null);
  }
  public void writeMap(Iterator<Map.Entry> iter, Function<Object,Object> keyFn) throws Exception {
    final boolean hasIndent = indentStr != null;
    if (hasIndent) {
      if (indent != 0) bw.write('\n');
      writeIndent();
    }
    bw.write('{');
    ++indent;
    boolean first = true;
    for (boolean c = iter.hasNext(); c; c = iter.hasNext()) {
      Map.Entry val = iter.next();
      final Object k = val.getKey();
      final Object key = k != null && keyFn != null ? keyFn.apply(k) : k;
      Object v = val.getValue();
      if (!first) {
	bw.write(',');
      }
      if(hasIndent) {
	bw.write('\n');
	writeIndent();
      }
      first = false;
      writeString(String.valueOf(key));
      if(hasIndent)
	bw.writeColonSpace();
      else
	bw.write(':');
      writeObject(v);
    }
    --indent;
    if (hasIndent && !first) {
      bw.write('\n');
      writeIndent();
    }
    bw.write('}');
  }

  private final class KVMapWriter extends AFn {
    Function<Object,Object> keyFn;

    @Override
    public Object invoke(Object firstObj, Object k, Object v) {
      try {
        final boolean hasIndent = indentStr != null;
        final Object key = k != null && keyFn != null ? keyFn.apply(k) : k;
        if (firstObj == Boolean.FALSE) {
          bw.write(',');
        }
        if (hasIndent) {
          bw.write('\n');
          writeIndent();
        }
        writeString(String.valueOf(key));
        if (hasIndent)
          bw.writeColonSpace();
        else
          bw.write(':');
        writeObject(v);
        return Boolean.FALSE;
      } catch (Exception e) {
        throw Util.sneakyThrow(e);
      }
    }
  }

  @SuppressWarnings("unchecked")
  public void writeKVMap(IKVReduce map, Function<Object,Object> keyFn) throws Exception {
    // kvreduce costs more stack per nesting level than iterating - a large hash map
    // recurses through its trie nodes inside kvreduce. Past a moderate depth, iterate so
    // deeply nested maps can be written (a 200-key hash map nests ~2.4x deeper this way).
    if (indent >= 64 && map instanceof Iterable) {
      writeMap(((Iterable<Map.Entry>)map).iterator(), keyFn);
      return;
    }
    final boolean hasIndent = indentStr != null;
    if (hasIndent) {
      if (indent != 0) bw.write('\n');
      writeIndent();
    }
    bw.write('{');
    ++indent;
    KVMapWriter writer = kvMapWriter;
    if (writer == null) {
      writer = new KVMapWriter();
      kvMapWriter = writer;
    }
    final Function<Object,Object> prevKeyFn = writer.keyFn;
    writer.keyFn = keyFn;
    final Object res;
    try {
      res = map.kvreduce(writer, Boolean.TRUE);
    } finally {
      writer.keyFn = prevKeyFn;
    }
    --indent;
    if (hasIndent && res == Boolean.FALSE) {
      bw.write('\n');
      writeIndent();
    }
    bw.write('}');
  }

  public void close() throws Exception {
    bw.close();
  }
  
  public void flush() throws IOException {
    bw.flush();
  }
}
