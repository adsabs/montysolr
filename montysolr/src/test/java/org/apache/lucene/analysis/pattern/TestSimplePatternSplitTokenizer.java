package org.apache.lucene.analysis.pattern;

import com.sun.management.ThreadMXBean;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.miscellaneous.LimitTokenCountFilter;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.util.AttributeFactory;
import org.apache.lucene.util.automaton.Automaton;

import java.io.IOException;
import java.io.StringReader;
import java.lang.management.ManagementFactory;
import java.util.HashMap;
import java.util.Map;

public class TestSimplePatternSplitTokenizer extends BaseTokenStreamTestCase {
    public void testGreedySeparatorsSkipAdjacentAndTrailingEmptyTokens() throws Exception {
        assertSplit(
                new SimplePatternSplitTokenizer(":|::"),
                "::left:::right::",
                new String[] {"left", "right"},
                new int[] {2, 9},
                new int[] {6, 14});
    }

    public void testUnmatchedSeparatorPrefixesRemainInTheTokens() throws Exception {
        assertSplit(
                new SimplePatternSplitTokenizer("ab"),
                "axb ab taila",
                new String[] {"axb ", " taila"},
                new int[] {0, 6},
                new int[] {4, 12});
    }

    public void testAcceptedSeparatorPreservesLookaheadAcrossBufferRefills() throws Exception {
        String suffix = "b".repeat(1100) + "q";
        assertSplit(
                new SimplePatternSplitTokenizer(":|:b+c"),
                "x:" + suffix,
                new String[] {"x", suffix},
                new int[] {0, 2},
                new int[] {1, 2 + suffix.length()});
    }

    public void testLookaheadFillingTheNextReadDoesNotAllocateAReplayBuffer() throws IOException {
        var management = ManagementFactory.getThreadMXBean();
        assumeTrue(
                "requires JVM per-thread allocation counters",
                management instanceof ThreadMXBean bean
                        && bean.isThreadAllocatedMemorySupported()
                        && bean.isThreadAllocatedMemoryEnabled());
        var counter = (ThreadMXBean) management;
        String suffix = "b".repeat(768) + "q";
        String input = "x:" + suffix;
        long minimum = Long.MAX_VALUE;
        for (int sample = 0; sample < 6; sample++) {
            try (var tokenizer = new SimplePatternSplitTokenizer(":|:b+c")) {
                tokenizer.setReader(
                        new StringReader(input) {
                            private boolean firstRead = true;

                            @Override
                            public int read(char[] buffer, int offset, int length)
                                    throws IOException {
                                int read =
                                        super.read(
                                                buffer,
                                                offset,
                                                firstRead ? Math.min(2, length) : length);
                                firstRead = false;
                                return read;
                            }
                        });
                var term = tokenizer.addAttribute(CharTermAttribute.class);
                term.resizeBuffer(input.length());
                var offsets = tokenizer.addAttribute(OffsetAttribute.class);
                tokenizer.reset();
                long before = counter.getCurrentThreadAllocatedBytes();
                boolean yielded = tokenizer.incrementToken();
                minimum = Math.min(minimum, counter.getCurrentThreadAllocatedBytes() - before);

                assertTrue(yielded);
                assertEquals("x", term.toString());
                assertEquals(0, offsets.startOffset());
                assertEquals(1, offsets.endOffset());
                assertTrue(tokenizer.incrementToken());
                assertEquals(suffix, term.toString());
                assertEquals(2, offsets.startOffset());
                assertEquals(input.length(), offsets.endOffset());
                assertFalse(tokenizer.incrementToken());
                tokenizer.end();
                assertEquals(input.length(), offsets.endOffset());
            }
        }
        assertTrue("resident lookahead allocated " + minimum + " bytes", minimum < suffix.length());
    }

    public void testUnmatchedPrefixDoesNotConsumeASeparatorInsideItsLookahead() throws Exception {
        assertSplit(
                new SimplePatternSplitTokenizer("abc|b"),
                "abdY",
                new String[] {"a", "dY"},
                new int[] {0, 2},
                new int[] {1, 4});
    }

    public void testEndOfInputPreservesAnIncompleteSeparatorIncludingItsShorterSuffix()
            throws Exception {
        assertSplit(
                new SimplePatternSplitTokenizer("abc|b"),
                "leftab",
                new String[] {"leftab"},
                new int[] {0},
                new int[] {6});
    }

    public void testIncompleteSupplementarySeparatorAfterARealSeparatorKeepsItsOffsets()
            throws Exception {
        assertSplit(
                new SimplePatternSplitTokenizer(":|🚀x"),
                ":🚀",
                new String[] {"🚀"},
                new int[] {1},
                new int[] {3});
    }

