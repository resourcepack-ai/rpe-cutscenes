package ai.resourcepack.addons.cutscenes.edit;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * The snapshot's block encoding: run-length pairs of unsigned LEB128 varints,
 * (run length, palette index), over every block in x-fastest, then z, then y
 * order. Studio's editor decodes it; the wire's {@code Snapshot.blocks} says
 * the same in one line.
 *
 * <p>Fed one index at a time, so a quarter-million-block area never sits in
 * memory as an int per block.
 */
public final class Rle {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private int current = -1;
    private long run;
    private long count;

    public void add(int index) {
        if (index < 0) throw new IllegalArgumentException("negative palette index");
        count++;
        if (index == current) {
            run++;
            return;
        }
        flush();
        current = index;
        run = 1;
    }

    private void flush() {
        if (run > 0) {
            varint(out, run);
            varint(out, current);
        }
        run = 0;
    }

    /** How many blocks went in. */
    public long count() {
        return count;
    }

    /** The encoded pairs. */
    public byte[] finish() {
        flush();
        current = -1;
        return out.toByteArray();
    }

    static void varint(ByteArrayOutputStream out, long value) {
        long v = value;
        while ((v & ~0x7FL) != 0) {
            out.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        out.write((int) v);
    }

    /** Decodes back into one index per block (for tests, and to check a capture). */
    public static int[] decode(byte[] data, int total) {
        int[] blocks = new int[total];
        int at = 0;
        int[] pos = {0};
        while (pos[0] < data.length) {
            long run = read(data, pos);
            long index = read(data, pos);
            if (at + run > total) throw new IllegalArgumentException("runs overflow the area");
            Arrays.fill(blocks, at, (int) (at + run), (int) index);
            at += (int) run;
        }
        if (at != total) throw new IllegalArgumentException("runs cover " + at + " of " + total + " blocks");
        return blocks;
    }

    private static long read(byte[] data, int[] pos) {
        long result = 0;
        int shift = 0;
        while (true) {
            if (pos[0] >= data.length) throw new IllegalArgumentException("truncated varint");
            int b = data[pos[0]++] & 0xFF;
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return result;
            shift += 7;
            if (shift > 63) throw new IllegalArgumentException("varint too long");
        }
    }
}
