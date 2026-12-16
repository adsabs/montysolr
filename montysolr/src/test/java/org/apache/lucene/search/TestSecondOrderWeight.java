package org.apache.lucene.search;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.ReaderUtil;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.store.Directory;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.junit.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class TestSecondOrderWeight extends LuceneTestCase {

    @Test
    public void testLegacyTermExtractionReachesTheSeedThroughNestedQueries() {
        var required = new Term("body", "seed");
        var optional = new Term("title", "candidate");
        var seed =
                new BooleanQuery.Builder()
                        .add(new TermQuery(required), BooleanClause.Occur.MUST)
                        .add(new TermQuery(optional), BooleanClause.Occur.SHOULD)
                        .build();
        var extension =
                new SecondOrderQuery(seed, new EmitDocCollector(0, 1f)) {
                    @Override
                    public void extractTerms(Set<Term> terms) {
                        getQuery().visit(QueryVisitor.termCollector(terms));
                    }
                };
        var inner = new SecondOrderQuery(extension, new EmitDocCollector(0, 1f));
        var outer = new SecondOrderQuery(inner, new EmitDocCollector(0, 1f));
        var alreadyCollected = new Term("body", "prior");
        Set<Term> terms = new HashSet<>(Set.of(alreadyCollected));

        outer.extractTerms(terms);

        assertEquals(Set.of(alreadyCollected, required, optional), terms);
    }

    @Test
    public void testCollectorResultsAreNotRestrictedToInnerQueryMatches() throws Exception {
        try (Directory directory = newDirectory();
             Analyzer analyzer = new WhitespaceAnalyzer();
             IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "seed-one", "seed first");
            addDocument(writer, "seed-only", "seed second");
            addDocument(writer, "external", "not-seed");

            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                IndexSearcher searcher = newSearcher(reader);
                int externalDoc = findDoc(searcher, "external");
                int seedOnlyDoc = findDoc(searcher, "seed-only");
                SecondOrderQuery query = new SecondOrderQuery(
                        new TermQuery(new Term("body", "seed")),
                        new EmitDocCollector(externalDoc, 4.25f));

                assertFalse(searcher.explain(query.getQuery(), externalDoc).isMatch());

                TopDocs results = searcher.search(query, reader.maxDoc());
                assertEquals(1, results.scoreDocs.length);
                assertEquals(externalDoc, results.scoreDocs[0].doc);
                assertEquals(4.25f, results.scoreDocs[0].score, 0.0f);

                Explanation externalExplanation = searcher.explain(query, externalDoc);
                assertTrue("collector result must explain as a match", externalExplanation.isMatch());
                assertEquals(4.25f, externalExplanation.getValue().floatValue(), 0.0f);

                Explanation seedExplanation = searcher.explain(query, seedOnlyDoc);
                assertFalse("inner-only document is not a second-order result", seedExplanation.isMatch());
            }
        }
    }

    @Test
    public void testHitAtNextLeafStartLeavesNoScorerForThePreviousLeaf() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            addDocument(writer, "seed", "seed");
            writer.commit();
            addDocument(writer, "collected", "outside the seed query");

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var leaves = reader.leaves();
                assertEquals(2, leaves.size());
                int recipient = findDoc(searcher, "collected");
                assertEquals(leaves.getLast().docBase, recipient);
                var seed = new TermQuery(new Term("body", "seed"));
                var query = new SecondOrderQuery(seed, new EmitDocCollector(recipient, 2.5f));
                var weight = searcher.createWeight(searcher.rewrite(query), ScoreMode.COMPLETE, 1f);

                assertNull(weight.scorer(leaves.getFirst()));
                assertFalse(weight.explain(leaves.getFirst(), 0).isMatch());
                var scorer = weight.scorer(leaves.getLast());
                var docs = scorer.iterator();
                assertEquals(0, docs.nextDoc());
                assertEquals(2.5f, scorer.score(), 0f);
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, docs.nextDoc());
            }
        }
    }

    @Test
    public void testFunctionScoreMultipliesCollectedScore() throws Exception {
        try (Directory directory = newDirectory();
             Analyzer analyzer = new WhitespaceAnalyzer();
             IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "seed", "seed");
            addDocument(writer, "external", "not-seed");

            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                IndexSearcher searcher = newSearcher(reader);
                int externalDoc = findDoc(searcher, "external");
                SecondOrderQuery secondOrder = new SecondOrderQuery(
                        new TermQuery(new Term("body", "seed")),
                        new EmitDocCollector(externalDoc, 4.25f));

                int seedDoc = findDoc(searcher, "seed");
                Query boosted = FunctionScoreQuery.boostByValue(
                        secondOrder, DoubleValuesSource.constant(3.0d));

                TopDocs results = searcher.search(boosted, reader.maxDoc());
                assertEquals(1, results.scoreDocs.length);
                assertEquals(externalDoc, results.scoreDocs[0].doc);
                assertEquals(12.75f, results.scoreDocs[0].score, 0.0001f);

                Explanation boostedExplanation = searcher.explain(boosted, externalDoc);
                assertTrue(boostedExplanation.isMatch());
                assertEquals(12.75f, boostedExplanation.getValue().floatValue(), 0.0001f);

                Explanation seedExplanation = searcher.explain(boosted, seedDoc);
                assertFalse("inner-only document must remain a no-match through FunctionScoreQuery",
                        seedExplanation.isMatch());

                Query boostedByQuery = new BoostQuery(
                        new SecondOrderQuery(new TermQuery(new Term("body", "seed")),
                                new EmitDocCollector(externalDoc, 4.25f)),
                        3.0f);
                TopDocs boostResults = searcher.search(boostedByQuery, reader.maxDoc());
                assertEquals(1, boostResults.scoreDocs.length);
                assertEquals(externalDoc, boostResults.scoreDocs[0].doc);
                assertEquals(12.75f, boostResults.scoreDocs[0].score, 0.0001f);
                Explanation boostExplanation = searcher.explain(boostedByQuery, externalDoc);
                assertTrue(boostExplanation.isMatch());
                assertEquals(12.75f, boostExplanation.getValue().floatValue(), 0.0001f);
                assertFalse("inner-only document must remain a no-match through BoostQuery",
                        searcher.explain(boostedByQuery, seedDoc).isMatch());
            }
        }
    }

    @Test
    public void testAgrestiCoullScoresRemainNonnegative() throws Exception {
        try (Directory directory = newDirectory();
             Analyzer analyzer = new WhitespaceAnalyzer();
             IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "seed", "seed");
            addDocument(writer, "external", "not-seed");

            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                IndexSearcher searcher = newSearcher(reader);
                int externalDoc = findDoc(searcher, "external");
                SecondOrderQuery query = new SecondOrderQuery(
                        new TermQuery(new Term("body", "seed")),
                        new EmitDocCollector(externalDoc, 1.0f));
                query.setFinalValueType(SecondOrderCollector.FinalValueType.AGRESTI_COULL);

                TopDocs results = searcher.search(query, reader.maxDoc());
                assertEquals(1, results.scoreDocs.length);
                assertEquals(externalDoc, results.scoreDocs[0].doc);
                assertEquals(0.0f, results.scoreDocs[0].score, 0.0f);
                Explanation explanation = searcher.explain(query, externalDoc);
                assertTrue(explanation.isMatch());
                assertEquals(0.0f, explanation.getValue().floatValue(), 0.0f);
            }
        }
    }

    @Test
    public void testSignedZeroScoreAgreesBetweenHitsAndExplanation() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "seed", "seed");
            addDocument(writer, "external", "other");

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                int externalDoc = findDoc(searcher, "external");
                var query =
                        new SecondOrderQuery(
                                new TermQuery(new Term("body", "seed")),
                                new EmitDocCollector(externalDoc, -0.0f));
                query.setFinalValueType(SecondOrderCollector.FinalValueType.MAX_VALUE);

                var result = searcher.search(query, 2).scoreDocs;
                assertEquals(1, result.length);
                assertEquals(externalDoc, result[0].doc);
                assertEquals(Float.floatToIntBits(-0.0f), Float.floatToIntBits(result[0].score));
                var explanation = searcher.explain(query, externalDoc);
                assertTrue(explanation.isMatch());
                assertEquals(
                        Float.floatToIntBits(result[0].score),
                        Float.floatToIntBits(explanation.getValue().floatValue()));
            }
        }
    }

    @Test
    public void testUpdatedNumericSeedValuesCannotBeCachedLikeStablePostings() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            var document = new Document();
            document.add(new StringField("id", "seed", Field.Store.NO));
            document.add(new NumericDocValuesField("popularity", 1));
            writer.addDocument(document);
            writer.commit();
            var seedTerm = new Term("id", "seed");
            writer.updateNumericDocValue(seedTerm, "popularity", 7);

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var seed = new TermQuery(seedTerm);
                var constantInput = new SecondOrderQuery(seed, new SecondOrderCollectorTopN(1));
                var updatedInput =
                        new SecondOrderQuery(
                                FunctionScoreQuery.boostByValue(
                                        seed, DoubleValuesSource.fromLongField("popularity")),
                                new SecondOrderCollectorTopN(1));

                var leaf = reader.leaves().getFirst();
                assertTrue(
                        searcher.createWeight(constantInput, ScoreMode.COMPLETE, 1f)
                                .isCacheable(leaf));
                assertFalse(
                        searcher.createWeight(updatedInput, ScoreMode.COMPLETE, 1f)
                                .isCacheable(leaf));
            }
        }
    }

    @Test
    public void testScorerUpperBoundCoversActualBoostedLeafScore() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "seed", "seed");
            addDocument(writer, "external", "other");

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                int external = findDoc(searcher, "external");
                var query =
                        new SecondOrderQuery(
                                new TermQuery(new Term("body", "seed")),
                                new EmitDocCollector(external, 4.25f));
                var weight =
                        searcher.createWeight(searcher.rewrite(query), ScoreMode.TOP_SCORES, 3f);
                var leaf = reader.leaves().get(ReaderUtil.subIndex(external, reader.leaves()));
                var scorer = weight.scorer(leaf);
                assertNotNull(scorer);
                int localDoc = external - leaf.docBase;
                assertEquals(localDoc, scorer.iterator().advance(localDoc));
                assertEquals(12.75f, scorer.score(), 0f);
                assertTrue(
                        "competitive scoring must not prune the actual hit",
                        scorer.getMaxScore(localDoc) >= scorer.score());
            }
        }
    }

    @Test
    public void testLeafIteratorSkipsHitsBeforeRequestedDocument() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "seed", "seed");
            try (var reader = DirectoryReader.open(writer)) {
                var query = new MatchAllDocsQuery();
                var weight = newSearcher(reader).createWeight(query, ScoreMode.COMPLETE, 1f);
                var scorer =
                        new SecondOrderListOfDocsScorer(
                                weight,
                                List.of(
                                        new CollectorDoc(12, 4f),
                                        new CollectorDoc(17, 3f),
                                        new CollectorDoc(22, 2f)),
                                10,
                                2f);
                var hits = scorer.iterator();

                assertEquals(3L, hits.cost());
                assertEquals(7, hits.advance(6));
                assertEquals(6f, scorer.score(), 0f);
                assertEquals(12, hits.advance(12));
                assertEquals(4f, scorer.score(), 0f);
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, hits.nextDoc());
            }
        }
    }

    private static void addDocument(IndexWriter writer, String id, String body) throws IOException {
        Document document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(new TextField("body", body, Field.Store.NO));
        writer.addDocument(document);
    }

    private static int findDoc(IndexSearcher searcher, String id) throws IOException {
        TopDocs hits = searcher.search(new TermQuery(new Term("id", id)), 1);
        assertEquals(1, hits.scoreDocs.length);
        return hits.scoreDocs[0].doc;
    }

    private static final class EmitDocCollector extends AbstractSecondOrderCollector {
        private final int outputDoc;
        private final float outputScore;

        private EmitDocCollector(int outputDoc, float outputScore) {
            this.outputDoc = outputDoc;
            this.outputScore = outputScore;
        }

        @Override
        public void collect(int doc) {
            hits.add(new CollectorDoc(outputDoc, outputScore));
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE_NO_SCORES;
        }

        @Override
        public SecondOrderCollector copy() {
            return new EmitDocCollector(outputDoc, outputScore);
        }

        @Override
        public int hashCode() {
            return 31 * outputDoc + Float.floatToIntBits(outputScore);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof EmitDocCollector)) {
                return false;
            }
            EmitDocCollector that = (EmitDocCollector) other;
            return outputDoc == that.outputDoc
                    && Float.floatToIntBits(outputScore) == Float.floatToIntBits(that.outputScore);
        }
    }
}
