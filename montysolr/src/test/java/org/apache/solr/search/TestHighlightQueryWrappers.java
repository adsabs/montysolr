package org.apache.solr.search;

import com.sun.management.ThreadMXBean;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.DoubleValuesSource;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.SecondOrderCollectorTopN;
import org.apache.lucene.search.SecondOrderQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestHighlightQueryWrappers extends LuceneTestCase {
    public void testFunctionAndBoostWrappersKeepTheirScoringAfterRemovingTopN() throws Exception {
        var probe = term("probe");
        var value = DoubleValuesSource.constant(3);
        Query query = FunctionScoreQuery.boostByValue(new BoostQuery(top(probe), 2f), value);
        Query expected = FunctionScoreQuery.boostByValue(new BoostQuery(probe, 2f), value);
        assertHighlightScores(query, expected, Set.of("both", "probe-only"));
    }

    public void testConstantScoreUnwrapsTheCollectorWithoutChangingItsScoring() throws Exception {
        var probe = term("probe");
        assertHighlightScores(
                new ConstantScoreQuery(top(probe)),
                new ConstantScoreQuery(probe),
                Set.of("both", "probe-only"));
    }

    public void testPlainConstantScoreStillProvidesAHighlightQuery() throws Exception {
        Query original = new ConstantScoreQuery(term("probe"));
        assertHighlightScores(original, original, Set.of("both", "probe-only"));
    }

    public void testDismaxRetainsTheOtherClauseAndItsTieContribution() throws Exception {
        var probe = term("probe");
        var nebula = term("nebula");
        assertHighlightScores(
                new DisjunctionMaxQuery(List.of(top(probe), nebula), 0.6f),
                new DisjunctionMaxQuery(List.of(probe, nebula), 0.6f),
                Set.of("both", "probe-only", "nebula-only"));
    }

    public void testPlainWeightedClausesDoNotAllocateReplacementWrappersForHighlighting() {
        var management = ManagementFactory.getThreadMXBean();
        assumeTrue(
                "requires JVM per-thread allocation counters",
                management instanceof ThreadMXBean bean
                        && bean.isThreadAllocatedMemorySupported()
                        && bean.isThreadAllocatedMemoryEnabled());
        var counter = (ThreadMXBean) management;
        int clauses = 128;
        var bare = new ArrayList<Query>(clauses);
        var weighted = new ArrayList<Query>(clauses);
        var scale = DoubleValuesSource.constant(3);
        for (int i = 0; i < clauses; i++) {
            var term = term("probe" + i);
            bare.add(term);
            weighted.add(
                    FunctionScoreQuery.boostByValue(
                            new BoostQuery(new ConstantScoreQuery(term), 2f), scale));
        }
        var baseline = new DisjunctionMaxQuery(bare, 0.6f);
        var query = new DisjunctionMaxQuery(weighted, 0.6f);
        long minimumExtra = Long.MAX_VALUE;
        for (int i = 0; i < 6; i++) {
            long before = counter.getCurrentThreadAllocatedBytes();
            var plainHighlight = AqpAdsabsQParser.unwrapHighlightQuery(baseline);
            long bareAllocation = counter.getCurrentThreadAllocatedBytes() - before;

            before = counter.getCurrentThreadAllocatedBytes();
            var weightedHighlight = AqpAdsabsQParser.unwrapHighlightQuery(query);
            long extra = counter.getCurrentThreadAllocatedBytes() - before - bareAllocation;
            minimumExtra = Math.min(minimumExtra, extra);
            assertEquals(baseline, plainHighlight);
            assertEquals(query, weightedHighlight);
        }
        assertTrue(
                "unchanged clauses allocated " + minimumExtra + " extra bytes while unwrapping",
                minimumExtra < clauses * 8L);
    }

    private void assertHighlightScores(Query query, Query expected, Set<String> expectedIds)
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            writer.addDocument(doc("both", "probe nebula"));
            writer.addDocument(doc("probe-only", "probe"));
            writer.addDocument(doc("nebula-only", "nebula"));
            writer.addDocument(doc("decoy", "galaxy"));
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var scores = scores(searcher, AqpAdsabsQParser.unwrapHighlightQuery(query));
                assertEquals(expectedIds, scores.keySet());
                assertEquals(scores(searcher, expected), scores);
            }
        }
    }

    private static Document doc(String id, String title) {
        var document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(new TextField("title", title, Field.Store.NO));
        return document;
    }

    private static Map<String, Float> scores(IndexSearcher searcher, Query query)
            throws IOException {
        var scores = new HashMap<String, Float>();
        for (var hit : searcher.search(query, 4).scoreDocs) {
            scores.put(searcher.storedFields().document(hit.doc).get("id"), hit.score);
        }
        return scores;
    }

    private static TermQuery term(String term) {
        return new TermQuery(new Term("title", term));
    }

    private static SecondOrderQuery top(Query query) {
        return new SecondOrderQuery(query, new SecondOrderCollectorTopN(1));
    }
}
