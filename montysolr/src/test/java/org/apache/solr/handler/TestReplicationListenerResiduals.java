package org.apache.solr.handler;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.SolrTestCaseJ4.SuppressSSL;
import org.apache.solr.common.util.JavaBinCodec;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.util.LogListener;
import org.junit.AfterClass;
import org.junit.BeforeClass;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

@SuppressSSL // The in-process coordinator serves plain HTTP.
public class TestReplicationListenerResiduals extends SolrTestCaseJ4 {
    private static final String MASTER_PORT_PROPERTY = "replication.listener.test.port";
    private static final String OBSERVER_PORT_PROPERTY = "replication.listener.observer.port";
    private static final String ENDPOINT = "/replication-events";
    private static final List<RecordedRequest> REQUESTS = new CopyOnWriteArrayList<>();
    private static final List<RecordedRequest> OBSERVER_REQUESTS = new CopyOnWriteArrayList<>();
    private static volatile Object delayResponse = "0";
    private static volatile boolean omitDelay;
    private static volatile boolean disconnectOnDelayRequest;
    private static HttpServer coordinator;
    private static HttpServer observerCoordinator;

    @BeforeClass
    public static void beforeClass() throws Exception {
        coordinator = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        coordinator.createContext("/", TestReplicationListenerResiduals::handleRequest);
        coordinator.start();
        observerCoordinator = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        observerCoordinator.createContext(
                "/", TestReplicationListenerResiduals::handleObserverRequest);
        observerCoordinator.start();
        System.setProperty(
                MASTER_PORT_PROPERTY, Integer.toString(coordinator.getAddress().getPort()));
        System.setProperty(
                OBSERVER_PORT_PROPERTY,
                Integer.toString(observerCoordinator.getAddress().getPort()));

        schemaString = "solr/collection1/conf/schema-minimal.xml";
        configString = "solr/collection1/conf/solrconfig-replication-listener-residuals.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    @AfterClass
    public static void afterClass() {
        if (coordinator != null) {
            coordinator.stop(0);
        }
        if (observerCoordinator != null) {
            observerCoordinator.stop(0);
        }
        System.clearProperty(MASTER_PORT_PROPERTY);
        System.clearProperty(OBSERVER_PORT_PROPERTY);
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        REQUESTS.clear();
        OBSERVER_REQUESTS.clear();
        delayResponse = "0";
        omitDelay = false;
        disconnectOnDelayRequest = false;
    }

    public void testCommitUsesTheSlaveMasterUrlAndParsesAStringDelay() throws Exception {
        delayResponse = "00";
        commitChangedIndex();

        assertRequestSeen("give-me-delay", null);
        assertRequestSeen("delaying-index", "0");
        assertRequestSeen("activating-index", "0");
        assertRequestSeen("index-loaded", null);
        assertTrue(
                "listener must use the slave masterUrl, not the observer URL",
                OBSERVER_REQUESTS.isEmpty());
        for (RecordedRequest request : REQUESTS) {
            assertEquals(ENDPOINT, request.path);
            assertEquals("foo", request.parameters.get("q"));
            assertNotNull(request.parameters.get("hostid"));
        }
    }

    public void testIntegerCoordinatorDelayIsUsedForSearcherActivation() throws Exception {
        delayResponse = Integer.valueOf(1);

        commitChangedIndex();

        assertRequestSeen("delaying-index", "1");
        assertRequestSeen("activating-index", "1");
    }

    public void testFloatCoordinatorDelayIsUsedForSearcherActivation() throws Exception {
        delayResponse = Float.valueOf(1.75f);

        commitChangedIndex();

        assertRequestSeen("delaying-index", "1");
        assertRequestSeen("activating-index", "1");
    }

    public void testMissingCoordinatorDelayFallsBackToImmediateActivation() throws Exception {
        omitDelay = true;

        try (var errors =
                LogListener.error(ReplicationEventListener.class)
                        .substring("Error contacting/getting data from coordinator.")) {
            commitChangedIndex();
            assertNotNull(
                    "missing coordinator delay should have its own diagnostic",
                    errors.pollMessage());
        }

        assertRequestSeen("give-me-delay", null);
        assertRequestSeen("delaying-index", "0");
        assertRequestSeen("activating-index", "0");
    }

    public void testUnsupportedCoordinatorDelayTypeFallsBackToImmediateActivation()
            throws Exception {
        delayResponse = Long.valueOf(1);

        commitChangedIndex();

        assertRequestSeen("delaying-index", "0");
        assertRequestSeen("activating-index", "0");
    }

    public void testInvalidCoordinatorDelayFallsBackToImmediateActivation() throws Exception {
        delayResponse = "not-a-number";

        commitChangedIndex();

        assertRequestSeen("give-me-delay", null);
        assertRequestSeen("delaying-index", "0");
        assertRequestSeen("activating-index", "0");
    }

    public void testCoordinatorConnectionFailureDoesNotPreventCommitLifecycle() throws Exception {
        disconnectOnDelayRequest = true;

        commitChangedIndex();

        assertRequestSeen("give-me-delay", null);
        assertRequestSeen("delaying-index", "0");
        assertRequestSeen("activating-index", "0");
        assertRequestSeen("index-loaded", null);
    }

    public void testInitialSearcherDoesNotContactCoordinator() throws Exception {
        ReplicationEventListener listener = new ReplicationEventListener(h.getCore());
        NamedList<Object> args = new NamedList<>();
        args.add("endpoint", ENDPOINT);
        listener.init(args);

        listener.newSearcher(null, null);

        assertTrue(REQUESTS.isEmpty());
        assertTrue(OBSERVER_REQUESTS.isEmpty());
    }

    public void testInterruptedSearcherDelayReportsInterruptionAndRestoresStatus()
            throws Exception {
        delayResponse = Integer.valueOf(0);
        ReplicationEventListener listener = new ReplicationEventListener(h.getCore());
        NamedList<Object> args = new NamedList<>();
        args.add("endpoint", ENDPOINT);
        listener.init(args);

        var searcherRef = h.getCore().getSearcher();
        try {
            var searcher = searcherRef.get();
            Thread.currentThread().interrupt();
            RuntimeException failure =
                    expectThrows(
                            RuntimeException.class, () -> listener.newSearcher(searcher, searcher));
            assertTrue(failure.getCause() instanceof InterruptedException);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
            searcherRef.decref();
        }

        assertRequestSeen("give-me-delay", null);
        assertRequestSeen("delaying-index", "0");
        assertRequestSeen("delay-interrupted", null);
        assertRequestAbsent("activating-index");
    }

    private void commitChangedIndex() {
        assertU(adoc("id", "replication-listener-residual", "bibcode", "listener-residual"));
        assertU(commit("waitSearcher", "true"));
    }

    private void assertRequestAbsent(String event) {
        for (RecordedRequest request : REQUESTS) {
            if (event.equals(request.parameters.get("event"))) {
                fail(
                        "Did not expect coordinator request event="
                                + event
                                + ", received "
                                + REQUESTS);
            }
        }
    }

    private void assertRequestSeen(String event, String value) {
        for (RecordedRequest request : REQUESTS) {
            if (event.equals(request.parameters.get("event"))
                    && (value == null || value.equals(request.parameters.get("value")))) {
                return;
            }
        }
        fail(
                "Expected coordinator request event="
                        + event
                        + (value == null ? "" : " value=" + value)
                        + ", received "
                        + REQUESTS);
    }

    private static void handleRequest(HttpExchange exchange) throws IOException {
        Map<String, String> parameters = parseParameters(exchange.getRequestURI().getRawQuery());
        REQUESTS.add(new RecordedRequest(exchange.getRequestURI().getPath(), parameters));

        if ("give-me-delay".equals(parameters.get("event")) && disconnectOnDelayRequest) {
            exchange.close();
            return;
        }

        writeResponse(exchange, parameters);
    }

    private static void handleObserverRequest(HttpExchange exchange) throws IOException {
        Map<String, String> parameters = parseParameters(exchange.getRequestURI().getRawQuery());
        OBSERVER_REQUESTS.add(new RecordedRequest(exchange.getRequestURI().getPath(), parameters));
        writeResponse(exchange, parameters);
    }

    private static void writeResponse(HttpExchange exchange, Map<String, String> parameters)
            throws IOException {
        NamedList<Object> response = new NamedList<>();
        if ("give-me-delay".equals(parameters.get("event")) && !omitDelay) {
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
        Map<String, String> parameters = new LinkedHashMap<>();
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
            this.parameters = parameters;
        }

        @Override
        public String toString() {
            return path + parameters;
        }
    }
}
