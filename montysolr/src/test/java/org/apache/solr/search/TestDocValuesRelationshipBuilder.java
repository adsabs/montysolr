package org.apache.solr.search;

import com.sun.management.ThreadMXBean;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

public class TestDocValuesRelationshipBuilder extends LuceneTestCase {
    private static ThreadMXBean allocationCounter() {
        var management = ManagementFactory.getThreadMXBean();
        assumeTrue(
                "requires a JVM with per-thread allocation counters",
                management instanceof ThreadMXBean counter
                        && counter.isThreadAllocatedMemorySupported()
                        && counter.isThreadAllocatedMemoryEnabled());
        return (ThreadMXBean) management;
    }

    public void testLargeAdjacencyRowsKeepAppendAllocationBounded() {
        var counter = allocationCounter();
        int rows = 32;
        int degree = 1560;
        Integer[] targets = new Integer[degree];
        for (int i = 0; i < degree; i++) {
            targets[i] = i + rows;
        }
        // Warm the exact path and keep graph initialization, boxing, and readback outside the
        // sample.
        for (int i = 0; i < 8; i++) {
            appendRows(newGraph(rows + degree), rows, targets);
        }
        var graph = newGraph(rows + degree);
        long before = counter.getCurrentThreadAllocatedBytes();
        appendRows(graph, rows, targets);
        long bytes = counter.getCurrentThreadAllocatedBytes() - before;

        assertArrayEquals(
                Arrays.stream(targets).mapToInt(Integer::intValue).toArray(),
                graph.getReferences(rows - 1));
        // Allow six times the raw edge storage across all resizes, without pinning capacities.
        assertTrue(
                "adding " + (rows * degree) + " edges allocated " + bytes + " bytes",
                bytes <= 6L * Integer.BYTES * rows * degree);
    }

    public void testLegacyCitationGraphKeepsAllocationBoundedAcrossManyAdjacencyRows() {
        var counter = allocationCounter();
        int rows = 256;
        int degree = 32;
        int[] targets = new int[degree];
        for (int edge = 0; edge < degree; edge++) {
            targets[edge] = edge;
        }
        for (int i = 0; i < 8; i++) {
            appendLegacyRows(newLegacyGraph(rows), rows, targets);
        }

        var graph = newLegacyGraph(rows);
        long before = counter.getCurrentThreadAllocatedBytes();
        appendLegacyRows(graph, rows, targets);
        long bytes = counter.getCurrentThreadAllocatedBytes() - before;

        assertArrayEquals(targets, graph.getReferences(rows - 1));
        // Across intermediate backing arrays, the append path should allocate
        // no more than six times the raw storage for the retained edges.
        assertTrue(
                "adding " + (rows * degree) + " edges allocated " + bytes + " bytes",
                bytes <= 6L * Integer.BYTES * rows * degree);
    }

    private static CitationLRUCache<String, Integer> newLegacyGraph(int documents) {
        var graph = new CitationLRUCache<String, Integer>();
        graph.initializeCitationCache(documents);
        return graph;
    }

    private static void appendLegacyRows(
            CitationLRUCache<String, Integer> graph, int rows, int[] targets) {
        for (int source = 0; source < rows; source++) {
            for (int target : targets) {
                graph.insertReference(source, target);
            }
        }
    }

    private static CitationLRUCacheDocValues<Object, Integer>.RelationshipLinkedHashMap<
                    String, Integer>
            newGraph(int documents) {
        var cache = new CitationLRUCacheDocValues<Object, Integer>();
        var graph =
                cache
                .new RelationshipLinkedHashMap<String, Integer>(16, 0.75f, false, documents, null);
        graph.initializeCitationCache(documents);
        return graph;
    }

    private static void appendRows(
            CitationLRUCacheDocValues<Object, Integer>.RelationshipLinkedHashMap<String, Integer>
                    graph,
            int rows,
            Integer[] targets) {
        for (int source = 0; source < rows; source++) {
            for (Integer target : targets) {
                graph.addReference(source, target);
            }
        }
    }

    public void testProgrammaticGraphRetainsEdgesAcrossRowGrowthAndReverseInference() {
        var graph = newGraph(12);
        int[] targets = {9, 2, 4, 1, 11, 8, 3, 10, 6};
        for (int target : targets) {
            graph.addReference(0, Integer.valueOf(target));
        }
        graph.addReference(5, Integer.valueOf(9));
        graph.inferCitationsFromReferences();

        assertArrayEquals(targets, graph.getReferences(0));
        assertArrayEquals(new int[] {9}, graph.getReferences(5));
        assertArrayEquals(new int[] {0, 5}, graph.getCitations(9));
        assertArrayEquals(new int[] {0}, graph.getCitations(1));
        assertNull(graph.getReferences(1));
        assertNull(graph.getCitations(7));

        int[] snapshot = graph.getReferences(0);
        Arrays.fill(snapshot, -1);
        assertArrayEquals(targets, graph.getReferences(0));
    }
}
