package org.apache.lucene.search;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.Term;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.search.CitationLRUCache;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class TestStoredCitationOrigins extends LuceneTestCase {
    public void testTheSameStoredReferenceResolvesInItsSourcesDocumentNamespace() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(1000)
                                        .setRAMBufferSizeMB(16));
                var graph = new CitationLRUCache<Object, Integer>()) {
            add(writer, "first-target", false);
            add(writer, "second-target", false);
            add(writer, "first-source", true);
            writer.commit();
            add(writer, "unrelated", false);
            add(writer, "second-source", true);

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(2, reader.leaves().size());
                var searcher = new IndexSearcher(reader);
                graph.init(Map.of("identifierFields", "id"), null, null);
                graph.put(
                        new ReferenceKey(docId(searcher, "first-source"), "shared"),
                        docId(searcher, "first-target"));
                graph.put(
                        new ReferenceKey(docId(searcher, "second-source"), "shared"),
                        docId(searcher, "second-target"));
                var wrapper =
                        new SolrCacheWrapper.CitationsCache(graph) {
                            @Override
                            public int getLuceneDocId(int sourceDocid, Object sourceValue) {
                                return super.getLuceneDocId(
                                        sourceDocid, new ReferenceKey(sourceDocid, sourceValue));
                            }
                        };
                var seed = new TermQuery(new Term("kind", "source"));
                var query =
                        new SecondOrderQuery(
                                seed, new SecondOrderCollectorCites(wrapper, Set.of("reference")));
                var stored = reader.storedFields();
                var actual = new HashSet<String>();
                for (var hit : searcher.search(query, 5).scoreDocs) {
                    actual.add(stored.document(hit.doc).get("id"));
                }
                assertEquals(Set.of("first-target", "second-target"), actual);
            }
        }
    }

    private static void add(IndexWriter writer, String id, boolean source) throws IOException {
        var doc = new Document();
        doc.add(new StringField("id", id, Field.Store.YES));
        if (source) {
            doc.add(new StringField("kind", "source", Field.Store.NO));
            doc.add(new StoredField("reference", "shared"));
        }
        writer.addDocument(doc);
    }

    private static int docId(IndexSearcher searcher, String id) throws IOException {
        return searcher.search(new TermQuery(new Term("id", id)), 1).scoreDocs[0].doc;
    }

    private record ReferenceKey(int sourceDoc, Object identifier) {}
}
