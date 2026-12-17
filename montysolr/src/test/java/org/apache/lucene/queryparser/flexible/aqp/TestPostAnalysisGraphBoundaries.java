package org.apache.lucene.queryparser.flexible.aqp;

import static org.apache.lucene.queryparser.flexible.aqp.PostAnalysisTestSupport.*;

import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class TestPostAnalysisGraphBoundaries extends LuceneTestCase {
    public void testContractedAlternativeDoesNotBorrowTheMiddleWordOfTheLiteralPath()
            throws Exception {
        String source = "red giant star";
        var paths =
                paths(
                        source,
                        List.of(),
                        token(source, "red"),
                        new FieldQueryNode("title", "rg", ORIGIN, ORIGIN + 9),
                        token(source, "giant"),
                        token(source, "star"));
        assertEquals(Set.of("red giant star", "rg star"), signatures(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red giant star"));
        assertTrue(matches(query, "rg star"));
        assertFalse(matches(query, "rg giant star"));
        assertFalse(matches(query, "red star"));
    }

    public void testRecoveredTokenJoinsFollowingEdgeAtItsExactEndOffset() throws Exception {
        String source = "red astar";
        var paths =
                paths(
                        source,
                        List.of(),
                        token(source, "red"),
                        token(source, "star"),
                        token(source, "a"));

        assertEquals(Set.of("red star", "red a star"), signatures(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red star"));
        assertTrue(matches(query, "red a star"));
        assertFalse(matches(query, "red gap star"));
    }

    public void testRecoveredLeadingInteriorAndTrailingWordsAreIndependentlyOptional()
            throws Exception {
        String source = "omit red gap star skip";
        var leading = omitted(source, "omit");
        var middle = omitted(source, "gap");
        var trailing = omitted(source, "skip");
        var paths =
                paths(
                        source,
                        List.of(range(leading), range(middle), range(trailing)),
                        token(source, "red"),
                        token(source, "star"),
                        leading,
                        middle,
                        trailing);
        assertEquals(
                Set.of(
                        "red star",
                        "omit red star",
                        "red gap star",
                        "red star skip",
                        "omit red gap star",
                        "omit red star skip",
                        "red gap star skip",
                        "omit red gap star skip"),
                signatures(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red gap star"));
        assertTrue(matches(query, "omit red star skip"));
        assertFalse(matches(query, "red unknown star"));
    }

    public void testPartiallyCoveredSourceGapIsNotAnOptionalOmission() throws Exception {
        String source = "red gap star";
        var missing = omitted(source, "gap");
        var paths =
                paths(
                        source,
                        List.of(new int[] {missing.getBegin(), missing.getEnd() - 1}),
                        token(source, "red"),
                        token(source, "star"),
                        missing);
        assertEquals(Set.of("red gap star"), signatures(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red gap star"));
        assertFalse(matches(query, "red star"));
    }

    public void testOverlappingOmissionRangesCannotHideAnUncoveredCharacter() throws Exception {
        String source = "red abcd star";
        var word = omitted(source, "abcd");
        int start = word.getBegin();
        int end = word.getEnd();
        var terms = new FieldQueryNode[] {token(source, "red"), token(source, "star"), word};

        var covered =
                paths(
                        source,
                        List.of(new int[] {start, start + 2}, new int[] {start + 1, end}),
                        terms);
        assertTrue(matches(phraseAlternatives(covered), "red star"));

        var hole =
                paths(
                        source,
                        List.of(
                                new int[] {start, start + 2},
                                new int[] {start + 1, start + 2},
                                new int[] {start + 3, end}),
                        terms);
        var query = phraseAlternatives(hole);
        assertTrue(matches(query, "red abcd star"));
        assertFalse(matches(query, "red star"));
    }

    public void testExclusiveOmittedGapEndUsesUtf16OffsetsAfterSupplementaryPrefix()
            throws Exception {
        String source = "\uD83D\uDE00 red gap star";
        var missing = omitted(source, "gap");
        var terms = new FieldQueryNode[] {token(source, "red"), token(source, "star"), missing};
        var fullyCovered = paths(source, List.of(range(missing)), terms);
        var truncated =
                paths(source, List.of(new int[] {missing.getBegin(), missing.getEnd() - 1}), terms);

        assertEquals(Set.of("red star", "red gap star"), signatures(fullyCovered));
        assertEquals(Set.of("red gap star"), signatures(truncated));

        Query query = phraseAlternatives(fullyCovered);
        assertTrue(matches(query, "red star"));
        assertTrue(matches(query, "red gap star"));
        assertFalse(matches(query, "red unknown star"));
    }

    public void testFullyCoveredOmittedGapKeepsBothGraphPaths() throws Exception {
        String source = "red gap star";
        var missing = omitted(source, "gap");
        var paths =
                paths(
                        source,
                        List.of(range(missing)),
                        token(source, "red"),
                        token(source, "star"),
                        missing);

        assertEquals(Set.of("red star", "red gap star"), signatures(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red star"));
        assertTrue(matches(query, "red gap star"));
        assertFalse(matches(query, "red unknown star"));
    }

    public void testNestedOmittedWordsCanBeSkippedIndependentlyAcrossLongGaps() throws Exception {
        String source = "red     amber \t  cobalt      blue";
        var amber = omitted(source, "amber");
        var cobalt = omitted(source, "cobalt");
        var paths =
                paths(
                        source,
                        List.of(range(amber), range(cobalt)),
                        token(source, "red"),
                        token(source, "blue"),
                        amber,
                        cobalt);

        assertEquals(
                Set.of("red blue", "red amber blue", "red cobalt blue", "red amber cobalt blue"),
                signatures(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red blue"));
        assertTrue(matches(query, "red amber blue"));
        assertTrue(matches(query, "red cobalt blue"));
        assertTrue(matches(query, "red amber cobalt blue"));
        assertFalse(matches(query, "red unknown blue"));
    }

    public void testAbsoluteQueryOriginDoesNotFavorAShorterOverlappingGraphPath() throws Exception {
        String source = "red giant star";
        // The analyzer extension supplies the recovered leading token after an overlapping alias.
        var alias = new FieldQueryNode("title", "compact", ORIGIN + 2, ORIGIN + source.length());
        var leading = token(source, "red");
        Query query = phraseAlternatives(paths(source, List.of(), alias, leading));

        assertTrue(matches(query, "compact"));
        assertFalse(matches(query, "red"));
    }

    public void testWhitespaceOnlySourceGapPreservesTheShorterReconstructedPath() throws Exception {
        String source = "red         star";
        int gapEnd = source.indexOf("star");
        var paths =
                paths(
                        source,
                        List.of(),
                        token(source, "red"),
                        new FieldQueryNode("title", "compact", ORIGIN, ORIGIN + gapEnd),
                        token(source, "star"));

        assertEquals(Set.of("red star", "compact star"), signatures(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red star"));
        assertTrue(matches(query, "compact star"));
        assertFalse(matches(query, "red elsewhere star"));
    }

    public void testPartialSourceTextWithoutAnOriginCannotReconstructWhitespace() throws Exception {
        String source = "red         star";
        var red = token(source, "red");
        var compact =
                new FieldQueryNode("title", "compact", ORIGIN, ORIGIN + source.indexOf("star"));
        var star = token(source, "star");
        for (var node : List.of(red, compact, star)) {
            node.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT, source);
        }

        Query result = phraseAlternatives(extractor(Map.of()).extract(phrase(red, compact, star)));
        assertTrue(matches(result, "compact star"));
        assertFalse(matches(result, "red star"));
    }

    public void testSourceTextWithoutOmittedRangesCannotSkipRecoveredWords() throws Exception {
        String source = "red amber blue";
        var red = token(source, "red");
        var blue = token(source, "blue");
        var amber = omitted(source, "amber");
        for (var node : List.of(red, blue, amber)) {
            node.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT, source);
            node.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START, ORIGIN);
        }

        Query result = phraseAlternatives(extractor(Map.of()).extract(phrase(red, blue, amber)));
        assertTrue(matches(result, "red amber blue"));
        assertFalse(matches(result, "red blue"));
    }

    public void testGapWithoutSourceEvidenceDoesNotMakeAnIncompletePathEquivalent()
            throws Exception {
        String source = "red         star";
        var compact =
                new FieldQueryNode("title", "compact", ORIGIN, ORIGIN + source.indexOf("star"));
        var alternatives = phrase(token(source, "red"), compact, token(source, "star"));
        var result = phraseAlternatives(extractor(Map.of()).extract(alternatives));

        assertTrue(matches(result, "compact star"));
        assertFalse(matches(result, "red star"));
    }

    public void testOffsetsOutsideTheAvailableSourceDoNotInventAWhitespaceGap() throws Exception {
        String source = "red         star";
        var compact =
                new FieldQueryNode("title", "compact", ORIGIN, ORIGIN + source.indexOf("star"));
        var result =
                phraseAlternatives(
                        paths(
                                "red ",
                                List.of(),
                                token(source, "red"),
                                compact,
                                token(source, "star")));

        assertTrue(matches(result, "compact star"));
        assertFalse(matches(result, "red star"));
    }

    public void testDepthLimitCountsSuccessiveOffsetsButNotStackedAlternatives() throws Exception {
        String source = "red giant star";
        var processor = extractor(Map.of("aqp.maxPathLength", "1"));
        var wide =
                phrase(
                        token(source, "red"),
                        new FieldQueryNode("title", "scarlet", ORIGIN, ORIGIN + 3),
                        new FieldQueryNode("title", "ruby", ORIGIN, ORIGIN + 3),
                        token(source, "giant"));
        var result = phraseAlternatives(processor.extract(wide));
        assertTrue(matches(result, "scarlet giant"));
        assertTrue(matches(result, "ruby giant"));
        assertFalse(matches(result, "ruby star"));

        var tooDeep = phrase(token(source, "red"), token(source, "giant"), token(source, "star"));
        var error = expectThrows(QueryNodeException.class, () -> processor.extract(tooDeep));
        assertTrue(error.getMessage(), error.getMessage().contains("maxAllowedDepth"));
    }

    private static Set<String> signatures(List<List<List<QueryNode>>> paths) {
        return paths.stream()
                .map(
                        path ->
                                path.stream()
                                        .map(slot -> text(slot.getFirst()))
                                        .collect(Collectors.joining(" ")))
                .collect(Collectors.toSet());
    }
}
