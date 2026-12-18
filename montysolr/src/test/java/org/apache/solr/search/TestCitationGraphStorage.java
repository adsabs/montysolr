package org.apache.solr.search;

import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

public class TestCitationGraphStorage extends LuceneTestCase {
    private static final int DOCS = 16;
    private static final int[] NEIGHBORS = {4, 8, 2, 11, 5, 3, 8, 15, 6, 1, 7, 8, 10, 9, 14};

    public void testHighDegreeReferencesPreserveOrderAndMultiplicityAfterInference() {
        for (Graph graph : graphs()) {
            for (int target : NEIGHBORS) {
                graph.addReference().accept(0, target);
            }
            graph.addReference().accept(15, 8);
            graph.addReference().accept(15, -1);
            graph.inferCitations().run();

            assertArrayEquals(NEIGHBORS, graph.references().apply(0));
            assertArrayEquals(new int[] {8, -1}, graph.references().apply(15));
            assertArrayEquals(new int[] {0, 0, 0, 15}, graph.citations().apply(8));
            assertArrayEquals(new int[] {0}, graph.citations().apply(15));
            assertNoLinks(graph.citations().apply(0));
        }
    }

    public void testHighDegreeCitationsBecomeReferencesWithoutMutatingTheSourceEdges() {
        for (Graph graph : graphs()) {
            for (int origin : NEIGHBORS) {
                graph.addCitation().accept(0, origin);
            }
            graph.addCitation().accept(15, -1);
            graph.addCitation().accept(15, 8);
            graph.inferReferences().run();

            assertArrayEquals(NEIGHBORS, graph.citations().apply(0));
            assertArrayEquals(new int[] {-1, 8}, graph.citations().apply(15));
            assertArrayEquals(new int[] {0, 0, 0, 15}, graph.references().apply(8));
            assertArrayEquals(new int[] {0}, graph.references().apply(15));
            assertNoLinks(graph.references().apply(0));
        }
    }

    public void testLargeCitationListCanStillAppendWhenTheGrowthProductOverflows() {
        int current = Integer.MAX_VALUE / 3 + 1;

        assertTrue(
                "growth must leave room for the appended edge",
                CitationEdgeCapacity.next(current, current) > current);
    }

    public void testCitationListGrowthLeavesRoomWithoutMoreThanDoublingStorage() {
        int current = 32;
        int next = CitationEdgeCapacity.next(current, current);

        assertTrue("capacity " + next + " cannot accommodate the next edge", next > current);
        assertTrue("capacity " + next + " more than doubled for one append", next <= 2 * current);
    }

    public void testAChangeToAnyCacheIdentityComponentSeparatesGraphVersions() {
        int original = CitationCacheKey.from(0, 0, 0);

        assertNotEquals("reference schema", original, CitationCacheKey.from(1, 0, 0));
        assertNotEquals("identifier schema", original, CitationCacheKey.from(0, 1, 0));
        assertNotEquals("index reader", original, CitationCacheKey.from(0, 0, 1));
    }

    public void testInferenceKeepsASelfReferenceButDoesNotInvertAnUnresolvedTarget() {
        for (Graph graph : graphs()) {
            graph.addReference().accept(0, 0);
            graph.addReference().accept(0, -1);
            graph.addReference().accept(0, 15);
            graph.inferCitations().run();

            assertArrayEquals(new int[] {0, -1, 15}, graph.references().apply(0));
            assertArrayEquals(new int[] {0}, graph.citations().apply(0));
            assertArrayEquals(new int[] {0}, graph.citations().apply(15));
            assertNoLinks(graph.citations().apply(1));
        }
    }

