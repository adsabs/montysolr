package org.apache.solr.response.transform;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.BinaryDocValuesField;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.queries.function.FunctionValues;
import org.apache.lucene.queries.function.valuesource.BytesRefFieldSource;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.BytesRef;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class TestCitationValueSourceAccess extends LuceneTestCase {
    private static final String FIELD = "bibcode";

    public void testResolvesUncachedEarlierIdsAfterVisitingLaterIdsInBothLeaves() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(100))) {
            writer.addDocument(document("first"));
            writer.addDocument(document("second"));
            writer.commit();
            writer.addDocument(document("third"));
            writer.addDocument(document("fourth"));
            writer.commit();

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(2, reader.leaves().size());
                var values =
                        new CitationsTransform.ValueSourceAccessor(
                                newSearcher(reader), new BytesRefFieldSource(FIELD));
                assertEquals("second", values.objectVal(1));
                assertEquals("fourth", values.objectVal(3));
                assertEquals("first", values.objectVal(0));
                assertEquals("third", values.objectVal(2));
                assertEquals("fourth", values.objectVal(3));
            }
        }
    }

    public void testReturningToACachedBibcodeDoesNotReopenForwardOnlyDocValues() throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(100))) {
            writer.addDocument(document("first"));
            writer.addDocument(document("second"));
            writer.addDocument(document("third"));

            try (var reader = DirectoryReader.open(writer)) {
                var loads = new AtomicInteger();
                var source =
                        new BytesRefFieldSource(FIELD) {
                            @Override
                            public FunctionValues getValues(
                                    Map<Object, Object> context, LeafReaderContext leaf)
                                    throws IOException {
                                loads.incrementAndGet();
                                return super.getValues(context, leaf);
                            }
                        };
                var values =
                        new CitationsTransform.ValueSourceAccessor(newSearcher(reader), source);
                assertEquals("first", values.objectVal(0));
                assertEquals("third", values.objectVal(2));
                assertEquals("first", values.objectVal(0));
                assertEquals("the cached read must not rewind the leaf", 1, loads.get());

                assertEquals("second", values.objectVal(1));
                assertEquals("an uncached backwards read must reopen the leaf", 2, loads.get());
            }
        }
    }

    private static Document document(String value) {
        var document = new Document();
        document.add(new BinaryDocValuesField(FIELD, new BytesRef(value)));
        return document;
    }
}
