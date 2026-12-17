package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.PrefixWildcardQueryNode;
import org.apache.lucene.queryparser.flexible.standard.processors.MultiTermRewriteMethodProcessor;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestLegacyWildcardProcessor extends LuceneTestCase {
    public void testLoneStarUsesAFieldScopedEmptyPrefix() throws Exception {
        Query query = build(new FieldQueryNode("title", "*", 0, 1));

        assertEquals(new PrefixQuery(new Term("title", "")), query);
        assertTrue(matches(query, "title", "orbit"));
        assertFalse(matches(query, "abstract", "orbit"));
    }

    public void testTypedUnfieldedMarkerKeepsLoneStarAsMatchAll() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        var processor = new AqpAdsabsQTRUNCATEDProcessor();
        processor.setQueryConfigHandler(config);
        var ast = (AqpANTLRNode) new ADSSyntaxParser().parse("*", "");
        var wildcard = ast.findChild("QTRUNCATED");
        String unfielded =
                config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.UNFIELDED_SEARCH_FIELD);
        wildcard.getParent().set(List.of(new FieldQueryNode(unfielded, "", -1, -1), wildcard));

        var query = new AqpAdsabsQueryTreeBuilder().build(processor.createQNode(wildcard));
        assertTrue(matches(query, "title", "orbit"));
        assertTrue(matches(query, "abstract", "distant"));
    }

    public void testPreclassifiedPrefixKeepsItsFieldAndExplicitRewritePolicy() throws Exception {
        var prefix = new PrefixWildcardQueryNode("title", "or*", 0, 3);
        prefix.setTag(
                MultiTermRewriteMethodProcessor.TAG_ID, MultiTermQuery.SCORING_BOOLEAN_REWRITE);
        Query query = build(prefix);

        assertEquals(
                new PrefixQuery(new Term("title", "or"), MultiTermQuery.SCORING_BOOLEAN_REWRITE),
                query);
        assertTrue(matches(query, "title", "orbit"));
        assertFalse(matches(query, "title", "meteor"));
    }

    public void testGeneralWildcardStillCarriesItsOneCharacterConstraint() throws Exception {
        Query query = build(new FieldQueryNode("title", "or?it", 0, 5));

        assertTrue(matches(query, "title", "orbit"));
        assertFalse(matches(query, "title", "orxxit"));
    }

    public void testSingleLiteralCharacterIsNotPromotedToAFieldWildcard() throws Exception {
        Query query = build(new FieldQueryNode("title", "x", 0, 1));

        assertTrue(matches(query, "title", "x"));
        assertFalse(matches(query, "title", "other"));
    }

    public void testCompoundQueryStillAppliesItsProhibitedLiteral() throws Exception {
        var forbidden =
                new ModifierQueryNode(
                        new FieldQueryNode("title", "spiral", 4, 10),
                        ModifierQueryNode.Modifier.MOD_NOT);
        Query query =
                build(
                        new BooleanQueryNode(
                                List.of(new FieldQueryNode("title", "or*", 0, 3), forbidden)));

        assertTrue(matches(query, "title", "orbit"));
        assertFalse(matches(query, "title", "orbit spiral"));
        assertFalse(matches(query, "title", "astronomy"));
    }

    private static Query build(QueryNode source) throws Exception {
        var processor = new AqpWildcardQueryNodeProcessor();
        processor.setQueryConfigHandler(new StandardQueryConfigHandler());
        return new AqpAdsabsQueryTreeBuilder().build(processor.process(source));
    }

    private static boolean matches(Query query, String field, String term) {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField(field, term, analyzer);
            return index.search(query) > 0f;
        }
    }
}
