package org.apache.solr.search;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TestCitationCacheBoundaries {

    @Test
    public void clearingTheCacheRemovesIdentifierMappingsAndBothEdgeDirections() {
        var graph = new CitationLRUCache<String, Integer>();
        graph.initializeCitationCache(2);
        graph.put("source", 0);
        graph.put("target", 1);
        graph.insertReference(0, 1);
        graph.insertCitation(1, 0);

        assertEquals(Integer.valueOf(0), graph.get("source"));
        assertArrayEquals(new int[] {1}, graph.getReferences(0));
        assertArrayEquals(new int[] {0}, graph.getCitations(1));

        graph.clear();

        assertNull(graph.get("source"));
        assertNull(graph.get("target"));
        assertNull(graph.getReferences(0));
        assertNull(graph.getCitations(1));
    }

    @Test
    public void relationshipTableReturnsEmptyEdgeListsForAnIsolatedDocument() {
        var table = relationshipTable();
        table.addReference(0, 2);
        table.addCitation(2, 0);

        assertArrayEquals(new int[] {2}, table.getReferences(0));
        assertArrayEquals(new int[] {0}, table.getCitations(2));
        assertArrayEquals(new int[0], table.getReferences(1));
        assertArrayEquals(new int[0], table.getCitations(1));
    }

    @Test
    public void inferringCitationsSkipsMissingReferencesAndRetainsValidEdges() {
        var table = relationshipTable();
        table.addReference(0, -1);
        table.addReference(0, 2);
        table.addReference(1, 2);

        table.inferCitationsFromReferences();

        assertArrayEquals(new int[] {0, 1}, table.getCitations(2));
        assertArrayEquals(new int[0], table.getCitations(0));
    }

    @Test
    public void inferringReferencesSkipsMissingCitationsAndRetainsValidEdges() {
        var table = relationshipTable();
        table.addCitation(0, 2);
        table.addCitation(1, -1);
        table.addCitation(1, 2);

        table.inferReferencesFromCitations();

        assertArrayEquals(new int[] {0, 1}, table.getReferences(2));
        assertArrayEquals(new int[0], table.getReferences(1));
    }

    private static CitationLRUCache<String, Integer>.RelationshipLinkedHashMap<String, Integer>
            relationshipTable() {
        var cache = new CitationLRUCache<String, Integer>();
        var table = cache.new RelationshipLinkedHashMap<String, Integer>(3, 0.75f, false, 3, null);
        table.initializeCitationCache(3);
        return table;
    }

    @Test
    public void firstDocumentPastTheCitationGraphHasNoCitations() {
        CitationCache<String, Integer> graph = new CitationLRUCache<>();
        graph.initializeCitationCache(2);
        graph.insertCitation(1, 0);

        assertArrayEquals(new int[] {0}, graph.getCitations(1));
        assertNull(graph.getCitations(2));
    }
}
