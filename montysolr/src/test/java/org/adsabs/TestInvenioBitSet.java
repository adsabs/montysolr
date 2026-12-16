package org.adsabs;

import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.DataFormatException;
import java.util.zip.InflaterInputStream;

/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

public class TestInvenioBitSet extends LuceneTestCase {
    public void test() throws DataFormatException, IOException {

        // intbitset([1, 5, 6, 260]).fastdump()
        byte[] bytes = new byte[]{0x78, (byte) 0x9c, 0x4b, 0x62, (byte) 0xc0, 0xf, 0x4, (byte) 0xd0, (byte) 0xf8, 0x0, 0x13, (byte) 0x90, 0x0, 0x73};

        //for (byte b: bytes) {
        //  System.out.println((int) b + " " + (String.format("%02X ", b) + (int)(b & 0xff)));
        //}

        InvenioBitSet res = InvenioBitSet.fastLoad(bytes);
        check(res, 1, 5, 6, 260);

        // load uncompressed byte stream
        res = new InvenioBitSet(new byte[]{98, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 16, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        check(res, 1, 5, 6, 260);

        InvenioBitSet res2 = InvenioBitSet.fastLoad(res.fastDump());
        check(res2, 1, 5, 6, 260);

        assertEquals("eJxLYsAPBAAM0wBz", res.toBase64());

    }

    public void testInitialCapacityUsesTheRawByteExtentBeforeDecoding() {
        assertEquals(0, InvenioBitSet.initialCapacityForRawBytes(null));
        assertEquals(0, InvenioBitSet.initialCapacityForRawBytes(new byte[0]));
        assertEquals(17 * Byte.SIZE, InvenioBitSet.initialCapacityForRawBytes(new byte[17]));
    }

    public void testRawBitmapRejectsAnAbsentMaskRatherThanAcceptingItAsEmpty() {
        expectThrows(NullPointerException.class, () -> new InvenioBitSet((byte[]) null));
    }

    public void testRawBitmapReservesTheWholeMaskEvenWhenTheLastWordsAreZero() {
        byte[] mask = new byte[17];
        mask[0] = 2;
        var bitmap = new InvenioBitSet(mask);

        assertTrue(bitmap.get(1));
        assertEquals(1, bitmap.cardinality());
        assertTrue(
                "space must be reserved for all input bytes",
                bitmap.size() >= mask.length * Byte.SIZE);
    }

    public void testHexadecimalWireDiagnosticsPreserveEveryUnsignedByte() throws Exception {
        byte[] bytes = {0x00, 0x07, 0x10, (byte) 0x80, (byte) 0xff};
        assertEquals("00071080ff", InvenioBitSet.getHexString(bytes));
        assertEquals("", InvenioBitSet.getHexString(new byte[0]));
    }

    public void testTruncatedCompressedPayloadDoesNotBecomeAPartialBitset() throws Exception {
        var source = new InvenioBitSet();
        source.set(7);
        source.set(641);
        byte[] complete = source.fastDump();
        assertEquals(source, InvenioBitSet.fastLoad(complete));
        expectThrows(
                IOException.class,
                () -> InvenioBitSet.fastLoad(Arrays.copyOf(complete, complete.length - 2)));
    }

    public void testReadingCompressedBitmapClosesItsDecoder() throws Exception {
        var bitmap = new InvenioBitSet();
        bitmap.set(1);
        bitmap.set(15);
        var decoder = new AtomicReference<InflaterInputStream>();

        try {
            byte[] raw =
                    InvenioBitSet.decompress(
                            bitmap.fastDump(),
                            bytes -> {
                                var stream = new InflaterInputStream(bytes);
                                decoder.set(stream);
                                return stream;
                            });

            assertArrayEquals(new byte[] {0x02, (byte) 0x80}, raw);
            expectThrows(IOException.class, decoder.get()::available);
        } finally {
            if (decoder.get() != null) {
                decoder.get().close();
            }
        }
    }

    private void check(InvenioBitSet res, int... expected) {
        for (int x : expected) {
            assertTrue("Expected " + x + " bitset to be set", res.get(x));
        }
        assertEquals("Number of bits should be: " + expected.length, res.cardinality(), expected.length);
    }
}
