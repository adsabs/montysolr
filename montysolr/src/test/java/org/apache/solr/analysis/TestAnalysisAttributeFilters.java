package org.apache.solr.analysis;

import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.tests.analysis.CannedTokenStream;
import org.apache.lucene.tests.analysis.Token;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class TestAnalysisAttributeFilters extends BaseTokenStreamTestCase {
    public void testResetUsesBothInclusiveBoundsAndOnlyTheSelectedType() throws Exception {
        var factory =
                new ResetFilterFactory(
                        new HashMap<>(
                                Map.of(
                                        "range",
                                        "1,3",
                                        "incomingType",
                                        "source",
                                        "outgoingType",
                                        "rewritten",
                                        "posIncrement",
                                        "2",
                                        "addPrefix",
                                        "alt:")));
        var input =
                new CannedTokenStream(
                        token("lead", 0, "source"),
                        token("first", 5, "source"),
                        token("between", 11, "other"),
                        token("last", 19, "source"),
                        token("tail", 24, "source"));
        assertTokenStreamContents(
                factory.create(input),
                new String[] {"lead", "alt:first", "between", "alt:last", "tail"},
                new int[] {0, 5, 11, 19, 24},
                new int[] {4, 10, 18, 23, 28},
                new String[] {"source", "rewritten", "other", "rewritten", "source"},
                new int[] {1, 2, 1, 2, 1});
    }

    public void testResetWithExplicitNullIncomingTypeRewritesTokensOfEveryType() throws Exception {
        var factory =
                new ResetFilterFactory(
                        new HashMap<>(
                                Map.of(
                                        "incomingType",
                                        "null",
                                        "outgoingType",
                                        "rewritten",
                                        "addPrefix",
                                        "alt:")));
        var input = new CannedTokenStream(token("one", 0, "literal"), token("two", 4, "synonym"));

        assertTokenStreamContents(
                factory.create(input),
                new String[] {"alt:one", "alt:two"},
                new String[] {"rewritten", "rewritten"});
    }

    public void testResetRejectsAnUnknownTypeOption() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new ResetFilterFactory(
                                        new HashMap<>(Map.of("outputType", "synonym"))));
        assertTrue(error.getMessage(), error.getMessage().contains("outputType"));
    }

    public void testResetRestartsItsRangeWithoutChangingUnconfiguredAttributes() throws Exception {
        var factory =
                new ResetFilterFactory(
                        new HashMap<>(Map.of("range", "0,0", "addPrefix", "first:")));
        var tokenizer = new WhitespaceTokenizer();
        var filter = factory.create(tokenizer);
        tokenizer.setReader(new StringReader("nova comet"));
        assertTokenStreamContents(
                filter,
                new String[] {"first:nova", "comet"},
                new int[] {0, 5},
                new int[] {4, 10},
                new String[] {TypeAttribute.DEFAULT_TYPE, TypeAttribute.DEFAULT_TYPE},
                new int[] {1, 1});
        tokenizer.setReader(new StringReader("planet moon"));
        assertTokenStreamContents(
                filter,
                new String[] {"first:planet", "moon"},
                new int[] {0, 7},
                new int[] {6, 11},
                new String[] {TypeAttribute.DEFAULT_TYPE, TypeAttribute.DEFAULT_TYPE},
                new int[] {1, 1});
    }

    public void testDiagnosticsReportTokenSnapshotWithoutChangingTheStream() throws Exception {
        var first = token("orbit", 3, "source");
        first.setPositionLength(2);
        var second = token("trajectory", 3, "alias");
        second.setPositionIncrement(0);
        var factory = new DiagnoseFilterFactory(new HashMap<>(Map.of("msg", "before-search")));
        var sink = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try (var captured = new PrintStream(sink, true, StandardCharsets.UTF_8)) {
            System.setOut(captured);
            assertTokenStreamContents(
                    factory.create(new CannedTokenStream(first, second)),
                    new String[] {"orbit", "trajectory"},
                    new int[] {3, 3},
                    new int[] {8, 13},
                    new String[] {"source", "alias"},
                    new int[] {1, 0});
        } finally {
            System.setOut(original);
        }
        var lines = sink.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(2, lines.size());
        assertTrue(
                lines.getFirst(),
                lines.getFirst().contains("stage:before-search term=orbit posInc=1 posLen=2"));
        assertTrue(
                lines.get(1),
                lines.get(1)
                        .contains(
                                "term=trajectory posInc=0 posLen=1 type=alias offsetStart=3 offsetEnd=13"));
    }

    public void testDiagnosticsFollowAReusedTokenStreamWithoutAStageLabel() throws Exception {
        var factory = new DiagnoseFilterFactory(new HashMap<>());
        var tokenizer = new WhitespaceTokenizer();
        var filter = factory.create(tokenizer);
        var sink = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        try (var captured = new PrintStream(sink, true, StandardCharsets.UTF_8)) {
            System.setOut(captured);
            tokenizer.setReader(new StringReader("nova comet"));
            assertTokenStreamContents(filter, new String[] {"nova", "comet"});
            tokenizer.setReader(new StringReader("moon"));
            assertTokenStreamContents(filter, new String[] {"moon"});
        } finally {
            System.setOut(previous);
        }

        var lines = sink.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(3, lines.size());
        assertTrue(lines.getLast(), lines.getLast().contains("stage:null term=moon posInc=1"));
        assertTrue(lines.getLast(), lines.getLast().contains("offsetStart=0 offsetEnd=4"));
    }

    public void testDiagnosticsRejectAnUnknownStageOption() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new DiagnoseFilterFactory(
                                        new HashMap<>(Map.of("stage", "analysis"))));

        assertTrue(error.getMessage(), error.getMessage().contains("stage"));
    }

    private static Token token(String term, int start, String type) {
        var token = new Token(term, start, start + term.length());
        token.setType(type);
        return token;
    }
}
