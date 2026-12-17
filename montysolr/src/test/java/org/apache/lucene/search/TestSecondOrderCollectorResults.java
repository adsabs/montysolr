package org.apache.lucene.search;

import com.sun.management.ThreadMXBean;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.NumericDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.FilterLeafReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.RamUsageEstimator;
import org.apache.solr.uninverting.UninvertingReader;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.util.List;

import static org.apache.lucene.search.SecondOrderCollector.FinalValueType.*;

public class TestSecondOrderCollectorResults extends LuceneTestCase {
    public void testCollectorExtensionKeepsConfiguredFieldNamesSeparateInQueryDiagnostics() {
        var collector =
                new ResultsCollector() {
                    @Override
                    public String toString() {
                        return "CountingCollector(fields="
                                + fieldsToStr(new String[] {"reader_count", "publication_year"})
                                + ")";
                    }
                };
        var query = new SecondOrderQuery(new TermQuery(new Term("title", "galaxy")), collector);
        String diagnostic = query.toString("title");
        assertTrue(diagnostic, diagnostic.contains("fields=reader_count,publication_year)"));
    }

    public void testResultsRespectInclusiveStartAndExclusiveEnd() throws Exception {
        var collector = collector(MAX_VALUE);
        collector.emit(16, 2);
        collector.emit(4, 4);
        collector.emit(9, 6);

        assertDocs(collector.getSubReaderResults(4, 16), 4, 9);
        assertDocs(collector.getSubReaderResults(5, 10), 9);
        assertDocs(collector.getSubReaderResults(10, 17), 16);
    }

    public void testRangesWithNoCollectedDocumentReturnNoHits() throws Exception {
        var collector = collector(MAX_VALUE);
        assertDocs(collector.getSubReaderResults(0, 10));
        collector.emit(3, 7);
        collector.emit(7, 9);

        assertDocs(collector.getSubReaderResults(0, 3));
        assertDocs(collector.getSubReaderResults(4, 7));
        assertDocs(collector.getSubReaderResults(8, 11));
        assertDocs(collector.getSubReaderResults(7, 7));
    }

    public void testCandidateAtExclusiveEndReturnsAnEmptySliceNotAMiss() throws Exception {
        var collector = collector(MAX_VALUE);
        collector.emit(13, 3);
        collector.emit(4, 2);

        assertNull(collector.getSubReaderResults(5, 12));
        assertEquals(List.of(), collector.getSubReaderResults(5, 13));
        assertScoresInRange(collector, 13, 14, new int[] {13}, 3);
    }

    public void testSortedExtensionWithTiedDocsKeepsTheExactMatchAndFollowingVotes()
            throws Exception {
        var collector =
                new ResultsCollector() {
                    @Override
                    protected void organizeResults() {
                        sortHits();
                    }
                };
        collector.emit(4, 1);
        collector.emit(9, 4);
        collector.emit(4, 2);
        collector.emit(4, 3);

        assertScoresInRange(collector, 4, 10, new int[] {4, 4, 9}, 2, 3, 4);
    }

    public void testExactCandidateMissReturnsNullWithoutAffectingAdjacentRange() throws Exception {
        var collector = collector(MAX_VALUE);
        assertNull(collector.getSubReaderResults(0, 10));
        collector.emit(4, 4);
        collector.emit(9, 9);
        collector.emit(13, 13);

        assertNull(collector.getSubReaderResults(5, 8));
        assertScoresInRange(collector, 9, 10, new int[] {9}, 9);
    }

    public void testDisjointRangesPartitionSortedHitsAtTheirBoundaries() throws Exception {
        var collector = collector(MAX_VALUE);
        collector.emit(12, 12);
        collector.emit(4, 4);
        collector.emit(9, 9);
        collector.emit(2, 2);
        collector.emit(7, 7);

        assertScoresInRange(collector, 0, 5, new int[] {2, 4}, 2, 4);
        assertScoresInRange(collector, 5, 9, new int[] {7}, 7);
        assertScoresInRange(collector, 9, 13, new int[] {9, 12}, 9, 12);
    }

