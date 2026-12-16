package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestPostAnalysisGroupOperators extends LuceneTestCase {
    public void testDefaultAnalyzedGroupRequiresBothTerms() throws Exception {
        var query = analyzedGroup(new AqpPostAnalysisProcessor());
        assertTrue(matches(query, "weak lensing"));
        assertFalse(matches(query, "weak"));
    }

    public void testSpanGroupSearchUsesTheConfiguredProximity() throws Exception {
        var query = analyzedGroup(new AqpPostAnalysisProcessor("span"));
        assertTrue(matches(query, "weak gravitational lensing"));
        assertFalse(matches(query, "weak gravitational optical lensing"));
    }

    public void testNotGroupRequiresTheFirstTermAndExcludesTheSecond() throws Exception {
        var query = analyzedGroup(new AqpPostAnalysisProcessor("not"));
        assertTrue(matches(query, "weak"));
        assertFalse(matches(query, "weak lensing"));
        assertFalse(matches(query, "lensing"));
    }

    public void testOrGroupMatchesEitherTermWithoutRequiringBoth() throws Exception {
        var query = analyzedGroup(new AqpPostAnalysisProcessor("or"));
        assertTrue(matches(query, "weak"));
        assertTrue(matches(query, "lensing"));
        assertFalse(matches(query, "orbit"));
    }

    private static Query analyzedGroup(AqpPostAnalysisProcessor processor) throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.DEFAULT_PROXIMITY, 1);
        processor.setQueryConfigHandler(config);
        var group =
                new GroupQueryNode(
                        new BooleanQueryNode(
                                List.of(
                                        new FieldQueryNode("title", "weak", 0, 4),
                                        new FieldQueryNode("title", "lensing", 5, 12))));
        group.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        return new AqpAdsabsQueryTreeBuilder().build(processor.process(group));
    }

    private static boolean matches(Query query, String text) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", text, analyzer);
            return index.createSearcher().count(query) == 1;
        }
    }
}
