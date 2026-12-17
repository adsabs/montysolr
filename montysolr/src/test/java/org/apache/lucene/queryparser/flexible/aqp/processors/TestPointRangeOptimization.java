package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.DoublePoint;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.FloatPoint;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.builders.DummyQueryNodeBuilder;
import org.apache.lucene.queryparser.flexible.standard.config.PointsConfig;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.PointQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.TermRangeQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.text.NumberFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class TestPointRangeOptimization extends LuceneTestCase {
    public void testOpenIntegerLowerBoundKeepsTheMinimumIndexedValue() throws Exception {
        assertMatches(pointRange("integer", Integer.class, "", "0"), "minimum", "middle");
    }

    public void testOpenLongUpperBoundIncludesValuesAboveTheIntegerRange() throws Exception {
        assertMatches(pointRange("long", Long.class, "4000000000", ""), "middle", "maximum");
    }

    public void testOpenFloatLowerBoundIncludesNegativeInfinity() throws Exception {
        assertMatches(pointRange("float", Float.class, "", "0.5"), "minimum", "middle");
    }

    public void testOpenDoubleUpperBoundIncludesPositiveInfinity() throws Exception {
        assertMatches(pointRange("double", Double.class, "0", ""), "middle", "maximum");
    }

    private static Query pointRange(
            String field, Class<? extends Number> type, String lower, String upper)
            throws QueryNodeException {
        var config = new StandardQueryConfigHandler();
        config.set(
                StandardQueryConfigHandler.ConfigurationKeys.POINTS_CONFIG_MAP,
                Map.of(field, new PointsConfig(NumberFormat.getNumberInstance(Locale.ROOT), type)));
        var processor = new AqpPointRangeQueryNodeProcessor();
        processor.setQueryConfigHandler(config);
        var duplicate =
                new AqpOrQueryNode(List.of(range(field, lower, upper), range(field, lower, upper)));
        var points = processor.process(duplicate);
        var afterDeduplication = new AqpOptimizationProcessor().process(points);
        assertEquals(1, afterDeduplication.getChildren().size());
        var builder = new AqpStandardQueryTreeBuilder();
        // Range bounds supply values to the range builder; they are not standalone queries.
        builder.setBuilder(PointQueryNode.class, new DummyQueryNodeBuilder());
        return builder.build(afterDeduplication.getChildren().getFirst());
    }

    private static TermRangeQueryNode range(String field, String lower, String upper)
            throws QueryNodeException {
        return new TermRangeQueryNode(
                new FieldQueryNode(field, lower, 0, lower.length()),
                new FieldQueryNode(field, upper, 1, 1 + upper.length()),
                true,
                true);
    }

    private void assertMatches(Query query, String... expected) throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            writer.addDocument(doc("minimum", Integer.MIN_VALUE, 0, Float.NEGATIVE_INFINITY, -1));
            writer.addDocument(doc("middle", 0, 4_000_000_000L, 0.25f, 0));
            writer.addDocument(doc("maximum", 1, Long.MAX_VALUE, 0.75f, Double.POSITIVE_INFINITY));
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var ids = new HashSet<String>();
                for (var hit : searcher.search(query, 3).scoreDocs) {
                    ids.add(searcher.storedFields().document(hit.doc).get("id"));
                }
                assertEquals(Set.of(expected), ids);
            }
        }
    }

    private static Document doc(String id, int integer, long lng, float single, double dbl) {
        var document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(new IntPoint("integer", integer));
        document.add(new LongPoint("long", lng));
        document.add(new FloatPoint("float", single));
        document.add(new DoublePoint("double", dbl));
        return document;
    }
}