    public void testLeafRangesCanBeReadInReverseOrderWithoutCarryingASearchCursor()
            throws Exception {
        var collector = collector(MAX_VALUE);
        collector.emit(31, 3);
        collector.emit(4, 5);
        collector.emit(19, 7);

        assertScoresInRange(collector, 20, 40, new int[] {31}, 3);
        assertScoresInRange(collector, 0, 10, new int[] {4}, 5);
        assertNull(collector.getSubReaderResults(10, 18));
        assertScoresInRange(collector, 18, 31, new int[] {19}, 7);
    }

    public void testDenseDuplicateVotesCompactWithoutAllocatingMoreThanTheInputReferenceStorage()
            throws Exception {
        var management = ManagementFactory.getThreadMXBean();
        assumeTrue(
                "requires JVM per-thread allocation counters",
                management instanceof ThreadMXBean bean
                        && bean.isThreadAllocatedMemorySupported()
                        && bean.isThreadAllocatedMemoryEnabled());
        var counter = (ThreadMXBean) management;
        int votes = 8192;
        long inputReferenceBytes = (long) votes * RamUsageEstimator.NUM_BYTES_OBJECT_REF;
        for (var policy : List.of(MAX_VALUE, MIN_VALUE, ABS_COUNT, ARITHM_MEAN, GEOM_MEAN)) {
            duplicateVotes(policy, votes).getSubReaderResults(0, 10);

            var collector = duplicateVotes(policy, votes);
            long before = counter.getCurrentThreadAllocatedBytes();
            var hits = collector.getSubReaderResults(0, 10);
            long allocated = counter.getCurrentThreadAllocatedBytes() - before;

            assertDocs(hits, 4);
            assertEquals(policy == ABS_COUNT ? votes : 1f, hits.getFirst().score, 0f);
            assertTrue(
                    policy + " allocated " + allocated + " bytes to compact " + votes + " votes",
                    allocated <= inputReferenceBytes);
        }
    }

    private static ResultsCollector duplicateVotes(
            SecondOrderCollector.FinalValueType policy, int votes) {
        var collector = collector(policy);
        for (int i = 0; i < votes; i++) {
            collector.emit(4, 1f);
        }
        return collector;
    }

    public void testSingleCompactedDocumentKeepsDuplicateCountAndNormalizesMean() throws Exception {
        var counts = collector(ABS_COUNT);
        counts.emit(6, 20);
        counts.emit(6, 3);
        assertScoresInRange(counts, 0, 10, new int[] {6}, 2);

        var normalizedMean = collector(ARITHM_MEAN_NORM);
        normalizedMean.emit(6, 2);
        normalizedMean.emit(6, 8);
        assertScoresInRange(normalizedMean, 0, 10, new int[] {6}, 1);
    }

    public void testCollectorExtensionCanNormalizeAnEmptyBatchAndContinueWithFreshHits()
            throws Exception {
        var collector = collector(MAX_VALUE);
        collector.normalizeScores();
        assertDocs(collector.getSubReaderResults(0, 10));

        collector.emit(1, 8f);
        collector.emit(3, 2f);
        collector.normalizeScores();
        assertScoresInRange(collector, 0, 10, new int[] {1, 3}, 1f, 0.25f);
    }

    public void testAbsoluteCountCompactionAcceptsAnEmptyBatch() throws Exception {
        var collector = collector(ABS_COUNT);
        collector.compactHitsAbsCount();
        assertFreshResultsAfterEmptyBatch(collector, 2, 1);
    }

    public void testArithmeticMeanCompactionAcceptsAnEmptyBatch() throws Exception {
        var collector = collector(ARITHM_MEAN);
        collector.compactHitsArithmMean();
        assertFreshResultsAfterEmptyBatch(collector, 5, 3);
    }

    public void testGeometricMeanCompactionAcceptsAnEmptyBatch() throws Exception {
        var collector = collector(GEOM_MEAN);
        collector.compactHitsGeomMean();
        assertFreshResultsAfterEmptyBatch(collector, 3, 3);
    }

    public void testMaximumCompactionAcceptsAnEmptyBatch() throws Exception {
        var collector = collector(MAX_VALUE);
        collector.compactHitsMaxValue();
        assertFreshResultsAfterEmptyBatch(collector, 9, 3);
    }

    public void testMinimumCompactionAcceptsAnEmptyBatch() throws Exception {
        var collector = collector(MIN_VALUE);
        collector.compactHitsMinValue();
        assertFreshResultsAfterEmptyBatch(collector, 1, 3);
    }

