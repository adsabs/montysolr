package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;
import java.util.Map;

public class TestAuthorExpansionWithCustomAnalyzer extends LuceneTestCase {
    public void testAnalyzerWithoutATrailingCommaStillExpandsASurnameToItsGivenNames()
            throws Exception {
        try (var analyzer = new KeywordAnalyzer()) {
            var config = new AqpAdsabsQueryConfigHandler();
            config.set(
                    AqpAdsabsQueryConfigHandler.ConfigurationKeys.AUTHOR_FIELDS,
                    Map.of("author", new int[0]));
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            var processor = new AqpAdsabsExpandAuthorSearchProcessor();
            processor.authorNameAnalyzer.close();
            processor.authorNameAnalyzer = analyzer;
            processor.setQueryConfigHandler(config);

            var analyzed =
                    new BooleanQueryNode(List.of(new FieldQueryNode("author", "vega", 0, 4)));
            analyzed.setTag(AqpAdsabsAnalyzerProcessor.ORIGINAL_VALUE, "vega");
            var query = new AqpAdsabsQueryTreeBuilder().build(processor.process(analyzed));

            var indexedName = new MemoryIndex();
            indexedName.addField("author", "vega, celia", analyzer);
            var unrelatedName = new MemoryIndex();
            unrelatedName.addField("author", "orten, celia", analyzer);
            assertEquals(1, indexedName.createSearcher().count(query));
            assertEquals(0, unrelatedName.createSearcher().count(query));
        }
    }
}
