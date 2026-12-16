package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessor;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestStandaloneTrailingModifiers extends LuceneTestCase {
    public void testBoostAdapterWithAnOperandButNoSuffixKeepsTheUnboostedScore() throws Exception {
        assertUnmodifiedOperand("orbit^4", "BOOST", new AqpBOOSTProcessor());
    }

    public void testFuzzyAdapterWithAnOperandButNoSuffixDoesNotWidenMatches() throws Exception {
        assertUnmodifiedOperand("orbit~1", "FUZZY", new AqpFUZZYProcessor());
    }

    private static void assertUnmodifiedOperand(
            String syntax, String label, QueryNodeProcessor processor) throws Exception {
        var parsed = (AqpANTLRNode) new ADSSyntaxParser().parse(syntax, "title");
        var wrapper = parsed.findChild(label);
        // A plugin dropped its suffix but retained the grammar's grouping wrapper.
        wrapper.set(List.of(new FieldQueryNode("title", "orbit", 0, 5)));
        var query = new AqpAdsabsQueryTreeBuilder().build(processor.process(wrapper));
        var expected = new TermQuery(new Term("title", "orbit"));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var exact = new MemoryIndex();
            exact.addField("title", "orbit", analyzer);
            float score = exact.search(expected);
            assertTrue(score > 0f);
            assertEquals(score, exact.search(query), 0f);
            var near = new MemoryIndex();
            near.addField("title", "obit", analyzer);
            assertEquals(0f, near.search(query), 0f);
        }
    }
}