    public void testNormalizedGeometricMeanMultipliesDuplicateScoresBeforeScaling()
            throws Exception {
        var collector = collector(GEOM_MEAN_NORM);
        collector.emit(8, 3);
        collector.emit(4, 9);
        collector.emit(4, 4);

        assertScoresInRange(collector, 0, 10, new int[] {4, 8}, 1, 0.5f);
    }

    public void testResetDropsOldHitsAndAllowsTheNextCollectionToSort() throws Exception {
        var collector = collector(MAX_VALUE);
        collector.emit(5, 1);
        assertDocs(collector.getSubReaderResults(0, 20), 5);
        collector.reset();
        collector.emit(12, 1);
        collector.emit(3, 1);

        assertDocs(collector.getSubReaderResults(0, 20), 3, 12);
    }

    public void testResetRecomputesTheMaximumForNormalizedArithmeticMeans() throws Exception {
        var collector = collector(ARITHM_MEAN_NORM);
        collector.emit(4, 2);
        collector.emit(4, 4);
        assertScoresInRange(collector, 0, 10, new int[] {4}, 1);

        collector.reset();
        collector.emit(7, 6);
        collector.emit(7, 12);

        assertScoresInRange(collector, 0, 10, new int[] {7}, 1);
    }

    public void testMinimumCompactsDuplicatesForFirstAndLastDocument() throws Exception {
        assertScores(frequencies(MIN_VALUE), 1, 2, 3);
    }

    public void testMaximumCompactsDuplicatesForFirstAndLastDocument() throws Exception {
        assertScores(frequencies(MAX_VALUE), 9, 2, 12);
    }

    public void testExtremaKeepTheFirstScoreWhenSignedZerosCompareEqual() throws Exception {
        var minimum = collector(MIN_VALUE);
        minimum.emit(4, -0.0f);
        minimum.emit(4, 0.0f);
        var maximum = collector(MAX_VALUE);
        maximum.emit(4, 0.0f);
        maximum.emit(4, -0.0f);

        var minResult = minimum.getSubReaderResults(0, 10);
        var maxResult = maximum.getSubReaderResults(0, 10);
        assertDocs(minResult, 4);
        assertDocs(maxResult, 4);
        assertEquals(Float.valueOf(-0.0f), Float.valueOf(minResult.getFirst().score));
        assertEquals(Float.valueOf(0.0f), Float.valueOf(maxResult.getFirst().score));
    }

    public void testSingleVoteStillReportsItsFrequencyForExtremaAndGeometricMean()
            throws Exception {
        for (var policy : List.of(MIN_VALUE, MAX_VALUE, GEOM_MEAN)) {
            var collector = collector(policy);
            collector.emit(6, 9f);

            var hits = collector.getSubReaderResults(0, 10);
            assertDocs(hits, 6);
            assertEquals(policy.toString(), 9f, hits.getFirst().score, 0f);
            assertEquals(policy.toString(), 1, hits.getFirst().shardIndex);
        }
    }

    public void testRepeatedVotesForOneResultKeepTheirFrequencyAndRequestedExtremum()
            throws Exception {
        for (var policy : List.of(MIN_VALUE, MAX_VALUE)) {
            var collector = collector(policy);
            collector.emit(6, 8f);
            collector.emit(6, 3f);
            collector.emit(6, 5f);

            var hits = collector.getSubReaderResults(0, 10);
            assertDocs(hits, 6);
            assertEquals(
                    policy.toString(), policy == MIN_VALUE ? 3f : 8f, hits.getFirst().score, 0f);
            assertEquals(policy.toString(), 3, hits.getFirst().shardIndex);
        }
    }

    public void testReadingAnEmptyRangeDoesNotSkipLaterGroupingOfVotes() throws Exception {
        var collector = collector(ABS_COUNT);
        assertNull(collector.getSubReaderResults(0, 10));

        collector.emit(9, 1f);
        collector.emit(4, 2f);
        collector.emit(9, 3f);

        assertScoresInRange(collector, 0, 10, new int[] {4, 9}, 1f, 2f);
    }

    public void testArithmeticMeanCompactsDuplicatesWithUnequalScores() throws Exception {
        assertScores(frequencies(ARITHM_MEAN), 5, 2, 7);
    }

