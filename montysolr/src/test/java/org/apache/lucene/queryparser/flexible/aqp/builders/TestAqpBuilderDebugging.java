package org.apache.lucene.queryparser.flexible.aqp.builders;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsScoringQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpConstantQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.PointsConfig;
import org.apache.lucene.queryparser.flexible.standard.nodes.PointQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.PointRangeQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.SynonymQueryNode;
import org.apache.lucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class TestAqpBuilderDebugging extends LuceneTestCase {
    public void testTraceShowsWhichBuilderConvertedEachClauseAndResetsForTheNextQuery()
            throws Exception {
        var builder = new AqpAdsabsQueryTreeBuilder();
        builder.setDebug(true);
        var trace =
                buildWithTrace(builder, new AqpOrQueryNode(List.of(term("dust"), term("rings"))));
        var output = trace.output();
        var steps =
                Pattern.compile("(?m)^step\\s+(\\d+)\\.")
                        .matcher(output)
                        .results()
                        .map(match -> match.group(1))
                        .toList();
        assertEquals(output, List.of("0", "1", "2"), steps);
        for (String entry :
                List.of(
                        "builder: " + AqpFieldQueryNodeBuilder.class.getName(),
                        "node:    " + FieldQueryNode.class.getName(),
                        term("dust").toString(),
                        "title:dust  <",
                        "title:rings  <",
                        "   -->")) {
            assertTrue(output, output.contains(entry));
        }
        assertTrue(output, output.lines().filter(line -> line.startsWith("---")).count() >= 6);
        assertMatches(trace.query(), "dust", "rings", "star");

        var next = buildWithTrace(builder, term("star"));
        assertTrue(next.output(), next.output().contains("step     0."));
        builder.setDebug(false);
        var silent = buildWithTrace(builder, term("star"));
        assertEquals(next.query(), silent.query());
        assertEquals("", silent.output());
    }

    public void testNumericRangeTraceDistinguishesIgnoredPointBoundsFromTheBuiltRange()
            throws Exception {
        var builder = new AqpAdsabsQueryTreeBuilder();
        builder.setDebug(true);
        var format = NumberFormat.getIntegerInstance(Locale.ROOT);
        var lower = new PointQueryNode("count", 2, format);
        var upper = new PointQueryNode("count", 5, format);
        var trace =
                buildWithTrace(
                        builder,
                        new PointRangeQueryNode(
                                lower, upper, true, true, new PointsConfig(format, Integer.class)));
        assertEquals(IntPoint.newRangeQuery("count", 2, 5), trace.query());
        assertEquals(trace.output(), 2, trace.output().lines().filter("null"::equals).count());
        assertTrue(trace.output(), trace.output().contains("count:[2 TO 5]  <"));
    }

    public void testConstructorModeDeterminesWhetherTheFirstBuildIsTraced() throws Exception {
        var silent = new FieldTreeBuilder(false);
        var traced = new FieldTreeBuilder(true);
        assertFalse(silent.isInDebugMode());
        assertTrue(traced.isInDebugMode());
        var first = buildWithTrace(silent, term("star"));
        var second = buildWithTrace(traced, term("star"));
        assertEquals(first.query(), second.query());
        assertEquals("", first.output());
        assertTrue(second.output(), second.output().contains("title:star  <"));
    }

    public void testMatchAllRequiresBothFieldAndTermToBeTheWildcardMarker() throws Exception {
        var builder = new FieldTreeBuilder(false);
        var matchAll = builder.build(new FieldQueryNode("*", "*", 0, 1));
        var literalField = builder.build(new FieldQueryNode("*", "star", 0, 4));
        var literalTerm = builder.build(term("*"));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var ordinary = new MemoryIndex();
            ordinary.addField("title", "star", analyzer);
            assertTrue(ordinary.search(matchAll) > 0f);
            assertEquals(0f, ordinary.search(literalField), 0f);
            assertEquals(0f, ordinary.search(literalTerm), 0f);

            var literals = new MemoryIndex();
            literals.addField("*", "star", analyzer);
            literals.addField("title", "*", analyzer);
            assertTrue(literals.search(literalField) > 0f);
            assertTrue(literals.search(literalTerm) > 0f);
        }
    }

    public void testSynonymNodeTreatsTheOriginalAndAlternativeAsInterchangeable() throws Exception {
        var original = new ModifierQueryNode(term("red"), ModifierQueryNode.Modifier.MOD_REQ);
        var synonyms = new SynonymQueryNode(List.of(original, term("scarlet")));
        var query = new AqpAdsabsQueryTreeBuilder().build(synonyms);

        assertMatches(query, "red", "scarlet", "comet");
    }

    public void testAnEmptyNestedDisjunctionDoesNotRenderEmptyParentheses() {
        var root =
                new ModifierQueryNode(
                        new AqpOrQueryNode(List.of()), ModifierQueryNode.Modifier.MOD_REQ);

        assertEquals("", root.getChild().toQueryString(new EscapeQuerySyntaxImpl()).toString());
    }

    public void testConstantScoreQueryStringIncludesTheWrappedFieldAndTerm() {
        var node = new AqpConstantQueryNode(term("dust"));
        assertEquals(
                "constant(title:dust)", node.toQueryString(new EscapeQuerySyntaxImpl()).toString());
    }

    public void testScoringQueryStringIncludesTheSourceAndModifier() {
        var node = new AqpAdsabsScoringQueryNode(term("dust"), "cite_read_boost", 0.25f);
        assertEquals(
                "score(title:dust, cite_read_boost, 0.25)",
                node.toQueryString(new EscapeQuerySyntaxImpl()).toString());
    }

    public void testScoringNodeDiagnosticIdentifiesTheScoredOperand() {
        var node = new AqpAdsabsScoringQueryNode(term("dust"), "cite_read_boost", 0.25f);

        String diagnostic = node.toString();
        assertTrue(diagnostic, diagnostic.contains("cite_read_boost"));
        assertTrue(diagnostic, diagnostic.contains("0.25"));
        assertTrue(diagnostic, diagnostic.contains(term("dust").toString()));
    }

    private static final class FieldTreeBuilder extends AqpQueryTreeBuilder {
        private FieldTreeBuilder(boolean debug) {
            super(debug);
        }

        @Override
        public void init() {
            setBuilder(FieldQueryNode.class, new AqpFieldQueryNodeBuilder());
        }
    }

    private static FieldQueryNode term(String token) {
        return new FieldQueryNode("title", token, 0, token.length());
    }

    private static void assertMatches(Query query, String first, String second, String unrelated) {
        try (var analyzer = new WhitespaceAnalyzer()) {
            for (String token : List.of(first, second, unrelated)) {
                var index = new MemoryIndex();
                index.addField("title", token, analyzer);
                assertEquals(token, !token.equals(unrelated), index.search(query) > 0f);
            }
        }
    }

    private static Trace buildWithTrace(AqpQueryTreeBuilder builder, QueryNode node)
            throws Exception {
        var output = new ByteArrayOutputStream();
        var previous = System.out;
        try (var stream = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setOut(stream);
            return new Trace(builder.build(node), output.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(previous);
        }
    }

    private record Trace(Query query, String output) {}
}
