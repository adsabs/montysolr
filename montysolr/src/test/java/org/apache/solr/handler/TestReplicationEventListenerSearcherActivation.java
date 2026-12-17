package org.apache.solr.handler;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.SolrTestCaseJ4.SuppressSSL;
import org.apache.solr.common.util.JavaBinCodec;
import org.apache.solr.common.util.NamedList;
import org.junit.AfterClass;
import org.junit.BeforeClass;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@SuppressSSL
public class TestReplicationEventListenerSearcherActivation extends SolrTestCaseJ4 {
    private static final String PORT_PROPERTY = "replication.listener.searcher-test.port";
    private static final List<RecordedRequest> REQUESTS = new CopyOnWriteArrayList<>();
    private static final AtomicLong DELAYING_INDEX_AT = new AtomicLong();
    private static final AtomicLong ACTIVATING_INDEX_AT = new AtomicLong();
    private static volatile Object delayResponse = "0";
    private static volatile CountDownLatch delayingIndex = new CountDownLatch(0);
    private static volatile CountDownLatch allowDelayResponse = new CountDownLatch(0);
    private static volatile CountDownLatch activatingIndex = new CountDownLatch(0);
    private static List<RecordedRequest> initialSearcherRequests;
    private static HttpServer coordinator;

    @BeforeClass
    public static void beforeClass() throws Exception {
        coordinator = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        coordinator.createContext(
                "/", TestReplicationEventListenerSearcherActivation::handleRequest);
        coordinator.start();
        System.setProperty(PORT_PROPERTY, Integer.toString(coordinator.getAddress().getPort()));

        schemaString = "solr/collection1/conf/schema-minimal.xml";
        configString = "solr/collection1/conf/solrconfig-replication-listener-searcher-test.xml";
        SolrTestSetup.initCore(configString, schemaString);
        initialSearcherRequests = List.copyOf(REQUESTS);
    }

    @AfterClass
    public static void afterClass() {
        if (coordinator != null) {
            coordinator.stop(0);
        }
        System.clearProperty(PORT_PROPERTY);
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        REQUESTS.clear();
        delayResponse = "0";
        resetActivationEvents();
        allowDelayResponse = new CountDownLatch(0);
    }

    private static void resetActivationEvents() {
        DELAYING_INDEX_AT.set(0);
        ACTIVATING_INDEX_AT.set(0);
        delayingIndex = new CountDownLatch(1);
        activatingIndex = new CountDownLatch(1);
    }

    public void testInitialSearcherDoesNotAskCoordinatorForDelay() {
        assertTrue(
                "initial searcher activation must not contact the coordinator: "
                        + initialSearcherRequests,
                initialSearcherRequests.isEmpty());
    }

    public void testCoordinatorDelayKeepsOldSearcherVisibleUntilNewSearcherActivates()
            throws Exception {
        assertU(adoc("id", "old-searcher", "bibcode", "old-searcher"));
        assertU(commit("waitSearcher", "true"));
        REQUESTS.clear();
        resetActivationEvents();

        delayResponse = "2";
        allowDelayResponse = new CountDownLatch(1);
        assertU(adoc("id", "new-searcher", "bibcode", "new-searcher"));

        ExecutorService commitExecutor = Executors.newSingleThreadExecutor();
        try {
            var pendingCommit =
                    commitExecutor.submit(() -> assertU(commit("waitSearcher", "true")));
            assertTrue(
                    "the local coordinator should receive the delay event",
                    delayingIndex.await(5, TimeUnit.SECONDS));

            assertQ(req("q", "{!term f=id}new-searcher"), "//*[@numFound='0']");
            allowDelayResponse.countDown();
            pendingCommit.get(10, TimeUnit.SECONDS);
            assertTrue(
                    "the local coordinator should receive the activation event",
                    activatingIndex.await(5, TimeUnit.SECONDS));

            long elapsedMillis =
                    TimeUnit.NANOSECONDS.toMillis(
                            ACTIVATING_INDEX_AT.get() - DELAYING_INDEX_AT.get());
            assertTrue(
                    "the configured two-second delay must elapse before activation; elapsed="
                            + elapsedMillis,
                    elapsedMillis >= 1500);
            assertQ(req("q", "{!term f=id}new-searcher"), "//*[@numFound='1']");
        } finally {
            allowDelayResponse.countDown();
            commitExecutor.shutdown();
            if (!commitExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                commitExecutor.shutdownNow();
                fail("the commit worker did not finish");
            }
        }
    }

    private static void handleRequest(HttpExchange exchange) throws IOException {
        Map<String, String> parameters = parseParameters(exchange.getRequestURI().getRawQuery());
        String event = parameters.get("event");
        REQUESTS.add(new RecordedRequest(exchange.getRequestURI().getPath(), parameters));
        if ("delaying-index".equals(event)) {
            delayingIndex.countDown();
            try {
                if (!allowDelayResponse.await(10, TimeUnit.SECONDS)) {
                    throw new IOException(
                            "Timed out waiting for the test to inspect the old searcher");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting to send the delay response", e);
            }
            DELAYING_INDEX_AT.set(System.nanoTime());
        } else if ("activating-index".equals(event)) {
            ACTIVATING_INDEX_AT.set(System.nanoTime());
            activatingIndex.countDown();
        }

        NamedList<Object> response = new NamedList<>();
        if ("give-me-delay".equals(event)) {
            response.add("delay", delayResponse);
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        new JavaBinCodec().marshal(response, body);
        byte[] bytes = body.toByteArray();
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static Map<String, String> parseParameters(String query) throws IOException {
        java.util.LinkedHashMap<String, String> parameters = new java.util.LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return parameters;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals < 0 ? pair : pair.substring(0, equals);
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            parameters.put(
                    URLDecoder.decode(key, StandardCharsets.UTF_8.name()),
                    URLDecoder.decode(value, StandardCharsets.UTF_8.name()));
        }
        return parameters;
    }

    private static final class RecordedRequest {
        private final String path;
        private final Map<String, String> parameters;

        private RecordedRequest(String path, Map<String, String> parameters) {
            this.path = path;
            this.parameters = Map.copyOf(parameters);
        }

        @Override
        public String toString() {
            return path + parameters;
        }
    }
}