    public void testGeometricMeanCompactsDuplicatesWithUnequalScores() throws Exception {
        assertScores(frequencies(GEOM_MEAN), 3, 2, 6);
    }

    public void testAbsoluteCountUsesFrequencyRatherThanScore() throws Exception {
        assertScores(frequencies(ABS_COUNT), 2, 1, 3);
    }

    public void testNormalizedAbsoluteCountUsesTheMostFrequentDocument() throws Exception {
        assertScores(frequencies(ABS_COUNT_NORM), 2f / 3, 1f / 3, 1);
    }

    public void testNormalizedArithmeticMeanUsesTheHighestMean() throws Exception {
        assertScores(frequencies(ARITHM_MEAN_NORM), 5f / 7, 2f / 7, 1);
    }

    public void testNormalizedGeometricMeanUsesTheHighestMean() throws Exception {
        assertScores(frequencies(GEOM_MEAN_NORM), 0.5f, 1f / 3, 1);
    }

    public void testNormalizedGeometricMeanFindsItsMaximumBetweenTheFirstAndLastDocuments()
            throws Exception {
        var collector = collector(GEOM_MEAN_NORM);
        collector.emit(8, 8);
        collector.emit(4, 2);
        collector.emit(8, 2);
        collector.emit(12, 3);

        assertScoresInRange(collector, 0, 20, new int[] {4, 8, 12}, 0.5f, 1f, 0.75f);
    }

    public void testRealMultiLeafResultsSortAndCompactScoresAndCounts() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            addTargetedSeed(writer, 4, 2);
            addTargetedSeed(writer, 2, 6);
            writer.commit();
            addTargetedSeed(writer, 2, 4);
            addTargetedSeed(writer, 0, 3);
            writer.commit();
            addTargetedSeed(writer, 4, 10);
            addTargetedSeed(writer, 5, 8);
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                List<LeafReaderContext> leaves = reader.leaves();
                assertEquals(3, leaves.size());
                var searcher = newSearcher(reader);
                Query seed =
                        FunctionScoreQuery.boostByValue(
                                new MatchAllDocsQuery(), DoubleValuesSource.fromIntField("weight"));

