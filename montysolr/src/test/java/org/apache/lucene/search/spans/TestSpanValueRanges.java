package org.apache.lucene.search.spans;

import com.sun.management.ThreadMXBean;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.core.StopFilter;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.PostingsEnum;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.Terms;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.queries.spans.FilterSpans;
import org.apache.lucene.queries.spans.SpanMultiTermQueryWrapper;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.queries.spans.SpanWeight;
import org.apache.lucene.queries.spans.Spans;
import org.apache.lucene.queryparser.flexible.aqp.builders.SpanConverter;
import org.apache.lucene.queryparser.flexible.aqp.builders.SpanConverterContainer;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.BytesRef;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.WeakHashMap;

public class TestSpanValueRanges extends LuceneTestCase {
    private static final String VALUES = "values";

    public void testNegativeOffsetsAreRelativeToEachDocumentsStoredValueCount() throws Exception {
        withIndex(
                (searcher, analyzer) -> {
                    assertHits(
                            searcher,
                            range(term("probe"), -1, -1, analyzer),
                            "last",
                            "single",
                            "twice");
                    assertHits(
                            searcher,
                            range(term("probe"), -2, -2, analyzer),
                            "first",
                            "single",
                            "twice");
                });
    }

    public void testRangeStopsScanningAtTheFirstUnstoredTailPosition() throws Exception {
        var document = new Document();
        document.add(new TextField(VALUES, "probe", Field.Store.YES));
        document.add(new TextField(VALUES, "probe ".repeat(64), Field.Store.NO));

        assertPrunedAfterSingleMatch(document, -1, -1, 0);
    }

    public void testRangeStopsScanningOnceAPostingStartsBeyondItsLastValue() throws Exception {
        var document = new Document();
        for (String value :
                new String[] {
                    "before", "probe", "in range", "exclusive end", "probe ".repeat(64)
                }) {
            document.add(new TextField(VALUES, value, Field.Store.YES));
        }

        assertPrunedAfterSingleMatch(document, -4, -3, 1);
    }

