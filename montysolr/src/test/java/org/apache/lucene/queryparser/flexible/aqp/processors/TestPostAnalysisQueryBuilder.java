package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.MatchAllDocsQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

public class TestPostAnalysisQueryBuilder extends LuceneTestCase {
    public void testPathDeduplicationKeepsDistinctPositionsInsideABuiltPhrase() throws Exception {
        var query = deduplicatedAlternatives(phrase(1), phrase(2));
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", "weak lensing", analyzer);
            assertEquals(1, index.createSearcher().count(query));

            index.reset();
            index.addField("title", "weak gravitational lensing", analyzer);
            assertEquals(1, index.createSearcher().count(query));
        }
    }

    public void testPathDeduplicationDoesNotDropAMatchAllAlternativeAfterMatchNone()
            throws Exception {
        var query =
                deduplicatedAlternatives(new MatchNoDocsQueryNode(), new MatchAllDocsQueryNode());
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", "orbit", analyzer);
            assertEquals(1, index.createSearcher().count(query));
        }
    }

    private static Query deduplicatedAlternatives(QueryNode first, QueryNode second)
            throws Exception {
        var processor = new AqpPostAnalysisProcessor();
        var builder = new AqpAdsabsQueryTreeBuilder();
        var paths = new LinkedHashMap<String, QueryNode>();
        for (var alternative : List.of(first, second)) {
            paths.putIfAbsent(processor.pathSignature(List.of(List.of(alternative))), alternative);
        }
        var clauses = new BooleanQuery.Builder();
        for (var alternative : paths.values()) {
            clauses.add(builder.build(alternative), BooleanClause.Occur.SHOULD);
        }
        return clauses.build();
    }

    private static GroupQueryNode phrase(int secondPosition) {
        var phrase = new MultiPhraseQueryNode();
        var start = new FieldQueryNode("title", "weak", 0, 4);
        start.setPositionIncrement(0);
        var end = new FieldQueryNode("title", "lensing", 5, 12);
        end.setPositionIncrement(secondPosition);
        phrase.add(List.of(start, end));
        return new GroupQueryNode(phrase);
    }

    public void testDefaultPathBuilderRequiresEveryPosition() throws Exception {
        var builder = new AqpPostAnalysisProcessor().new QueryBuilder();
        var path =
                builder.buildQuery(
                        new ArrayList<>(
                                List.of(
                                        new FieldQueryNode("title", "weak", 0, 4),
                                        new FieldQueryNode("title", "lensing", 5, 12))));
        var query = new AqpAdsabsQueryTreeBuilder().build(path);

        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", "weak lensing", analyzer);
            assertEquals(1, index.createSearcher().count(query));

            index.reset();
            index.addField("title", "weak", analyzer);
            assertEquals(0, index.createSearcher().count(query));
        }
    }
}