                var means = collectTargets(searcher, seed, ARITHM_MEAN);
                var counts = collectTargets(searcher, seed, ABS_COUNT);
                for (int i = 0; i < leaves.size(); i++) {
                    int start = leaves.get(i).docBase;
                    int end = i + 1 < leaves.size() ? leaves.get(i + 1).docBase : reader.maxDoc();
                    if (i == 0) {
                        assertScoresInRange(means, start, end, new int[] {0}, 3f);
                        assertScoresInRange(counts, start, end, new int[] {0}, 1f);
                    } else if (i == 1) {
                        assertScoresInRange(means, start, end, new int[] {2}, 5f);
                        assertScoresInRange(counts, start, end, new int[] {2}, 2f);
                    } else {
                        assertScoresInRange(means, start, end, new int[] {4, 5}, 6f, 8f);
                        assertScoresInRange(counts, start, end, new int[] {4, 5}, 2f, 1f);
                    }
                }
            }
        }
    }

    public void testArithmeticAndGeometricMeansHandleSingletonsAtBothEnds() throws Exception {
        var arithmetic = collector(ARITHM_MEAN);
        var geometric = collector(GEOM_MEAN);
        for (ResultsCollector result : List.of(arithmetic, geometric)) {
            result.emit(9, 2);
            result.emit(5, 16);
            result.emit(1, 9);
            result.emit(5, 4);
        }

        assertScoresInRange(arithmetic, 0, 10, new int[] {1, 5, 9}, 9, 10, 2);
        assertScoresInRange(geometric, 0, 10, new int[] {1, 5, 9}, 9, 8, 2);
    }

    public void testArithmeticCompactionPreservesTheOnlyVoteForAnEarlierDocument()
            throws Exception {
        var collector = collector(ARITHM_MEAN);
        collector.emit(2, -0.0f);
        collector.emit(6, 2f);
        collector.emit(6, 8f);

        var hits = collector.getSubReaderResults(0, 10);
        assertDocs(hits, 2, 6);
        assertEquals(Float.valueOf(-0.0f), Float.valueOf(hits.getFirst().score));
        assertEquals(5f, hits.getLast().score, 0f);
    }

    public void testAnExtensionCanProjectScoresWithoutChangingTheOverallNormalizationScale()
            throws Exception {
        var collector =
                new ResultsCollector() {
                    @Override
                    protected void organizeResults() {
                        sortHits();
                        compactHitsArithmMean();
                        // Return only the selected range, but keep scores comparable to the full
                        // set.
                        hits.removeIf(hit -> hit.doc >= 10);
                        normalizeScores();
                    }
                };
        collector.emit(2, 3);
        collector.emit(6, 4);
        collector.emit(6, 8);
        collector.emit(12, 8);
        collector.emit(12, 16);

        assertScoresInRange(collector, 0, 10, new int[] {2, 6}, 0.25f, 0.5f);
        assertNull(collector.getSubReaderResults(10, 20));
    }

    public void testNormalizingAnExtensionPenaltyCannotTurnItIntoAReward() throws Exception {
        var collector =
                new ResultsCollector() {
                    @Override
                    protected void organizeResults() {
                        sortHits();
                        normalizeScores();
                    }
                };
        collector.emit(2, 0.0f);
        collector.emit(6, -4f);
        collector.emit(9, -0.0f);

        var results = collector.getSubReaderResults(0, 10);
        assertDocs(results, 2, 6, 9);
        assertTrue(
                "the negative contribution must stay negative even when the maximum is zero",
                results.get(1).score < 0f);
    }

    public void testFinalDocumentRetainsItsVoteCountForCountsAndMeans() throws Exception {
        for (var policy : List.of(ABS_COUNT, ARITHM_MEAN, GEOM_MEAN)) {
            var collector = frequencies(policy);
            var hits = collector.getSubReaderResults(0, 20);
            assertDocs(hits, 4, 7, 12);
            assertEquals(policy.toString(), 3, hits.getLast().shardIndex);
        }
    }

    public void testClassicFormulaCombinesSeedScoresAndNumericDocValues() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(1000)
                                        .setRAMBufferSizeMB(16))) {
            addClassicScoreDocument(writer, "yes", 2, 0.25f);
            addClassicScoreDocument(writer, "yes", 4, 0.5f);
            addClassicScoreDocument(writer, "yes", 6, 0.75f);
            addClassicScoreDocument(writer, "no", 100, 1.0f);

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(1, reader.leaves().size());
                var boostCache =
                        LuceneCacheWrapper.getFloatCache(
                                "adsBoost",
                                UninvertingReader.Type.FLOAT_POINT,
                                reader.leaves().get(0).reader());
                var collector =
                        new SecondOrderCollectorAdsClassicScoringFormula(
                                boostCache, boostCache, 0.25f);
                Query seed =
                        FunctionScoreQuery.boostByValue(
                                new TermQuery(new Term("seed", "yes")),
                                DoubleValuesSource.fromIntField("seedWeight"));

                newSearcher(reader).search(seed, collector);

                List<CollectorDoc> hits = collector.getSubReaderResults(0, reader.maxDoc());
                assertDocs(hits, 0, 1, 2);
                assertEquals(0.27083334f, hits.get(0).score, 0.000001f);
                assertEquals(0.5416667f, hits.get(1).score, 0.000001f);
                assertEquals(0.8125f, hits.get(2).score, 0.000001f);
            }
        }
    }

    public void testFloatCacheRecoversAfterItsSoftReferenceIsCleared() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(1000)
                                        .setRAMBufferSizeMB(16))) {
            addClassicScoreDocument(writer, "yes", 2, 0.25f);
            addClassicScoreDocument(writer, "yes", 4, 0.75f);

            try (var reader = DirectoryReader.open(writer)) {
                var leaf = reader.leaves().getFirst().reader();
                var boosts =
                        LuceneCacheWrapper.getFloatCache(
                                "adsBoost", UninvertingReader.Type.FLOAT_POINT, leaf);
                assertEquals(0.25f, boosts.getFloat(0), 0f);

                boosts.cache.clear(); // deterministic equivalent of memory pressure clearing the
                // reference
                assertEquals(0.75f, boosts.getFloat(1), 0f);
                assertEquals(0.25f, boosts.getFloat(0), 0f);

                var missing =
                        LuceneCacheWrapper.getFloatCache(
                                "missingBoost", UninvertingReader.Type.FLOAT_POINT, leaf);
                missing.cache.clear();
                assertEquals(0f, missing.getFloat(1), 0f);
            }
        }
    }

    public void testSparseBoostCursorsStayIndependentAcrossLeavesWithTheSameLocalDocIds()
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(1000)
                                        .setRAMBufferSizeMB(16))) {
            addClassicScoreDocument(writer, "yes", 2, 0.75f);
            writer.addDocument(new Document());
            writer.commit();
            writer.addDocument(new Document());
            addClassicScoreDocument(writer, "yes", 4, 0.25f);
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(2, reader.leaves().size());
                var left =
                        LuceneCacheWrapper.getFloatCache(
                                "adsBoost",
                                UninvertingReader.Type.FLOAT_POINT,
                                reader.leaves().get(0).reader());
                var right =
                        LuceneCacheWrapper.getFloatCache(
                                "adsBoost",
                                UninvertingReader.Type.FLOAT_POINT,
                                reader.leaves().get(1).reader());
                try {
                    assertEquals(0.75f, left.getFloat(0), 0f);
                    assertEquals(0f, right.getFloat(0), 0f);
                    assertEquals(0.25f, right.getFloat(1), 0f);
                    assertEquals(0f, left.getFloat(1), 0f);
                    assertEquals(0f, right.getFloat(0), 0f);
                    assertEquals(0.75f, left.getFloat(0), 0f);
                } finally {
                    left.close();
                    right.close();
                }
            }
        }
    }

    public void testRepeatedAndForwardBoostReadsDoNotReopenNumericValues() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(1000)
                                        .setRAMBufferSizeMB(16))) {
            addClassicScoreDocument(writer, "yes", 2, 0.25f);
            addClassicScoreDocument(writer, "yes", 4, 0.75f);

            try (var reader = DirectoryReader.open(writer)) {
                var source = reader.leaves().getFirst().reader();
                int[] opens = {0};
                try (var countingReader =
                        new FilterLeafReader(source) {
                            @Override
                            public NumericDocValues getNumericDocValues(String field)
                                    throws IOException {
                                opens[0]++;
                                return super.getNumericDocValues(field);
                            }

                            @Override
                            public CacheHelper getCoreCacheHelper() {
                                return source.getCoreCacheHelper();
                            }

                            @Override
                            public CacheHelper getReaderCacheHelper() {
                                return source.getReaderCacheHelper();
                            }

                            @Override
                            protected void doClose() {
                                // The directory reader owns this leaf.
                            }
                        }) {
                    var boosts =
                            LuceneCacheWrapper.getFloatCache(
                                    "adsBoost", UninvertingReader.Type.FLOAT_POINT, countingReader);
                    var values = boosts.cache.get();
                    try {
                        assertEquals(0.25f, boosts.getFloat(0), 0f);
                        assertEquals(0.25f, boosts.getFloat(0), 0f);
                        assertEquals(0.75f, boosts.getFloat(1), 0f);
                        assertEquals(
                                "forward traversal needs only one doc-values cursor", 1, opens[0]);
                    } finally {
                        Reference.reachabilityFence(values);
                        boosts.close();
                    }
                }
            }
        }
    }

    public void testSecondOrderQueryEqualityTracksCollectorConfiguration() {
        var collector = collector(ARITHM_MEAN);
        var query = new SecondOrderQuery(new MatchAllDocsQuery(), collector);
        var equivalent = new SecondOrderQuery(new MatchAllDocsQuery(), collector.copy());
        var different = new SecondOrderQuery(new MatchAllDocsQuery(), collector(MAX_VALUE));

        assertEquals(query, equivalent);
        assertEquals(equivalent, query);
        assertEquals(query.hashCode(), equivalent.hashCode());
        assertNotEquals(query, different);
        assertFalse(collector.equals(new Object()));
    }

    public void testAgrestiCoullPenalizesDocumentsWithFewerVotes() throws Exception {
        var collector = frequencies(AGRESTI_COULL);
        collector.emit(7, 4);
        assertScores(collector, -0.0472025f, -0.0948216f, 0.0954920f);
    }

    private static void addClassicScoreDocument(
            IndexWriter writer, String seed, int seedWeight, float adsBoost) throws IOException {
        var document = new Document();
        document.add(new StringField("seed", seed, Field.Store.NO));
        document.add(new NumericDocValuesField("seedWeight", seedWeight));
        document.add(new NumericDocValuesField("adsBoost", Float.floatToIntBits(adsBoost)));
        writer.addDocument(document);
    }

    private static void addTargetedSeed(IndexWriter writer, int targetDoc, int score)
            throws IOException {
        var document = new Document();
        document.add(new NumericDocValuesField("target", targetDoc));
        document.add(new NumericDocValuesField("weight", score));
        writer.addDocument(document);
    }

    private static ResultsCollector collectTargets(
            IndexSearcher searcher, Query seed, SecondOrderCollector.FinalValueType type)
            throws IOException {
        var collector = new SeedTargetCollector();
        collector.setFinalValueType(type);
        searcher.search(seed, collector);
        return collector;
    }

    private static ResultsCollector frequencies(SecondOrderCollector.FinalValueType type) {
        var collector = collector(type);
        collector.emit(4, 9);
        collector.emit(12, 3);
        collector.emit(7, 2);
        collector.emit(4, 1);
        collector.emit(12, 6);
        collector.emit(12, 12);
        return collector;
    }

    private static ResultsCollector collector(SecondOrderCollector.FinalValueType type) {
        var collector = new ResultsCollector();
        collector.setFinalValueType(type);
        return collector;
    }

    private static void assertFreshResultsAfterEmptyBatch(
            ResultsCollector collector, float expectedFirstScore, float expectedSecondScore)
            throws Exception {
        assertDocs(collector.getSubReaderResults(0, 10));

        collector.emit(4, 9);
        collector.emit(4, 1);
        collector.emit(7, 3);

        List<CollectorDoc> hits = collector.getSubReaderResults(0, 10);
        assertDocs(hits, 4, 7);
        assertEquals(expectedFirstScore, hits.get(0).score, 0f);
        assertEquals(expectedSecondScore, hits.get(1).score, 0f);
        assertEquals(2, hits.get(0).shardIndex);
    }

    private static void assertScores(ResultsCollector collector, float... expected)
            throws Exception {
        List<CollectorDoc> hits = collector.getSubReaderResults(0, 20);
        assertDocs(hits, 4, 7, 12);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(
                    "score for document " + hits.get(i).doc,
                    expected[i],
                    hits.get(i).score,
                    0.00001f);
        }
    }

    private static void assertScoresInRange(
            ResultsCollector collector,
            int start,
            int end,
            int[] expectedDocs,
            float... expectedScores)
            throws IOException {
        List<CollectorDoc> hits = collector.getSubReaderResults(start, end);
        assertDocs(hits, expectedDocs);
        assertEquals(expectedScores.length, hits.size());
        for (int i = 0; i < expectedScores.length; i++) {
            assertEquals(
                    "score for document " + hits.get(i).doc,
                    expectedScores[i],
                    hits.get(i).score,
                    0.00001f);
        }
    }

    private static void assertDocs(List<CollectorDoc> hits, int... expected) {
        int[] docs = hits == null ? new int[0] : hits.stream().mapToInt(hit -> hit.doc).toArray();
        assertArrayEquals(expected, docs);
    }

    private static final class SeedTargetCollector extends ResultsCollector {
        private NumericDocValues targets;

        @Override
        protected void doSetNextReader(LeafReaderContext context) throws IOException {
            super.doSetNextReader(context);
            targets = context.reader().getNumericDocValues("target");
        }

        @Override
        public void collect(int doc) throws IOException {
            targets.advanceExact(doc);
            emit((int) targets.longValue(), scorer.score());
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE;
        }

        @Override
        public SecondOrderCollector copy() {
            var copy = new SeedTargetCollector();
            copy.setFinalValueType(getFinalValueType());
            return copy;
        }
    }

    private static class ResultsCollector extends AbstractSecondOrderCollector {
        void emit(int doc, float score) {
            hits.add(new CollectorDoc(doc, score));
        }

        @Override
        public void collect(int doc) throws IOException {
            emit(doc, 1f);
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE_NO_SCORES;
        }

        @Override
        public SecondOrderCollector copy() {
            var copy = new ResultsCollector();
            copy.setFinalValueType(getFinalValueType());
            return copy;
        }

        @Override
        public int hashCode() {
            return compactingType.hashCode();
        }
    }
}