    public void testRelationshipRowDiagnosticsShowStoredEdgeIdsInInsertionOrder() {
        var legacy =
                new CitationLRUCache<String, Integer>()
                .new RelationshipLinkedHashMap<String, Integer>(2, 0.75f, true, DOCS, null);
        var docValues =
                new CitationLRUCacheDocValues<String, Integer>()
                .new RelationshipLinkedHashMap<String, Integer>(2, 0.75f, true, DOCS, null);
        legacy.initializeCitationCache(DOCS);
        docValues.initializeCitationCache(DOCS);

        for (int target : new int[] {15, 7}) {
            legacy.addReference(3, target);
            docValues.addReference(3, target);
        }

        assertArrayEquals(new int[] {15, 7}, legacy.getReferences(3));
        String diagnostic = docValues.references.subList(3, 4).toString();
        assertTrue(diagnostic, diagnostic.startsWith("[[15, 7"));
    }

    public void testGraphReadersCanModifyReturnedArraysWithoutChangingStoredEdges() {
        for (Graph graph : graphs()) {
            graph.addReference().accept(0, 15);
            graph.addCitation().accept(0, 12);
            graph.references().apply(0)[0] = -9;
            graph.citations().apply(0)[0] = -8;
            var iterator = graph.rows().get();
            int[][] first = iterator.next();
            assertArrayEquals(new int[] {15}, first[0]);
            assertArrayEquals(new int[] {12}, first[1]);
            first[0][0] = -7;
            first[1][0] = -6;
            var reread = graph.rows().get().next();
            assertArrayEquals(new int[] {15}, reread[0]);
            assertArrayEquals(new int[] {12}, reread[1]);

            for (int row = 1; row < DOCS; row++) {
                assertTrue("missing row for document " + row, iterator.hasNext());
                int[][] empty = iterator.next();
                assertArrayEquals(new int[0], empty[0]);
                assertArrayEquals(new int[0], empty[1]);
            }
            assertFalse(iterator.hasNext());
            expectThrows(NoSuchElementException.class, iterator::next);
        }
    }

    public void testSparseRowsKeepTheirDocumentOrdinals() {
        var graph = new CitationLRUCache<String, Integer>();
        graph.initializeCitationCache(8);
        graph.insertCitation(5, 2);
        graph.insertCitation(5, 0);
        graph.insertCitation(7, 2);

        var rows = graph.getCitationGraph();
        for (int doc = 0; doc < 8; doc++) {
            int[] expected = switch (doc) {
                case 5 -> new int[] {2, 0};
                case 7 -> new int[] {2};
                default -> new int[0];
            };
            assertArrayEquals(expected, rows.next()[1]);
        }
        assertFalse(rows.hasNext());
    }

    private static Graph[] graphs() {
        var legacy =
                new CitationLRUCache<String, Integer>()
                .new RelationshipLinkedHashMap<String, Integer>(2, 0.75f, true, 16, null);
        legacy.initializeCitationCache(DOCS);
        var docValues =
                new CitationLRUCacheDocValues<String, Integer>()
                .new RelationshipLinkedHashMap<String, Integer>(2, 0.75f, true, 16, null);
        docValues.initializeCitationCache(DOCS);
        return new Graph[] {
            new Graph(
                    legacy::addReference,
                    legacy::addCitation,
                    legacy::getReferences,
                    legacy::getCitations,
                    legacy::inferReferencesFromCitations,
                    legacy::inferCitationsFromReferences,
                    legacy::getRelationshipsIterator),
            new Graph(
                    docValues::addReference,
                    docValues::addCitation,
                    docValues::getReferences,
                    docValues::getCitations,
                    docValues::inferReferencesFromCitations,
                    docValues::inferCitationsFromReferences,
                    docValues::getRelationshipsIterator)
        };
    }

    private static void assertNoLinks(int[] links) {
        if (links != null) {
            assertArrayEquals(new int[0], links);
        }
    }

    private record Graph(
            BiConsumer<Integer, Integer> addReference,
            BiConsumer<Integer, Integer> addCitation,
            IntFunction<int[]> references,
            IntFunction<int[]> citations,
            Runnable inferReferences,
            Runnable inferCitations,
            Supplier<Iterator<int[][]>> rows) {}
}
