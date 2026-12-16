package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Map;

public class TestAqpRegexFieldPolicy extends LuceneTestCase {
    public void testDisallowedFieldsKeepRegexMetacharactersLiteral() throws Exception {
        String input = "nebula[12]";
        var options = Map.of("aqp.regex.disallowed.fields", "keyword;identifier");
        var searchable = build(new FieldQueryNode("title", input, 0, input.length()), options);
        var literal = build(new FieldQueryNode("identifier", input, 0, input.length()), options);
        assertTrue(matches(searchable, "title", "nebula1"));
        assertTrue(matches(searchable, "title", "nebula2"));
        assertFalse(matches(searchable, "title", "nebula3"));
        assertTrue(matches(literal, "identifier", input));
        assertFalse(matches(literal, "identifier", "nebula1"));
    }

    public void testLiteralInputRemainsAnExactTermOnARegexEnabledField() throws Exception {
        String input = "galaxy.*";
        var node = new FieldQueryNode("title", input, 0, input.length());
        node.setTag(AqpAdsabsQNORMALProcessor.LITERAL_LINE_TAG, true);
        var query = build(node, Map.of());
        assertTrue(matches(query, "title", input));
        assertFalse(matches(query, "title", "galaxyprobe"));
    }

    public void testExtensionLiteralTokenStaysLiteralAfterNormalTermConversion() throws Exception {
        var normal = normalTerm((AqpANTLRNode) new ADSSyntaxParser().parse("galaxy", ""));
        var token = (AqpANTLRNode) normal.getChildren().getFirst();
        token.setTokenInput("galaxy.*");

        var config = new AqpStandardQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.DEFAULT_FIELD, "title");
        var convert = new AqpAdsabsQNORMALProcessor();
        convert.setQueryConfigHandler(config);

        var regex = build((FieldQueryNode) convert.createQNode(normal), Map.of());
        assertTrue(matches(regex, "title", "galaxyprobe"));

        token.setTag(AqpAdsabsQNORMALProcessor.LITERAL_LINE_TAG, true);
        var literal = build((FieldQueryNode) convert.createQNode(normal), Map.of());
        assertTrue(matches(literal, "title", "galaxy.*"));
        assertFalse(matches(literal, "title", "galaxyprobe"));
    }

    public void testSimplePatternsMatchSuffixesAndSingleCharacterAlternatives() throws Exception {
        var prefix = build(new FieldQueryNode("title", "galaxy.*", 0, 8), Map.of());
        var wildcard = build(new FieldQueryNode("title", "gal.?xy", 0, 7), Map.of());
        assertTrue(matches(prefix, "title", "galaxyprobe"));
        assertFalse(matches(prefix, "title", "extragalaxy"));
        assertTrue(matches(wildcard, "title", "galaxy"));
        assertFalse(matches(wildcard, "title", "galaaxy"));
    }

    public void testMalformedRegexRemainsSearchableAsALiteralTerm() throws Exception {
        String input = "nebula[";
        var query = build(new FieldQueryNode("title", input, 0, input.length()), Map.of());
        assertTrue(matches(query, "title", "nebula["));
        assertFalse(matches(query, "title", "nebula1"));
    }

    public void testMissingTermTextIsLeftForTheNextProcessor() throws Exception {
        var placeholder = new FieldQueryNode("title", null, 6, 6);
        var result = (FieldQueryNode) processor(Map.of()).process(placeholder);
        assertEquals("title", result.getFieldAsString());
        assertNull(result.getTextAsString());
        assertEquals(6, result.getBegin());
        assertEquals(6, result.getEnd());
    }

    private static AqpANTLRNode normalTerm(AqpANTLRNode node) {
        if ("QNORMAL".equals(node.getTokenLabel())) {
            return node;
        }
        if (node.getChildren() != null) {
            for (var child : node.getChildren()) {
                var normal = normalTerm((AqpANTLRNode) child);
                if (normal != null) {
                    return normal;
                }
            }
        }
        return null;
    }

    private static Query build(FieldQueryNode node, Map<String, String> settings)
            throws QueryNodeException {
        return new AqpAdsabsQueryTreeBuilder().build(processor(settings).process(node));
    }

    private static AqpAdsabsRegexNodeProcessor processor(Map<String, String> settings) {
        var config = new AqpStandardQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, settings);
        var processor = new AqpAdsabsRegexNodeProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static boolean matches(Query query, String field, String value) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField(field, value, analyzer);
            return index.createSearcher().count(query) == 1;
        }
    }
}
