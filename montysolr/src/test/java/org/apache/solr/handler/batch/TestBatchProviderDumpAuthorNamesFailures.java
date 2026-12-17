package org.apache.solr.handler.batch;

import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.junit.BeforeClass;

import java.nio.file.Files;
import java.nio.file.Path;

public class TestBatchProviderDumpAuthorNamesFailures extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initWithoutCatchAllField() throws Exception {
        Path schema =
                Path.of(
                        SolrTestSetup.getRepoUrl(
                                        Path.of(
                                                "montysolr/src/test/resources/solr/collection1/conf/"
                                                        + "schema-batch-provider.xml"))
                                .toURI());
        Path fixture = createTempDir().resolve("schema.xml");
        Files.writeString(
                fixture,
                Files.readString(schema).replaceAll("<dynamicField name=\"\\*\"[^>]*/>", ""));
        SolrTestSetup.initCore(
                "solr/collection1/conf/solrconfig-batch-provider.xml", fixture.toString());
    }

    public void testUnknownAuthorSourceIsReportedAsAFailedJob() throws Exception {
        var provider = new BatchProviderDumpAuthorNames();
        provider.sourceField = "missing_author_source";
        assertFailedExport(
                provider, "We cannot dump fields that are not stored: missing_author_source");
    }

    public void testNonstoredAuthorSourceIsReportedAsAFailedJob() throws Exception {
        var provider = new BatchProviderDumpAuthorNames();
        provider.sourceField = "author_collector";
        assertFailedExport(provider, "We cannot dump fields that are not stored: author_collector");
    }

    public void testMissingAuthorAnalyzerIsReportedAsAFailedJob() throws Exception {
        var provider = new BatchProviderDumpAuthorNames();
        provider.analyzerField = "missing_author_collector";
        assertFailedExport(provider, "We cannot find analyzer for: missing_author_collector");
    }

    private static void assertFailedExport(BatchProviderDumpAuthorNames provider, String message)
            throws Exception {
        var workDir = createTempDir("failing-author-export");
        var queue = new BatchHandlerRequestQueue();
        String job = "author-export";
        try (var request = req("jobid", job, "#workdir", workDir.toString())) {
            queue.registerNewBatch(provider, request.getParams());
            provider.run(request, queue);
        }

        assertTrue("export error did not mark the job failed", queue.isJobidFailed(job));
        assertEquals(message, queue.getErrorMessage(job));
        assertFalse(
                "a failed export must not publish a synonym file",
                Files.exists(workDir.resolve(job)));
    }
}
