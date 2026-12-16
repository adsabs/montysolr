package org.apache.solr.search;

import org.apache.lucene.util.FixedBitSet;
import org.apache.solr.common.SolrException;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class TestBitSetEncoding {

    @Test
    public void encodesBitZeroAlongsideLaterBits() {
        FixedBitSet ids = new FixedBitSet(16);
        ids.set(0);
        ids.set(9);

        assertArrayEquals(
                new byte[] {(byte) 0x80, 0x40}, new BitSetQParserPlugin().toByteArray(ids));
    }

    @Test
    public void encodesLastLogicalBitWithoutReadingPastTheEnd() {
        FixedBitSet ids = new FixedBitSet(8);
        ids.set(5);
        ids.set(7);

        assertArrayEquals(new byte[] {0x05}, new BitSetQParserPlugin().toByteArray(ids));
    }

    @Test
    public void deflateWritesACompleteStreamReadableByAnIndependentDecoder() throws Exception {
        byte[] payload = {(byte) 0x80, 0, 0x40, (byte) 0xff};
        var codec = new BitSetQParserPlugin();

        try (var decoded =
                new InflaterInputStream(new ByteArrayInputStream(codec.doZip(payload)))) {
            assertArrayEquals(payload, decoded.readAllBytes());
        }
    }

    @Test
    public void gzipWritesACompleteStreamReadableByAnIndependentDecoder() throws Exception {
        byte[] payload = new byte[2050];
        payload[0] = (byte) 0x80;
        payload[1024] = 0x40;
        payload[2049] = (byte) 0xff;
        var codec = new BitSetQParserPlugin();

        try (var decoded = new GZIPInputStream(new ByteArrayInputStream(codec.doGZip(payload)))) {
            assertArrayEquals(payload, decoded.readAllBytes());
        }
    }

    @Test
    public void validBase64WithUnknownCompressionIsRejectedAsABadRequest() throws Exception {
        var codec = new BitSetQParserPlugin();
        String encoded = codec.encodeBase64(new byte[] {0x05, 0x20});

        SolrException error =
                assertThrows(SolrException.class, () -> codec.readBase64String(encoded, "bzip2"));
        assertEquals(400, error.code());
    }

    @Test
    public void base64WithZipCompressionDecodesBytesAndClosesTheDecoder() throws Exception {
        assertCompressedBase64ClosesDecoder("zip");
    }

    @Test
    public void base64WithGzipCompressionDecodesBytesAndClosesTheDecoder() throws Exception {
        assertCompressedBase64ClosesDecoder("gzip");
    }

    private static void assertCompressedBase64ClosesDecoder(String compression) throws Exception {
        byte[] payload = {0x05, 0x20, 0x42};
        var codec =
                new BitSetQParserPlugin() {
                    private InflaterInputStream decoder;

                    @Override
                    InflaterInputStream openBitSetDecoder(ByteArrayInputStream input, boolean gzip)
                            throws IOException {
                        decoder = super.openBitSetDecoder(input, gzip);
                        return decoder;
                    }
                };
        byte[] compressed =
                compression.equals("gzip") ? codec.doGZip(payload) : codec.doZip(payload);

        try {
            assertArrayEquals(
                    payload, codec.readBase64String(codec.encodeBase64(compressed), compression));
            assertThrows(IOException.class, codec.decoder::available);
        } finally {
            if (codec.decoder != null) {
                codec.decoder.close();
            }
        }
    }
}
