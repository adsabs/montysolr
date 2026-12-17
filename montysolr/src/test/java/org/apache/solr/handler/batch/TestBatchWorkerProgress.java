/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.solr.handler.batch;

import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.LocalSolrQueryRequest;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.response.SolrQueryResponse;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public class TestBatchWorkerProgress extends LuceneTestCase {
    public void testAsynchronousWorkerFinishesTheRegisteredJob() throws Exception {
        Path workDirectory = createTempDir();
        String job = "async-result";
        var handler = handler(workDirectory, WriteResult.class);

        assertEquals(job, execute(handler, "run-test-provider", job).getValues().get("jobid"));
        try (var start = request("start", job)) {
            handler.handleRequestBody(start, new SolrQueryResponse());
            awaitIdle(handler);
        }
        assertEquals("finished", execute(handler, "status", job).getValues().get("job-status"));
        assertEquals("batch result", Files.readString(workDirectory.resolve(job)));
    }

    public void testAsyncWorkerReportsAQueueResetRaceAndClosesItsStartRequest() throws Exception {
        var handler = handler(createTempDir(), WriteResult.class);
        var queue = new ResetRaceQueue();
        handler.queue = queue;
        String job = "reset-race";
        assertEquals(job, execute(handler, "run-test-provider", job).getValues().get("jobid"));

        var startRequest = new TrackingRequest("start", job);
        var startResponse = new SolrQueryResponse();
        var start =
                new FutureTask<>(
                        () -> {
                            handler.handleRequestBody(startRequest, startResponse);
                            return null;
                        });
        Thread.ofVirtual().start(start);
        try {
            assertTrue(
                    "worker did not reach the queue check",
                    queue.checked.await(4, TimeUnit.SECONDS));
            start.get(4, TimeUnit.SECONDS);
            assertEquals(
                    "I am idle",
                    execute(handler, "info", job).getValues().get("lastWorkerMessage"));
            var reset = execute(handler, "reset", job);
            assertEquals("busy", reset.getValues().get("status"));

            queue.release.countDown();
            awaitIdle(handler);
            assertTrue(
                    "worker error was not reported: " + handler.getWorkerMessage().get(0),
                    handler.getWorkerMessage().get(0).startsWith("Worker error..."));
            assertTrue(
                    "async callback did not close the start request",
                    startRequest.closed.await(4, TimeUnit.SECONDS));
            assertFalse(handler.isBusy());
        } finally {
            queue.release.countDown();
            awaitIdle(handler);
            startRequest.close();
        }
    }

    public void testStartReportsTheExistingWorkerWhileItsProviderIsStillRunning() throws Exception {
        var handler = handler(createTempDir(), PausedProvider.class);
        String job = "paused-job";
        assertEquals(job, execute(handler, "run-test-provider", job).getValues().get("jobid"));
        var pause = new Pause(new CountDownLatch(1), new CountDownLatch(1));
        PausedProvider.pause = pause;
        try (var startRequest = request("start", job)) {
            var started = new SolrQueryResponse();
            var start =
                    new FutureTask<>(
                            () -> {
                                handler.handleRequestBody(startRequest, started);
                                return started;
                            });
            Thread.ofVirtual().start(start);
            try {
                assertTrue("provider did not begin", pause.entered().await(4, TimeUnit.SECONDS));
                assertEquals("busy", start.get(4, TimeUnit.SECONDS).getValues().get("status"));
                var duplicate = execute(handler, "start", job).getValues();
                assertEquals("busy", duplicate.get("status"));
                assertTrue(String.valueOf(duplicate.get("message")).contains("already running"));
                assertNotNull(duplicate.get("info"));
                var detail = execute(handler, "detailed-info", job).getValues();
                var messages = (List<?>) detail.get("allMessages");
                assertTrue(
                        messages.toString(),
                        messages.stream()
                                .map(Object::toString)
                                .anyMatch(
                                        message ->
                                                message.startsWith("Running in the background")
                                                        && message.contains("jobid=" + job)));
            } finally {
                pause.release().countDown();
                awaitIdle(handler);
            }
        } finally {
            PausedProvider.pause = null;
        }

        assertEquals("finished", execute(handler, "status", job).getValues().get("job-status"));
    }

    public void testMissingRelativeWorkDirectoryStaysAnchoredToItsInitialLocation()
            throws Exception {
        Path initialRoot = createTempDir();
        Path newRoot = createTempDir();
        String previousRoot = System.getProperty("user.dir");
        String relativeWork = "batch-work-" + UUID.randomUUID();
        Path unintendedWork = Path.of(previousRoot).resolve(relativeWork);
        String job = "relative-result";
        var handler = handler(Path.of(relativeWork), WriteResult.class);
        handler.setAsynchronous(false);

        try {
            System.setProperty("user.dir", initialRoot.toString());
            assertEquals(job, execute(handler, "run-test-provider", job).getValues().get("jobid"));
            Path work = initialRoot.resolve(relativeWork);
            assertTrue("the relative work directory was not created", Files.isDirectory(work));

            System.setProperty("user.dir", newRoot.toString());
            execute(handler, "start", job);
            assertEquals("batch result", Files.readString(work.resolve(job)));
            assertFalse(
                    "a later request created a second work directory",
                    Files.exists(newRoot.resolve(relativeWork)));
        } finally {
            System.setProperty("user.dir", previousRoot);
            // A misresolved relative mkdir may have used the process directory.
            Files.deleteIfExists(unintendedWork);
        }
    }

    public void testStopPreservesPendingWorkUntilTheNextStart() throws Exception {
        var handler = handler(createTempDir(), PausedProvider.class);
        String active = "stop-active";
        String pending = "stop-pending";
        assertEquals(
                active, execute(handler, "run-test-provider", active).getValues().get("jobid"));
        assertEquals(
                pending, execute(handler, "run-test-provider", pending).getValues().get("jobid"));

        var pause = new Pause(new CountDownLatch(1), new CountDownLatch(1));
        var stopTimers = new ThreadGroup("batch-test-stop");
        var stop = new FutureTask<>(() -> execute(handler, "stop", active));
        PausedProvider.pause = pause;
        try (var start = request("start", active)) {
            handler.handleRequestBody(start, new SolrQueryResponse());
            try {
                assertTrue(
                        "first provider did not enter", pause.entered().await(4, TimeUnit.SECONDS));

                Thread caller = Thread.ofPlatform().group(stopTimers).start(stop);
                stop.get(4, TimeUnit.SECONDS);
                assertTrue(caller.join(Duration.ofSeconds(4)));
                assertEquals(
                        "stop must schedule a grace period for the active worker",
                        1,
                        stopTimers.enumerate(new Thread[2], false));

                pause.release().countDown();
                awaitIdle(handler);
                var info =
                        (java.util.Map<?, ?>)
                                execute(handler, "info", active).getValues().get("info");
                assertEquals("1", info.get("queueSize"));
                assertEquals(
                        "finished",
                        execute(handler, "status", active).getValues().get("job-status"));

                try (var restart = request("start", pending)) {
                    handler.handleRequestBody(restart, new SolrQueryResponse());
                    awaitIdle(handler);
                }
                assertEquals(
                        "finished",
                        execute(handler, "status", pending).getValues().get("job-status"));
            } finally {
                pause.release().countDown();
                try {
                    awaitIdle(handler);
                } finally {
                    // The production stop command also starts a grace-period timer.
                    // It no longer has a worker to interrupt once both requests are idle.
                    Thread[] timers = new Thread[2];
                    int count = stopTimers.enumerate(timers, false);
                    for (int i = 0; i < count; i++) {
                        timers[i].interrupt();
                        assertTrue(timers[i].join(Duration.ofSeconds(4)));
                    }
                }
            }
        } finally {
            PausedProvider.pause = null;
        }
    }

    public void testStopTimerClearsBusyBeforeTheInterruptedWorkerFinishes() throws Exception {
        var handler = handler(createTempDir(), InterruptIgnoringProvider.class);
        String job = "stop-active-worker";
        execute(handler, "run-test-provider", job);
        var pause =
                new InterruptPause(
                        new CountDownLatch(1), new CountDownLatch(1), new CountDownLatch(1));
        InterruptIgnoringProvider.pause = pause;
        var startRequest = new TrackingRequest("start", job);
        var stopTimers = new ThreadGroup("batch-test-stop-active");
        Thread[] timers = new Thread[2];
        Thread timer = null;

        try {
            handler.handleRequestBody(startRequest, new SolrQueryResponse());
            assertTrue("provider did not enter", pause.entered().await(4, TimeUnit.SECONDS));

            var stop = new FutureTask<>(() -> execute(handler, "stop", job));
            Thread caller = Thread.ofPlatform().group(stopTimers).start(stop);
            stop.get(4, TimeUnit.SECONDS);
            assertTrue(caller.join(Duration.ofSeconds(4)));
            assertEquals(1, stopTimers.enumerate(timers, false));
            timer = timers[0];

            var errors = new ByteArrayOutputStream();
            PrintStream previousErrorStream = System.err;
            try (var diagnostics = new PrintStream(errors, true, StandardCharsets.UTF_8)) {
                System.setErr(diagnostics);
                try {
                    // Wake the production grace-period timer without waiting ten seconds.
                    timer.interrupt();
                    assertTrue("stop timer did not finish", timer.join(Duration.ofSeconds(4)));
                } finally {
                    System.setErr(previousErrorStream);
                }
            }
            assertTrue(
                    "worker did not receive the stop interrupt",
                    pause.interrupted().await(4, TimeUnit.SECONDS));
            assertEquals("idle", execute(handler, "info", job).getValues().get("status"));

            pause.release().countDown();
            assertTrue(
                    "worker did not close its start request",
                    startRequest.closed.await(4, TimeUnit.SECONDS));
            assertTrue(handler.queue.isJobidFinished(job));
            // The timer and worker both release the busy slot on this path.
            expectThrows(IllegalStateException.class, handler::isBusy);
            String diagnostic = errors.toString(StandardCharsets.UTF_8);
            assertTrue(
                    diagnostic,
                    diagnostic.contains("java.lang.InterruptedException")
                            && diagnostic.contains(BatchHandler.class.getName()));
        } finally {
            pause.release().countDown();
            if (timer != null && timer.isAlive()) {
                timer.interrupt();
                assertTrue("stop timer did not finish", timer.join(Duration.ofSeconds(4)));
            }
            try {
                assertTrue(
                        "worker did not close its start request",
                        startRequest.closed.await(4, TimeUnit.SECONDS));
            } finally {
                if (startRequest.closed.getCount() != 0) {
                    startRequest.close();
                }
                InterruptIgnoringProvider.pause = null;
            }
        }
    }

    public void testStopInterruptsAnIdleWorkerStillClosingItsRequest() throws Exception {
        var handler = handler(createTempDir(), WriteResult.class);
        String job = "stop-closing-worker";
        execute(handler, "run-test-provider", job);
        var closing = new CountDownLatch(1);
        var released = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var closed = new CountDownLatch(1);
        var start =
                new LocalSolrQueryRequest(
                        null,
                        new ModifiableSolrParams().set("command", "start").set("jobid", job)) {
                    @Override
                    public void close() {
                        closing.countDown();
                        try {
                            released.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            interrupted.countDown();
                            Thread.currentThread().interrupt();
                        } finally {
                            super.close();
                            closed.countDown();
                        }
                    }
                };

        var stopTimers = new ThreadGroup("batch-test-stop-closing");
        var stop = new FutureTask<>(() -> execute(handler, "stop", job));
        Thread[] timers = new Thread[2];
        try {
            handler.handleRequestBody(start, new SolrQueryResponse());
            assertTrue("worker did not reach request close", closing.await(4, TimeUnit.SECONDS));
            assertFalse(handler.isBusy());
            Thread caller = Thread.ofPlatform().group(stopTimers).start(stop);
            stop.get(4, TimeUnit.SECONDS);
            assertTrue(caller.join(Duration.ofSeconds(4)));
            assertEquals(1, stopTimers.enumerate(timers, false));

            // Interrupt only the grace-period sleep; the real timer still owns the worker
            // interrupt.
            timers[0].interrupt();
            assertTrue(timers[0].join(Duration.ofSeconds(4)));
            assertTrue(
                    "stop did not interrupt the closing worker",
                    interrupted.await(4, TimeUnit.SECONDS));
            assertTrue(handler.getWorkerMessage().contains("Interrupting thread!"));
            assertEquals("finished", execute(handler, "status", job).getValues().get("job-status"));
            assertFalse(handler.isBusy());
        } finally {
            released.countDown();
            assertTrue("worker did not close its request", closed.await(4, TimeUnit.SECONDS));
        }
    }

    private static BatchHandler handler(
            Path workDirectory, Class<? extends BatchProvider> provider) {
        var defaults = new NamedList<Object>();
        defaults.add("workdir", workDirectory.toString());
        defaults.add("asynchronous", true);
        var providers = new NamedList<String>();
        providers.add("run-test-provider", provider.getName());
        var config = new NamedList<Object>();
        config.add("defaults", defaults);
        config.add("providers", providers);
        var handler = new BatchHandler();
        handler.init(config);
        return handler;
    }

    private static SolrQueryResponse execute(BatchHandler handler, String command, String job)
            throws Exception {
        try (var req = request(command, job)) {
            var response = new SolrQueryResponse();
            handler.handleRequestBody(req, response);
            return response;
        }
    }

    private static void awaitIdle(BatchHandler handler) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (handler.isBusy()) {
            assertTrue("registered batch job never became idle", System.nanoTime() - deadline < 0);
            Thread.sleep(10);
        }
    }

    private record Pause(CountDownLatch entered, CountDownLatch release) {}

    private record InterruptPause(
            CountDownLatch entered, CountDownLatch release, CountDownLatch interrupted) {}

    private static final class ResetRaceQueue extends BatchHandlerRequestQueue {
        private final CountDownLatch checked = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private boolean pauseNextCheck = true;

        @Override
        public boolean hasMore() {
            boolean result = super.hasMore();
            if (pauseNextCheck) {
                pauseNextCheck = false;
                checked.countDown();
                try {
                    if (!release.await(4, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("test did not release the queue check");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            return result;
        }
    }

    private static final class TrackingRequest extends LocalSolrQueryRequest {
        private final CountDownLatch closed = new CountDownLatch(1);

        private TrackingRequest(String command, String job) {
            super(null, new ModifiableSolrParams().set("command", command).set("jobid", job));
        }

        @Override
        public void close() {
            try {
                super.close();
            } finally {
                closed.countDown();
            }
        }
    }

    public static final class PausedProvider extends BatchProvider {
        private static volatile Pause pause;

        @Override
        public String getDescription() {
            return "Waits for the test to release the active job.";
        }

        @Override
        public void run(SolrQueryRequest req, BatchHandlerRequestQueue queue)
                throws InterruptedException {
            Pause current = pause;
            current.entered().countDown();
            assertTrue(
                    "test did not release the provider",
                    current.release().await(10, TimeUnit.SECONDS));
        }
    }

    private static SolrQueryRequest request(String command, String job) {
        return new LocalSolrQueryRequest(
                null, new ModifiableSolrParams().set("command", command).set("jobid", job));
    }

    public static final class InterruptIgnoringProvider extends BatchProvider {
        private static volatile InterruptPause pause;

        @Override
        public String getDescription() {
            return "Waits for the test to release the active job after an interrupt.";
        }

        @Override
        public void run(SolrQueryRequest req, BatchHandlerRequestQueue queue) {
            InterruptPause current = pause;
            current.entered().countDown();
            while (true) {
                try {
                    current.release().await();
                    return;
                } catch (InterruptedException e) {
                    current.interrupted().countDown();
                }
            }
        }
    }

    public static final class WriteResult extends BatchProvider {
        @Override
        public String getDescription() {
            return "Writes the registered job's result.";
        }

        @Override
        public void run(SolrQueryRequest req, BatchHandlerRequestQueue queue) throws Exception {
            var params = req.getParams();
            Path destination = Path.of(params.get("#workdir"), params.get("jobid"));
            Files.writeString(destination, "batch result");
        }
    }
}
