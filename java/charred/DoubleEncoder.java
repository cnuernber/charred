/* Portions adapted from Equibytes, copyright (c) 2026 Rok Lenarcic, used under the MIT
 * License.  See the Equibytes notice in this project's LICENSE file. */
package charred;

import java.io.IOException;
import java.math.BigInteger;

/** Writes a double with the JVM's decimal spelling, without a temporary String on modern JDKs. */
final class DoubleEncoder {
  // JDK 19 changed the decimal selection rule. The older implementation spells 1e23 differently.
  private static final boolean SHORTEST_DECIMALS = "1.0E23".equals(Double.toString(1e23));
  private static final int MIN_BINARY_EXPONENT = -1074;
  private static final long IMPLICIT_BIT = 1L << 52;
  private static final int MIN_DECIMAL_EXPONENT = -324;
  private static final int MAX_DECIMAL_EXPONENT = 292;

  private static final class Powers {
    // Each Schubfach multiplier occupies two 63-bit limbs.
    static final long[] MULTIPLIERS = new long[2 * (MAX_DECIMAL_EXPONENT - MIN_DECIMAL_EXPONENT + 1)];
    static final long[] POW10 = new long[18];
    static {
      POW10[0] = 1;
      for (int i = 1; i < POW10.length; ++i)
        POW10[i] = POW10[i - 1] * 10;

      BigInteger mask63 = BigInteger.valueOf(Long.MAX_VALUE);
      for (int k = MIN_DECIMAL_EXPONENT; k <= MAX_DECIMAL_EXPONENT; ++k) {
        int e = -k;
        int shift = 125 - floorLog2Pow10(e);
        BigInteger power = BigInteger.TEN.pow(Math.abs(e));
        BigInteger g = (e >= 0 ? power.shiftLeft(shift) : BigInteger.ONE.shiftLeft(shift).divide(power))
          .add(BigInteger.ONE);
        int i = 2 * (k - MIN_DECIMAL_EXPONENT);
        MULTIPLIERS[i] = g.shiftRight(63).longValue();
        MULTIPLIERS[i + 1] = g.and(mask63).longValue();
      }
    }
  }

  private DoubleEncoder() {}

  static void write(UnsyncBufferedWriter writer, double value) throws IOException, CharredException {
    if (!Double.isFinite(value)) {
      if (Double.isNaN(value))
        throw new CharredException("JSON encoding error - NAN detected");
      throw new CharredException("JSON encoding error - +/-INF detected");
    }

    long bits = Double.doubleToRawLongBits(value);
    boolean negative = bits < 0;
    if (value == 0.0) {
      writer.write(negative ? "-0.0" : "0.0");
      return;
    }
    int integer = (int)value;
    if (integer > -10_000_000 && integer < 10_000_000 && integer == value) {
      writer.writeLong(integer);
      writer.write(".0");
      return;
    }
    if (!SHORTEST_DECIMALS) {
      writer.write(Double.toString(value));
      return;
    }

    int biasedExponent = (int)(bits >>> 52) & 0x7ff;
    long fraction = bits & (IMPLICIT_BIT - 1);
    if (biasedExponent == 0) {
      if (fraction < 3) {
        // The shortest scientific spellings with a fractional digit.
        writer.write(fraction == 1 ? (negative ? "-4.9E-324" : "4.9E-324")
                                   : (negative ? "-9.9E-324" : "9.9E-324"));
        return;
      }
      writeShortest(writer, negative, fraction, MIN_BINARY_EXPONENT);
      return;
    }

    long significand = IMPLICIT_BIT | fraction;
    int exponent = biasedExponent - 1075;
    int shift = -exponent;
    if (shift > 0 && shift <= 52) {
      long whole = significand >>> shift;
      if ((whole << shift) == significand) {
        writeDecimal(writer, negative, whole, 0);
        return;
      }
    }
    writeShortest(writer, negative, significand, exponent);
  }

  private static int floorLog2Pow10(int exponent) {
    return (exponent * 1_741_647) >> 19;
  }

  // Schubfach round-to-odd product, from equibytes' NumberEncoder. The operands are
  // non-negative, so NumberParser's Java 8-compatible unsigned multiply-high also works here.
  private static long roundToOdd(long high, long low, long scaled) {
    long lowCarry = (NumberParser.unsignedMultiplyHigh(low, scaled) << 1) | ((low * scaled) >>> 63);
    long highProductLow = high * scaled;
    long sum = highProductLow + lowCarry;
    long result = NumberParser.unsignedMultiplyHigh(high, scaled);
    if (Long.compareUnsigned(sum, highProductLow) < 0)
      ++result;
    return sum != 0 ? result | 1 : result;
  }

