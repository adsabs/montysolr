package org.apache.lucene.queryparser.flexible.aqp.builders;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestAqpNearSpanConversion extends LuceneTestCase {
    public void testEmptyOperandListMatchesNothing() throws Exception {
        var node = new AqpNearQueryNode(List.of(), 3);
        var query = new AqpNearQueryNodeBuilder().buildSpanNear(List.of(), node);
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", "alpha beta", analyzer);
            assertEquals(0f, index.search(query), 0f);
        }
    }

    public void testOneBuiltOperandRetainsItsQueryWithoutANearWrapper() throws Exception {
        var node = new AqpNearQueryNode(List.of(), 3);
        var term = new TermQuery(new Term("title", "alpha"));
        assertSame(term, new AqpNearQueryNodeBuilder().buildSpanNear(List.of(term), node));
    }

    public void testIncompleteExtensionNodeProducesAQueryConversionError() {
        var node = new IncompleteNearNode();
        var error =
                expectThrows(
                        QueryNodeException.class, () -> new AqpNearQueryNodeBuilder().build(node));
        assertTrue(
                error.getMessage(),
                error.getMessage().contains("extension NEAR with missing operands"));
    }

    private static final class IncompleteNearNode extends AqpNearQueryNode {
        private IncompleteNearNode() {
            super(List.of(), 3);
            setLeaf(true);
        }

        @Override
        public String toString() {
            return "extension NEAR with missing operands";
        }
    }
}
