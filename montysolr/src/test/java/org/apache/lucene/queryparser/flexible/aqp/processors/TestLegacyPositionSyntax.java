package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpSolrFunctionProvider;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedback;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackEvent;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackEventHandler.ACTION;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackImpl;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.messages.QueryParserMessages;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.noggit.ObjectBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class TestLegacyPositionSyntax extends LuceneTestCase {
    public void testQuotedEditorCaretCarriesFirstPositionAndEmitsReplacementSyntax()
            throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        var messages = new ArrayList<AqpFeedbackEvent>();
        var feedback = new AqpFeedbackImpl();
        feedback.registerEventHandler(
                event -> {
                    messages.add(event);
                    return ACTION.SAVE_EVENT;
                });
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.FEEDBACK, feedback);
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                .setBuilder("pos", node -> new TermQuery(new Term("editor", "Klein, Avery")));

        String source = "editor:^\"Klein, Avery\"";
        var position = positionIn(rewrite(config, source));
        var arguments = position.getFuncValues();
        assertEquals(
                List.of("editor:\"Klein, Avery\"", "1", "1"),
                arguments.stream().map(arg -> arg.value).toList());
        assertEquals(source.indexOf('^'), arguments.getFirst().start);
        assertEquals(1, messages.size());
        assertEquals(AqpFeedback.TYPE.SYNTAX_SUGGESTION, messages.getFirst().getType());
        assertTrue(
                messages.getFirst().getMessage(),
                messages.getFirst().getMessage().contains("pos(author, 1, 1"));
    }

    public void testUnqualifiedCaretKeepsAuthorAsItsPositionalField() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.DEFAULT_FIELD, "title");
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                .setBuilder("pos", node -> new TermQuery(new Term("author", "Klein")));

        var position = positionIn(rewrite(config, "^Klein"));
        assertEquals(
                List.of("author:\"Klein\"", "1", "1"),
                position.getFuncValues().stream().map(arg -> arg.value).toList());
    }

    public void testBlankRecoveredPositionalOperandReportsASyntaxError() throws Exception {
        var ast = (AqpANTLRNode) new ADSSyntaxParser().parse("^\"Klein\"", "");
        var position = ast.findChild("QPOSITION");
        ((AqpANTLRNode) position.getChildren().getLast()).setTokenInput(" \t ");
        var processor = new AqpAdsabsQPOSITIONProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());

        var error = expectThrows(QueryNodeException.class, () -> processor.process(ast));
        assertEquals(QueryParserMessages.INVALID_SYNTAX, error.getMessageObject().getKey());
        assertTrue(
                error.getMessageObject()
                        .getArguments()[0]
                        .toString()
                        .contains("must tell me more"));
    }

    public void testTrailingDollarRejectsLegacyLastAuthorBeforeResolvingTheFunction() {
        var config = new AqpAdsabsQueryConfigHandler();
        var error = expectThrows(QueryNodeException.class, () -> rewrite(config, "^Klein$"));
        assertEquals("Invalid argument: $", error.getMessageObject().getKey());
        assertTrue(
                error.toString(),
                error.getMessageObject().getArguments()[0].toString().contains("last author"));
    }

    public void testMissingRegistryAndUnregisteredPositionFunctionHaveDifferentDiagnostics() {
        var config = new AqpAdsabsQueryConfigHandler();
        var unknown = expectThrows(QueryNodeException.class, () -> rewrite(config, "^Klein"));
        assertEquals("Unknown function pos()", unknown.getMessageObject().getKey());

        config.unset(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG);
        var missing = expectThrows(QueryNodeException.class, () -> rewrite(config, "^Klein"));
        assertEquals("Invalid configuration", missing.getMessageObject().getKey());
        assertEquals(
                "Missing FunctionQueryBuilder provider",
                missing.getMessageObject().getArguments()[0]);
    }

    public void testSolrPositionProviderDeclinesThenReportsAnUnavailableRequest() {
        var config = new AqpAdsabsQueryConfigHandler();
        var builders =
                config.get(
                        AqpAdsabsQueryConfigHandler.ConfigurationKeys
                                .FUNCTION_QUERY_BUILDER_CONFIG);
        builders.addProvider(new AqpSolrFunctionProvider());
        builders.addProvider(new AqpAdsabsSubQueryProvider());

        var error = expectThrows(QueryNodeException.class, () -> rewrite(config, "^Klein"));
        assertEquals("Unknown function pos()", error.getMessageObject().getKey());
    }

    public void testAnExtensionCanPlaceAnExtractedTermBackIntoTheGrammarPipeline()
            throws Exception {
        var parsed = (AqpANTLRNode) new ADSSyntaxParser().parse("lensing", "abstract");
        var token = (AqpANTLRNode) AqpQProcessor.getTerminalNode(parsed);
        var operand = new AqpANTLRNode(parsed.getTree());
        operand.setTokenName(token.getTokenName());
        operand.setTokenLabel(token.getTokenLabel());
        operand.setTokenInput(token.getTokenInput());
        var extension =
                new AqpAdsabsQPOSITIONProcessor() {
                    AqpANTLRNode reinsert(AqpANTLRNode value) {
                        return getChain(value);
                    }
                };
        var chain = extension.reinsert(operand);
        Map<?, ?> serialized = (Map<?, ?>) ObjectBuilder.fromJSON(chain.toJson());
        for (String stage : List.of("MODIFIER", "TMODIFIER", "FIELD", "QNORMAL")) {
            assertEquals(stage, serialized.get("name"));
            assertEquals(stage, serialized.get("label"));
            serialized = (Map<?, ?>) ((List<?>) serialized.get("children")).getFirst();
        }
        assertEquals("lensing", serialized.get("input"));

        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.DEFAULT_FIELD, "abstract");
        var normalize = new AqpQNORMALProcessor();
        normalize.setQueryConfigHandler(config);
        QueryNode queryNode = new AqpMODIFIERProcessor().process(chain);
        queryNode = new AqpTMODIFIERProcessor().process(queryNode);
        queryNode = new AqpFIELDProcessor().process(normalize.process(queryNode));
        var query = new AqpAdsabsQueryTreeBuilder().build(queryNode);

        try (var analyzer = new WhitespaceAnalyzer()) {
            var selected = new MemoryIndex();
            selected.addField("abstract", "stellar lensing", analyzer);
            assertTrue(selected.search(query) > 0f);
            var unrelated = new MemoryIndex();
            unrelated.addField("title", "stellar lensing", analyzer);
            assertEquals(0f, unrelated.search(query), 0f);
        }
    }

    private static QueryNode rewrite(AqpAdsabsQueryConfigHandler config, String input)
            throws Exception {
        var processor = new AqpAdsabsQPOSITIONProcessor();
        processor.setQueryConfigHandler(config);
        return processor.process(new ADSSyntaxParser().parse(input, ""));
    }

    private static AqpFunctionQueryNode positionIn(QueryNode node) {
        if (node instanceof AqpFunctionQueryNode position) {
            return position;
        }
        if (node.getChildren() != null) {
            for (QueryNode child : node.getChildren()) {
                var position = positionIn(child);
                if (position != null) {
                    return position;
                }
            }
        }
        return null;
    }
}
