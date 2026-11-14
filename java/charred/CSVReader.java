package charred;


import java.io.EOFException;
import java.util.Collection;
import java.util.List;
import java.util.function.LongPredicate;


public final class CSVReader {
  final CharReader reader;
  final char quot;
  final char sep;
  final char comment;
  final char escape;
  public static final int EOF=-1;
  public static final int EOL=-2;
  public static final int SEP=1;
  public static final int QUOT=2;
  public static final int COMMENT=3;

  public static final int bufferLength(char[] buffer) { return buffer != null ? buffer.length : 0; }

  public CSVReader(CharReader rdr, char _quot, char _sep, char _comment, char _escape) {
    reader = rdr;
    quot = _quot;
    sep = _sep;
    comment = _comment;
    escape = _escape;
  }

  final void csvReadQuote(CharBuffer sb) throws EOFException {
    char[] buffer = reader.buffer();
    final char localEscape = escape;
    while(buffer != null) {
      int startpos = reader.position();
      int len = buffer.length;
      for(int pos = startpos; pos < len; ++pos) {
	final char curChar = buffer[pos];
	if (curChar == quot) {
	  sb.append(buffer,startpos,pos);
	  if (reader.readFrom(pos+1) == quot) {
	    sb.append(quot);
	    buffer = reader.buffer();
	    len = bufferLength(buffer);
	    startpos = reader.position();
	    //account for loop increment
	    pos = startpos - 1;
	  } else {
	    reader.unread();
	    return;
	  }
	} else if (curChar == localEscape) {
	  sb.append(buffer,startpos,pos);
	  final int escaped = reader.readFrom(pos+1);
	  if (escaped == -1)
	    throw new EOFException("CSV parse error - EOF encountered within quote - " + sb.toString());
	  sb.append((char)escaped);
	  buffer = reader.buffer();
	  len = bufferLength(buffer);
	  startpos = reader.position();
	  //Account for loop increment
	  pos = startpos - 1;
	  // System.out.println("len " + String.valueOf(len) +
	  // 		     " startpos " + String.valueOf(startpos) +
	  // 		     " pos " + String.valueOf(pos) +
	  // 		     " buffer[pos] " + String.valueOf(buffer[pos]));
	}
      }
      sb.append(buffer,startpos,len);
      buffer = reader.nextBuffer();
    }
    throw new EOFException("CSV parse error - EOF encountered within quote - " + sb.toString());
  }
  final void csvReadComment() throws EOFException {
    char[] buffer = reader.buffer();
    while(buffer != null) {
      final int startpos = reader.position();
      final int len = buffer.length;
      for(int pos = startpos; pos < len; ++pos) {
	final char curChar = buffer[pos];
	if (curChar == '\n') {
	  reader.position(pos + 1);
	  return;
	} else if (curChar == '\r') {
	  if (reader.readFrom(pos+1) != '\n') {
	    reader.unread();
	  }
	  return;
	}
      }
      buffer = reader.nextBuffer();
    }
    //EOF encountered inside quote
  }
  //When a field lies entirely within one buffer and nothing was accumulated in the
  //string builder we record its range here instead of copying it.
  char[] fieldBuf;
  int fieldStart;
  int fieldEnd;
  final void endField(CharBuffer sb, char[] buffer, int startpos, int pos) {
    if (sb.length() == 0) {
      fieldBuf = buffer;
      fieldStart = startpos;
      fieldEnd = pos;
    } else {
      sb.append(buffer, startpos, pos);
    }
  }
  //Value of the field most recently ended by csvRead.
  final Object fieldValue(CharBuffer sb) {
    final char[] fb = fieldBuf;
    if (fb != null) {
      fieldBuf = null;
      return sb.toString(fb, fieldStart, fieldEnd);
    }
    return sb.toString();
  }
  //Read a row from a CSV file.
  final int csvRead(CharBuffer sb, final boolean enableComment, final boolean enableQuote) throws EOFException {
    fieldBuf = null;
    char[] buffer = reader.buffer();
    final char localSep = sep;
    final char localEscape = escape;
    boolean ec = enableComment;
    boolean eq = enableQuote;
    while(buffer != null) {
      int startpos = reader.position();
      int len = buffer.length;
      int pos = startpos;
      //Comments and quotes are only recognized on the first character.
      if ((ec || eq) && pos < len) {
	final char curChar = buffer[pos];
	if (curChar == comment && ec) {
	  reader.position(pos + 1);
	  return COMMENT;
	} else if (curChar == quot && eq) {
	  reader.position(pos + 1);
	  return QUOT;
	}
	ec = false;
	eq = false;
      }
      for(; pos < len; ++pos) {
	final char curChar = buffer[pos];
	if (curChar != localSep && curChar != '\n' && curChar != '\r' && curChar != localEscape)
	  continue;
	if (curChar == localSep) {
	  endField(sb, buffer, startpos, pos);
	  reader.position(pos + 1);
	  return SEP;
	} else if (curChar == localEscape) {
	  sb.append(buffer, startpos, pos);
	  final int escaped = reader.readFrom(pos+1);
	  //A trailing escape at EOF has nothing to escape.
	  if (escaped == -1)
	    return EOF;
	  sb.append((char)escaped);
	  buffer = reader.buffer();
	  len = bufferLength(buffer);
	  startpos = reader.position();
	  //Account for loop increment
	  pos = startpos - 1;
	} else if (curChar == '\n') {
	  endField(sb, buffer, startpos, pos);
	  reader.position(pos + 1);
	  return EOL;
	} else if (curChar == '\r') {
	  //Peeking past a \r at the end of the buffer moves to the next buffer, after which
	  //an async reader may refill this one - so the field must be copied, not referenced.
	  if (pos + 1 < len)
	    endField(sb, buffer, startpos, pos);
	  else
	    sb.append(buffer, startpos, pos);
	  if (reader.readFrom(pos+1) != '\n') {
	    reader.unread();
	  }
	  return EOL;
	}
      }
      sb.append(buffer, startpos, len);
      buffer = reader.nextBuffer();
    }
    return EOF;
  }