    private void assertPrunedAfterSingleMatch(Document document, int start, int end, int position)
            throws IOException {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            writer.addDocument(document);
            try (var reader = DirectoryReader.open(writer)) {
                var query =
                        new SpanNegativeIndexRangeQuery(
                                term("probe"), VALUES, start, end, analyzer) {
                            private int candidates;

                            @Override
                            protected FilterSpans.AcceptStatus acceptPosition(
                                    Spans spans, Document stored, PositionState state)
                                    throws IOException {
                                candidates++;
                                return super.acceptPosition(spans, stored, state);
                            }
                        };
                var weight =
                        query.createWeight(
                                new IndexSearcher(reader), ScoreMode.COMPLETE_NO_SCORES, 1f);
                var spans =
                        weight.getSpans(reader.leaves().getFirst(), SpanWeight.Postings.POSITIONS);
                assertEquals(0, spans.nextDoc());
                assertEquals(position, spans.nextStartPosition());
                assertEquals(Spans.NO_MORE_POSITIONS, spans.nextStartPosition());
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, spans.nextDoc());
                assertTrue(
                        "range scanned " + query.candidates + " candidates past its usable values",
                        query.candidates <= 2);
            }
        }
    }

    public void testEqualWidthValueRangesReuseScratchAcrossDocuments() throws Exception {
        var counter = allocationCounter();
        int valueCount = 192;
        int rounds = 48;

        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(1000)
                                        .setRAMBufferSizeMB(16))) {
            var values = new String[valueCount];
            Arrays.fill(values, "padding");
            values[valueCount - 1] = "probe";
            add(writer, "last", Field.Store.YES, values);
            values[valueCount - 1] = "padding";
            values[valueCount - 2] = "probe";
            add(writer, "earlier", Field.Store.YES, values);

            try (var reader = DirectoryReader.open(writer)) {
                var leaf = reader.leaves().getFirst();
                var term = term("probe");
                var query = new SpanNegativeIndexRangeQuery(term, VALUES, -1, -1, analyzer);
                var weight =
                        term.createWeight(
                                new IndexSearcher(reader), ScoreMode.COMPLETE_NO_SCORES, 1f);
                var last = weight.getSpans(leaf, SpanWeight.Postings.POSITIONS);
                var earlier = weight.getSpans(leaf, SpanWeight.Postings.POSITIONS);
                assertEquals(0, last.nextDoc());
                assertEquals(1, earlier.advance(1));
                assertNotEquals(Spans.NO_MORE_POSITIONS, last.nextStartPosition());
                assertNotEquals(Spans.NO_MORE_POSITIONS, earlier.nextStartPosition());
                var stored = reader.storedFields();
                var lastDoc = stored.document(0);
                var earlierDoc = stored.document(1);

                // Compare the same prepared matches with and without reusing an iterator's state.
                rangeAllocation(
                        counter, query, last, lastDoc, earlier, earlierDoc, rounds, false, rounds);
                rangeAllocation(
                        counter, query, last, lastDoc, earlier, earlierDoc, rounds, true, rounds);
                long fresh =
                        rangeAllocation(
                                counter,
                                query,
                                last,
                                lastDoc,
                                earlier,
                                earlierDoc,
                                rounds,
                                false,
                                rounds);
                long reused =
                        rangeAllocation(
                                counter,
                                query,
                                last,
                                lastDoc,
                                earlier,
                                earlierDoc,
                                rounds,
                                true,
                                rounds);
                long minSavings = (long) Integer.BYTES * valueCount * rounds;
                assertTrue(
                        "reusing span state allocated "
                                + reused
                                + " bytes versus "
                                + fresh
                                + " without reuse",
                        fresh - reused >= minSavings);
            }
        }
    }

    public void testUnstoredValuesNeedNoScratchEvenOnTheFirstMatchInAnIterator() throws Exception {
        var counter = allocationCounter();
        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(1000)
                                        .setRAMBufferSizeMB(16))) {
            add(writer, "first", Field.Store.NO, "probe");
            add(writer, "second", Field.Store.NO, "probe");

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var term = term("probe");
                var query = new SpanNegativeIndexRangeQuery(term, VALUES, -1, -1, analyzer);
                var leaf = reader.leaves().getFirst();
                var weight = term.createWeight(searcher, ScoreMode.COMPLETE_NO_SCORES, 1f);
                var first = weight.getSpans(leaf, SpanWeight.Postings.POSITIONS);
                var second = weight.getSpans(leaf, SpanWeight.Postings.POSITIONS);
                assertEquals(0, first.nextDoc());
                assertEquals(1, second.advance(1));
                assertEquals(0, first.nextStartPosition());
                assertEquals(0, second.nextStartPosition());
                var stored = reader.storedFields();
                var firstDoc = stored.document(0);
                var secondDoc = stored.document(1);

                int rounds = 512;
                long excess = Long.MAX_VALUE;
                for (int sample = 0; sample < 5; sample++) {
                    long fresh =
                            rangeAllocation(
                                    counter, query, first, firstDoc, second, secondDoc, rounds,
                                    false, 0);
                    long reused =
                            rangeAllocation(
                                    counter, query, first, firstDoc, second, secondDoc, rounds,
                                    true, 0);
                    excess = Math.min(excess, fresh - reused);
                }
                // Iterator states were allocated before sampling; there are no stored positions to
                // buffer.
                assertTrue(
                        "fresh iterators allocated " + excess + " unnecessary bytes",
                        excess < (long) 16 * rounds);
            }
        }
    }

    private static ThreadMXBean allocationCounter() {
        var management = ManagementFactory.getThreadMXBean();
        assumeTrue(
                "requires JVM per-thread allocation counters",
                management instanceof ThreadMXBean bean
                        && bean.isThreadAllocatedMemorySupported()
                        && bean.isThreadAllocatedMemoryEnabled());
        return (ThreadMXBean) management;
    }

    private static long rangeAllocation(
            ThreadMXBean counter,
            SpanNegativeIndexRangeQuery query,
            Spans last,
            Document lastDoc,
            Spans earlier,
            Document earlierDoc,
            int rounds,
            boolean reuse,
            int expectedLastMatches)
            throws IOException {
        var states = new SpanPositionAndDocumentQuery.PositionState[rounds];
        if (reuse) {
            Arrays.fill(states, query.createPositionState());
        } else {
            Arrays.setAll(states, i -> query.createPositionState());
        }
        int lastMatches = 0;
        int earlierMatches = 0;
        long before = counter.getCurrentThreadAllocatedBytes();
        for (var state : states) {
            if (query.acceptPosition(last, lastDoc, state) == FilterSpans.AcceptStatus.YES) {
                lastMatches++;
            }
            if (query.acceptPosition(earlier, earlierDoc, state) == FilterSpans.AcceptStatus.YES) {
                earlierMatches++;
            }
        }
        long allocated = counter.getCurrentThreadAllocatedBytes() - before;
        assertEquals(expectedLastMatches, lastMatches);
        assertEquals(0, earlierMatches);
        return allocated;
    }

    public void testCustomSpanFilterCanKeepIndependentFirstMatchesPerIterator() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "first", Field.Store.YES, "probe");
            add(writer, "second", Field.Store.YES, "probe");
            writer.forceMerge(1);

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var query = new FirstMatchingDocumentQuery(term("probe"));
                var weight = query.createWeight(searcher, ScoreMode.COMPLETE_NO_SCORES, 1f);
                var segment = reader.leaves().getFirst();
                var beginning = weight.getSpans(segment, SpanWeight.Postings.POSITIONS);
                var resumed = weight.getSpans(segment, SpanWeight.Postings.POSITIONS);
                assertEquals(0, beginning.nextDoc());
                assertEquals(1, resumed.advance(1));
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, beginning.nextDoc());
            }
        }
    }

    private static final class FirstMatchingDocumentQuery extends SpanPositionAndDocumentQuery {
        // Keep the first accepted document for each independently positioned span traversal.
        private final WeakHashMap<PositionState, Integer> firstMatch = new WeakHashMap<>();

        private FirstMatchingDocumentQuery(SpanQuery match) {
            super(match);
        }

        @Override
        protected FilterSpans.AcceptStatus acceptPosition(
                Spans spans, Document document, PositionState state) {
            int first = firstMatch.computeIfAbsent(state, key -> spans.docID());
            return first == spans.docID()
                    ? FilterSpans.AcceptStatus.YES
                    : FilterSpans.AcceptStatus.NO_MORE_IN_CURRENT_DOC;
        }

        @Override
        public void visit(QueryVisitor visitor) {
            getMatch().visit(visitor);
        }

        @Override
        public String toString(String field) {
            return "firstMatchingDocument(" + getMatch().toString(field) + ")";
        }
    }

    public void testPositionFilterPreservesTheCacheabilityOfItsUnderlyingSpan() throws Exception {
        withIndex(
                (searcher, analyzer) -> {
                    var converter = new SpanConverter();
                    converter.setWrapNonConvertible(true);
                    var ignored =
                            converter.getSpanQuery(
                                    new SpanConverterContainer(
                                            new MatchNoDocsQuery("no supported span"), 0, true));
                    var emptyRange = range(ignored, -1, -1, analyzer);
                    var termRange = range(term("probe"), -1, -1, analyzer);
                    for (var leaf : searcher.getIndexReader().leaves()) {
                        assertFalse(
                                ignored.createWeight(searcher, ScoreMode.COMPLETE_NO_SCORES, 1f)
                                        .isCacheable(leaf));
                        assertFalse(
                                emptyRange
                                        .createWeight(searcher, ScoreMode.COMPLETE_NO_SCORES, 1f)
                                        .isCacheable(leaf));
                        assertTrue(
                                termRange
                                        .createWeight(searcher, ScoreMode.COMPLETE_NO_SCORES, 1f)
                                        .isCacheable(leaf));
                    }
                    assertEquals(0, new IndexSearcher(searcher.getIndexReader()).count(emptyRange));
                    assertHits(searcher, termRange, "last", "single", "twice");
                });
    }

    public void testPositionLookupCanGrowFromOneStoredValueToSeveralInTheSameLeaf()
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "one-value", Field.Store.YES, "probe");
            add(writer, "many-values", Field.Store.YES, "lead", "middle", "another", "probe");
            add(writer, "wrong-value", Field.Store.YES, "probe", "middle", "another", "tail");
            writer.forceMerge(1);

            try (var reader = DirectoryReader.open(writer)) {
                assertHits(
                        newSearcher(reader),
                        range(term("probe"), -1, -1, analyzer),
                        "one-value",
                        "many-values");
            }
        }
    }

    public void testRangeClipsAnOverNegativeStartButNotAnOverNegativeEnd() throws Exception {
        withIndex(
                (searcher, analyzer) -> {
                    assertHits(
                            searcher,
                            range(term("probe"), -9, -1, analyzer),
                            "first",
                            "last",
                            "single",
                            "twice");
                    assertHits(searcher, range(term("probe"), -9, -9, analyzer));
                    assertHits(searcher, range(term("probe"), 0, -2, analyzer), "first", "twice");
                    assertHits(searcher, range(term("probe"), 0, -4, analyzer));
                });
    }

    public void testRangeFiltersBothEndsOfACrossValueSpan() throws Exception {
        withIndex(
                (searcher, analyzer) -> {
                    var span =
                            new SpanNearQuery(
                                    new SpanQuery[] {term("joint"), term("edge")}, 3, true);
                    assertHits(searcher, span, "cross", "inside");
                    assertHits(searcher, range(span, 1, -1, analyzer), "inside");
                    assertHits(searcher, range(span, 0, 1, analyzer));
                    assertHits(searcher, range(span, 0, -1, analyzer), "cross", "inside");
                });
    }

    public void testConvertedPhraseSlopKeepsAnExpandedHitInTheLastStoredValue() throws Exception {
        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "first-value", Field.Store.YES, "alpha x y beta", "noise");
            add(writer, "last-value", Field.Store.YES, "noise", "alpha x y beta");
            add(writer, "too-far", Field.Store.YES, "noise", "alpha x y z beta");

            var phrase =
                    new PhraseQuery.Builder()
                            .add(new Term(VALUES, "alpha"), 0)
                            .add(new Term(VALUES, "beta"), 2)
                            .setSlop(1)
                            .build();
            var converted =
                    new SpanConverter().getSpanQuery(new SpanConverterContainer(phrase, 0, true));
            var lastValue = range(converted, -1, -1, analyzer);

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                assertHits(searcher, converted, "first-value", "last-value");
                assertHits(searcher, lastValue, "last-value");
            }
        }
    }

    public void testExclusiveEndIncludesTheLastSelectedValueOnly() throws Exception {
        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "last-included", Field.Store.YES, "warm", "selected", "cold");
            add(writer, "first-excluded", Field.Store.YES, "warm", "cold", "selected");
            add(writer, "beyond-end", Field.Store.YES, "warm", "cold", "cool", "selected");

            try (var reader = DirectoryReader.open(writer)) {
                assertHits(
                        newSearcher(reader),
                        range(term("selected"), 0, 2, analyzer),
                        "last-included");
            }
        }
    }

    public void testRangeStartRejectsSpansEntirelyBeforeItsFirstValue() throws Exception {
        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "before-start", Field.Store.YES, "selected", "middle", "last");
            add(writer, "at-start", Field.Store.YES, "first", "middle", "selected");

            try (var reader = DirectoryReader.open(writer)) {
                assertHits(
                        newSearcher(reader), range(term("selected"), 2, 3, analyzer), "at-start");
            }
        }
    }

    public void testIndexedButUnstoredValuesCannotSupplyAnOrdinal() throws Exception {
        withIndex(
                (searcher, analyzer) -> {
                    assertHits(searcher, term("notstored"), "unstored");
                    assertHits(searcher, range(term("notstored"), -1, -1, analyzer));
                });
    }

    public void testEmptyAndStopwordOnlyValuesStillCountTowardNegativeOrdinals() throws Exception {
        try (var directory = newDirectory();
                var analyzer = stopWordAnalyzerWithGap();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "empty", Field.Store.YES, "probe", "", "tail");
            add(writer, "stopword", Field.Store.YES, "probe", "the", "tail");
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                assertHits(searcher, range(term("probe"), -2, -2, analyzer));
                assertHits(searcher, range(term("probe"), -3, -3, analyzer), "empty", "stopword");
                assertHits(searcher, range(term("tail"), -1, -1, analyzer), "empty", "stopword");
            }
        }
    }

    public void testGapSpanDoesNotHideLaterHitAtIndependentlyIndexedValuePosition()
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            var document = new Document();
            document.add(new StringField("id", "gap", Field.Store.YES));
            document.add(new StoredField(VALUES, "first"));
            document.add(new StoredField(VALUES, new BytesRef("opaque")));
            document.add(new StoredField(VALUES, "last"));
            document.add(
                    new Field(
                            VALUES,
                            new PositionedTokenStream(
                                    new String[] {"probe", "probe"}, new int[] {3, 5}),
                            TextField.TYPE_NOT_STORED));
            writer.addDocument(document);

            var noTokens = new Document();
            noTokens.add(new StringField("id", "no-tokens", Field.Store.YES));
            noTokens.add(new StoredField(VALUES, ""));
            noTokens.add(new StoredField(VALUES, ""));
            noTokens.add(
                    new Field(
                            VALUES,
                            new PositionedTokenStream(new String[] {"probe"}, new int[] {1}),
                            TextField.TYPE_NOT_STORED));
            writer.addDocument(noTokens);

            try (var reader = DirectoryReader.open(writer)) {
                var leafReader = reader.leaves().get(0).reader();
                Terms terms = leafReader.terms(VALUES);
                assertNotNull(terms);
                TermsEnum termsEnum = terms.iterator();
                assertTrue(termsEnum.seekExact(new BytesRef("probe")));
                PostingsEnum postings = termsEnum.postings(null, PostingsEnum.POSITIONS);
                assertEquals(0, postings.nextDoc());
                assertEquals(2, postings.freq());
                assertEquals(2, postings.nextPosition());
                assertEquals(7, postings.nextPosition());
                assertEquals(1, postings.nextDoc());
                assertEquals(1, postings.freq());
                assertEquals(0, postings.nextPosition());
                assertEquals(PostingsEnum.NO_MORE_DOCS, postings.nextDoc());

                assertHits(newSearcher(reader), range(term("probe"), -1, -1, analyzer), "gap");
            }
        }
    }

    public void testNegativeOffsetsUsePerDocumentValueCountsAcrossLeaves() throws Exception {
        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            add(writer, "short", Field.Store.YES, "probe", "tail");
            writer.commit();
            add(writer, "long", Field.Store.YES, "warm", "cold", "probe", "tail");
            add(writer, "short-again", Field.Store.YES, "probe", "tail");
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                assertTrue(reader.leaves().size() > 1);
                var searcher = newSearcher(reader);
                assertHits(
                        searcher,
                        range(term("probe"), -2, -2, analyzer),
                        "short",
                        "long",
                        "short-again");
                assertHits(searcher, range(term("probe"), -1, -1, analyzer));
            }
        }
    }

    public void testRangeEqualityDistinguishesSearchTermsAndValuePolicies() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer();
                var alternate = new WhitespaceAnalyzer()) {
            var query = range(term("probe"), -2, -1, analyzer);
            var same = range(term("probe"), -2, -1, analyzer);
            assertEquals(query, same);
            assertEquals(query.hashCode(), same.hashCode());
            assertNotEquals(query, new MatchAllDocsQuery());
            assertNotEquals(query, range(term("other"), -2, -1, analyzer));
            assertNotEquals(query, range(term("probe"), -1, -1, analyzer));
            assertNotEquals(query, range(term("probe"), -2, 1, analyzer));
            assertNotEquals(query, range(term("probe"), -2, -1, alternate));
            assertNotEquals(
                    query,
                    new SpanNegativeIndexRangeQuery(
                            term("probe"), "stored_alias", -2, -1, analyzer));
        }
    }

    public void testOverlappingRangeCacheKeysDoNotCollapseIntoASmallNumberOfHashes()
            throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var probe = term("probe");
            Set<Integer> hashes = new HashSet<>();
            for (int start = -32; start < -16; start++) {
                for (int end = -16; end < 0; end++) {
                    hashes.add(range(probe, start, end, analyzer).hashCode());
                }
            }
            assertTrue(
                    "256 distinct ordinal ranges collapsed to " + hashes.size() + " hashes",
                    hashes.size() >= 240);
        }
    }

    public void testRangesThatBroadenBothBoundsKeepSeparateCacheBuckets() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var probe = term("probe");
            Set<Integer> hashes = new HashSet<>();
            for (int i = 0; i < 16; i++) {
                hashes.add(range(probe, -512 + i, -512 + 31 * i, analyzer).hashCode());
            }
            assertTrue(
                    "16 widening ordinal ranges collapsed into " + hashes.size() + " hashes",
                    hashes.size() >= 14);
        }
    }

    public void testDifferentStoredFieldsAloneKeepRangeCacheKeysDistributed() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var probe = term("probe");
            Set<Integer> hashes = new HashSet<>();
            for (char suffix = 'a'; suffix <= 'z'; suffix++) {
                var range =
                        new SpanNegativeIndexRangeQuery(
                                probe, "stored_profile_" + suffix, -2, -1, analyzer);
                hashes.add(range.hashCode());
            }
            assertTrue(
                    "26 stored fields collapsed into " + hashes.size() + " hashes",
                    hashes.size() >= 24);
        }
    }

    public void testStoredFieldAndStartOffsetCanBothContributeToCacheDistribution()
            throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var probe = term("probe");
            Set<Integer> hashes = new HashSet<>();
            for (int i = 0; i < 16; i++) {
                var range =
                        new SpanNegativeIndexRangeQuery(
                                probe,
                                "stored_profile_" + (char) ('a' + i),
                                -512 + 31 * i,
                                -1,
                                analyzer);
                hashes.add(range.hashCode());
            }
            assertTrue(
                    "16 distinct field/offset pairs collapsed into " + hashes.size() + " hashes",
                    hashes.size() >= 14);
        }
    }

    public void testChangingTheInnerSpanKeepsFixedRangeCacheKeysDistributed() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            Set<Integer> hashes = new HashSet<>();
            for (int i = 0; i < 64; i++) {
                int ordinal = i;
                var probe =
                        new SpanTermQuery(new Term(VALUES, "source" + i)) {
                            @Override
                            public int hashCode() {
                                return ordinal;
                            }
                        };
                hashes.add(range(probe, -2, -1, analyzer).hashCode());
            }

            assertTrue(
                    "64 distinct source spans collapsed into " + hashes.size() + " hashes",
                    hashes.size() >= 60);
        }
    }

    public void testDifferentRangeBoundsAndAnalyzerGapPoliciesKeepDistributedKeys()
            throws Exception {
        var probe = term("probe");
        Set<Integer> hashes = new HashSet<>();
        for (int i = 0; i < 16; i++) {
            int gap = 31 * i;
            try (var analyzer =
                    new Analyzer() {
                        @Override
                        protected TokenStreamComponents createComponents(String fieldName) {
                            return new TokenStreamComponents(new WhitespaceTokenizer());
                        }

                        @Override
                        public int getPositionIncrementGap(String fieldName) {
                            return gap;
                        }

                        @Override
                        public int hashCode() {
                            return gap;
                        }
                    }) {
                hashes.add(range(probe, -32, -16 + i, analyzer).hashCode());
            }
        }

        assertTrue(
                "16 range and gap policies collapsed into " + hashes.size() + " hashes",
                hashes.size() >= 14);
    }

    public void testDiagnosticQueryPreservesSignedOffsetsAndFieldIdentity() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query = range(term("probe"), -3, -1, analyzer);
            assertEquals("spanNegativeIndexRange(values:probe, -3, -1)", query.toString());
            assertEquals("spanNegativeIndexRange(probe, -3, -1)", query.toString(VALUES));
        }
    }

    public void testVisitorCanCollectTermsFromTheConstrainedSpan() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query = range(term("probe"), -2, -1, analyzer);
            Set<Term> terms = new HashSet<>();
            query.visit(QueryVisitor.termCollector(terms));
            assertEquals(Set.of(new Term(VALUES, "probe")), terms);
        }
    }

    public void testRewritingAPrefixSpanRetainsTheStoredValueRestriction() throws Exception {
        withIndex(
                (searcher, analyzer) -> {
                    var prefix =
                            new SpanMultiTermQueryWrapper<>(
                                    new PrefixQuery(new Term(VALUES, "pro")));
                    var filter = new SpanNegativeIndexRangeQuery(prefix, VALUES, -1, -1, analyzer);
                    var stable = range(term("probe"), -1, -1, analyzer);
                    assertSame(stable, stable.rewrite(searcher.getIndexReader()));

                    var rewritten = (SpanPositionAndDocumentQuery) searcher.rewrite(filter);
                    assertNotSame(filter, rewritten);
                    assertSame(prefix, filter.getMatch());
                    assertNotSame(prefix, rewritten.getMatch());
                    assertSame(rewritten, rewritten.rewrite(searcher.getIndexReader()));
                    assertHits(searcher, rewritten, "last", "single", "twice");
                });
    }

    public void testNestedValueRangeRetainsBothTermsForProximityScoring() throws Exception {
        withIndex(
                (searcher, analyzer) -> {
                    var ordinary =
                            new SpanNearQuery(
                                    new SpanQuery[] {term("joint"), term("edge")}, 3, true);
                    var constrained =
                            new SpanNearQuery(
                                    new SpanQuery[] {
                                        range(term("joint"), -1, -1, analyzer), term("edge")
                                    },
                                    3,
                                    true);

                    var hits = searcher.search(constrained, 10).scoreDocs;
                    assertEquals(1, hits.length);
                    var hit = hits[0];
                    assertEquals("inside", searcher.storedFields().document(hit.doc).get("id"));
                    var ordinaryScore = searcher.explain(ordinary, hit.doc);
                    assertTrue(ordinaryScore.isMatch());
                    assertEquals(ordinaryScore.getValue().floatValue(), hit.score, 0.000001f);
                });
    }

    public void testStoredValueConstraintOverCacheableTermsIsCacheablePerLeaf() throws Exception {
        withIndex(
                (searcher, analyzer) -> {
                    var query = range(term("probe"), -1, -1, analyzer);
                    var weight = searcher.createWeight(query, ScoreMode.COMPLETE_NO_SCORES, 1f);
                    for (var leaf : searcher.getIndexReader().leaves()) {
                        assertTrue(
                                "stored values and postings are fixed for this leaf",
                                weight.isCacheable(leaf));
                    }
                });
    }

    private static SpanTermQuery term(String text) {
        return new SpanTermQuery(new Term(VALUES, text));
    }

    private static SpanQuery range(SpanQuery span, int start, int end, Analyzer analyzer) {
        return new SpanNegativeIndexRangeQuery(span, VALUES, start, end, analyzer);
    }

    private static void assertHits(IndexSearcher searcher, SpanQuery query, String... ids)
            throws IOException {
        Set<String> matches = new HashSet<>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            matches.add(searcher.storedFields().document(hit.doc).get("id"));
        }
        assertEquals(query.toString(), Set.of(ids), matches);
    }

    private static void withIndex(SearchCase test) throws Exception {
        try (var directory = newDirectory();
                var analyzer = whitespaceAnalyzerWithGap();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "first", Field.Store.YES, "warm probe", "trailing");
            add(writer, "last", Field.Store.YES, "leading", "cold probe");
            add(writer, "single", Field.Store.YES, "probe");
            add(writer, "twice", Field.Store.YES, "probe lead", "other probe");
            add(writer, "cross", Field.Store.YES, "joint", "edge");
            add(writer, "inside", Field.Store.YES, "leading", "joint edge");
            add(writer, "unstored", Field.Store.NO, "notstored");
            try (var reader = DirectoryReader.open(writer)) {
                test.check(newSearcher(reader), analyzer);
            }
        }
    }

    private static Analyzer whitespaceAnalyzerWithGap() {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                return new TokenStreamComponents(new WhitespaceTokenizer());
            }

            @Override
            public int getPositionIncrementGap(String fieldName) {
                return 3;
            }
        };
    }

    private static Analyzer stopWordAnalyzerWithGap() {
        var stopWords = new CharArraySet(Set.of("the"), false);
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                var tokenizer = new WhitespaceTokenizer();
                return new TokenStreamComponents(tokenizer, new StopFilter(tokenizer, stopWords));
            }

            @Override
            public int getPositionIncrementGap(String fieldName) {
                return 3;
            }
        };
    }

    private static final class PositionedTokenStream extends TokenStream {
        private final String[] tokens;
        private final int[] positionIncrements;
        private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
        private final PositionIncrementAttribute positionIncrement =
                addAttribute(PositionIncrementAttribute.class);
        private int index;

        private PositionedTokenStream(String[] tokens, int[] positionIncrements) {
            this.tokens = tokens;
            this.positionIncrements = positionIncrements;
        }

        @Override
        public void reset() throws IOException {
            super.reset();
            index = 0;
        }

        @Override
        public boolean incrementToken() {
            if (index == tokens.length) {
                return false;
            }
            clearAttributes();
            term.append(tokens[index]);
            positionIncrement.setPositionIncrement(positionIncrements[index]);
            index++;
            return true;
        }
    }

    private static void add(IndexWriter writer, String id, Field.Store store, String... values)
            throws IOException {
        var doc = new Document();
        doc.add(new StringField("id", id, Field.Store.YES));
        for (String value : values) {
            doc.add(new TextField(VALUES, value, store));
        }
        writer.addDocument(doc);
    }

    @FunctionalInterface
    private interface SearchCase {
        void check(IndexSearcher searcher, Analyzer analyzer) throws Exception;
    }
}
