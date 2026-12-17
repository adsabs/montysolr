package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.tests.util.LuceneTestCase;

public class TestReusableAuthorStringReader extends LuceneTestCase {
    public void testSingleCharacterReadsAndResetBeforeEof() {
        var reader = new AqpAdsabsExpandAuthorSearchProcessor.ReusableStringReader();
        reader.setValue("A\u03a9B");

        assertEquals('A', reader.read());
        assertEquals('\u03a9', reader.read());
        reader.reset();
        assertEquals('A', reader.read());
        assertEquals('\u03a9', reader.read());
        assertEquals('B', reader.read());
        assertEquals(-1, reader.read());
        assertEquals(-1, reader.read());
    }

    public void testBulkReadsRespectLengthOffsetAndEof() {
        var reader = new AqpAdsabsExpandAuthorSearchProcessor.ReusableStringReader();
        reader.setValue("ABCDE");
        char[] destination = "##########".toCharArray();

        assertEquals(2, reader.read(destination, 2, 2));
        assertEquals("##AB######", new String(destination));
        reader.reset();

        assertEquals(5, reader.read(destination, 1, 8));
        assertEquals("#ABCDE####", new String(destination));
        assertEquals(-1, reader.read(destination, 3, 4));
        assertEquals("#ABCDE####", new String(destination));
    }

    public void testBulkReadAfterAConsumedPrefixCopiesOnlyTheUnreadSuffix() {
        var reader = new AqpAdsabsExpandAuthorSearchProcessor.ReusableStringReader();
        reader.setValue("ABCDE");
        assertEquals('A', reader.read());
        assertEquals('B', reader.read());

        char[] destination = "########".toCharArray();
        assertEquals(3, reader.read(destination, 1, 6));
        assertEquals("#CDE####", new String(destination));
        assertEquals(-1, reader.read(destination, 1, 6));
    }

    public void testCloseStopsReadsAndSetValueReusesReader() {
        var reader = new AqpAdsabsExpandAuthorSearchProcessor.ReusableStringReader();
        reader.setValue("old value");
        assertEquals('o', reader.read());

        reader.close();
        assertEquals(-1, reader.read());
        char[] destination = "#####".toCharArray();
        assertEquals(-1, reader.read(destination, 1, 3));
        assertEquals("#####", new String(destination));

        reader.setValue("new");
        assertEquals(3, reader.read(destination, 1, 3));
        assertEquals("#new#", new String(destination));
        assertEquals(-1, reader.read(destination, 1, 3));
        assertEquals("#new#", new String(destination));
    }
}
