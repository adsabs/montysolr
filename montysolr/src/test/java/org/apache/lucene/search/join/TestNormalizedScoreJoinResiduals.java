/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.lucene.search.join;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.LowerCaseFilter;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.Explanation;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.store.Directory;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.ByteBlockPool;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.BytesRefHash;
import org.apache.lucene.util.RamUsageEstimator;

public class TestNormalizedScoreJoinResiduals extends LuceneTestCase {
    private static final String ID = "id";
    private static final String FROM = "join_from";
    private static final String ALIAS_FROM = "join_from_alias";
    private static final String TO = "join_to";
    private static final String ALIAS_TO = "join_to_alias";
    private static final String BUCKET = "source_bucket";

    public void testNormalizedDuplicateTermsReturnTheMeanSourceScore() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new JoinFieldAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addSource(writer, "source-b1-low", "B-1", "low");
            addSource(writer, "source-b1-high", "b1", "high");
            addSource(writer, "source-b1-middle", "B-1", "middle");
            addSource(writer, "source-c2", "C-2", "other");
            addSourceWithoutJoinValue(writer, "source-missing-value", "missing");

            addTarget(writer, "target-b1", "B-1");
            addTarget(writer, "target-c2", "c2");
            addTarget(writer, "target-unrelated", "z9");
            addTargetWithoutValue(writer, "target-without-join-field");

            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                IndexSearcher searcher = new IndexSearcher(reader);
                Query sourceQuery = sourceQuery(1f, 4f, 2f, 3f, 5f);
                Map<String, Float> sourceScores = scoresById(searcher, sourceQuery);
                assertEquals(5, sourceScores.size());
                assertTrue(sourceScores.get("source-b1-high") > sourceScores.get("source-b1-low"));

