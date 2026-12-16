package org.apache.solr.analysis.author;

import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAuthorPreProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.BoostQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;
import java.util.Map;

public class TestAuthorRewriteBoundaries extends LuceneTestCase {
    public void testBareSurnameAndGivenNameBecomeOneIndexedAuthorTerm() throws Exception {
        Query query = joined(author("Smith", 0), author("Alice", 7));
        try (var analyzer = new KeywordAnalyzer()) {
            assertTrue(score(query, "Smith, Alice", analyzer) > 0f);
            assertEquals(0f, score(query, "Smith, Alicia", analyzer), 0f);
            assertEquals(0f, score(query, "Alice, Smith", analyzer), 0f);
            assertEquals(0f, score(query, "Smith", analyzer), 0f);
        }
    }

    public void testUnaryGroupsDoNotHideMatchingAuthorBoostsDuringTheJoin() throws Exception {
        var left = new GroupQueryNode(new BoostQueryNode(author("Smith", 0), 3f));
        var right = new GroupQueryNode(new BoostQueryNode(author("Alice", 7), 3f));
        Query query = joined(left, right);
        try (var analyzer = new KeywordAnalyzer()) {
            float ordinary =
                    score(
                            new TermQuery(new Term("author", "Smith, Alice")),
                            "Smith, Alice",
                            analyzer);
            assertTrue(ordinary > 0f);
            assertEquals(3f * ordinary, score(query, "Smith, Alice", analyzer), 0.00001f);
            assertEquals(0f, score(query, "Smith", analyzer), 0f);
            assertEquals(0f, score(query, "Alice", analyzer), 0f);
        }
    }

    public void testUnaryGroupsDoNotHideConflictingAuthorBoostsDuringTheJoin() throws Exception {
        var left = new GroupQueryNode(new BoostQueryNode(author("Smith", 0), 3f));
        var right = new GroupQueryNode(new BoostQueryNode(author("Alice", 7), 5f));
        var clauses = process(left, right).getChild().getChildren();
        assertEquals(3, clauses.size());
        var surname = (BoostQueryNode) ((GroupQueryNode) clauses.getFirst()).getChild();
        var givenName = (BoostQueryNode) ((GroupQueryNode) clauses.getLast()).getChild();
        assertEquals("Smith", ((FieldQueryNode) surname.getChild()).getTextAsString());
        assertEquals("Alice", ((FieldQueryNode) givenName.getChild()).getTextAsString());
        assertEquals(3f, surname.getValue(), 0f);
        assertEquals(5f, givenName.getValue(), 0f);
    }

    private static Query joined(QueryNode left, QueryNode right) throws Exception {
        return new AqpAdsabsQueryTreeBuilder().build(process(left, right));
    }

    private static GroupQueryNode process(QueryNode left, QueryNode right) throws Exception {
        var tree = (AqpANTLRNode) new ADSSyntaxParser().parse("Smith, Alice", "");
        QueryNode comma = tree.findChild("QDELIMITER");
        assertNotNull(comma);
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.AUTHOR_FIELDS,
                Map.of("author", new int[0]));
        var processor = new AqpAdsabsAuthorPreProcessor();
        processor.setQueryConfigHandler(config);
        var booleanGroup = new GroupQueryNode(new BooleanQueryNode(List.of(left, comma, right)));
        return (GroupQueryNode) processor.process(booleanGroup);
    }

    private static FieldQueryNode author(String text, int start) {
        return new FieldQueryNode("author", text, start, start + text.length());
    }

    private static float score(Query query, String value, KeywordAnalyzer analyzer) {
        var index = new MemoryIndex();
        index.addField("author", value, analyzer);
        return index.search(query);
    }
}