  public boolean commentsEnabled() { return comment != 0; }

  public static final class RowReader
  {
    final CSVReader rdr;
    final CharBuffer sb;
    LongPredicate pred;
    final JSONReader.ArrayReader arrayReader;

    public RowReader(CharReader _r, CharBuffer cb, LongPredicate _pred,
		     char quot, char sep, char comment, char escape,
		     JSONReader.ArrayReader _aryReader) {
      rdr = new CSVReader(_r, quot, sep, comment, escape);
      sb = cb;
      pred = _pred;
      arrayReader = _aryReader;
    }
    public void setPredicate(LongPredicate p) { pred = p; }
    public static final boolean emptyStr(String s) {
      return s == null || s.length() == 0;
    }
    public static final boolean emptyRow(List row) {
      int sz = row.size();
      return sz == 0 || (sz == 1 && emptyStr((String)row.get(0)));
    }
    public final Object nextRow() throws EOFException {
      //It turns out it is fast to just create a new row object
      //rather than clone an existing one.
      Object curRow = arrayReader.newArray();
      sb.clear();
      int tag;
      int colidx = 0;
      boolean comment = rdr.commentsEnabled();
      boolean quote = true;
      final LongPredicate p = pred;
      do {
	tag = rdr.csvRead(sb, comment, quote);
	comment = false;
	quote = false;
	if(tag != QUOT) {
	  if(tag == COMMENT) {
	    rdr.csvReadComment();
	    comment = true;
	  } else {
	    if (p.test(colidx))
	      curRow = arrayReader.onValue(curRow, rdr.fieldValue(sb));
	    ++colidx;
	    sb.clear();
	    quote = true;
	  }
	} else {
	  rdr.csvReadQuote(sb);
	}
      } while(tag > 0);
      curRow = arrayReader.finalizeArray(curRow);
      if (!(tag == EOF && emptyRow((List)curRow))) {
	return curRow;
      }
      else
	return null;
    }
  }
}