                Query joinQuery =
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM, TO, analyzer, sourceQuery, searcher);
                Map<String, Float> targetScores = scoresById(searcher, joinQuery);
                assertEquals(Set.of("target-b1", "target-c2"), targetScores.keySet());

                TopDocs rankedTargets = searcher.search(joinQuery, 20);
                assertEquals(2, rankedTargets.scoreDocs.length);
                assertEquals(
                        "target-c2",
                        searcher.storedFields().document(rankedTargets.scoreDocs[0].doc).get(ID));
                assertEquals(
                        "target-b1",
                        searcher.storedFields().document(rankedTargets.scoreDocs[1].doc).get(ID));

                float expectedB1Score =
                        (sourceScores.get("source-b1-low")
                                        + sourceScores.get("source-b1-high")
                                        + sourceScores.get("source-b1-middle"))
                                / 3f;
                assertEquals(expectedB1Score, targetScores.get("target-b1"), 0.00001f);
                assertEquals(
                        sourceScores.get("source-c2"), targetScores.get("target-c2"), 0.00001f);

                int b1Doc = docId(searcher, "target-b1");
                Explanation unboosted = searcher.explain(joinQuery, b1Doc);
                assertTrue(unboosted.isMatch());
                assertEquals(expectedB1Score, unboosted.getValue().floatValue(), 0.00001f);
                assertEquals("Score based on join value b1", unboosted.getDescription());
                Explanation boostedExplanation =
                        searcher.explain(new BoostQuery(joinQuery, 2f), b1Doc);
                assertTrue(boostedExplanation.isMatch());
                assertEquals(
                        expectedB1Score * 2f, boostedExplanation.getValue().floatValue(), 0.00001f);
                assertFalse(
                        searcher.explain(joinQuery, docId(searcher, "target-unrelated")).isMatch());
                assertFalse(
                        searcher.explain(joinQuery, docId(searcher, "target-without-join-field"))
                                .isMatch());

                Query sameJoin =
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM, TO, analyzer, sourceQuery, searcher);
                assertEquals(joinQuery, sameJoin);
                assertEquals(joinQuery.hashCode(), sameJoin.hashCode());
                assertNotEquals(joinQuery, new MatchAllDocsQuery());
                assertNotEquals(
                        joinQuery,
                        MontyNormalizingJoinUtil.createJoinQuery(
                                ALIAS_FROM, TO, analyzer, sourceQuery, searcher));
                assertNotEquals(
                        joinQuery,
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM, ALIAS_TO, analyzer, sourceQuery, searcher));
                assertNotEquals(
                        joinQuery,
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM, TO, analyzer, sourceQuery(2f, 4f, 2f, 3f, 5f), searcher));

                try (DirectoryReader sameSnapshotReader = DirectoryReader.open(writer)) {
                    Query otherReaderJoin =
                            MontyNormalizingJoinUtil.createJoinQuery(
                                    FROM,
                                    TO,
                                    analyzer,
                                    sourceQuery,
                                    new IndexSearcher(sameSnapshotReader));
                    assertNotEquals(joinQuery, otherReaderJoin);
                }

                Query noSourceMatches =
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM,
                                TO,
                                analyzer,
                                new TermQuery(new Term(BUCKET, "not-a-source")),
                                searcher);
                assertEquals(0, searcher.search(noSourceMatches, 10).scoreDocs.length);
                Explanation noSourceExplanation =
                        searcher.explain(noSourceMatches, docId(searcher, "target-b1"));
                assertFalse(noSourceExplanation.isMatch());
                assertEquals(
                        "MontyNormalizingJoinUtil: no join values collected",
                        noSourceExplanation.getDescription());
            }
        }
    }

    public void testFourDistinctNormalizedKeysEachKeepTheirSourceScore() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new JoinFieldAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            for (int i = 0; i < 4; i++) {
                addSource(writer, "source-" + i, "KEY-" + i, "selected");
                addTarget(writer, "target-" + i, "key" + i);
            }
            addSource(writer, "not-selected", "KEY-4", "excluded");
            addTarget(writer, "target-4", "key4");

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var source = new ConstantScoreQuery(new TermQuery(new Term(BUCKET, "selected")));
                var query =
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM, TO, analyzer, source, searcher);
                assertEquals(
                        Map.of("target-0", 1f, "target-1", 1f, "target-2", 1f, "target-3", 1f),
                        scoresById(searcher, query));
            }
        }
    }

    public void testJoinVisitsItsOpaqueLeafOnlyWhenTheTargetFieldIsAccepted() {
        Query join = accountingProbe(FROM, TO, 1);
        var visited = new ArrayList<Query>();
        var visitor =
                new QueryVisitor() {
                    @Override
                    public boolean acceptField(String field) {
                        return FROM.equals(field);
                    }

                    @Override
                    public void visitLeaf(Query query) {
                        visited.add(query);
                    }
                };
        join.visit(visitor);
        assertTrue(visited.isEmpty());
        join.visit(
                new QueryVisitor() {
                    @Override
                    public boolean acceptField(String field) {
                        return TO.equals(field);
                    }

                    @Override
                    public void visitLeaf(Query query) {
                        visited.add(query);
                    }
                });
        assertEquals(1, visited.size());
        assertSame(join, visited.getFirst());
    }

    public void testJoinRamAccountingGrowsWithItsKeysAndScoreTable() {
        long single = accountingProbe(FROM, TO, 1).ramBytesUsed();
        assertTrue(single > 0);
        assertTrue(accountingProbe(FROM + "x".repeat(1024), TO, 1).ramBytesUsed() > single);
        assertTrue(accountingProbe(FROM, TO + "x".repeat(1024), 1).ramBytesUsed() > single);
        int numKeys = 4096;
        assertTrue(
                accountingProbe(FROM, TO, numKeys).ramBytesUsed() >= (long) numKeys * Float.BYTES);
    }

    public void testSparseJoinChargesAtLeastItsRetainedKeyAndScoreStorage() {
        var keys =
                new BytesRefHash(
                        new ByteBlockPool(new ByteBlockPool.DirectAllocator()),
                        4096,
                        new BytesRefHash.DirectBytesStartArray(16));
        keys.add(new BytesRef("target"));
        float[] scores = {1f};
        var join =
                new MontyNormalizingTermsIncludingScoreQuery(
                        TO,
                        keys,
                        scores,
                        FROM,
                        new TermQuery(new Term(BUCKET, "source")),
                        new Object());

        long retained = keys.ramBytesUsed() + RamUsageEstimator.sizeOf(scores);
        assertTrue(
                "join charges "
                        + join.ramBytesUsed()
                        + " bytes for at least "
                        + retained
                        + " retained bytes",
                join.ramBytesUsed() >= retained);
    }

    public void testDifferentSourceQueriesKeepJoinCacheKeysDistributedWithinOneReader() {
        var readerKey = new Object();
        var hashes = new HashSet<Integer>();
        for (int i = 0; i < 64; i++) {
            var keys = new BytesRefHash();
            keys.add(new BytesRef("target"));
            var seed = new TermQuery(new Term(BUCKET, "source" + i));
            var join =
                    new MontyNormalizingTermsIncludingScoreQuery(
                            TO, keys, new float[] {1f}, FROM, seed, readerKey);
            hashes.add(join.hashCode());
        }

        assertTrue(
                "64 source joins collapsed into " + hashes.size() + " hashes", hashes.size() >= 60);
    }

    public void testJoinQueryDescriptionIdentifiesTheTargetFieldAndSourceQuery() {
        String description = accountingProbe(FROM, TO, 1).toString();
        assertTrue(description, description.contains("field=" + TO));
        assertTrue(description, description.contains("fromQuery=" + BUCKET + ":source"));
    }

    public void testJoinRamAccountingIncludesNestedSourceQueriesAndRetainedScoreCapacity() {
        var smallSource = accountingProbe(FROM, TO, 1);
        var largeSource = accountingProbe(FROM, TO, 64);
        var shortScores = new float[] {1f};
        var longScores = new float[257];
        longScores[0] = 1f;

        var base = singleKeyJoin(shortScores, smallSource);
        var largerSource = singleKeyJoin(shortScores, largeSource);
        var largerScoreTable = singleKeyJoin(longScores, smallSource);
        assertEquals(
                largeSource.ramBytesUsed() - smallSource.ramBytesUsed(),
                largerSource.ramBytesUsed() - base.ramBytesUsed());
        assertEquals(
                RamUsageEstimator.sizeOf(longScores) - RamUsageEstimator.sizeOf(shortScores),
                largerScoreTable.ramBytesUsed() - base.ramBytesUsed());
    }

    public void testJoinIteratorReportsHigherCostInALeafWithMoreDistinctTargetTerms()
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = new JoinFieldAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(100))) {
            addSource(writer, "source-b1", "B-1", "low");
            addTarget(writer, "first-target-b1", "b1");
            writer.commit();
            addTarget(writer, "second-target-b1", "b1");
            addTarget(writer, "unrelated-target-c2", "c2");
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var join =
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM,
                                TO,
                                analyzer,
                                new TermQuery(new Term(BUCKET, "low")),
                                searcher);
                var leaves = reader.leaves();
                var weight = searcher.createWeight(join, ScoreMode.COMPLETE, 1f);

                assertEquals(2, leaves.size());
                assertEquals(
                        Set.of("first-target-b1", "second-target-b1"),
                        scoresById(searcher, join).keySet());
                long fewerTerms = weight.scorer(leaves.getFirst()).iterator().cost();
                long moreTerms = weight.scorer(leaves.getLast()).iterator().cost();
                assertTrue(
                        "a wider target term dictionary must not report less work",
                        moreTerms > fewerTerms);
            }
        }
    }

    public void testBoostedJoinScorerReportsAnUpperBoundAndRemainsCacheableAsAFilter()
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = new JoinFieldAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addSource(writer, "source-b1", "B-1", "source");
            addTarget(writer, "target-b1", "b1");
            addTarget(writer, "unrelated", "z9");

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var join =
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM,
                                TO,
                                analyzer,
                                new TermQuery(new Term(BUCKET, "source")),
                                searcher);
                var baseline = scoresById(searcher, join);
                assertEquals(Set.of("target-b1"), baseline.keySet());

                var weight = join.createWeight(searcher, ScoreMode.TOP_SCORES, 3f);
                var leaf = reader.leaves().getFirst();
                assertTrue(weight.isCacheable(leaf));
                var scorer = weight.scorer(leaf);
                int doc = scorer.iterator().nextDoc();

                assertEquals(docId(searcher, "target-b1"), leaf.docBase + doc);
                assertEquals(baseline.get("target-b1") * 3f, scorer.score(), 0.00001f);
                assertTrue(
                        "the competitive-score ceiling must not discard the matching target",
                        scorer.getMaxScore(doc) >= scorer.score());
            }
        }
    }

    private static MontyNormalizingTermsIncludingScoreQuery singleKeyJoin(
            float[] scores, Query source) {
        var keys = new BytesRefHash();
        keys.add(new BytesRef("target"));
        return new MontyNormalizingTermsIncludingScoreQuery(
                TO, keys, scores, FROM, source, new Object());
    }

    private static MontyNormalizingTermsIncludingScoreQuery accountingProbe(
            String from, String to, int keyCount) {
        var keys = new BytesRefHash();
        var scores = new float[keyCount];
        for (int i = 0; i < keyCount; i++) {
            keys.add(new BytesRef("target" + i));
            scores[i] = 1f;
        }
        return new MontyNormalizingTermsIncludingScoreQuery(
                to, keys, scores, from, new TermQuery(new Term(BUCKET, "source")), new Object());
    }

    public void testJoinAnalysisEndsItsTokenStreamBeforeClose() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer indexAnalyzer = new JoinFieldAnalyzer();
                IndexWriter writer =
                        new IndexWriter(directory, newIndexWriterConfig(indexAnalyzer))) {
            addSource(writer, "source-b1", "B-1", "source");
            addTarget(writer, "target-b1", "b1");

            try (DirectoryReader reader = DirectoryReader.open(writer);
                    var queryAnalyzer = new EndCheckingJoinFieldAnalyzer()) {
                IndexSearcher searcher = new IndexSearcher(reader);
                Query joinQuery =
                        MontyNormalizingJoinUtil.createJoinQuery(
                                FROM,
                                TO,
                                queryAnalyzer,
                                new TermQuery(new Term(BUCKET, "source")),
                                searcher);

                assertEquals(Set.of("target-b1"), scoresById(searcher, joinQuery).keySet());
                assertTrue(queryAnalyzer.lastTokenStreamWasClosed());
            }
        }
    }

    public void testAnalyzerMustProduceExactlyOneJoinTerm() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addSource(writer, "source-empty", "", "empty");
            addSource(writer, "source-multiple", "two tokens", "multiple");

            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                IndexSearcher searcher = new IndexSearcher(reader);
                IllegalStateException noTerms =
                        expectThrows(
                                IllegalStateException.class,
                                () ->
                                        MontyNormalizingJoinUtil.createJoinQuery(
                                                FROM,
                                                TO,
                                                analyzer,
                                                new TermQuery(new Term(BUCKET, "empty")),
                                                searcher));
                assertTrue(noTerms.getMessage().contains("produced zero tokens"));

                IllegalStateException multipleTerms =
                        expectThrows(
                                IllegalStateException.class,
                                () ->
                                        MontyNormalizingJoinUtil.createJoinQuery(
                                                FROM,
                                                TO,
                                                analyzer,
                                                new TermQuery(new Term(BUCKET, "multiple")),
                                                searcher));
                assertTrue(multipleTerms.getMessage().contains("produced multiple tokens"));
            }
        }
    }

    private static Query sourceQuery(
            float lowBoost,
            float highBoost,
            float middleBoost,
            float otherBoost,
            float missingBoost) {
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        addSourceClause(query, "low", lowBoost);
        addSourceClause(query, "high", highBoost);
        addSourceClause(query, "middle", middleBoost);
        addSourceClause(query, "other", otherBoost);
        addSourceClause(query, "missing", missingBoost);
        return query.build();
    }

    private static void addSourceClause(BooleanQuery.Builder query, String bucket, float boost) {
        query.add(
                new BoostQuery(new TermQuery(new Term(BUCKET, bucket)), boost),
                BooleanClause.Occur.SHOULD);
    }

    private static void addSource(IndexWriter writer, String id, String rawJoinValue, String bucket)
            throws IOException {
        Document document = new Document();
        document.add(new StringField(ID, id, Field.Store.YES));
        document.add(new SortedDocValuesField(FROM, new BytesRef(rawJoinValue)));
        document.add(new SortedDocValuesField(ALIAS_FROM, new BytesRef(rawJoinValue)));
        document.add(new StringField(BUCKET, bucket, Field.Store.NO));
        writer.addDocument(document);
    }

    private static void addSourceWithoutJoinValue(IndexWriter writer, String id, String bucket)
            throws IOException {
        Document document = new Document();
        document.add(new StringField(ID, id, Field.Store.YES));
        document.add(new StringField(BUCKET, bucket, Field.Store.NO));
        writer.addDocument(document);
    }

    private static void addTarget(IndexWriter writer, String id, String joinValue)
            throws IOException {
        Document document = new Document();
        document.add(new StringField(ID, id, Field.Store.YES));
        document.add(new TextField(TO, joinValue, Field.Store.NO));
        document.add(new TextField(ALIAS_TO, joinValue, Field.Store.NO));
        writer.addDocument(document);
    }

    private static void addTargetWithoutValue(IndexWriter writer, String id) throws IOException {
        Document document = new Document();
        document.add(new StringField(ID, id, Field.Store.YES));
        writer.addDocument(document);
    }

    private static Map<String, Float> scoresById(IndexSearcher searcher, Query query)
            throws IOException {
        TopDocs topDocs = searcher.search(query, 20);
        Map<String, Float> scores = new HashMap<>();
        for (var hit : topDocs.scoreDocs) {
            scores.put(searcher.storedFields().document(hit.doc).get(ID), hit.score);
        }
        return scores;
    }

    private static int docId(IndexSearcher searcher, String id) throws IOException {
        return searcher.search(new TermQuery(new Term(ID, id)), 1).scoreDocs[0].doc;
    }

    private static final class JoinFieldAnalyzer extends Analyzer {
        @Override
        protected TokenStreamComponents createComponents(String fieldName) {
            Tokenizer tokenizer = new KeywordTokenizer();
            TokenStream tokens = new LowerCaseFilter(tokenizer);
            if (TO.equals(fieldName)) {
                tokens = new RemoveHyphensFilter(tokens);
            }
            return new TokenStreamComponents(tokenizer, tokens);
        }
    }

    private static final class EndCheckingJoinFieldAnalyzer extends Analyzer {
        private EndCheckingTokenStream lastTokenStream;

        @Override
        protected TokenStreamComponents createComponents(String fieldName) {
            Tokenizer tokenizer = new KeywordTokenizer();
            TokenStream tokens = new LowerCaseFilter(tokenizer);
            if (TO.equals(fieldName)) {
                tokens = new RemoveHyphensFilter(tokens);
            }
            lastTokenStream = new EndCheckingTokenStream(tokens);
            return new TokenStreamComponents(tokenizer, lastTokenStream);
        }

        boolean lastTokenStreamWasClosed() {
            return lastTokenStream != null && lastTokenStream.closed;
        }
    }

    private static final class EndCheckingTokenStream extends TokenFilter {
        private boolean reset;
        private boolean ended;
        private boolean closed;

        EndCheckingTokenStream(TokenStream input) {
            super(input);
        }

        @Override
        public void reset() throws IOException {
            super.reset();
            reset = true;
            ended = false;
            closed = false;
        }

        @Override
        public boolean incrementToken() throws IOException {
            if (!reset) {
                throw new IllegalStateException("reset() must precede token iteration");
            }
            return input.incrementToken();
        }

        @Override
        public void end() throws IOException {
            super.end();
            ended = true;
        }

        @Override
        public void close() throws IOException {
            super.close();
            closed = true;
            if (!ended) {
                throw new IllegalStateException("end() must precede close()");
            }
        }
    }

    private static final class RemoveHyphensFilter extends TokenFilter {
        private final CharTermAttribute term = addAttribute(CharTermAttribute.class);

        RemoveHyphensFilter(TokenStream input) {
            super(input);
        }

        @Override
        public boolean incrementToken() throws IOException {
            if (!input.incrementToken()) {
                return false;
            }
            String normalized = term.toString().replace("-", "");
            term.setEmpty().append(normalized);
            return true;
        }
    }
}