    public void testLookaheadCanBeReplayedFromThePendingBuffer() throws Exception {
        String suffix = "b".repeat(1030);
        assertSplit(
                new SimplePatternSplitTokenizer(":|:b+c|br"),
                "x:" + suffix + "rY",
                new String[] {"x", suffix.substring(1), "Y"},
                new int[] {0, 2, 2 + suffix.length() + 1},
                new int[] {1, 2 + suffix.length() - 1, 2 + suffix.length() + 2});
    }

    public void testConstructorRejectsAnAutomatonWithOverlappingTransitions() {
        var builder = new Automaton.Builder();
        int from = builder.createState();
        int left = builder.createState();
        int right = builder.createState();
        builder.addTransition(from, left, 'a', 'n');
        builder.addTransition(from, right, 'm', 'z');
        builder.setAccept(left, true);
        builder.setAccept(right, true);
        expectThrows(
                IllegalArgumentException.class,
                () -> new SimplePatternSplitTokenizer(builder.finish()));
    }

    public void testFinalOffsetIncludesLookaheadAlreadyReadWhenAFilterStopsEarly()
            throws Exception {
        var tokenizer = new SimplePatternSplitTokenizer(":|:b.*c|;");
        String input = "x:b;y;z";
        tokenizer.setReader(new StringReader(input));
        // The first separator scan reads to EOF looking for a trailing c, then replays the suffix.
        assertTokenStreamContents(
                new LimitTokenCountFilter(tokenizer, 2, false),
                new String[] {"x", "b"},
                new int[] {0, 2},
                new int[] {1, 3},
                input.length());
    }

    public void testSupplementarySeparatorsAndAnIncompletePrefixSurviveShortReads()
            throws Exception {
        String input = "x🟢:🟢🚀tail:";
        var tokenizer = new SimplePatternSplitTokenizer("🟢|:b+c");
        tokenizer.setReader(
                new StringReader(input) {
                    @Override
                    public int read(char[] buffer, int offset, int length)
                            throws java.io.IOException {
                        return super.read(buffer, offset, Math.min(1, length));
                    }
                });
        assertTokenStreamContents(
                tokenizer,
                new String[] {"x", ":", "🚀tail:"},
                new int[] {0, 3, 6},
                new int[] {1, 4, input.length()},
                input.length());
    }

    public void testAcceptedSeparatorReplaysTheEntireSuffixAfterReadingToEof() throws Exception {
        assertSplit(
                new SimplePatternSplitTokenizer(":|:[a-z]+!"),
                "x:tail",
                new String[] {"x", "tail"},
                new int[] {0, 2},
                new int[] {1, 6});
    }

    public void testFailedLongerSeparatorRepairsLookaheadAcrossOneCharacterReads()
            throws Exception {
        String input = "x:bbbx;z";
        var tokenizer = new SimplePatternSplitTokenizer(":|:b+c|;");
        tokenizer.setReader(
                new StringReader(input) {
                    @Override
                    public int read(char[] buffer, int offset, int length)
                            throws java.io.IOException {
                        return super.read(buffer, offset, Math.min(1, length));
                    }
                });
        assertTokenStreamContents(
                tokenizer,
                new String[] {"x", "bbbx", "z"},
                new int[] {0, 2, 7},
                new int[] {1, 6, 8},
                input.length());
    }

    public void testSupplementarySeparatorReportsUtf16Offsets() throws Exception {
        assertSplit(
                new SimplePatternSplitTokenizer("🟢+"),
                "a🟢🟢🚀b🟢c",
                new String[] {"a", "🚀b", "c"},
                new int[] {0, 5, 10},
                new int[] {1, 8, 11});
    }

    public void testFactoryConfigurationIsAppliedToTheCreatedTokenizer() throws Exception {
        var factory =
                new SimplePatternSplitTokenizerFactory(new HashMap<>(Map.of("pattern", "[;,]+")));
        assertSplit(
                factory.create(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY),
                "x;,y",
                new String[] {"x", "y"},
                new int[] {0, 3},
                new int[] {1, 4});
    }

    public void testFactoryRejectsMissingPatternsAndUnknownOptions() {
        expectThrows(
                IllegalArgumentException.class,
                () -> new SimplePatternSplitTokenizerFactory(new HashMap<>()));
        expectThrows(
                IllegalArgumentException.class,
                () ->
                        new SimplePatternSplitTokenizerFactory(
                                new HashMap<>(Map.of("pattern", ":", "separator", ";"))));
    }

    private static void assertSplit(
            Tokenizer tokenizer, String input, String[] terms, int[] starts, int[] ends)
            throws Exception {
        tokenizer.setReader(new StringReader(input));
        assertTokenStreamContents(tokenizer, terms, starts, ends, input.length());
    }
}
