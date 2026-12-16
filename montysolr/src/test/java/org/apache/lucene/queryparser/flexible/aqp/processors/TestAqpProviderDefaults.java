package org.apache.lucene.queryparser.flexible.aqp.processors;

import com.google.common.collect.ForwardingMap;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Map;

public class TestAqpProviderDefaults extends LuceneTestCase {
    public void testRegexProviderDefaultsKeepIdentifiersLiteralUntilNamedOptionsOverrideThem()
            throws Exception {
        var config = new AqpStandardQueryConfigHandler();
        var key = AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER;
        config.unset(key);
        var processor = new AqpAdsabsRegexNodeProcessor();
        processor.setQueryConfigHandler(config);
        String pattern = "nebula[12]";
        var previous = AqpQueryNodeProcessorImpl.empty;
        AqpQueryNodeProcessorImpl.empty =
                threadDefaults(previous, Map.of("aqp.regex.disallowed.fields", "identifier"));
        try {
            var builder = new AqpAdsabsQueryTreeBuilder();
            Query literal =
                    builder.build(
                            processor.process(
                                    new FieldQueryNode(
                                            "identifier", pattern, 0, pattern.length())));
            assertTrue(matches(literal, "identifier", pattern));
            assertFalse(matches(literal, "identifier", "nebula2"));

            config.set(key, Map.of());
            Query regex =
                    builder.build(
                            processor.process(
                                    new FieldQueryNode(
                                            "identifier", pattern, 0, pattern.length())));
            assertTrue(matches(regex, "identifier", "nebula2"));
            assertFalse(matches(regex, "identifier", pattern));
        } finally {
            AqpQueryNodeProcessorImpl.empty = previous;
        }
    }

    public void testAnalyzerProviderDefaultsDelegateLongTermsUntilNamedOptionsOverrideThem()
            throws Exception {
        try (var analyzer = new StandardAnalyzer()) {
            var config = new AqpAdsabsQueryConfigHandler();
            var key = AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER;
            config.unset(key);
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                    .setBuilder(
                            "preserve",
                            node ->
                                    new TermQuery(
                                            new Term(
                                                    "title",
                                                    ((AqpFunctionQueryNode) node)
                                                            .getOriginalInput()
                                                            .value)));
            var processor = new AqpAdsabsAnalyzerProcessor();
            processor.setQueryConfigHandler(config);
            var previous = AqpAdsabsAnalyzerProcessor.empty;
            AqpAdsabsAnalyzerProcessor.empty =
                    threadDefaults(
                            previous,
                            Map.of(
                                    "aqp.maxPhraseLength",
                                    "5",
                                    "aqp.longPhraseFunction",
                                    "preserve"));
            try {
                var builder = new AqpAdsabsQueryTreeBuilder();
                Query preserved =
                        builder.build(
                                processor.process(new FieldQueryNode("title", "ORBIT", 0, 5)));
                assertTrue(matches(preserved, "title", "ORBIT"));
                assertFalse(matches(preserved, "title", "orbit"));

                config.set(key, Map.of("aqp.maxPhraseLength", "30"));
                Query analyzed =
                        builder.build(
                                processor.process(new FieldQueryNode("title", "ORBIT", 0, 5)));
                assertTrue(matches(analyzed, "title", "orbit"));
                assertFalse(matches(analyzed, "title", "ORBIT"));
            } finally {
                AqpAdsabsAnalyzerProcessor.empty = previous;
            }
        }
    }

    private static Map<String, String> threadDefaults(
            Map<String, String> previous, Map<String, String> defaults) {
        // The provider setting is shared; parallel query processing on other threads keeps its old
        // defaults.
        Thread owner = Thread.currentThread();
        return new ForwardingMap<>() {
            @Override
            protected Map<String, String> delegate() {
                return Thread.currentThread() == owner ? defaults : previous;
            }
        };
    }

    private static boolean matches(Query query, String field, String text) {
        try (var analyzer = new KeywordAnalyzer()) {
            var index = new MemoryIndex();
            index.addField(field, text, analyzer);
            return index.search(query) > 0f;
        }
    }
}
