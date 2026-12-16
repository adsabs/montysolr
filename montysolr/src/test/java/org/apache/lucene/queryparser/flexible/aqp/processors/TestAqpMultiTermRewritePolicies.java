package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.standard.nodes.PrefixWildcardQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.RegexpQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.WildcardQueryNode;
import org.apache.lucene.queryparser.flexible.standard.processors.MultiTermRewriteMethodProcessor;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Map;

public class TestAqpMultiTermRewritePolicies extends LuceneTestCase {
    public void testNativeRegexpBuilderUsesTheSuppliedPolicy() throws Exception {
        var node = new RegexpQueryNode("title", "galax.*");
        node.setTag(MultiTermRewriteMethodProcessor.TAG_ID, MultiTermQuery.SCORING_BOOLEAN_REWRITE);

        var query = (MultiTermQuery) new AqpStandardQueryTreeBuilder().build(node);
        assertSame(MultiTermQuery.SCORING_BOOLEAN_REWRITE, query.getRewriteMethod());
    }

    public void testConfiguredPrefixPolicyControlsTheBuiltQuery() throws Exception {
        var node = new PrefixWildcardQueryNode("title", "galax*", 0, 6);
        var processed = processor(Map.of("aqp.qprefix.scoring.title", "boolean")).process(node);

        var query = (MultiTermQuery) new AqpStandardQueryTreeBuilder().build(processed);
        assertSame(MultiTermQuery.SCORING_BOOLEAN_REWRITE, query.getRewriteMethod());
    }

    public void testWildcardRetainsItsInheritedPolicyWhenOnlyAnotherFieldIsConfigured()
            throws Exception {
        var node = new WildcardQueryNode("title", "gal?xy", 0, 6);
        node.setTag(
                MultiTermRewriteMethodProcessor.TAG_ID,
                MultiTermQuery.CONSTANT_SCORE_BOOLEAN_REWRITE);
        var processed =
                processor(Map.of("aqp.qwildcard.scoring.abstract", "boolean")).process(node);

        var query = (MultiTermQuery) new AqpStandardQueryTreeBuilder().build(processed);
        assertSame(MultiTermQuery.CONSTANT_SCORE_BOOLEAN_REWRITE, query.getRewriteMethod());
    }

    private static AqpChangeRewriteMethodProcessor processor(Map<String, String> policies) {
        var config = new AqpStandardQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, policies);
        var processor = new AqpChangeRewriteMethodProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }
}
