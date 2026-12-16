package org.apache.solr.handler.batch;

import org.apache.lucene.index.ReaderUtil;
import org.apache.lucene.index.Term;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.util.Utils;
import org.apache.solr.request.SolrQueryRequest;

import java.nio.file.Files;
import java.util.Map;

public class TestBatchProviderDumpDocsByQuery extends BatchProviderTest {

    public void testMissingQueryReportsBadRequestWithoutCreatingAnExport() throws Exception {
        var workDir = createTempDir("missing-batch-query");
        try (var request = req("jobid", "missing-query", "#workdir", workDir.toString())) {
            var provider = new BatchProviderDumpDocsByQuery();
            var error =
                    expectThrows(
                            SolrException.class,
                            () -> provider.run(request, new BatchHandlerRequestQueue()));

            assertEquals(400, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("'q' parameter is missing"));
            assertFalse(Files.exists(workDir.resolve("missing-query")));
        }
    }

    public void testExportTranslatesALaterSegmentHitToItsGlobalDocument() throws Exception {
        var workDir = createTempDir("later-segment-query");
        try {
            assertU(adoc("id", "101", "bibcode", "earlier-segment-control"));
            assertU(commit("waitSearcher", "true"));
            assertU(adoc("id", "102", "bibcode", "later-segment-export"));
            assertU(commit("waitSearcher", "true"));

            try (var request =
                    req(
                            "jobid",
                            "later-segment",
                            "#workdir",
                            workDir.toString(),
                            "q",
                            "bibcode:later-segment-export",
                            "fl",
                            "bibcode")) {
                var searcher = request.getSearcher();
                int doc = searcher.getFirstMatch(new Term("bibcode", "later-segment-export"));
                assertTrue("fixture document was not indexed", doc >= 0);
                var leaves = searcher.getIndexReader().leaves();
                assertTrue(
                        "fixture must match in a later segment",
                        leaves.get(ReaderUtil.subIndex(doc, leaves)).docBase > 0);

                new BatchProviderDumpDocsByQuery().run(request, new BatchHandlerRequestQueue());
            }

            String exported = Files.readString(workDir.resolve("later-segment"));
            assertEquals(Map.of("bibcode", "later-segment-export"), Utils.fromJSONString(exported));
        } finally {
            assertU(delI("101"));
            assertU(delI("102"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testQueriesExportOnlyTheMatchingDocumentsAndRequestedFields() throws Exception {

        createIndex();

        BatchHandlerRequestQueue queue = new BatchHandlerRequestQueue();
        String tmpDir = createTempDir().toAbsolutePath().toString();
        SolrQueryRequest req = req("jobid", "00000", "#workdir", tmpDir, "q", "id:1");

        BatchProviderDumpDocsByQuery provider = new BatchProviderDumpDocsByQuery();
        provider.run(req, queue);
        req.close();

        checkFile(tmpDir + "/00000",
                "{\"id\":1,\"bibcode\":\"xxxxxxxxxxxx1\",\"title\":\"green wall\"}",
                "!,{\"id\":5,\"bibcode\":\"xxxxxxxxxxxx5\",\"title\":\"no fight\"}",
                "!,{\"id\":6,\"bibcode\":\"xxxxxxxxxxxx6\",\"title\":\"for peace\"}",
                "!,{\"id\":7,\"bibcode\":\"xxxxxxxxxxxx7\",\"title\":\"no fight\"}",
                "!,{\"id\":8,\"bibcode\":\"xxxxxxxxxxxx8\",\"title\":\"for peace\"}"
        );

        // request set of fields
        req = req("jobid", "00000", "#workdir", tmpDir, "q", "id:1", "fl", "id,bibcode");
        provider = new BatchProviderDumpDocsByQuery();
        provider.run(req, queue);
        req.close();

        checkFile(tmpDir + "/00000",
                "{\"id\":1,\"bibcode\":\"xxxxxxxxxxxx1\"}",
                "!,{\"id\":5,\"bibcode\":\"xxxxxxxxxxxx5\"}",
                "!,{\"id\":6,\"bibcode\":\"xxxxxxxxxxxx6\"}",
                "!,{\"id\":7,\"bibcode\":\"xxxxxxxxxxxx7\"}",
                "!,{\"id\":8,\"bibcode\":\"xxxxxxxxxxxx8\"}"
        );

    }


}
