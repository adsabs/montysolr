package org.apache.solr.handler.batch;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.solr.common.SolrException;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.search.CitationCache;
import org.junit.BeforeClass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class TestBatchProviderDumpCitationCache extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        String config = "deploy/adsabs/server/solr/collection1/conf/";
        // The deployed schema has the sorted bibcode DocValues required by the exporter.
        SolrTestSetup.initCore(config + "solrconfig.xml", config + "schema.xml");
        assertU(adoc("id", "11", "bibcode", "source", "scix_id", "paper"));
        assertU(
                adoc(
                        "id",
                        "12",
                        "bibcode",
                        "targeta",
                        "scix_id",
                        "cited",
                        "citation",
                        "source",
                        "citation",
                        "missing"));
        assertU(adoc("id", "13", "bibcode", "targetb", "scix_id", "", "citation", "source"));
        assertU(adoc("id", "14", "bibcode", "unrelated"));
        assertU(commit("waitSearcher", "true"));
        assertU(adoc("id", "15", "bibcode", "source2"));
        assertU(adoc("id", "16", "bibcode", "targetc", "citation", "source2"));
        assertU(adoc("id", "17", "bibcode", "targetd", "citation", "source2"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testDescriptionIdentifiesAnExportOfTheCitationNetwork() {
        String description = new BatchProviderDumpCitationCache().getDescription();

        assertTrue(description, description.contains("citation network"));
        assertTrue(description, description.contains("disk"));
    }

    public void testDumpReferencesByBibcode() throws Exception {
        Path dir = createTempDir();
        try (SolrQueryRequest request = req("jobid", "graph", "#workdir", dir.toString())) {
            assertDump(
                    request,
                    dir.resolve("graph"),
                    Map.of(
                            "source", Set.of("targeta", "targetb"),
                            "source2", Set.of("targetc", "targetd")));
        }
    }

    public void testAlternateIdentifiersSkipAbsentSourcesAndEmptyTargets() throws Exception {
        Path dir = createTempDir();
        try (var request =
                req(
                        "jobid",
                        "alternate-graph",
                        "#workdir",
                        dir.toString(),
                        "unique_field",
                        "scix_id")) {
            assertDump(request, dir.resolve("alternate-graph"), Map.of("paper", Set.of("cited")));
        }
    }

    public void testDumpReferencesByLuceneDocId() throws Exception {
        Path dir = createTempDir();
        try (SolrQueryRequest request =
                req("jobid", "graph", "#workdir", dir.toString(), "return_docids", "true")) {
            assertDump(
                    request,
                    dir.resolve("graph"),
                    Map.of(
                            docId(request, "11"),
                                    Set.of(docId(request, "12"), docId(request, "13")),
                            docId(request, "15"),
                                    Set.of(docId(request, "16"), docId(request, "17"))));
        }
    }

    public void testUnresolvedEdgesAreOmittedInBothOutputModes() throws Exception {
        Path dir = createTempDir();
        try (SolrQueryRequest bibcodes = req("jobid", "graph", "#workdir", dir.toString());
                SolrQueryRequest docids =
                        req(
                                "jobid",
                                "graph-docids",
                                "#workdir",
                                dir.toString(),
                                "return_docids",
                                "true")) {
            @SuppressWarnings("unchecked")
            CitationCache<Object, Integer> cache =
                    (CitationCache<Object, Integer>)
                            bibcodes.getSearcher().getCache("citations-cache");
            int source = Integer.parseInt(docId(bibcodes, "11"));
            cache.insertReference(source, -1);
            try {
                assertDump(
                        bibcodes,
                        dir.resolve("graph"),
                        Map.of(
                                "source", Set.of("targeta", "targetb"),
                                "source2", Set.of("targetc", "targetd")));
                assertDump(
                        docids,
                        dir.resolve("graph-docids"),
                        Map.of(
                                docId(docids, "11"),
                                        Set.of(docId(docids, "12"), docId(docids, "13")),
                                docId(docids, "15"),
                                        Set.of(docId(docids, "16"), docId(docids, "17"))));
            } finally {
                cache.clear();
                cache.warm(bibcodes.getSearcher(), null);
            }
        }
    }

    public void testUnknownCitationCacheReportsTheRequestedName() throws Exception {
        Path dir = createTempDir();
        try (var request =
                req(
                        "jobid",
                        "graph",
                        "#workdir",
                        dir.toString(),
                        "cache_name",
                        "unconfigured-graph")) {
            var error =
                    expectThrows(
                            SolrException.class,
                            () ->
                                    new BatchProviderDumpCitationCache()
                                            .run(request, new BatchHandlerRequestQueue()));
            assertEquals(500, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("unconfigured-graph"));
        }
    }

    private static String docId(SolrQueryRequest request, String recordId) throws IOException {
        TopDocs hits = request.getSearcher().search(new TermQuery(new Term("id", recordId)), 2);
        assertEquals(1L, hits.totalHits.value);
        return Integer.toString(hits.scoreDocs[0].doc);
    }

    private static void assertDump(
            SolrQueryRequest request, Path file, Map<String, Set<String>> expected)
            throws Exception {
        new BatchProviderDumpCitationCache().run(request, new BatchHandlerRequestQueue());
        var actual = new HashMap<String, Set<String>>();
        for (String line : Files.readAllLines(file)) {
            String[] fields = line.split("\t", -1);
            var targets = Set.copyOf(Arrays.asList(fields).subList(1, fields.length));
            assertEquals("duplicate targets on " + line, fields.length - 1, targets.size());
            assertNull("duplicate source on " + line, actual.put(fields[0], targets));
        }
        assertEquals(expected, actual);
    }
}
