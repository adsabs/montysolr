package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Map;

public class TestOpaqueMultiPhraseRewrite extends LuceneTestCase {
    public void testSynonymSelectionLeavesPrebuiltPhraseAlternativesAndPositionsIntact()
            throws Exception {
        var config = new AqpStandardQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of("aqp.multiphrase.keep_one", "SYNONYM"));
        var processor = new AqpChangeRewriteMethodProcessor();
        processor.setQueryConfigHandler(config);
        var builder = new AqpAdsabsQueryTreeBuilder();
        builder.setBuilder(PrebuiltPhrase.class, node -> ((PrebuiltPhrase) node).compiled);
        var phrase =
                new MultiPhraseQuery.Builder()
                        .add(new Term[] {new Term("title", "dark"), new Term("title", "hidden")})
                        .add(new Term("title", "matter"))
                        .build();
        var query = builder.build(processor.process(new PrebuiltPhrase(phrase)));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", "hidden matter", analyzer);
            assertEquals(1, index.createSearcher().count(query));

            index.reset();
            index.addField("title", "dark vacuum matter", analyzer);
            assertEquals(0, index.createSearcher().count(query));
        }
    }

    private static final class PrebuiltPhrase extends MultiPhraseQueryNode {
        private final MultiPhraseQuery compiled;

        private PrebuiltPhrase(MultiPhraseQuery compiled) {
            this.compiled = compiled;
            setLeaf(true);
        }
    }
}
