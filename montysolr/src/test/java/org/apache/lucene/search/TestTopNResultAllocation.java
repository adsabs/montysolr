package org.apache.lucene.search;

import com.sun.management.ThreadMXBean;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.RamUsageEstimator;

import java.lang.management.ManagementFactory;

public class TestTopNResultAllocation extends LuceneTestCase {
    public void testMaterializingAFullTopNDoesNotRepeatedlyGrowItsHitBuffer() throws Exception {
        var management = ManagementFactory.getThreadMXBean();
        assumeTrue(
                "requires JVM per-thread allocation counters",
                management instanceof ThreadMXBean bean
                        && bean.isThreadAllocatedMemorySupported()
                        && bean.isThreadAllocatedMemoryEnabled());
        var counter = (ThreadMXBean) management;
        int selected = 4096;
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer =
                        new IndexWriter(
                                directory,
                                newIndexWriterConfig(analyzer)
                                        .setMergePolicy(NoMergePolicy.INSTANCE)
                                        .setMaxBufferedDocs(8192)
                                        .setRAMBufferSizeMB(16))) {
            var source = new Document();
            for (int i = 0; i < selected; i++) {
                writer.addDocument(source);
            }

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var seed = new MatchAllDocsQuery();
                long minimum = Long.MAX_VALUE;
                for (int sample = 0; sample < 4; sample++) {
                    var collector = new SecondOrderCollectorTopN(selected);
                    searcher.search(seed, collector);
                    long before = counter.getCurrentThreadAllocatedBytes();
                    var first = collector.getSubReaderResults(0, 1);
                    long allocated = counter.getCurrentThreadAllocatedBytes() - before;
                    minimum = Math.min(minimum, allocated);

                    assertEquals(1, first.size());
                    assertEquals(0, first.getFirst().doc);
                    assertEquals(1f, first.getFirst().score, 0f);
                    assertEquals(
                            selected - 1,
                            collector.getSubReaderResults(selected - 1, selected).getFirst().doc);
                }
                // One retained hit object per result plus a bounded amount of reference storage.
                long budget =
                        selected
                                * (RamUsageEstimator.shallowSizeOf(new CollectorDoc(0, 0f))
                                        + 5L * RamUsageEstimator.NUM_BYTES_OBJECT_REF);
                assertTrue(
                        "materializing "
                                + selected
                                + " hits allocated "
                                + minimum
                                + " bytes; budget "
                                + budget,
                        minimum <= budget);
            }
        }
    }
}
