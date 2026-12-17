package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNonAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpWhiteSpacedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardLuceneParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.BoostQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.Operator;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Map;

public class TestWhitespaceDelegationBoundaries extends LuceneTestCase {
    private static final String MARKER = "unfielded_marker";
    private static final String FUNCTION = "delegated_terms";

    public void testUnfieldedRunUsesTheDelegateDefaultFieldRatherThanTheMarker() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var config = configuredDelegate(analyzer);
            var function =
                    (AqpFunctionQueryNode)
                            processor(config).process(whitespace(MARKER, "red planet"));
            Query query = build(function);
            assertEquals("red planet", function.getFuncValues().getFirst().value);
            assertTrue(score(query, "title", "red planet", analyzer) > 0f);
            assertEquals(0f, score(query, MARKER, "red planet", analyzer), 0f);
        }
    }

    public void testQuotedFieldedRunForwardsSlopAndItsOuterBoostToTheDelegate() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var phrase = whitespace("abstract", "\"red planet\"");
            var wrapper = new BoostQueryNode(new SlopQueryNode(phrase, 2), 3f);
            QueryNode processed = processor(configuredDelegate(analyzer)).process(wrapper);
            var function =
                    (AqpFunctionQueryNode)
                            processed.getChildren().getFirst().getChildren().getFirst();
            var argument = function.getFuncValues().getFirst();
            assertEquals("abstract:\"red planet\"~2^3.0", argument.value);
            assertEquals(phrase.getBegin(), argument.start);
            assertEquals(phrase.getEnd(), argument.end);
            Query query = build(function);
            var parser = AqpStandardLuceneParser.init();
            parser.setAnalyzer(analyzer);
            Query unboosted = parser.parse("abstract:\"red planet\"~2", "title");
            float ordinaryScore = score(unboosted, "abstract", "red very dusty planet", analyzer);
            assertTrue(ordinaryScore > 0f);
            assertEquals(
                    3f * ordinaryScore,
                    score(query, "abstract", "red very dusty planet", analyzer),
                    0.00001f);
            assertEquals(
                    0f, score(query, "abstract", "red very distant dusty planet", analyzer), 0f);
            assertEquals(0f, score(query, "title", "red planet", analyzer), 0f);
        }
    }

    public void testBoostOnAnUnquotedRunAppliesToTheEntireDelegatedGroup() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var wrapper = new BoostQueryNode(whitespace(MARKER, "red planet"), 2f);
            var function =
                    (AqpFunctionQueryNode)
                            processor(configuredDelegate(analyzer))
                                    .process(wrapper)
                                    .getChildren()
                                    .getFirst();
            Query boostedGroup = build(function);
            var parser = AqpStandardLuceneParser.init();
            parser.setAnalyzer(analyzer);
            parser.setDefaultOperator(Operator.OR);
            Query unboosted = parser.parse("red planet", "title");
            assertDoubledScore(unboosted, boostedGroup, "planet", analyzer);
            assertDoubledScore(unboosted, boostedGroup, "red", analyzer);
        }
    }

    public void testWhitespaceDelegationReportsMissingRegistryAndUnknownFunctionSeparately() {
        var config = config();
        var unknown =
                expectThrows(
                        QueryNodeException.class,
                        () -> processor(config).process(whitespace(MARKER, "red planet")));
        assertEquals(
                "Unknown function: \"" + FUNCTION + "\"",
                unknown.getMessageObject().getArguments()[0]);

        config.unset(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG);
        var missing =
                expectThrows(
                        QueryNodeException.class,
                        () -> processor(config).process(whitespace(MARKER, "red planet")));
        assertEquals(
                "Missing FunctionQueryBuilder provider",
                missing.getMessageObject().getArguments()[0]);
    }

    public void testUnfieldedExtensionReceivesAPhraseWithItsSlop() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var processor = new AqpUnfieldedSearchProcessor();
            processor.setQueryConfigHandler(configuredDelegate(analyzer, "edismax_combined_aqp"));
            String phrase = "red planet";
            var input =
                    new SlopQueryNode(
                            new QuotedFieldQueryNode(MARKER, phrase, 0, phrase.length()), 1);
            var result = processor.process(input);
            Query delegated = build((AqpFunctionQueryNode) result.getChildren().getFirst());

            assertTrue(score(delegated, "title", "red dusty planet", analyzer) > 0f);
            assertEquals(0f, score(delegated, "title", "red very dusty planet", analyzer), 0f);
            assertEquals(0f, score(delegated, "title", "planet red", analyzer), 0f);
        }
    }

    public void testVerbatimUnfieldedValueUsesTheLiteralDelegate() throws Exception {
        var configuration = config();
        configuration
                .get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                .addProvider(
                        (function, source, ignored) -> {
                            if (!"edismax_nonanalyzed".equals(function)) {
                                return null;
                            }
                            return node ->
                                    new TermQuery(
                                            new Term(
                                                    "identifier",
                                                    ((AqpFunctionQueryNode) node)
                                                            .getFuncValues()
                                                            .getFirst()
                                                            .value));
                        });
        var processor = new AqpUnfieldedSearchProcessor();
        processor.setQueryConfigHandler(configuration);

        String value = "Mars mission";
        var input = new AqpNonAnalyzedQueryNode(MARKER, value, 0, value.length());
        var query = build((AqpFunctionQueryNode) processor.process(input));
        try (var analyzer = new KeywordAnalyzer()) {
            assertTrue(score(query, "identifier", value, analyzer) > 0f);
            assertEquals(0f, score(query, "identifier", "mars mission", analyzer), 0f);
            assertEquals(0f, score(query, "identifier", "Mars", analyzer), 0f);
        }
    }

    public void testUnfieldedExtensionReportsMissingRegistryAndUnregisteredFunction() {
        var configuration = config();
        var processor = new AqpUnfieldedSearchProcessor();
        processor.setQueryConfigHandler(configuration);
        String text = "planet";

        var unknown =
                expectThrows(
                        QueryNodeException.class,
                        () ->
                                processor.process(
                                        new QuotedFieldQueryNode(MARKER, text, 0, text.length())));
        assertEquals(
                "Unknown function \"edismax_combined_aqp\"",
                unknown.getMessageObject().getArguments()[0]);

        configuration.unset(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG);
        var noRegistry =
                expectThrows(
                        QueryNodeException.class,
                        () ->
                                processor.process(
                                        new QuotedFieldQueryNode(MARKER, text, 0, text.length())));
        assertEquals(
                "Missing FunctionQueryBuilder provider",
                noRegistry.getMessageObject().getArguments()[0]);
    }

    private static AqpAdsabsQueryConfigHandler config() {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.UNFIELDED_SEARCH_FIELD, MARKER);
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of("aqp.unfielded.tokens.function.name", FUNCTION));
        return config;
    }

    private static AqpAdsabsQueryConfigHandler configuredDelegate(WhitespaceAnalyzer analyzer)
            throws Exception {
        return configuredDelegate(analyzer, FUNCTION);
    }

    private static AqpAdsabsQueryConfigHandler configuredDelegate(
            WhitespaceAnalyzer analyzer, String functionName) throws Exception {
        var config = config();
        var parser = AqpStandardLuceneParser.init();
        parser.setAnalyzer(analyzer);
        parser.setDefaultOperator(Operator.OR);
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                .addProvider(
                        (function, source, ignored) -> {
                            if (!functionName.equals(function)) {
                                return null;
                            }
                            var query = parser.parse((String) source.getTag("subQuery"), "title");
                            return node -> query;
                        });
        return config;
    }

    private static AqpWhiteSpacedQueryNodeProcessor processor(AqpAdsabsQueryConfigHandler config) {
        var processor = new AqpWhiteSpacedQueryNodeProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static AqpWhiteSpacedQueryNode whitespace(String field, String text) {
        return new AqpWhiteSpacedQueryNode(field, text, 12, 12 + text.length());
    }

    private static Query build(AqpFunctionQueryNode node) throws Exception {
        return new AqpAdsabsQueryTreeBuilder().build(node);
    }

    private static void assertDoubledScore(
            Query unboosted, Query boosted, String token, WhitespaceAnalyzer analyzer) {
        float ordinaryScore = score(unboosted, "title", token, analyzer);
        assertTrue(token, ordinaryScore > 0f);
        assertEquals(token, 2f * ordinaryScore, score(boosted, "title", token, analyzer), 0.00001f);
    }

    private static float score(Query query, String field, String text, Analyzer analyzer) {
        var index = new MemoryIndex();
        index.addField(field, text, analyzer);
        return index.search(query);
    }
}
