/**
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.solr.handler.batch;

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.MontySolrSetup;
import monty.solr.util.SolrTestSetup;
import org.adsabs.solr.AdsConfig.F;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase.SuppressCodecs;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.SolrException.ErrorCode;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.common.util.ContentStream;
import org.apache.solr.common.util.ContentStreamBase;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.core.SolrCore;
import org.apache.solr.request.LocalSolrQueryRequest;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.response.QueryResponseWriter;
import org.apache.solr.response.RawResponseWriter;
import org.apache.solr.response.SolrQueryResponse;
import org.apache.solr.security.PermissionNameProvider;
import org.junit.Before;
import org.junit.BeforeClass;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

@SuppressCodecs({"Lucene3x", "SimpleText"})
public class TestBatchRequestHandler extends MontySolrQueryTestCase {

    private File generatedTransliterations;
    private BatchHandler handler;
    private String workDir;

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "schema.xml";

        configString = "solrconfig.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }

    @Before
    public void setUp() throws Exception {
        super.setUp();
        queue.clear();
        params.clear();

        workDir = createTempDir() + "/batch-handler";
        handler = new BatchHandler();
        NamedList<Object> defaults = new NamedList<Object>();
        defaults.add("allowed", ".*");
        defaults.add("asynchronous", true);
        defaults.add("workdir", workDir);

        NamedList<Object> providers = new NamedList<Object>();
        providers.add(
                "_test-params",
                "org.apache.solr.handler.batch.TestBatchRequestHandler$TestProvider");
        providers.add(
                "_fail", "org.apache.solr.handler.batch.TestBatchRequestHandler$TestProviderFail");
        providers.add("_count", CountingProvider.class.getName());

        NamedList<Object> nl = new NamedList<Object>();
        nl.add("defaults", defaults);
        nl.add("providers", providers);
        handler.init(nl);
    }

    public void testConfiguredWorkDirectoryCanBeAbsoluteOrRelative() throws Exception {
        File absoluteWorkDir = new File(createTempDir().toString());
        BatchHandler absoluteHandler =
                createProviderHandler(createDefaults(absoluteWorkDir.getAbsolutePath()));
        assertFalse(absoluteHandler.isAsynchronous());
        runOneBatch(absoluteHandler, "absolute-workdir-job");
        assertEquals(
                absoluteWorkDir.getCanonicalPath(),
                new File(params.get(0).get("#workdir")).getCanonicalPath());

        File relativeWorkDir = new File(createTempDir().toString());
        String relativeExisting = relativeToUserDir(relativeWorkDir);
        BatchHandler relativeHandler = createProviderHandler(createDefaults(relativeExisting));
        runOneBatch(relativeHandler, "relative-existing-job");
        assertEquals(
                relativeWorkDir.getCanonicalPath(),
                new File(params.get(1).get("#workdir")).getCanonicalPath());

        File relativeParent = new File(createTempDir().toString());
        File createdWorkDir = new File(relativeParent, "created-workdir");
        String relativeNew = relativeToUserDir(createdWorkDir);
        assertFalse(createdWorkDir.exists());
        BatchHandler relativeNewHandler = createProviderHandler(createDefaults(relativeNew));
        runOneBatch(relativeNewHandler, "relative-new-job");
        assertTrue(createdWorkDir.isDirectory());
        assertEquals(
                createdWorkDir.getCanonicalPath(),
                new File(params.get(2).get("#workdir")).getCanonicalPath());
        File absoluteParent = new File(createTempDir().toString());
        File absoluteNewWorkDir = new File(absoluteParent, "created-absolute-workdir");
        assertFalse(absoluteNewWorkDir.exists());
        BatchHandler absoluteNewHandler =
                createProviderHandler(createDefaults(absoluteNewWorkDir.getAbsolutePath()));
        runOneBatch(absoluteNewHandler, "absolute-new-job");
        assertTrue(absoluteNewWorkDir.isDirectory());
        assertEquals(
                absoluteNewWorkDir.getCanonicalPath(),
                new File(params.get(3).get("#workdir")).getCanonicalPath());
    }

    public void testInitRejectsInvalidSleepTime() {
        NamedList<Object> defaults = new NamedList<>();
        defaults.add("sleepTime", "not-a-number");
        NamedList<Object> args = new NamedList<>();
        args.add("defaults", defaults);

        try {
            new BatchHandler().init(args);
            fail("Expected invalid sleepTime to be rejected");
        } catch (NumberFormatException expected) {
            // Invalid handler configuration must not be silently accepted.
        }
    }

    public void testInitAllowsProvidersWithoutDefaults() {
        NamedList<Object> providers = new NamedList<>();
        providers.add("_test-params", TestProvider.class.getName());
        NamedList<Object> args = new NamedList<>();
        args.add("providers", providers);

        BatchHandler configured = new BatchHandler();
        configured.init(args);

        assertTrue(configured.isAsynchronous());
    }

    public void testReceiveDataWritesEveryStreamAndClosesEachInput() throws Exception {
        String jobid = "receive-data-streams";
        execute(handler, req("command", "_test-params", "jobid", jobid));

        TrackingContentStream first = new TrackingContentStream("first ");
        TrackingContentStream second = new TrackingContentStream("second");
        SolrQueryRequest request = req("command", "receive-data", "jobid", jobid);
        ((LocalSolrQueryRequest) request)
                .setContentStreams(Arrays.<ContentStream>asList(first, second));
        execute(handler, request);

        assertTrue(first.closed);
        assertTrue(second.closed);
        File input = new File(workDir, jobid + ".input");
        assertEquals(
                "first second",
                new String(Files.readAllBytes(input.toPath()), StandardCharsets.UTF_8));
    }

    public void testReceiveDataReportsMissingJobId() throws Exception {
        Exception error = execute(req("command", "receive-data")).getException();
        assertTrue(error instanceof SolrException);
        assertEquals(400, ((SolrException) error).code());
        assertEquals("The 'jobid' parameter is missing", error.getMessage());
    }

    public void testSuccessfulBatchRequest() throws Exception {
        String jobid =
                run(
                        req(
                                "command",
                                "_test-params",
                                "q",
                                "{!aqp} lang:(german OR english) AND *:*",
                                "fields",
                                "bibcode,title,author"),
                        "foo\nzooo\nščř");

        BatchHandlerRequestQueue thisQueue = queue.remove(0);
        SolrParams thisParams = params.remove(0);

        assertEquals("{!aqp} lang:(german OR english) AND *:*", thisParams.get("q"));
        assertEquals(true, thisParams.getBool("asynchronous"));
        assertEquals(workDir, thisParams.get("workdir"));
        assertEquals("bibcode,title,author", thisParams.get("fields"));
        assertEquals(jobid, thisParams.get("jobid"));
        assertEquals("foo\nzooo\nščř", thisParams.get("#data"));

        assert !thisQueue.isJobidFailed(jobid);
        assert thisQueue.isJobidFinished(jobid);
        assert thisQueue.isJobidRegistered(jobid);
        assert !thisQueue.isJobidRunning(jobid);

        String data = getResponse(req("command", "get-results", "jobid", jobid));
        assert data.contains("test-handler jobid:" + jobid);
    }

    public void testSynchronousProviderReleasesItsRequestSearcherAfterCounting() throws Exception {
        handler.setAsynchronous(false);
        assertU(adoc(F.ID, "1", F.BIBCODE, "batch-count-fixture"));
        assertU(commit("waitSearcher", "true"));
        var searcher = h.getCore().getRegisteredSearcher();
        try {
            int referencesBeforeJob = searcher.getRefcount();
            String jobid = run(req("command", "_count", "jobid", "searcher-count"));
            assertEquals("1", Files.readString(new File(workDir, jobid).toPath()));
            assertEquals(
                    "the completed batch kept its searcher open",
                    referencesBeforeJob,
                    searcher.getRefcount());
        } finally {
            // Release the provider's request even when the lifecycle assertion fails.
            if (CountingProvider.jobRequest != null) {
                CountingProvider.jobRequest.close();
                CountingProvider.jobRequest = null;
            }
            searcher.decref();
        }
    }

    public void testFailedBatchRequest() throws Exception {
        String jobid =
                run(
                        req(
                                "command",
                                "_fail",
                                "q",
                                "{!aqp} lang:(german OR english) AND *:*",
                                "fields",
                                "bibcode,title,author"));
        String data =
                getResponse(
                        req("command", "status", "jobid", jobid, "wt", "json", "indent", "true"));

        BatchHandlerRequestQueue thisQueue = handler.queue;
        assert thisQueue.isJobidFailed(jobid);
        assert !thisQueue.isJobidFinished(jobid);
        assert thisQueue.isJobidRegistered(jobid);
        assert !thisQueue.isJobidRunning(jobid);

        assert data.contains("Woooot!");
        assert data.contains("org.apache.solr.handler.batch.TestBatchRequestHandler$TestProviderFail.run");

        SolrQueryResponse status = execute(req("command", "status", "jobid", jobid));
        assertEquals("failed", status.getValues().get("job-status"));
        assertTrue(((String) status.getValues().get("error")).contains("Woooot!"));
    }

    public void testStartResumesAStoppedBatchQueue() throws Exception {
        handler.queue.stop();

        String jobid = run(req("command", "_test-params", "jobid", "stopped-queue-job"));

        assertTrue(handler.queue.isJobidFinished(jobid));
    }

    public void testAsynchronousModeCanBeToggled() {
        assertTrue(handler.isAsynchronous());
        handler.setAsynchronous(false);
        assertFalse(handler.isAsynchronous());
        handler.setAsynchronous(true);
        assertTrue(handler.isAsynchronous());
    }

    public void testBatchInfoReportsQueueCountersAndLatestMessage() throws Exception {
        SolrQueryResponse initialInfo = execute(req("command", "info"));
        assertEquals("idle", initialInfo.getValues().get("status"));
        assertEquals("<no message yet>", initialInfo.getValues().get("lastWorkerMessage"));
        @SuppressWarnings("unchecked")
        java.util.Map<String, String> counts =
                (java.util.Map<String, String>) initialInfo.getValues().get("info");
        assertEquals("0", counts.get("queueSize"));
        assertEquals("0", counts.get("failedBatches"));
        assertEquals("0", counts.get("registeredRequests"));
        assertEquals("0", counts.get("restartedRequests"));

        handler.setWorkerMessage("older message");
        handler.setWorkerMessage("latest message");
        SolrQueryResponse info = execute(req("command", "info"));
        assertEquals("latest message", info.getValues().get("lastWorkerMessage"));
    }

    public void testBatchStatusReflectsQueueResetAndCompletedWork() throws Exception {
        handler.setAsynchronous(false);
        SolrQueryResponse queued = execute(req("command", "_test-params", "q", "*:*"));
        String jobid = (String) queued.getValues().get("jobid");
        assertNotNull(jobid);
        assertEquals(
                "running",
                execute(req("command", "status", "jobid", jobid)).getValues().get("job-status"));
        SolrQueryResponse detailed = execute(req("command", "detailed-info"));
        assertNotNull(detailed.getValues().get("toBeDone"));
        assertNotNull(detailed.getValues().get("failedBatches"));
        assertNotNull(detailed.getValues().get("allMessages"));
        execute(req("command", "reset"));
        @SuppressWarnings("unchecked")
        java.util.Map<String, String> resetCounts =
                (java.util.Map<String, String>)
                        execute(req("command", "info")).getValues().get("info");
        assertEquals("0", resetCounts.get("queueSize"));

        queued = execute(req("command", "_test-params", "q", "*:*"));
        jobid = (String) queued.getValues().get("jobid");
        assertEquals(
                "running",
                execute(req("command", "status", "jobid", jobid)).getValues().get("job-status"));

        SolrQueryResponse started = execute(req("command", "start"));
        assertEquals("idle", started.getValues().get("status"));
        assertTrue(
                ((String) started.getValues().get("lastWorkerMessage")).startsWith("Executing :"));
        assertEquals(
                "finished",
                execute(req("command", "status", "jobid", jobid)).getValues().get("job-status"));

        SolrQueryResponse missing = execute(req("command", "status", "jobid", "unknown"));
        assertEquals("no-such-job", missing.getValues().get("job-status"));
    }

    public void testBatchStatusCanObserveAJobFinishingBetweenQueueChecks() throws Exception {
        String jobid = "status-finishing-transition";
        var finishingQueue = new FinishesDuringRunningCheckQueue(jobid);
        handler.queue = finishingQueue;

        SolrQueryResponse registered = execute(req("command", "_test-params", "jobid", jobid));
        assertEquals(jobid, registered.getValues().get("jobid"));
        assertTrue(finishingQueue.isJobidRegistered(jobid));
        assertFalse(finishingQueue.isJobidFinished(jobid));
        assertEquals(1, finishingQueue.getTbdQueueSize());

        SolrQueryResponse status = execute(req("command", "status", "jobid", jobid));

        assertEquals("waiting", status.getValues().get("job-status"));
        assertTrue(finishingQueue.finishedDuringRunningCheck);
        assertTrue(finishingQueue.isJobidFinished(jobid));
        assertEquals(0, finishingQueue.getTbdQueueSize());
    }

    public void testBatchCommandsAdvertiseCoreEditPermissionAndTheirPurpose() {
        assertEquals(PermissionNameProvider.Name.CORE_EDIT_PERM, handler.getPermissionName(null));
        assertTrue(handler.getDescription().contains("background"));
    }

    public void testTemporaryDirectoryExhaustionReportsTheLastAttemptedSuffix() throws Exception {
        var systemTemp = new File(System.getProperty("java.io.tmpdir")).toPath();
        var notADirectory = Files.createTempFile(systemTemp, "batch-blocked", ".tmp");
        try {
            var error =
                    expectThrows(
                            IllegalStateException.class,
                            () ->
                                    BatchHandler.createTempDir(
                                            notADirectory.getFileName() + "/work"));
            assertTrue(
                    error.getMessage(),
                    error.getMessage()
                            .startsWith("Failed to create directory within 10000 attempts"));
            assertTrue(error.getMessage(), error.getMessage().endsWith("9999)"));
        } finally {
            Files.delete(notADirectory);
        }
    }

    public void testCreatesAUsableTemporaryWorkDirectory() throws Exception {
        var directory = BatchHandler.createTempDir("montysolr-batch-test").toPath();
        try {
            var result = Files.writeString(directory.resolve("result.txt"), "batch result");
            assertEquals("batch result", Files.readString(result));
            Files.delete(result);
        } finally {
            Files.delete(directory);
        }
    }

    public void testDetailedInfoKeepsTheMostRecentMessagesWhenHistoryOverflows() throws Exception {
        for (int i = 0; i < 102; i++) {
            handler.setWorkerMessage("worker message " + i);
        }

        SolrQueryResponse response = execute(req("command", "detailed-info"));
        assertNull(response.getException());
        List<?> messages = (List<?>) response.getValues().get("allMessages");
        for (int i = 0; i < 100; i++) {
            assertEquals("worker message " + (101 - i), messages.get(i));
        }
        assertFalse(messages.contains("worker message 1"));
        assertEquals("worker message 101", response.getValues().get("lastWorkerMessage"));
    }

    public void testReadingAFullWorkerHistoryDoesNotWaitForItsMonitor() throws Exception {
        for (int i = 0; i < 100; i++) {
            handler.setWorkerMessage("worker message " + i);
        }
        List<String> messages = handler.getWorkerMessage();
        assertEquals(100, messages.size());

        CountDownLatch getterStarted = new CountDownLatch(1);
        FutureTask<List<String>> getMessages =
                new FutureTask<>(
                        () -> {
                            getterStarted.countDown();
                            return handler.getWorkerMessage();
                        });
        Thread reader = Thread.ofVirtual().unstarted(getMessages);
        try {
            synchronized (messages) {
                reader.start();
                assertTrue(
                        "worker-message getter did not start",
                        getterStarted.await(4, TimeUnit.SECONDS));
                assertEquals(100, getMessages.get(4, TimeUnit.SECONDS).size());
            }
        } finally {
            reader.join(TimeUnit.SECONDS.toMillis(4));
            assertFalse(
                    "worker-message getter remained blocked after releasing the monitor",
                    reader.isAlive());
        }
    }

    public void testBatchDeletionReportsAChildRemovedByAnotherWorkerBeforeDeletingTheParent()
            throws Exception {
        var work = createTempDir("batch-cleanup");
        var result = Files.writeString(work.resolve("result.txt"), "result");
        var concurrentDeletion =
                new File(work.toString()) {
                    @Override
                    public File[] listFiles() {
                        File[] entries = super.listFiles();
                        try {
                            Files.delete(result);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                        return entries;
                    }
                };

        PrintStream previous = System.err;
        var messages = new ByteArrayOutputStream();
        try (var diagnostic = new PrintStream(messages, true, StandardCharsets.UTF_8)) {
            System.setErr(diagnostic);
            try {
                assertFalse(
                        "failed child deletion reported success",
                        BatchHandler.recurseDelete(concurrentDeletion));
            } finally {
                System.setErr(previous);
            }
        }

        assertTrue("parent was removed despite child deletion failure", Files.isDirectory(work));
        String warning = messages.toString(StandardCharsets.UTF_8);
        assertTrue(warning, warning.contains(result.toAbsolutePath() + " FAILED"));
    }

    public void testBatchDeletionRemovesNestedFilesButLeavesTheParentIntact() throws Exception {
        var parent = createTempDir("batch-cleanup");
        var work = Files.createDirectory(parent.resolve("batch"));
        var nested = Files.createDirectories(work.resolve("provider/output"));
        Files.writeString(nested.resolve("result.txt"), "result");
        var sibling = Files.writeString(parent.resolve("other-result.txt"), "other");

        assertTrue(BatchHandler.recurseDelete(work.toFile()));
        assertFalse(Files.exists(work));
        assertEquals("other", Files.readString(sibling));
        assertFalse(BatchHandler.recurseDelete(work.toFile()));
    }

    public void testBatchRejectsMissingAndUnknownRequestParameters() throws Exception {
        SolrQueryResponse unknown = execute(req("command", "not-a-command"));
        assertEquals("Unknown command: not-a-command", unknown.getValues().get("message"));
        assertTrue(
                ((List<?>) unknown.getValues().get("availableCommands")).contains("_test-params"));

        assertBadRequest("command", "status");
        assertBadRequest("command", "receive-data");
        assertBadRequest("command", "receive-data", "jobid", "unknown");
        assertBadRequest("command", "get-results");
        assertBadRequest("command", "get-results", "jobid", "unknown");
    }

    public void testGetResultsDistinguishesAnOmittedJobIdFromAnUnknownJob() throws Exception {
        Exception missing = execute(req("command", "get-results")).getException();
        Exception unknown =
                execute(req("command", "get-results", "jobid", "absent-job")).getException();

        assertEquals("The 'jobid' parameter is missing", missing.getMessage());
        assertEquals("No results available (yet) for: absent-job", unknown.getMessage());
    }

    public void testGetResultsUsesRequestedContentType() throws Exception {
        String jobid = run(req("command", "_test-params", "q", "*:*"), "input data");
        SolrQueryRequest request =
                req("command", "get-results", "jobid", jobid, "contentType", "text/plain");
        SolrQueryResponse response = new SolrQueryResponse();
        try {
            h.getCore().execute(handler, request, response);
            ContentStream content =
                    (ContentStream) response.getValues().get(RawResponseWriter.CONTENT);
            assertNotNull(content);
            assertEquals("text/plain", content.getContentType());
            assertEquals("raw", request.getParams().get("wt"));
            assertFalse(response.isHttpCaching());
        } finally {
            request.close();
        }
    }

    private SolrQueryResponse execute(SolrQueryRequest request) throws Exception {
        return execute(handler, request);
    }

    private SolrQueryResponse execute(BatchHandler target, SolrQueryRequest request)
            throws Exception {
        SolrQueryResponse response = new SolrQueryResponse();
        try {
            h.getCore().execute(target, request, response);
            return response;
        } finally {
            request.close();
        }
    }

    private NamedList<Object> createDefaults(String workdir) {
        NamedList<Object> defaults = new NamedList<>();
        defaults.add("allowed", ".*");
        defaults.add("asynchronous", false);
        defaults.add("workdir", workdir);
        return defaults;
    }

    private BatchHandler createProviderHandler(NamedList<Object> defaults) {
        NamedList<Object> args = new NamedList<>();
        args.add("defaults", defaults);
        NamedList<Object> providers = new NamedList<>();
        providers.add(
                "_test-params",
                "org.apache.solr.handler.batch.TestBatchRequestHandler$TestProvider");
        args.add("providers", providers);

        BatchHandler testHandler = new BatchHandler();
        testHandler.init(args);
        return testHandler;
    }

    private void runOneBatch(BatchHandler target, String jobid) throws Exception {
        SolrQueryResponse registered =
                execute(target, req("command", "_test-params", "jobid", jobid));
        assertNull(registered.getException());
        assertEquals(jobid, registered.getValues().get("jobid"));
        SolrQueryResponse started = execute(target, req("command", "start"));
        assertNull(started.getException());
        assertEquals("idle", started.getValues().get("status"));
    }

    private String relativeToUserDir(File path) {
        return new File(System.getProperty("user.dir"))
                .toPath()
                .toAbsolutePath()
                .relativize(path.toPath().toAbsolutePath())
                .toString();
    }

    private void assertBadRequest(String... params) throws Exception {
        Exception error = execute(req(params)).getException();
        assertTrue(
                "Expected a bad request for " + Arrays.toString(params) + ", got " + error,
                error instanceof SolrException);
        assertEquals(400, ((SolrException) error).code());
    }

    private String getResponse(SolrQueryRequest req) throws IOException, InterruptedException {
        SolrQueryResponse rsp = new SolrQueryResponse();
        try {
            h.getCore().execute(handler, req, rsp);
            awaitIdle();

            StringWriter sw = new StringWriter(32000);
            QueryResponseWriter responseWriter = h.getCore().getQueryResponseWriter(req);
            responseWriter.write(sw, req, rsp);
            return sw.toString();
        } finally {
            req.close();
        }
    }

    private String run(SolrQueryRequest req) throws InterruptedException {
        return run(req, null);
    }

    private String run(SolrQueryRequest req, String data) throws InterruptedException {
        SolrQueryResponse rsp = new SolrQueryResponse();
        try {
            SolrCore core = h.getCore();
            core.execute(handler, req, rsp);
            req.close();

            String jobid = (String) rsp.getValues().get("jobid");
            assert jobid != null;

            if (data != null) {
                // now send data to be used for dumping
                req = req("command", "receive-data", "jobid", jobid);
                rsp = new SolrQueryResponse();
                List<ContentStream> cs = new ArrayList<ContentStream>(1);
                ContentStreamBase f = new ContentStreamBase.StringStream(data);
                cs.add(f);
                ((LocalSolrQueryRequest) req).setContentStreams(cs);
                core.execute(handler, req, rsp);
                awaitIdle();
                req.close();
            }


            req = req("command", "start");
            rsp = new SolrQueryResponse();
            core.execute(handler, req, rsp);
            awaitIdle();
            req.close();
            return jobid;
        } finally {
            req.close();
        }
    }

    private void awaitIdle() throws InterruptedException {
        long start = System.nanoTime();
        while (handler.isBusy()) {
            assertTrue(
                    "batch worker did not report idle within five seconds",
                    System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5));
            Thread.sleep(10);
        }
    }

    private void checkFile(String... expected) throws IOException {
        List<String> lines = h.getCore().getResourceLoader().getLines(generatedTransliterations.getAbsolutePath());
        for (String t : expected) {
            if (t.charAt(0) == '!') {
                assertFalse("Present: " + t, lines.contains(t.substring(1)));
            } else {
                assertTrue("Missing: " + t, lines.contains(t));
            }
        }
    }


    private static final List<BatchHandlerRequestQueue> queue = new ArrayList<BatchHandlerRequestQueue>();
    private static final List<SolrParams> params = new ArrayList<SolrParams>();

    private static class TrackingContentStream implements ContentStream {
        private final byte[] bytes;
        private boolean closed;

        private TrackingContentStream(String value) {
            bytes = value.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public String getName() {
            return "tracking-stream";
        }

        @Override
        public String getSourceInfo() {
            return "test";
        }

        @Override
        public String getContentType() {
            return "text/plain";
        }

        @Override
        public Long getSize() {
            return (long) bytes.length;
        }

        @Override
        public InputStream getStream() {
            return new ByteArrayInputStream(bytes) {
                @Override
                public void close() throws IOException {
                    closed = true;
                    super.close();
                }
            };
        }

        @Override
        public Reader getReader() {
            return new InputStreamReader(getStream(), StandardCharsets.UTF_8);
        }
    }

    public static class TestProvider extends BatchProvider {

        @Override
        public void run(SolrQueryRequest locReq, BatchHandlerRequestQueue q)
                throws Exception {
            ModifiableSolrParams pars = new ModifiableSolrParams(locReq.getParams());

            String jobid = pars.get("jobid");
            String workDir = pars.get("#workdir");

            File input = new File(workDir + "/" + jobid + ".input");
            if (input.canRead()) {
                pars.set("#file", input.toString());
                pars.set("#data", new Scanner(input, "UTF-8").useDelimiter("\\A").next());

                File jobFile = new File(workDir + "/" + jobid);
                BufferedWriter out = new BufferedWriter(new FileWriter(jobFile), 1024 * 256);
                out.write("test-handler jobid:" + jobid);
                out.close();
            }

            params.add(pars);
            queue.add(q);
        }

        @Override
        public String getDescription() {
            return "Test provider";
        }

    }

    private static final class FinishesDuringRunningCheckQueue extends BatchHandlerRequestQueue {
        private final String jobid;
        private boolean finishedDuringRunningCheck;

        private FinishesDuringRunningCheckQueue(String jobid) {
            this.jobid = jobid;
        }

        @Override
        public boolean isJobidRunning(String jobid) {
            if (this.jobid.equals(jobid) && super.isJobidRunning(jobid)) {
                BatchHandlerRequestData completed = pop();
                registerFinishedBatch(completed);
                finishedDuringRunningCheck = true;
            }
            return super.isJobidRunning(jobid);
        }
    }

    public static final class CountingProvider extends BatchProvider {
        private static SolrQueryRequest jobRequest;

        @Override
        public void run(SolrQueryRequest locReq, BatchHandlerRequestQueue queue)
                throws IOException {
            jobRequest = locReq;
            int hits = locReq.getSearcher().count(new TermQuery(new Term("id", "1")));
            var params = locReq.getParams();
            Files.writeString(
                    new File(params.get("#workdir"), params.get("jobid")).toPath(),
                    Integer.toString(hits));
        }

        @Override
        public String getDescription() {
            return "Counts an indexed document and writes the count.";
        }
    }

    public static class TestProviderFail extends BatchProvider {

        @Override
        public void run(SolrQueryRequest locReq, BatchHandlerRequestQueue q)
                throws Exception {
            throw new SolrException(ErrorCode.BAD_REQUEST, "Woooot!");
        }

        @Override
        public String getDescription() {
            return "Failing provider";
        }

    }

    // Uniquely for Junit 3
    public static junit.framework.Test suite() {
        return new junit.framework.JUnit4TestAdapter(TestBatchRequestHandler.class);
    }
}
