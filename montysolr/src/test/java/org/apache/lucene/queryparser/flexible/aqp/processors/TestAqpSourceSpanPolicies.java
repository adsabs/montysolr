package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.tests.util.LuceneTestCase;

public class TestAqpSourceSpanPolicies extends LuceneTestCase {
    private final AqpAnalyzerQueryNodeProcessor processor = new AqpAnalyzerQueryNodeProcessor();

    public void testUnconfiguredSourceAnalyzerSuppliesNoIndexPositions() throws Exception {
        assertTrue(processor.getIndexTokenPositions("title", "one two").isEmpty());
    }

    public void testMissingReplayTermDoesNotClaimItsPositionLength() {
        assertEquals(0, processor.getMultiTokenSize(null, 2, 0, 7, 0, "one two"));
        assertEquals(2, processor.getMultiTokenSize("syn::term", 2, 0, 7, 0, "one two"));
    }

    public void testReversedOffsetsAreNotMistakenForAnEmptyClippedSourceSpan() {
        assertNull(processor.getSourceText(9, 8, 0, "one two"));
        assertEquals("", processor.getSourceText(8, 9, 0, "one two"));
    }

    public void testAliasReplayRejectsAnOffsetThatOverflowsRelativeToAnUnknownSourceStart() {
        String source = "alpha beta";
        String alias = "syn::compound";
        int unknownStart = -1;
        assertTrue(
                processor.isRawMultiTokenAlias(
                        alias, 2, 0, Integer.MAX_VALUE - 1, unknownStart, source, "SYNONYM"));
        assertFalse(
                processor.isRawMultiTokenAlias(
                        alias, 2, 0, Integer.MAX_VALUE, unknownStart, source, "SYNONYM"));
        assertNull(processor.getSourceText(0, Integer.MAX_VALUE, unknownStart, source));
    }

    public void testReversedOffsetsCannotTurnAnUnrelatedTermIntoAnAlias() {
        assertFalse(
                processor.isRawMultiTokenAlias("syn::compound", 2, 9, 8, 0, "one two", "SYNONYM"));
        assertTrue(
                processor.isRawMultiTokenAlias("syn::compound", 2, 0, 7, 0, "one two", "SYNONYM"));
    }
}
