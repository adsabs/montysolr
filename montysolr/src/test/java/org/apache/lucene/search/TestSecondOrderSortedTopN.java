package org.apache.lucene.search;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.search.SecondOrderCollector.FinalValueType;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class TestSecondOrderSortedTopN extends LuceneTestCase {
    public void testFieldSortedTopNRetainsSeedScoresAcrossLeafBoundaries() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            add(writer, "early-low-rank", "seed", 2, 3);
            add(writer, "early-high-score", "seed", 20, 20);
            writer.commit();
            add(writer, "middle-first", "seed", 1, 7);
            add(writer, "middle-third", "seed", 3, 19);
            writer.commit();
            add(writer, "late-fourth", "seed", 4, 11);
            add(writer, "late-not-a-seed", "other", 0, 15);
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                Query seed =
                        FunctionScoreQuery.boostByValue(
                                new TermQuery(new Term("body", "seed")),
                                DoubleValuesSource.fromIntField("weight"));
                var baseline = scores(searcher, seed);
                var picked =
                        new SecondOrderQuery(
                                seed,
                                new SecondOrderCollectorTopN(
                                        "rank ascending",
                                        3,
                                        new Sort(new SortField("rank", SortField.Type.INT))));
                var actual = scores(searcher, picked);

                assertEquals(
                        Set.of("middle-first", "early-low-rank", "middle-third"), actual.keySet());
                actual.forEach(
                        (id, score) -> {
                            assertTrue(
                                    "expected positive seed score for " + id, baseline.get(id) > 0);
                            assertEquals(id, baseline.get(id), score, 0.00001f);
                        });
                var rankedHits = searcher.search(picked, 10).scoreDocs;
                assertEquals(3, rankedHits.length);
                assertEquals(
                        "middle-third",
                        searcher.storedFields().document(rankedHits[0].doc).get("id"));
                assertEquals(
                        "middle-first",
                        searcher.storedFields().document(rankedHits[1].doc).get("id"));
                assertEquals(
                        "early-low-rank",
                        searcher.storedFields().document(rankedHits[2].doc).get("id"));
                for (var hit : rankedHits) {
                    String id = searcher.storedFields().document(hit.doc).get("id");
                    var explanation = searcher.explain(picked, hit.doc);
                    assertTrue(id, explanation.isMatch());
                    assertEquals(id, actual.get(id), explanation.getValue().floatValue(), 0.00001f);
                }
            }
        }
    }

    public void testFieldSortedTopNRescoresASelectedDocumentInTheFirstLeaf() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            add(writer, "selected", "seed", 1, 7);
            add(writer, "not-a-seed", "other", 0, 100);
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                Query seed =
                        FunctionScoreQuery.boostByValue(
                                new ConstantScoreQuery(new TermQuery(new Term("body", "seed"))),
                                DoubleValuesSource.fromIntField("weight"));
                var query =
                        new SecondOrderQuery(
                                seed,
                                new SecondOrderCollectorTopN(
                                        "rank ascending",
                                        1,
                                        new Sort(new SortField("rank", SortField.Type.INT))));

                assertEquals(Map.of("selected", 7f), scores(searcher, query));
            }
        }
    }

    public void testFieldSortedTopNRescoringLoadsScoreValuesOncePerSelectedLeaf() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            add(writer, "a", "seed", 4, 3);
            add(writer, "b", "seed", 2, 7);
            add(writer, "outside-top-n", "seed", 5, 90);
            writer.commit();
            add(writer, "c", "seed", 1, 2);
            add(writer, "d", "seed", 3, 6);
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                var source = new CountingFieldScores();
                Query seed =
                        FunctionScoreQuery.boostByValue(
                                new ConstantScoreQuery(new TermQuery(new Term("body", "seed"))),
                                source);
                var query =
                        new SecondOrderQuery(
                                seed,
                                new SecondOrderCollectorTopN(
                                        "rank ascending",
                                        4,
                                        new Sort(new SortField("rank", SortField.Type.INT))));

                assertEquals(
                        Map.of("a", 3f, "b", 7f, "c", 2f, "d", 6f),
                        scores(new IndexSearcher(reader), query));
                assertTrue(
                        "loading scores must scale with selected leaves, not selected documents: "
                                + source.loads,
                        source.loads <= reader.leaves().size());
            }
        }
    }

    public void testEmptyTopNReadDoesNotMaterializeResultsBeforeCollection() throws Exception {
        var collector = new SecondOrderCollectorTopN(1);
        assertNull(collector.getSubReaderResults(0, 1));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "selected", "seed", 1, 7);
            try (var reader = DirectoryReader.open(writer)) {
                new IndexSearcher(reader).search(new MatchAllDocsQuery(), collector);
                var hits = collector.getSubReaderResults(0, reader.maxDoc());
                assertEquals(1, hits.size());
                assertEquals(0, hits.getFirst().doc);
                assertEquals(1f, hits.getFirst().score, 0f);
            }
        }
    }

    public void testFieldSortedTopNReturnsNoMatchesWhenTheSeedIsEmpty() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "indexed", "other", 0, 2);
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var query =
                        new SecondOrderQuery(
                                new TermQuery(new Term("body", "missing")),
                                new SecondOrderCollectorTopN(
                                        "rank ascending",
                                        3,
                                        new Sort(new SortField("rank", SortField.Type.INT))));
                assertEquals(0, searcher.count(query));
                assertFalse(searcher.explain(query, 0).isMatch());
            }
        }
    }

    public void testNestedTopNUsesTheAggregationPolicyBeforeSelectingItsWinner() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "earlier-low-score", "seed", 0, 1);
            add(writer, "later-high-score", "seed", 1, 5);
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                Query seed =
                        FunctionScoreQuery.boostByValue(
                                new TermQuery(new Term("body", "seed")),
                                DoubleValuesSource.fromIntField("weight"));
                assertEquals(
                        Set.of("later-high-score"), scores(searcher, nestedTopN(seed)).keySet());

                var aggregated = nestedTopN(seed);
                aggregated.setFinalValueType(FinalValueType.ABS_COUNT);
                assertEquals(Map.of("earlier-low-score", 1f), scores(searcher, aggregated));
            }
        }
    }

    public void testSortedTopNExplainsItsRankOrderWithoutChangingVisitedSeedTerms() {
        var term = new Term("body", "seed");
        var query =
                new SecondOrderQuery(
                        new TermQuery(term),
                        new SecondOrderCollectorTopN(
                                "ascending rank with weight tiebreak",
                                2,
                                new Sort(
                                        new SortField("rank", SortField.Type.INT),
                                        SortField.FIELD_SCORE)));
        var visited = new java.util.HashSet<Term>();
        query.visit(QueryVisitor.termCollector(visited));
        assertEquals(Set.of(term), visited);
        assertTrue(
                query.toString(), query.toString().contains("ascending rank with weight tiebreak"));
    }

    public void testSecondOrderQueryRejectsAnAbsentCollectorAtConstruction() {
        var error =
                expectThrows(
                        IllegalStateException.class,
                        () -> new SecondOrderQuery(new MatchAllDocsQuery(), null));
        assertEquals("Collector must not be null", error.getMessage());
    }

    private static final class CountingFieldScores extends DoubleValuesSource {
        private final DoubleValuesSource field = DoubleValuesSource.fromIntField("weight");
        private int loads;

        @Override
        public DoubleValues getValues(LeafReaderContext context, DoubleValues scores)
                throws IOException {
            loads++;
            return field.getValues(context, scores);
        }

        @Override
        public boolean needsScores() {
            return field.needsScores();
        }

        @Override
        public boolean isCacheable(LeafReaderContext context) {
            return field.isCacheable(context);
        }

        @Override
        public DoubleValuesSource rewrite(IndexSearcher searcher) {
            return this;
        }

        @Override
        public String toString() {
            return field.toString();
        }

        @Override
        public boolean equals(Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }
    }

    private static SecondOrderQuery nestedTopN(Query seed) {
        return new SecondOrderQuery(
                new SecondOrderQuery(seed, new SecondOrderCollectorTopN(2)),
                new SecondOrderCollectorTopN(1));
    }

    private static void add(IndexWriter writer, String id, String body, int rank, int weight)
            throws IOException {
        var document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(new StringField("body", body, Field.Store.NO));
        document.add(new NumericDocValuesField("rank", rank));
        document.add(new NumericDocValuesField("weight", weight));
        writer.addDocument(document);
    }

    private static Map<String, Float> scores(IndexSearcher searcher, Query query)
            throws IOException {
        var scores = new HashMap<String, Float>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            scores.put(searcher.storedFields().document(hit.doc).get("id"), hit.score);
        }
        return scores;
    }
}
