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
package org.apache.lucene.analysis.miscellaneous;

import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.FlagsAttribute;
import org.apache.lucene.analysis.tokenattributes.FlagsAttributeImpl;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;

import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.CATENATE_ALL;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.CATENATE_NUMBERS;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.CATENATE_WORDS;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.DIGIT;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.GENERATE_NUMBER_PARTS;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.GENERATE_WORD_PARTS;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.LOWER;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.PRESERVE_ORIGINAL;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.SPLIT_ON_CASE_CHANGE;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.SPLIT_ON_NUMERICS;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.STEM_ENGLISH_POSSESSIVE;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.SUBWORD_DELIM;
import static org.apache.lucene.analysis.miscellaneous.AqpWordDelimiterFilter.UPPER;

public class TestAqpWordDelimiterFilter extends BaseTokenStreamTestCase {
    private static final int PARTS =
            GENERATE_WORD_PARTS
                    | GENERATE_NUMBER_PARTS
                    | SPLIT_ON_CASE_CHANGE
                    | SPLIT_ON_NUMERICS
                    | STEM_ENGLISH_POSSESSIVE;

    public void testUppercaseClassificationIsIndependentOfOtherTypeBits() {
        assertTrue(AqpWordDelimiterFilter.isUpper(UPPER | DIGIT));
        assertFalse(AqpWordDelimiterFilter.isUpper(LOWER | DIGIT));
    }

    public void testDelimiterClassificationIsIndependentOfOtherTypeBits() {
        assertTrue(AqpWordDelimiterFilter.isSubwordDelim(SUBWORD_DELIM | DIGIT));
        assertFalse(AqpWordDelimiterFilter.isSubwordDelim(UPPER | DIGIT));
    }

    public void testSplitsCaseDigitsAndPossessivesWithoutChangingSourceOffsets() throws Exception {
        assertTokenStreamContents(
                filter("PowerShot500 O'Neil's", PARTS, null),
                new String[] {"Power", "Shot", "500", "O", "Neil"},
                new int[] {0, 5, 9, 13, 15},
                new int[] {5, 9, 12, 14, 19},
                new int[] {1, 1, 1, 1, 1});
    }

    public void testCatenationAndOriginalAreAlternativesAtTheFirstSubword() throws Exception {
        assertTokenStreamContents(
                filter("Wi-Fi", PARTS | PRESERVE_ORIGINAL | CATENATE_WORDS, null),
                new String[] {"Wi-Fi", "Wi", "WiFi", "Fi"},
                new int[] {0, 0, 0, 3},
                new int[] {5, 2, 5, 5},
                new int[] {1, 0, 0, 1});
    }

    public void testCanEmitNumberCatenationWithoutTheIndividualParts() throws Exception {
        assertTokenStreamContents(
                filter("500-42", CATENATE_NUMBERS, null),
                new String[] {"50042"},
                new int[] {0},
                new int[] {6},
                new int[] {1});
    }

    public void testProtectedWordSurvivesAndDelimiterOnlyWordsDoNotAddInternalGaps()
            throws Exception {
        CharArraySet protectedWords = new CharArraySet(List.of("Wi-Fi"), false);
        assertTokenStreamContents(
                filter("+++ Wi-Fi --- SD500", PARTS, protectedWords),
                new String[] {"Wi-Fi", "SD", "500"},
                new int[] {4, 14, 16},
                new int[] {9, 16, 19},
                new int[] {2, 1, 1});
    }

    public void testCatenationOfMixedNumberAndWordPartsUsesTheWholeSourceSpan() throws Exception {
        assertTokenStreamContents(
                filter("a-b-7-9", PARTS | CATENATE_ALL, null),
                new String[] {"a", "ab79", "b", "7", "9"},
                new int[] {0, 0, 2, 4, 6},
                new int[] {1, 7, 3, 5, 7},
                new int[] {1, 0, 1, 1, 1});
    }

    public void testNumberPartsAndWholeCatenationKeepPositionsAcrossSourceTokens()
            throws Exception {
        assertTokenStreamContents(
                filter("ab-7-cd ef-9-gh", GENERATE_NUMBER_PARTS | CATENATE_ALL, null),
                new String[] {"ab7cd", "7", "ef9gh", "9"},
                new int[] {0, 3, 8, 11},
                new int[] {7, 4, 15, 12},
                new int[] {1, 1, 0, 1});
    }

