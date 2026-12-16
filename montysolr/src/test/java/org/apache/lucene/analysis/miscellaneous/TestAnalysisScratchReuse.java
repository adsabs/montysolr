package org.apache.lucene.analysis.miscellaneous;

import com.sun.management.ThreadMXBean;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.util.RamUsageEstimator;

import java.io.IOException;
import java.io.StringReader;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.GENERATE_WORD_PARTS;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.PRESERVE_ORIGINAL;

public class TestAnalysisScratchReuse extends BaseTokenStreamTestCase {
    public void testFoldingAnExactFitTokenDoesNotResizeItsScratchBuffer() throws IOException {
        String source = "π".repeat(128);
        long allocated =
                minimumFirstTokenAllocation(
                        source, List.of("pi".repeat(128)), AdsSpecialCharactersFilter::new);
        assertTrue(
                "folding allocated " + allocated + " bytes despite sufficient scratch space",
                allocated < 512);
    }

    public void testPreservingAnExactFitTokenDoesNotReallocateTheSavedSource() throws IOException {
        String first = "r".repeat(1019);
        String source = first + "-tail";
        long allocated =
                minimumFirstTokenAllocation(
                        source,
                        List.of(source, first, "tail"),
                        input ->
                                new AqpWordDelimiterFilter(
                                        input, GENERATE_WORD_PARTS | PRESERVE_ORIGINAL, null));
        assertTrue(
                "preserving and splitting allocated "
                        + allocated
                        + " bytes before emitting the original",
                allocated < 512);
    }

    public void testASmallBurstOfSubwordsDoesNotReallocateItsQueueRepeatedly() throws IOException {
        String source = "a-b-c-d-e-f-g-h-i-j-k-l";
        List<String> expected = List.of(source.split("-"));
        var counter = allocationCounter();
        long minimumExtra = Long.MAX_VALUE;
        for (int sample = 0; sample < 6; sample++) {
            try (var analyzer =
                    new Analyzer() {
                        @Override
                        protected TokenStreamComponents createComponents(String fieldName) {
                            var tokenizer = new KeywordTokenizer();
                            return new TokenStreamComponents(
                                    tokenizer,
                                    new AqpWordDelimiterFilter(
                                            tokenizer, GENERATE_WORD_PARTS, null));
                        }
                    }) {
                // The same component processes identical tokens, once with a fresh queue and once
                // with room.
                long fresh =
                        firstTokenAllocation(
                                counter, analyzer.tokenStream("body", source), source, expected);
                long reused =
                        firstTokenAllocation(
                                counter, analyzer.tokenStream("body", source), source, expected);
                minimumExtra = Math.min(minimumExtra, fresh - reused);
            }
        }
        // Allow queue headers, alignment, and sorter setup, but not another set of backing arrays.
        long bufferBudget =
                expected.size() * (2L * Integer.BYTES + RamUsageEstimator.NUM_BYTES_OBJECT_REF)
                        + 176;
        assertTrue(
                "growing the subword queue allocated " + minimumExtra + " extra bytes",
                minimumExtra <= bufferBudget);
    }

    private static long minimumFirstTokenAllocation(
            String source, List<String> expected, UnaryOperator<TokenStream> newFilter)
            throws IOException {
        var counter = allocationCounter();
        long minimum = Long.MAX_VALUE;
        for (int sample = 0; sample < 6; sample++) {
            var tokenizer = new KeywordTokenizer();
            tokenizer.setReader(new StringReader(source));
            minimum =
                    Math.min(
                            minimum,
                            firstTokenAllocation(
                                    counter, newFilter.apply(tokenizer), source, expected));
        }
        return minimum;
    }

    private static ThreadMXBean allocationCounter() {
        var management = ManagementFactory.getThreadMXBean();
        assumeTrue(
                "requires JVM per-thread allocation counters",
                management instanceof ThreadMXBean bean
                        && bean.isThreadAllocatedMemorySupported()
                        && bean.isThreadAllocatedMemoryEnabled());
        return (ThreadMXBean) management;
    }

    private static long firstTokenAllocation(
            ThreadMXBean counter, TokenStream filter, String source, List<String> expected)
            throws IOException {
        try (filter) {
            var term = filter.addAttribute(CharTermAttribute.class);
            // Pre-size the shared term attribute so the measured growth is in the filter's scratch.
            term.resizeBuffer(Math.max(source.length() + 1, expected.getFirst().length()));
            filter.reset();
            long before = counter.getCurrentThreadAllocatedBytes();
            boolean yielded = filter.incrementToken();
            long allocated = counter.getCurrentThreadAllocatedBytes() - before;
            assertTrue(yielded);
            assertEquals(expected.getFirst(), term.toString());
            for (int i = 1; i < expected.size(); i++) {
                assertTrue(filter.incrementToken());
                assertEquals(expected.get(i), term.toString());
            }
            assertFalse(filter.incrementToken());
            filter.end();
            return allocated;
        }
    }
}
