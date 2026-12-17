package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.ADSEscapeQuerySyntaxImpl;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedback;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackEvent;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackEventHandler.ACTION;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackImpl;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpDisjunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFuzzyModifierNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpWhiteSpacedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.SlowFuzzyQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardLuceneParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.messages.QueryParserMessages;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FuzzyQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class TestFuzzyModifierBehavior extends LuceneTestCase {
    public void testConfiguredAuthorPhraseMatchesASingleEditInTheWholeName() throws Exception {
        var config = new AqpStandardQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of("aqp.force.fuzzy.phrases", "editor,author"));
        var processor = new AqpFuzzyModifierProcessor();
        processor.setQueryConfigHandler(config);
        var phrase = new QuotedFieldQueryNode("author", "orbital team", 0, 12);
        var query =
                new AqpAdsabsQueryTreeBuilder()
                        .build(processor.process(new AqpFuzzyModifierNode(phrase, 1f)));

        assertTrue(matches(query, "orbital tean"));
        assertFalse(matches(query, "orbital tearoom"));
    }

    public void testOnlyFullyQuotedDisjunctsReceivePhraseSlop() throws Exception {
        var processor = new AqpFuzzyModifierProcessor();
        processor.setQueryConfigHandler(new AqpStandardQueryConfigHandler());
        var quoted = new AqpWhiteSpacedQueryNode("title", "\"red planet\"", 0, 12);
        var plain = new AqpWhiteSpacedQueryNode("title", "blue planet", 16, 27);
        var group = new AqpDisjunctionQueryNode(List.of(quoted, plain), 0.25f);
        var result =
                (AqpDisjunctionQueryNode) processor.process(new AqpFuzzyModifierNode(group, 2f));

        var phrase = (SlopQueryNode) result.getChildren().getFirst();
        assertSame(quoted, phrase.getChild());
        assertEquals(2, phrase.getValue());
        assertSame(plain, result.getChildren().get(1));
        assertEquals(0.25f, result.getTieBreaker(), 0f);
    }

    public void testDisjunctionRejectsAnOperandThatCannotReceiveDelegatedSlop() {
        var processor = new AqpFuzzyModifierProcessor();
        processor.setQueryConfigHandler(new AqpStandardQueryConfigHandler());
        var phrase = new AqpWhiteSpacedQueryNode("title", "\"red planet\"", 0, 12);
        var plainTerm = new FieldQueryNode("title", "mars", 16, 20);
        var group = new AqpDisjunctionQueryNode(List.of(phrase, plainTerm), 0.25f);

        var error =
                expectThrows(
                        QueryNodeException.class,
                        () -> processor.process(new AqpFuzzyModifierNode(group, 2f)));
        assertEquals(QueryParserMessages.INVALID_SYNTAX, error.getMessageObject().getKey());
        assertTrue(
                error.getMessageObject()
                        .getArguments()[0]
                        .toString()
                        .contains("Use of ~ is not allowed here"));
    }

    public void testQuotedPhraseKeepsItsSlopWhenOnlyAnotherFieldEnablesFuzziness()
            throws Exception {
        var config = new AqpStandardQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of("aqp.force.fuzzy.phrases", "editor"));
        var processor = new AqpFuzzyModifierProcessor();
        processor.setQueryConfigHandler(config);
        var phrase = new QuotedFieldQueryNode("author", "orbital team", 0, 12);

        var result = (SlopQueryNode) processor.process(new AqpFuzzyModifierNode(phrase, 2f));
        assertEquals(2, result.getValue());
        assertEquals("author", ((QuotedFieldQueryNode) result.getChild()).getFieldAsString());
        assertEquals("orbital team", ((QuotedFieldQueryNode) result.getChild()).getTextAsString());
    }

    public void testStandaloneWhitespaceNodeNeedsBothQuotationMarksToReceiveSlop()
            throws Exception {
        var processor = new AqpFuzzyModifierProcessor();
        processor.setQueryConfigHandler(new AqpStandardQueryConfigHandler());

        String phrase = "\"red planet\"";
        var quoted = new AqpWhiteSpacedQueryNode("title", phrase, 4, 4 + phrase.length());
        var slopped = (SlopQueryNode) processor.process(new AqpFuzzyModifierNode(quoted, 2f));
        assertEquals(2, slopped.getValue());
        assertEquals(Boolean.TRUE, slopped.getTag(AqpFuzzyModifierProcessor.EXPLICIT_SLOP));
        assertEquals(phrase, ((FieldQueryNode) slopped.getChild()).getTextAsString());

        for (String text : List.of("\"red planet", "red planet\"")) {
            var unpaired = new AqpWhiteSpacedQueryNode("title", text, 4, 4 + text.length());
            var fuzzy = (FuzzyQueryNode) processor.process(new AqpFuzzyModifierNode(unpaired, 1f));
            assertEquals("title", fuzzy.getFieldAsString());
            assertEquals(text, fuzzy.getTextAsString());
        }
    }

    public void testNamedOptionsDistinguishNoMapFromAnExplicitMap() {
        var config = new AqpStandardQueryConfigHandler();
        config.unset(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER);
        var processor = new AqpFuzzyModifierProcessor();
        processor.setQueryConfigHandler(config);

        String option = "aqp.force.fuzzy.phrases";
        assertFalse(processor.hasConfigMap());
        assertEquals(Map.of(), processor.getConfigMap());
        assertNull(processor.getConfigVal(option));
        assertEquals("title", processor.getConfigVal(option, "title"));

        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of(option, "author"));
        assertTrue(processor.hasConfigMap());
        assertEquals("author", processor.getConfigVal(option));
        assertEquals("author", processor.getConfigVal(option, "title"));
    }

    public void testFractionalSlopFeedbackIdentifiesTheInputAndItsProcessingStage()
            throws Exception {
        var recorded = new ArrayList<AqpFeedbackEvent>();
        var feedback = new AqpFeedbackImpl();
        feedback.registerEventHandler(
                event -> {
                    recorded.add(event);
                    return ACTION.SAVE_EVENT;
                });
        var config = new AqpStandardQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.FEEDBACK, feedback);
        var processor = new AqpFuzzyModifierProcessor();
        processor.setQueryConfigHandler(config);
        var modifier =
                new AqpFuzzyModifierNode(
                        new QuotedFieldQueryNode("title", "red planet", 0, 10), 2.75f);
        var phrase = (SlopQueryNode) processor.process(modifier);

        assertEquals(2, phrase.getValue());
        assertEquals(1, recorded.size());
        var event = recorded.getFirst();
        assertEquals(AqpFeedback.TYPE.WARN, event.getType());
        assertEquals(AqpFuzzyModifierProcessor.class, event.getCaller());
        assertSame(modifier, event.getNode());
        assertArrayEquals(new Object[0], event.getArgs());
    }

    public void testSerializedFuzzyTermRetainsItsEditLimitWhenParsedAgain() throws Exception {
        var modifier = new AqpFuzzyModifierNode(new FieldQueryNode("author", "planet", 0, 6), 1f);
        String syntax = modifier.toQueryString(new ADSEscapeQuerySyntaxImpl()).toString();
        try (var analyzer = new KeywordAnalyzer()) {
            var parser = AqpStandardLuceneParser.init();
            parser.setAnalyzer(analyzer);
            var query = parser.parse(syntax, "author");
            assertTrue(matches(query, "planed"));
            assertFalse(matches(query, "planerx"));
        }
    }

    public void testSlowFuzzySimilarityUsesTermLengthWithoutChangingTheRequiredPrefix()
            throws Exception {
        var node = new SlowFuzzyQueryNode("author", "galaxy", 0.35f, 0, 6);
        node.setPrefixLength(1);
        Query query = new AqpAdsabsQueryTreeBuilder().build(node);

        assertTrue(matches(query, "galaxy"));
        assertTrue(matches(query, "galixi"));
        assertFalse(matches(query, "golexi"));
        assertFalse(matches(query, "xalaxy"));
    }

    public void testAdsTreeBuilderKeepsTheExtensionFractionalEditBudget() throws Exception {
        var node = new SlowFuzzyQueryNode("author", "galaxy", 0.2f, 0, 6);
        node.setPrefixLength(2);
        var query = new AqpAdsabsQueryTreeBuilder().build(node);

        assertTrue(matches(query, "galaxi"));
        assertFalse(matches(query, "galixi"));
        assertFalse(matches(query, "gblaxy"));
    }

    public void testStandardTreeBuilderKeepsAnExtensionFuzzyNodesEditBudgetAndPrefix()
            throws Exception {
        var node = new SlowFuzzyQueryNode("author", "galaxy", 0.2f, 0, 6);
        node.setPrefixLength(2);
        var query = new AqpStandardQueryTreeBuilder().build(node);

        assertTrue(matches(query, "galaxi"));
        assertFalse(matches(query, "galixi"));
        assertFalse(matches(query, "gblaxy"));
    }

    private static boolean matches(Query query, String value) throws Exception {
        try (var analyzer = new KeywordAnalyzer()) {
            var memory = new MemoryIndex();
            memory.addField("author", value, analyzer);
            return memory.createSearcher().count(query) == 1;
        }
    }
}
