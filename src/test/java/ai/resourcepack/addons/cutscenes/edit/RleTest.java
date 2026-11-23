package ai.resourcepack.addons.cutscenes.edit;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RleTest {

    @Test
    void varintsAreLeb128() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Rle.varint(out, 0);
        Rle.varint(out, 127);
        Rle.varint(out, 128);
        Rle.varint(out, 300);
        assertArrayEquals(new byte[]{0, 0x7F, (byte) 0x80, 0x01, (byte) 0xAC, 0x02}, out.toByteArray());
    }

    @Test
    void runsArePairsOfRunAndIndex() {
        Rle rle = new Rle();
        for (int i = 0; i < 200; i++) rle.add(0);
        rle.add(3);
        rle.add(3);
        rle.add(1);
        // (200, 0) (2, 3) (1, 1)
        assertArrayEquals(new byte[]{(byte) 0xC8, 0x01, 0x00, 0x02, 0x03, 0x01, 0x01}, rle.finish());
    }

    @Test
    void roundTrips() {
        Random random = new Random(7);
        int total = 64 * 40 * 64;
        int[] blocks = new int[total];
        int at = 0;
        while (at < total) {
            int run = 1 + random.nextInt(random.nextBoolean() ? 3 : 400);
            int index = random.nextInt(random.nextBoolean() ? 4 : 600);
            for (int i = 0; i < run && at < total; i++) blocks[at++] = index;
        }
        Rle rle = new Rle();
        for (int b : blocks) rle.add(b);
        assertEquals(total, rle.count());
        assertArrayEquals(blocks, Rle.decode(rle.finish(), total));
    }

    @Test
    void anEmptyAreaIsNoBytes() {
        assertArrayEquals(new byte[0], new Rle().finish());
        assertArrayEquals(new int[0], Rle.decode(new byte[0], 0));
    }
}
