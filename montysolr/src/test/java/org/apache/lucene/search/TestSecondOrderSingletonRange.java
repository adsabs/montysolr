package org.apache.lucene.search;

import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.AbstractList;
import java.util.List;

public class TestSecondOrderSingletonRange extends LuceneTestCase {
    public void testLeafBeforeSingletonStopsSearchingAndRespectsTheExclusiveEnd() throws Exception {
        var collector = new SingletonCollector();
        collector.collect(4);

        assertEquals(List.of(), collector.getSubReaderResults(0, 4));
        assertEquals(4, collector.getSubReaderResults(0, 5).getFirst().doc);
    }

    public void testLeafAfterLastCollectedDocumentDoesNotReturnThePrecedingHit() throws Exception {
        var collector = new SingletonCollector();
        collector.collect(4);

        assertNull(collector.getSubReaderResults(5, 9));
        assertEquals(4, collector.getSubReaderResults(4, 5).getFirst().doc);
    }

    private static final class SingletonCollector extends AbstractSecondOrderCollector {
        @Override
        public void collect(int doc) {
            hits.add(new CollectorDoc(doc, 1f));
        }

        @Override
        protected void organizeResults() {
            super.organizeResults();
            var sorted = hits;
            hits =
                    new AbstractList<CollectorDoc>() {
                        // Bound the work generously so a non-advancing search fails without a JVM
                        // timeout.
                        private int remainingReads = 32;

                        @Override
                        public CollectorDoc get(int index) {
                            assertTrue(
                                    "singleton range lookup did not terminate",
                                    remainingReads-- > 0);
                            return sorted.get(index);
                        }

                        @Override
                        public int size() {
                            return sorted.size();
                        }
                    };
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE_NO_SCORES;
        }

        @Override
        public SecondOrderCollector copy() {
            return new SingletonCollector();
        }
    }
}
