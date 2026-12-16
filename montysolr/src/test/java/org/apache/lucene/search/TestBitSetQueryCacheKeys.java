package org.apache.lucene.search;

import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.FixedBitSet;

import java.util.HashSet;
import java.util.Set;

public class TestBitSetQueryCacheKeys extends LuceneTestCase {
    public void testNarrowFiltersDoNotCollapseIntoTheSameHashBucket() {
        Set<Integer> hashes = new HashSet<>();
        for (int doc = 0; doc < 32; doc++) {
            hashes.add(filter(doc).hashCode());
        }
        assertTrue(
                "32 different selection masks collapsed into " + hashes.size() + " hashes",
                hashes.size() >= 30);
    }

    public void testExplicitRequestKeysKeepIdenticalFiltersInSeparateHashBuckets() {
        var first = filter(7);
        var second = filter(7);
        assertEquals(first.hashCode(), second.hashCode());

        // Exercise the per-request partitioning used by the bitset parser's uniqueId option
        // without drawing random UUIDs (and risking an accidental hash collision).
        first.setUUID("bitset-request-1");
        second.setUUID("bitset-request-2");
        assertNotEquals(first.hashCode(), second.hashCode());
    }

    private static BitSetQuery filter(int doc) {
        var bits = new FixedBitSet(64);
        bits.set(doc);
        return new BitSetQuery(bits);
    }
}