    public void testLongDelimitedInputRetainsEachPartAndItsOffset() throws Exception {
        String first = "r".repeat(1024);
        String input = first + "-a-b-c-d-e-f-g-h-i";
        KeywordTokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader(input));

        assertTokenStreamContents(
                new AqpWordDelimiterFilter(tokenizer, PARTS, null),
                new String[] {first, "a", "b", "c", "d", "e", "f", "g", "h", "i"},
                new int[] {0, 1025, 1027, 1029, 1031, 1033, 1035, 1037, 1039, 1041},
                new int[] {1024, 1026, 1028, 1030, 1032, 1034, 1036, 1038, 1040, 1042},
                new int[] {1, 1, 1, 1, 1, 1, 1, 1, 1, 1});
    }

    public void testIntactTokensKeepTheirSourceFlagsAndPositionGap() throws Exception {
        try (var stream =
                new AqpWordDelimiterFilter(
                        cannedTokens(new CannedToken("quartz", 7, 13, 3, "source", 17)),
                        PARTS,
                        null)) {
            stream.reset();
            assertCannedContents(
                    stream,
                    new String[] {"quartz"},
                    new int[] {7},
                    new int[] {13},
                    new int[] {3},
                    "source",
                    17);
        }
    }

    public void testCustomOffsetsArePreservedForSplitAndSingleParts() throws Exception {
        AqpWordDelimiterFilter filter =
                new AqpWordDelimiterFilter(
                        cannedTokens(
                                new CannedToken("ab-cd", 10, 13, 1, "source", 17),
                                new CannedToken("--abc", 20, 22, 1, "source", 17),
                                new CannedToken("---abc", 30, 32, 1, "source", 17)),
                        PARTS,
                        null);
        filter.reset();

        assertCannedContents(
                filter,
                new String[] {"ab", "cd", "abc", "abc"},
                new int[] {10, 10, 22, 30},
                new int[] {13, 13, 22, 32},
                new int[] {1, 1, 1, 1},
                "source",
                0);
    }

    public void testCatenationFlushesWordAndNumberRunsWithTheirSourceSpans() throws Exception {
        AqpWordDelimiterFilter filter =
                new AqpWordDelimiterFilter(
                        cannedTokens(new CannedToken("ab-cd-7-8", 100, 109, 1, "source", 17)),
                        PARTS | CATENATE_WORDS | CATENATE_NUMBERS,
                        null);
        filter.reset();

        assertCannedContents(
                filter,
                new String[] {"ab", "abcd", "cd", "7", "78", "8"},
                new int[] {100, 100, 103, 106, 106, 108},
                new int[] {102, 105, 105, 107, 109, 109},
                new int[] {1, 0, 1, 1, 0, 1},
                "source",
                0);
    }

    public void testOverlappingRewrittenOffsetsEmitAdvancingPartsBeforeStackedCatenation()
            throws Exception {
        try (var filter =
                new AqpWordDelimiterFilter(
                        cannedTokens(new CannedToken("ab-cd-7", 10, 13, 1, "source", 17)),
                        PARTS | CATENATE_WORDS,
                        null)) {
            filter.reset();

            assertCannedContents(
                    filter,
                    new String[] {"ab", "cd", "7", "abcd"},
                    new int[] {10, 10, 10, 10},
                    new int[] {13, 13, 13, 13},
                    new int[] {1, 1, 1, 0},
                    "source",
                    0);
        }
    }

    public void testCatenationOfRewrittenInputKeepsItsOriginalSourceSpan() throws Exception {
        try (var filter =
                new AqpWordDelimiterFilter(
                        cannedTokens(
                                new CannedToken("ab-cd", 10, 13, 1, "source", 17),
                                new CannedToken("ef-gh", 20, 25, 1, "source", 17)),
                        CATENATE_WORDS,
                        null)) {
            filter.reset();

            assertCannedContents(
                    filter,
                    new String[] {"abcd", "efgh"},
                    new int[] {10, 20},
                    new int[] {13, 25},
                    new int[] {1, 1},
                    "source",
                    0);
        }
    }

    public void testSingletonConcatenationsAreDeduplicatedAgainstGeneratedParts() throws Exception {
        AqpWordDelimiterFilter filter =
                new AqpWordDelimiterFilter(
                        cannedTokens(new CannedToken("a-7-b", 0, 5, 1, "source", 17)),
                        PARTS | CATENATE_WORDS | CATENATE_NUMBERS,
                        null);
        filter.reset();

        assertCannedContents(
                filter,
                new String[] {"a", "7", "b"},
                new int[] {0, 2, 4},
                new int[] {1, 3, 5},
                new int[] {1, 1, 1},
                "source",
                0);
    }

    public void testWholeCatenationIsNotRepeatedWhenItMatchesAWordRun() throws Exception {
        AqpWordDelimiterFilter filter =
                new AqpWordDelimiterFilter(
                        cannedTokens(new CannedToken("a-b", 50, 53, 1, "source", 17)),
                        PARTS | CATENATE_WORDS | CATENATE_ALL,
                        null);
        filter.reset();

        assertCannedContents(
                filter,
                new String[] {"a", "ab", "b"},
                new int[] {50, 50, 52},
                new int[] {51, 53, 53},
                new int[] {1, 0, 1},
                "source",
                0);
    }

    public void testDeduplicatedWholeCatenationsDoNotCarryOverToTheNextInputToken()
            throws Exception {
        assertTokenStreamContents(
                filter("ab-cd ef-gh", PARTS | CATENATE_WORDS | CATENATE_ALL, null),
                new String[] {"ab", "abcd", "cd", "ef", "efgh", "gh"},
                new int[] {0, 0, 3, 6, 6, 9},
                new int[] {2, 5, 5, 8, 11, 11},
                new int[] {1, 0, 1, 1, 0, 1});
    }

    public void testDelimiterOnlyTokenKeepsItsPositionGapWhenPreservedOrDropped() throws Exception {
        var delimiter = new CannedToken("---", 0, 3, 3, "source", 0);
        var compound = new CannedToken("ab-cd", 4, 9, 1, "source", 0);
        var preserved =
                new AqpWordDelimiterFilter(
                        cannedTokens(delimiter, compound), PARTS | PRESERVE_ORIGINAL, null);
        preserved.reset();
        assertCannedContents(
                preserved,
                new String[] {"---", "ab-cd", "ab", "cd"},
                new int[] {0, 4, 4, 7},
                new int[] {3, 9, 6, 9},
                new int[] {3, 1, 0, 1},
                "source",
                0);

        var dropped = new AqpWordDelimiterFilter(cannedTokens(delimiter, compound), PARTS, null);
        dropped.reset();
        assertCannedContents(
                dropped,
                new String[] {"ab", "cd"},
                new int[] {4, 7},
                new int[] {6, 9},
                new int[] {4, 1},
                "source",
                0);
    }

    public void testSingletonConcatenationIsEmittedWhenPartsAreDisabled() throws Exception {
        AqpWordDelimiterFilter filter =
                new AqpWordDelimiterFilter(
                        cannedTokens(new CannedToken("a-7-b", 40, 45, 1, "source", 17)),
                        CATENATE_WORDS,
                        null);
        filter.reset();

        assertCannedContents(
                filter,
                new String[] {"a", "b"},
                new int[] {40, 44},
                new int[] {41, 45},
                new int[] {1, 1},
                "source",
                0);
    }

    public void testResetDiscardsBufferedOutputBeforeReplayingInput() throws Exception {
        AqpWordDelimiterFilter filter =
                new AqpWordDelimiterFilter(
                        cannedTokens(new CannedToken("ab-cd", 60, 65, 1, "source", 17)),
                        PARTS | CATENATE_WORDS,
                        null);
        filter.reset();

        CharTermAttribute term = filter.getAttribute(CharTermAttribute.class);
        assertTrue(filter.incrementToken());
        assertEquals("ab", term.toString());

        filter.reset();
        assertCannedContents(
                filter,
                new String[] {"ab", "abcd", "cd"},
                new int[] {60, 60, 63},
                new int[] {62, 65, 65},
                new int[] {1, 0, 1},
                "source",
                0);
    }

    public void testResetDropsPartialCatenationsAfterBufferingFails() throws Exception {
        var tokenizer = new WhitespaceTokenizer();
        var stream =
                new AqpWordDelimiterFilter(tokenizer, PARTS | CATENATE_WORDS | CATENATE_ALL, null);
        stream.addAttributeImpl(
                new FlagsAttributeImpl() {
                    private boolean failNextCapture = true;

                    @Override
                    public FlagsAttributeImpl clone() {
                        if (failNextCapture) {
                            failNextCapture = false;
                            throw new IllegalStateException(
                                    "fixture could not capture the first token");
                        }
                        return (FlagsAttributeImpl) super.clone();
                    }
                });

        tokenizer.setReader(new StringReader("old-run"));
        try {
            stream.reset();
            var error = expectThrows(IllegalStateException.class, stream::incrementToken);
            assertEquals("fixture could not capture the first token", error.getMessage());
        } finally {
            stream.close();
        }

        tokenizer.setReader(new StringReader("new-term"));
        assertTokenStreamContents(
                stream,
                new String[] {"new", "newterm", "term"},
                new int[] {0, 0, 4},
                new int[] {3, 8, 8},
                new int[] {1, 0, 1});
    }

    private static void assertCannedContents(
            AqpWordDelimiterFilter stream,
            String[] expectedTerms,
            int[] expectedStarts,
            int[] expectedEnds,
            int[] expectedPositionIncrements,
            String expectedType,
            int expectedFlags)
            throws IOException {
        CharTermAttribute term = stream.getAttribute(CharTermAttribute.class);
        OffsetAttribute offset = stream.getAttribute(OffsetAttribute.class);
        PositionIncrementAttribute position = stream.getAttribute(PositionIncrementAttribute.class);
        TypeAttribute type = stream.getAttribute(TypeAttribute.class);
        FlagsAttribute flags = stream.getAttribute(FlagsAttribute.class);

        for (int i = 0; i < expectedTerms.length; i++) {
            assertTrue("missing token " + i, stream.incrementToken());
            assertEquals(expectedTerms[i], term.toString());
            assertEquals(expectedStarts[i], offset.startOffset());
            assertEquals(expectedEnds[i], offset.endOffset());
            assertEquals(expectedPositionIncrements[i], position.getPositionIncrement());
            assertEquals(expectedType, type.type());
            assertEquals(expectedFlags, flags.getFlags());
        }
        assertFalse(
                "unexpected token after " + expectedTerms.length + " outputs",
                stream.incrementToken());
        stream.end();
    }

    private static TokenStream cannedTokens(CannedToken... tokens) {
        return new TokenStream() {
            private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
            private final OffsetAttribute offset = addAttribute(OffsetAttribute.class);
            private final PositionIncrementAttribute position =
                    addAttribute(PositionIncrementAttribute.class);
            private final TypeAttribute type = addAttribute(TypeAttribute.class);
            private final FlagsAttribute flags = addAttribute(FlagsAttribute.class);
            private int tokenIndex;

            @Override
            public boolean incrementToken() {
                if (tokenIndex == tokens.length) {
                    return false;
                }
                clearAttributes();
                CannedToken token = tokens[tokenIndex++];
                term.append(token.term);
                offset.setOffset(token.startOffset, token.endOffset);
                position.setPositionIncrement(token.positionIncrement);
                type.setType(token.type);
                flags.setFlags(token.flags);
                return true;
            }

            @Override
            public void reset() throws IOException {
                super.reset();
                tokenIndex = 0;
            }
        };
    }

    private static final class CannedToken {
        private final String term;
        private final int startOffset;
        private final int endOffset;
        private final int positionIncrement;
        private final String type;
        private final int flags;

        private CannedToken(
                String term,
                int startOffset,
                int endOffset,
                int positionIncrement,
                String type,
                int flags) {
            this.term = term;
            this.startOffset = startOffset;
            this.endOffset = endOffset;
            this.positionIncrement = positionIncrement;
            this.type = type;
            this.flags = flags;
        }
    }

    private static AqpWordDelimiterFilter filter(
            String text, int flags, CharArraySet protectedWords) {
        WhitespaceTokenizer tokenizer = new WhitespaceTokenizer();
        tokenizer.setReader(new StringReader(text));
        return new AqpWordDelimiterFilter(tokenizer, flags, protectedWords);
    }
}
