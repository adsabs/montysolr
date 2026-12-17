package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNonAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor.OriginalInput;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;
import java.util.Map;

public class TestAnalyzerDelegationBoundaries extends LuceneTestCase {
    public void testTextAtTheAbsoluteLimitDelegatesButShorterTextStillUsesTheAnalyzer()
            throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var config = config(analyzer);
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                    .setBuilder(
                            "literalroute",
                            node -> {
                                var function = (AqpFunctionQueryNode) node;
                                var input = function.getFuncValues().getFirst();
                                assertEquals("ORBIT", input.value);
                                return new TermQuery(new Term("title", "delegated"));
                            });
            var processor = processor(config);
            Query below = build(processor.process(term("RING")));
            assertMatches(true, below, "ring");
            assertMatches(false, below, "delegated");

            Query atLimit = build(processor.process(term("ORBIT")));
            assertMatches(true, atLimit, "delegated");
            assertMatches(false, atLimit, "orbit");
        }
    }

    public void testMissingFunctionRegistryExplainsWhyLongTextCannotBeAnalyzed() throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var config = config(analyzer);
            config.unset(
                    AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG);
            var error =
                    expectThrows(
                            QueryNodeException.class,
                            () -> processor(config).process(term("ORBIT")));
            assertTrue(
                    error.toString(),
                    List.of(error.getMessageObject().getArguments())
                            .contains("Missing FunctionQueryBuilder provider"));
        }
    }

    public void testUnknownLongTextFunctionNamesTheMissingRegistration() throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var error =
                    expectThrows(
                            QueryNodeException.class,
                            () -> processor(config(analyzer)).process(term("ORBIT")));
            assertTrue(
                    error.toString(),
                    List.of(error.getMessageObject().getArguments())
                            .contains("Unknown function \"literalroute\""));
        }
    }

    public void testMarkedNestedGroupKeepsItsCaseWithoutDisablingAnalysisOfASibling()
            throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var raw =
                    new GroupQueryNode(
                            new GroupQueryNode(
                                    new AqpOrQueryNode(List.of(term("DUST"), term("COLD")))));
            raw.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
            var root = new AqpOrQueryNode(List.of(raw, term("RING")));
            Query query = build(processor(config(analyzer)).process(root));
            assertMatches(true, query, "DUST");
            assertMatches(true, query, "COLD");
            assertMatches(true, query, "ring");
            assertMatches(false, query, "dust");
            assertMatches(false, query, "cold");
            assertMatches(false, query, "RING");
        }
    }

    public void testExplicitNonAnalyzedTermBypassesBothTextLimitAndAnalyzer() throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var exact = new AqpNonAnalyzedQueryNode(term("ECLIPSE"));
            var root = new AqpOrQueryNode(List.of(exact, term("RING")));
            Query query = build(processor(config(analyzer)).process(root));

            assertMatches(true, query, "ECLIPSE");
            assertMatches(false, query, "eclipse");
            assertMatches(true, query, "ring");
            assertMatches(false, query, "RING");
        }
    }

    public void testOpaqueFunctionKeepsItsLiteralButDoesNotDisableFollowingTermAnalysis()
            throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var function =
                    new AqpFunctionQueryNode(
                            "literalroute",
                            node ->
                                    new TermQuery(
                                            new Term(
                                                    "title",
                                                    ((AqpFunctionQueryNode) node)
                                                            .getOriginalInput()
                                                            .value)),
                            List.of(new OriginalInput("ORBIT", 0, 5)));
            assertFalse(function.canBeAnalyzed());
            var root = new AqpOrQueryNode(List.of(function, term("RING")));

            Query query = build(processor(config(analyzer)).process(root));

            assertMatches(true, query, "ORBIT");
            assertMatches(false, query, "orbit");
            assertMatches(true, query, "ring");
            assertMatches(false, query, "RING");
        }
    }

    public void testOpaqueFunctionDoesNotInterpretTextAnalysisLimits() throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var config = config(analyzer);
            config.set(
                    AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                    Map.of("aqp.maxAbsolutePhraseLength", "invalid-phrase-limit"));
            var function =
                    new AqpFunctionQueryNode(
                            "literalroute",
                            node ->
                                    new TermQuery(
                                            new Term(
                                                    "title",
                                                    ((AqpFunctionQueryNode) node)
                                                            .getOriginalInput()
                                                            .value)),
                            List.of(new OriginalInput("ORBIT", 0, 5)));

            var processor = processor(config);
            assertMatches(true, build(processor.process(function)), "ORBIT");
            var error =
                    expectThrows(
                            NumberFormatException.class, () -> processor.process(term("DUST")));
            assertTrue(error.getMessage(), error.getMessage().contains("invalid-phrase-limit"));
        }
    }

    public void testAnalyzerUsesDefaultOptionsWhenNamedParametersAreAbsent() throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var config = config(analyzer);
            config.unset(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER);
            var processor = processor(config);

            assertNull(processor.getConfigVal("aqp.longPhraseFunction"));
            Query query = build(processor.process(term("ECLIPSE")));
            assertMatches(true, query, "eclipse");
            assertMatches(false, query, "ECLIPSE");
        }
    }

    public void testConfiguredFunctionNameIsAvailableWithoutAProvidedDefault() {
        try (var analyzer = new StandardAnalyzer()) {
            var processor = processor(config(analyzer));
            assertEquals("literalroute", processor.getConfigVal("aqp.longPhraseFunction"));
            assertNull(processor.getConfigVal("aqp.undefined"));
        }
    }

    private static AqpAdsabsQueryConfigHandler config(StandardAnalyzer analyzer) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of(
                        "aqp.maxPhraseLength",
                        "30",
                        "aqp.maxAbsolutePhraseLength",
                        "5",
                        "aqp.longPhraseFunction",
                        "literalroute"));
        return config;
    }

    private static AqpAdsabsAnalyzerProcessor processor(AqpAdsabsQueryConfigHandler config) {
        var processor = new AqpAdsabsAnalyzerProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static FieldQueryNode term(String token) {
        return new FieldQueryNode("title", token, 0, token.length());
    }

    private static Query build(QueryNode node) throws Exception {
        return new AqpAdsabsQueryTreeBuilder().build(node);
    }

    private static void assertMatches(boolean expected, Query query, String token) {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", token, analyzer);
            assertEquals(token, expected, index.search(query) > 0f);
        }
    }
}