  // Giulietti's Schubfach algorithm, adapted from equibytes for decimal text output.
  private static void writeShortest(UnsyncBufferedWriter writer, boolean negative, long c, int q)
    throws IOException {
    // Powers of two above the minimum normal double have a closer neighbor on the left.
    boolean regularSpacing = c != IMPLICIT_BIT || q == MIN_BINARY_EXPONENT;
    int k = (q * 315_653 - (regularSpacing ? 0 : 131_008)) >> 20;
    int shift = q + floorLog2Pow10(-k) + 2;
    int index = 2 * (k - MIN_DECIMAL_EXPONENT);
    long high = Powers.MULTIPLIERS[index];
    long low = Powers.MULTIPLIERS[index + 1];

    long center = c << 2;
    long scaled = roundToOdd(high, low, center << shift);
    long parity = c & 1;
    long lower = roundToOdd(high, low, (center - (regularSpacing ? 2 : 1)) << shift) + parity;
    long upper = roundToOdd(high, low, (center + 2) << shift) - parity;

    long nearest = scaled >>> 2;
    if (nearest >= 100) {
      long shorter = nearest / 10 * 10;
      boolean roundDown = lower <= (shorter << 2);
      boolean roundUp = ((shorter + 10) << 2) <= upper;
      if (roundDown != roundUp) {
        writeDecimal(writer, negative, roundDown ? shorter : shorter + 10, k);
        return;
      }
    }

    boolean roundDown = lower <= (nearest << 2);
    boolean roundUp = ((nearest + 1) << 2) <= upper;
    if (roundDown == roundUp) {
      long midpoint = (nearest << 2) + 2;
      roundDown = scaled < midpoint || (scaled == midpoint && (nearest & 1) == 0);
    }
    writeDecimal(writer, negative, roundDown ? nearest : nearest + 1, k);
  }

  private static void writeDecimal(UnsyncBufferedWriter writer, boolean negative, long significand, int exponent)
    throws IOException {
    // Up to 17 digits, a sign, a decimal point, and an exponent such as E-324.
    if (writer.buf.length - writer.pos < 24)
      writer.flushBuffer();
    char[] buf = writer.buf;
    int start = writer.pos;
    if (negative)
      buf[start++] = '-';

    int digits = ((64 - Long.numberOfLeadingZeros(significand)) * 315_653) >> 20;
    if (significand >= Powers.POW10[digits])
      ++digits;
    int point = digits + exponent;
    boolean scientific = point <= -3 || point > 7;
    int end;
    if (!scientific && point <= 0) {
      buf[start++] = '0';
      buf[start++] = '.';
      for (int i = point; i < 0; ++i)
        buf[start++] = '0';
      end = start + digits;
      writeDigits(buf, end, significand);
      while (buf[end - 1] == '0')
        --end;
    } else {
      int split = start + (scientific ? 1 : point);
      end = start + digits;
      writeDigits(buf, end, significand);
      while (end > split && buf[end - 1] == '0')
        --end;
      if (end > split) {
        System.arraycopy(buf, split, buf, split + 1, end - split);
        buf[split] = '.';
        ++end;
      } else {
        while (end < split)
          buf[end++] = '0';
        buf[end++] = '.';
        buf[end++] = '0';
      }
    }

    if (scientific) {
      buf[end++] = 'E';
      int power = point - 1;
      if (power < 0) {
        buf[end++] = '-';
        power = -power;
      }
      end += power >= 100 ? 3 : (power >= 10 ? 2 : 1);
      writeDigits(buf, end, power);
    }
    writer.pos = end;
  }

  // Emit two digits at a time, backwards from the exclusive end.
  private static void writeDigits(char[] buf, int end, long value) {
    while (value >= 100) {
      long quotient = value / 100;
      int pair = (int)(value - quotient * 100);
      int tens = pair / 10;
      buf[--end] = (char)('0' + pair - tens * 10);
      buf[--end] = (char)('0' + tens);
      value = quotient;
    }
    int pair = (int)value;
    int tens = pair / 10;
    buf[--end] = (char)('0' + pair - tens * 10);
    if (tens != 0)
      buf[--end] = (char)('0' + tens);
  }
}
