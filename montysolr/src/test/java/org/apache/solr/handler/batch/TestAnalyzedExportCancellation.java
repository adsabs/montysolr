package org.apache.solr.handler.batch;

import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.util.Utils;
import org.junit.BeforeClass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class TestAnalyzedExportCancellation extends SolrTestCaseJ4 {
    private static final int POLL_BOUNDARY = 10_000;

    @BeforeClass
    public static void indexEnoughDocumentsToReachTheCancellationPoll() throws Exception {
        String conf = "solr/collection1/conf/";
        SolrTestSetup.initCore(
                conf + "solrconfig-basic.xml", conf + "schema-batch-positionless.xml");
        var update = new StringBuilder("<add>");
        for (int doc = 1; doc <= POLL_BOUNDARY; doc++) {
            update.append("<doc><field name=\"id\">export-").append(doc).append("</field></doc>");
        }
        assertU(update.append("</add>").toString());
        assertU(commit("waitSearcher", "true"));
    }

    public void testStoppedQueueInterruptsAtThePollingBoundary() throws Exception {
        var queue = new BatchHandlerRequestQueue();
        queue.stop();
        Path directory = createTempDir("stopped-export");

        var error = expectThrows(IOException.class, () -> export(directory, "*:*", queue));
        assertTrue(error.getMessage(), error.getMessage().contains("Collector interrupted"));
    }

    public void testStoppedQueueIsNotPolledForSmallerExports() throws Exception {
        var queue = new BatchHandlerRequestQueue();
        queue.stop();
        Path directory = createTempDir("small-export");
        export(directory, "*:* -id:export-10000", queue);

        assertEquals(POLL_BOUNDARY - 1, records(directory).size());
    }

    public void testRunningQueueCompletesAtTheSameBoundary() throws Exception {
        Path directory = createTempDir("running-export");
        export(directory, "*:*", new BatchHandlerRequestQueue());

        var records = records(directory);
        assertEquals(POLL_BOUNDARY, records.size());
        assertTrue(records.contains(Map.of("id", List.of("export-10000"))));
    }

    private static void export(Path directory, String query, BatchHandlerRequestQueue queue)
            throws Exception {
        try (var request =
                req(
                        "q",
                        query,
                        "fields",
                        "id",
                        "analyze",
                        "false",
                        "jobid",
                        "report.json",
                        "#workdir",
                        directory.toString())) {
            new BatchProviderDumpAnalyzedFields().run(request, queue);
        }
    }

    private static List<?> records(Path directory) throws IOException {
        var report =
                (Map<?, ?>)
                        Utils.fromJSONString(Files.readString(directory.resolve("report.json")));
        return (List<?>) report.get("data");
    }
}
