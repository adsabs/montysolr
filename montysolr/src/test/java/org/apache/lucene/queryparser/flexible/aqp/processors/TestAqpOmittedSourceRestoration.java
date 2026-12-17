package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.tests.util.LuceneTestCase;

public class TestAqpOmittedSourceRestoration extends LuceneTestCase {
    public void testNonFieldChildrenDoNotHideOmittedSourceWords() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var processor = new AqpAnalyzerQueryNodeProcessor();
            var config = new StandardQueryConfigHandler();
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            processor.setQueryConfigHandler(config);
            var first = processor.process(new FieldQueryNode("title", "alpha", 13, 18));
            var extension = new GroupQueryNode(new FieldQueryNode("title", "alternate", 13, 18));
            var phrase = new TokenizedPhraseQueryNode();
            phrase.add(extension);
            phrase.add(first);

            var source = new QuotedFieldQueryNode("title", "alpha beta", 13, 23);
            processor.appendOmittedSourceNodes(phrase, source, "title", "alpha beta", 13);

            var children = phrase.getChildren();
            assertSame(extension, children.getFirst());
            assertSame(first, children.get(1));
            var restored = (FieldQueryNode) children.get(2);
            assertEquals("beta", restored.getTextAsString());
            assertEquals(19, restored.getBegin());
            assertEquals(23, restored.getEnd());
            assertEquals(1, restored.getPositionIncrement());
            assertEquals(
                    Boolean.TRUE,
                    restored.getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN));
        }
    }
}
