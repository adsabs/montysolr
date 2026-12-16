package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpExtendedLuceneQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestUnfactoredRawSlop extends LuceneTestCase {
    public void testOuterSlopAppliesToAnUnfactoredRawNearBranch() throws Exception {
        var processor = new NearBranchProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());
        var query =
                new AqpExtendedLuceneQueryTreeBuilder()
                        .build(processor.process(new SlopQueryNode(processor.buildBranch(), 1)));

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, "red giant", analyzer));
            assertTrue(matches(query, "red x giant", analyzer));
            assertFalse(matches(query, "red x y giant", analyzer));
        }
    }

    private static boolean matches(Query query, String text, WhitespaceAnalyzer analyzer) {
        var index = new MemoryIndex();
        index.addField("title", text, analyzer);
        return index.search(query) > 0;
    }

    private static final class NearBranchProcessor extends AqpPostAnalysisProcessor {
        private QueryNode buildBranch() {
            var red = new FieldQueryNode("title", "red", 0, 3);
            red.setTag(RAW_POSITIONAL_PATH, true);
            var giant = new FieldQueryNode("title", "giant", 4, 9);
            return buildNewQueryNode(
                    List.of(List.of(List.of(red), List.of(giant))),
                    new QueryBuilder() {
                        @Override
                        public QueryNode buildQuery(List<QueryNode> clauses) {
                            var near = new AqpNearQueryNode(clauses, 0);
                            near.setInOrder(true);
                            return near;
                        }
                    });
        }
    }
}
