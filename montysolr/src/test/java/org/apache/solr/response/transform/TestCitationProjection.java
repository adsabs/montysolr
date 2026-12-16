package org.apache.solr.response.transform;

import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.search.CitationLRUCache;

import java.util.List;
import java.util.Map;

public class TestCitationProjection extends LuceneTestCase {
    public void testFirstDocumentProjectsOnlyResolvedEdges() {
        var cache = new CitationLRUCache<Object, Integer>();
        cache.initializeCitationCache(3);
        cache.insertCitation(0, -1);
        cache.insertCitation(0, 2);
        cache.insertReference(0, 1);
        cache.insertReference(0, -1);

        var projection =
                new CitationsTransform(
                        "relations", cache, "citations,references", "citations,references", null);
        var document = new SolrDocument();
        projection.transform(document, 0);
        assertEquals("relations", projection.getName());
        assertEquals(
                Map.of(
                        "num_citations",
                        1,
                        "num_references",
                        1,
                        "citations",
                        List.of("2"),
                        "references",
                        List.of("1")),
                document.getFieldValue(projection.getName()));
    }

    public void testZeroIsAValidTargetInBothDirections() {
        var cache = new CitationLRUCache<Object, Integer>();
        cache.initializeCitationCache(2);
        cache.insertReference(1, 0);
        cache.insertCitation(1, 0);
        var projection =
                new CitationsTransform(
                        "relations", cache, "citations,references", "citations,references", null);
        var document = new SolrDocument();
        projection.transform(document, 1);
        assertEquals(
                Map.of(
                        "num_citations",
                        1,
                        "num_references",
                        1,
                        "citations",
                        List.of("0"),
                        "references",
                        List.of("0")),
                document.getFieldValue("relations"));
    }

    public void testEmptyCountsListDoesNotEmitRelationshipValues() {
        var cache = new CitationLRUCache<Object, Integer>();
        cache.initializeCitationCache(2);
        cache.insertCitation(0, 1);
        var projection = new CitationsTransform("relations", cache, ",", "citations", null);
        var document = new SolrDocument();

        projection.transform(document, 0);

        assertEquals(Map.of(), document.getFieldValue("relations"));
    }

    public void testPlaceholderWithoutALocalDocIdIsNotEnriched() {
        var cache = new CitationLRUCache<Object, Integer>();
        cache.initializeCitationCache(1);
        var projection = new CitationsTransform("relations", cache, "citations", "citations", null);
        var document = new SolrDocument();
        document.setField("id", "external");
        projection.transform(document, -1);
        assertEquals(Map.of("id", "external"), document);
    }
}
