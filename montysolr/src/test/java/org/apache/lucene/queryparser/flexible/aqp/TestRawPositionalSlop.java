package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestRawPositionalSlop extends LuceneTestCase {
    public void testSlopIsAppliedToAnExactRawNearPath() throws Exception {
        Query query = build(new SlopQueryNode(rawNear("red", "planet", 0), 1));
        assertTrue(matches(query, "red dwarf planet"));
        assertFalse(matches(query, "red distant dwarf planet"));
        assertFalse(matches(query, "planet red"));
    }

    public void testOuterSlopDoesNotOverwriteExistingProximity() throws Exception {
        Query query = build(new SlopQueryNode(rawNear("red", "planet", 1), 2));
        assertTrue(matches(query, "red dwarf planet"));
        assertFalse(matches(query, "red distant dwarf planet"));
    }

    public void testMixedAlternativesKeepPhraseHolesWhileTakingTheExternalSlop() throws Exception {
        var near = rawNear("red", "planet", 0);
        // A positioned branch with two holes must not become adjacent when the enclosing phrase
        // gets slop.
        var indexedPhrase = new TokenizedPhraseQueryNode();
        indexedPhrase.add(List.of(term("stellar", 0), term("flare", 3)));
        Query query = build(new SlopQueryNode(new AqpOrQueryNode(List.of(near, indexedPhrase)), 1));

        assertTrue(matches(query, "red dwarf planet"));
        assertFalse(matches(query, "red distant dwarf planet"));
        assertTrue(matches(query, "stellar x flare"));
        assertTrue(matches(query, "stellar x y flare"));
        assertTrue(matches(query, "stellar x y z flare"));
        assertFalse(matches(query, "stellar flare"));
        assertFalse(matches(query, "stellar x y z w flare"));
    }

    private static Query build(QueryNode node) throws Exception {
        return new AqpAdsabsQueryTreeBuilder().build(new AqpPostAnalysisProcessor().process(node));
    }

    private static AqpNearQueryNode rawNear(String first, String second, int slop) {
        var near = new AqpNearQueryNode(List.of(term(first, 0), term(second, 1)), slop);
        near.setInOrder(true);
        near.setTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH, true);
        return near;
    }

    private static FieldQueryNode term(String text, int position) {
        var term = new FieldQueryNode("title", text, -1, -1);
        term.setPositionIncrement(position);
        return term;
    }

    private static boolean matches(Query query, String title) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", title, analyzer);
            return index.search(query) > 0;
        }
    }
}
