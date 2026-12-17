package org.apache.lucene.search;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.Term;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.FixedBitSet;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class TestBitSetQuerySegments extends LuceneTestCase {
    public void testMaskMayEndInTheMiddleOfALeafOrBeforeAnEntireLeaf() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE))) {
            add(writer, "a");
            add(writer, "b");
            writer.commit();
            add(writer, "c");
            add(writer, "d");
            writer.commit();
            add(writer, "e");
            add(writer, "f");
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(3, reader.leaves().size());
                var searcher = newSearcher(reader);
                assertHits(
                        searcher,
                        new BoostQuery(new BitSetQuery(bits(5, 0, 3, 4)), 2.75f),
                        2.75f,
                        "a",
                        "d",
                        "e");
                assertHits(searcher, new BitSetQuery(bits(4, 1, 2)), 1f, "b", "c");
                assertHits(searcher, new BitSetQuery(bits(0)), 1f);
            }
        }
    }

    public void testRepeatedEquivalentMasksReuseTheSegmentQueryCache() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            add(writer, "a");
            add(writer, "b");
            add(writer, "c");
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var cache = new LRUQueryCache(16, 1 << 20, leaf -> true, 10f);
                searcher.setQueryCache(cache);
                searcher.setQueryCachingPolicy(
                        new QueryCachingPolicy() {
                            @Override
                            public void onUse(Query query) {
                                // Every filter is eligible; no frequency threshold applies in this
                                // fixture.
                            }

                            @Override
                            public boolean shouldCache(Query query) {
                                return true;
                            }
                        });

                assertEquals(2, searcher.count(new BitSetQuery(bits(3, 0, 2))));
                long hitsBefore = cache.getHitCount();
                assertEquals(2, searcher.count(new BitSetQuery(bits(3, 0, 2))));
                assertTrue(
                        "an equivalent mask should reuse its cached match set",
                        cache.getHitCount() > hitsBefore);
                assertEquals(1, searcher.count(new BitSetQuery(bits(3, 1))));
            }
        }
    }

    public void testCacheKeysDistinguishDifferentMasksEvenWithTheSameCardinality() {
        Query selection = new BitSetQuery(bits(5, 0, 4));
        Query same = new BitSetQuery(bits(5, 0, 4));
        Query different = new BitSetQuery(bits(5, 1, 4));
        var cached = Map.of(selection, Set.of("a", "e"), different, Set.of("b", "e"));
        assertEquals(Set.of("a", "e"), cached.get(same));
        assertEquals(Set.of("b", "e"), cached.get(different));
        assertNotEquals(selection, different);
        assertNotEquals(selection, new MatchAllDocsQuery());
    }

    public void testDocumentMaskRemainsAnOpaqueLeafInCompoundQueryDiagnostics() {
        var mask = new BitSetQuery(bits(10, 1, 4));
        var probe = new Term("title", "planet");
        var filtered =
                new BooleanQuery.Builder()
                        .add(new TermQuery(probe), BooleanClause.Occur.MUST)
                        .add(mask, BooleanClause.Occur.FILTER)
                        .build();

        var opaque = new HashSet<Query>();
        var terms = new HashSet<Term>();
        filtered.visit(
                new QueryVisitor() {
                    @Override
                    public void visitLeaf(Query leaf) {
                        opaque.add(leaf);
                    }

                    @Override
                    public void consumeTerms(Query query, Term... consumed) {
                        for (Term term : consumed) {
                            terms.add(term);
                        }
                    }
                });

        assertEquals(Set.of(mask), opaque);
        assertEquals(Set.of(probe), terms);
        assertTrue(filtered.toString(), filtered.toString().contains("BitSetQuery(2)"));
    }

    public void testLeafIteratorUsesLocalOrdinalsAndRetainsItsEstimatedCost() throws Exception {
        var iterator = new BasedBitSetIterator(bits(6, 1, 3, 5), 3, 2, 3);
        assertEquals(3, iterator.cost());
        assertEquals(1, iterator.advance(0));
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, iterator.nextDoc());
        var empty = new BasedBitSetIterator(bits(0), 0, 2, 3);
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, empty.nextDoc());
        expectThrows(
                IllegalArgumentException.class, () -> new BasedBitSetIterator(bits(6), -1, 0, 1));
    }

    private static FixedBitSet bits(int length, int... hits) {
        var bits = new FixedBitSet(length);
        for (int doc : hits) {
            bits.set(doc);
        }
        return bits;
    }

    private static void add(IndexWriter writer, String id) throws IOException {
        var document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        writer.addDocument(document);
    }

    private static void assertHits(IndexSearcher searcher, Query query, float score, String... ids)
            throws IOException {
        var hits = new HashMap<String, Float>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            hits.put(searcher.storedFields().document(hit.doc).get("id"), hit.score);
        }
        assertEquals(Set.of(ids), hits.keySet());
        assertEquals(ids.length, searcher.count(query));
        hits.forEach((id, actual) -> assertEquals(id, score, actual, 0f));
    }
}
