package io.github.community.gtp.translation;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/** Bounded LZ4 frame decoding; checksums detect corruption, not authenticity. */
final class Lz4FrameDecoder {
  private static final int LIMIT = 16 * 1024 * 1024;
  private static final int P1 = 0x9e3779b1, P2 = 0x85ebca77, P3 = 0xc2b2ae3d;
  private static final int P4 = 0x27d4eb2f, P5 = 0x165667b1;

  private Lz4FrameDecoder() {}

  static byte[] decode(byte[] input) {
    Cursor cursor = new Cursor(input, 4, input.length);
    int flags = cursor.byteValue();
    int descriptor = cursor.byteValue();
    require((flags >>> 6) == 1, "unsupported-version");
    require((flags & 2) == 0 && (descriptor & 0x8f) == 0, "reserved-bits");
    int sizeCode = (descriptor >>> 4) & 7;
    require(sizeCode >= 4, "invalid-block-size-code");
    int blockMaximum = 1 << (8 + 2 * sizeCode);
    long contentSize = -1;
    if ((flags & 8) != 0) {
      contentSize = cursor.word() & 0xffffffffL;
      require(cursor.word() == 0 && contentSize <= LIMIT, "output-too-large");
    }
    require((flags & 1) == 0, "external-dictionary-not-supported");
    int expectedHeader = (hash(input, 4, cursor.position - 4) >>> 8) & 255;
    require(cursor.byteValue() == expectedHeader, "header-checksum-mismatch");
    Buffer output = new Buffer(contentSize < 0 ? 8192 : (int) contentSize);
    while (true) {
      int blockHeader = cursor.word();
      if (blockHeader == 0) break;
      int size = blockHeader & 0x7fffffff;
      require(size <= blockMaximum && size <= cursor.remaining(), "block-out-of-range");
      int start = cursor.position;
      cursor.position += size;
      if ((flags & 16) != 0) {
        require(cursor.word() == hash(input, start, size), "block-checksum-mismatch");
      }
      int outputStart = output.size();
      if (blockHeader < 0) {
        output.append(input, start, size);
      } else {
        decodeBlock(new Cursor(input, start, start + size), output,
            (flags & 32) != 0 ? outputStart : 0, blockMaximum);
      }
      require(output.size() - outputStart <= blockMaximum, "decoded-block-too-large");
    }
    if ((flags & 4) != 0) {
      require(cursor.word() == output.checksum(), "content-checksum-mismatch");
    }
    require(cursor.remaining() == 0, "trailing-data");
    require(contentSize < 0 || contentSize == output.size(), "content-size-mismatch");
    return output.toByteArray();
  }

  private static void decodeBlock(Cursor cursor, Buffer output, int historyStart, int maximum) {
    int outputStart = output.size();
    while (cursor.remaining() > 0) {
      int token = cursor.byteValue();
      int literals = cursor.length(token >>> 4);
      require(literals <= cursor.remaining(), "literal-out-of-range");
      require(literals <= maximum - (output.size() - outputStart), "decoded-block-too-large");
      output.append(cursor.input, cursor.position, literals);
      cursor.position += literals;
      if (cursor.remaining() == 0) return;
      int offset = cursor.byteValue() | (cursor.byteValue() << 8);
      require(offset > 0 && offset <= output.size() - historyStart, "invalid-match-offset");
      int match = cursor.length(token & 15) + 4;
      require(match <= maximum - (output.size() - outputStart), "decoded-block-too-large");
      output.match(offset, match);
    }
    throw new IllegalArgumentException("missing-final-literals");
  }

  private static final class Cursor {
    final byte[] input;
    final int end;
    int position;

    Cursor(byte[] input, int position, int end) {
      this.input = input;
      this.position = position;
      this.end = end;
    }

    int remaining() { return end - position; }

    int byteValue() {
      require(position < end, "truncated-frame");
      return input[position++] & 255;
    }

    int word() {
      require(remaining() >= 4, "truncated-frame");
      int value = littleEndian(input, position);
      position += 4;
      return value;
    }

    int length(int initial) {
      int total = initial;
      if (initial == 15) {
        int next;
        do {
          next = byteValue();
          require(total <= LIMIT - next, "length-too-large");
          total += next;
        } while (next == 255);
      }
      return total;
    }
  }

  private static final class Buffer extends ByteArrayOutputStream {
    Buffer(int initial) { super(initial); }

    private void reserve(int extra) {
      require(extra <= LIMIT - count, "output-too-large");
      int needed = count + extra;
      if (needed > buf.length) buf = Arrays.copyOf(buf,
          Math.max(needed, Math.min(LIMIT, Math.max(32, buf.length * 2))));
    }

    void append(byte[] input, int offset, int length) {
      reserve(length);
      System.arraycopy(input, offset, buf, count, length);
      count += length;
    }

    void match(int offset, int length) {
      reserve(length);
      int end = count + length;
      while (count < end) {
        buf[count] = buf[count - offset];
        count++;
      }
    }

    int checksum() { return hash(buf, 0, count); }
  }

  private static int littleEndian(byte[] input, int offset) {
    return (input[offset] & 255) | ((input[offset + 1] & 255) << 8)
        | ((input[offset + 2] & 255) << 16) | ((input[offset + 3] & 255) << 24);
  }

  private static int round(int value, int lane) {
    return Integer.rotateLeft(value + lane * P2, 13) * P1;
  }

  // XXH32, seed zero, per the published algorithm (not a cryptographic hash).
  private static int hash(byte[] input, int offset, int length) {
    int end = offset + length;
    int value;
    if (length >= 16) {
      int a = P1 + P2, b = P2, c = 0, d = -P1;
      do {
        a = round(a, littleEndian(input, offset));
        b = round(b, littleEndian(input, offset + 4));
        c = round(c, littleEndian(input, offset + 8));
        d = round(d, littleEndian(input, offset + 12));
        offset += 16;
      } while (offset <= end - 16);
      value = Integer.rotateLeft(a, 1) + Integer.rotateLeft(b, 7)
          + Integer.rotateLeft(c, 12) + Integer.rotateLeft(d, 18);
    } else {
      value = P5;
    }
    value += length;
    while (offset <= end - 4) {
      value = Integer.rotateLeft(value + littleEndian(input, offset) * P3, 17) * P4;
      offset += 4;
    }
    while (offset < end) value = Integer.rotateLeft(value + (input[offset++] & 255) * P5, 11) * P1;
    value = (value ^ (value >>> 15)) * P2;
    value = (value ^ (value >>> 13)) * P3;
    return value ^ (value >>> 16);
  }

  private static void require(boolean condition, String reason) {
    if (!condition) throw new IllegalArgumentException(reason);
  }
}
