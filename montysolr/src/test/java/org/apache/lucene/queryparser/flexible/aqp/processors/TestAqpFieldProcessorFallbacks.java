package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsSynonymQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNonAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.HashMap;

public class TestAqpFieldProcessorFallbacks extends LuceneTestCase {
    public void testFieldMapperWithoutConfigurationKeepsTheSearchField() throws Exception {
        var mapping = new AqpFieldMapperProcessor();
        var config = new AqpStandardQueryConfigHandler();
        config.unset(AqpStandardQueryConfigHandler.ConfigurationKeys.FIELD_MAPPER);
        mapping.setQueryConfigHandler(config);
        var node = new FieldQueryNode("identifier", "record-one", 0, 10);
        var query = new AqpAdsabsQueryTreeBuilder().build(mapping.process(node));
        assertEquals(new TermQuery(new Term("identifier", "record-one")), query);
    }

    public void testFieldMapperRejectsAnAliasWithoutATargetField() {
        var fields = new HashMap<String, String>();
        fields.put("legacy", null);
        var config = new AqpStandardQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.FIELD_MAPPER, fields);
        var mapping = new AqpFieldMapperProcessor();
        mapping.setQueryConfigHandler(config);

        var error =
                expectThrows(
                        QueryNodeException.class,
                        () -> mapping.process(new FieldQueryNode("legacy", "record-one", 0, 10)));
        assertEquals(
                "The configuration error, field legacy is translated to: null",
                error.getMessageObject().getArguments()[0]);
    }

    public void testDisablingSynonymsKeepsAnAlreadyProtectedTermSearchable() throws Exception {
        String literal = "Catalog:Entry-001";
        var protectedTerm =
                new AqpNonAnalyzedQueryNode(
                        new FieldQueryNode("identifier", literal, 0, literal.length()));
        var exact = new AqpAdsabsSynonymQueryNode(protectedTerm, false);
        var processed = new AqpAdsabsSynonymNodeProcessor().process(exact);

        assertEquals(
                new TermQuery(new Term("identifier", literal)),
                new AqpAdsabsQueryTreeBuilder().build(processed));
    }

    public void testMissingBibcodeTextDoesNotBecomeAnIdentifier() throws Exception {
        var placeholder = new FieldQueryNode("bibcode", null, 4, 4);
        var result = (FieldQueryNode) new AqpBibcodeProcessor().process(placeholder);
        assertEquals(FieldQueryNode.class, result.getClass());
        assertEquals("bibcode", result.getFieldAsString());
        assertNull(result.getTextAsString());
    }
}
