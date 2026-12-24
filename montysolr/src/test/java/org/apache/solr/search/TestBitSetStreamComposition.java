package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.lucene.util.FixedBitSet;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.common.util.ContentStream;
import org.apache.solr.common.util.ContentStreamBase;
import org.apache.solr.common.util.SimpleOrderedMap;
import org.apache.solr.handler.component.BigQuerySearchHandler;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.request.SolrQueryRequestBase;
import org.apache.solr.request.SolrRequestInfo;
import org.apache.solr.response.ResultContext;
import org.apache.solr.response.SolrQueryResponse;
import org.apache.solr.util.LogListener;
import org.junit.BeforeClass;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.zip.DeflaterOutputStream;

public class TestBitSetStreamComposition extends SolrTestCaseJ4 {
    @BeforeClass
    public static void createDocuments() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/bitset-solrconfig.xml",
                "solr/collection1/conf/schema-bitset.xml");
        assertU(adoc("id", "set-a", "strid", "alpha"));
        assertU(adoc("id", "set-b", "strid", "beta"));
        assertU(adoc("id", "set-c", "strid", "gamma"));
        assertU(adoc("id", "set-d", "strid", "delta"));
        assertU(adoc("id", "set-e", "strid", "epsilon"));
        for (String id : List.of("set-f", "set-g", "set-h")) {
            assertU(adoc("id", id));
        }
        assertU(commit("waitSearcher", "true"));
    }

    public void testAttachedSetsAreCombinedInOrderWithTheInlineSetLast() throws Exception {
        var request =
                (SolrQueryRequestBase)
                        req(
                                "q",
                                "*:*",
                                "fl",
                                "id",
                                "sort",
                                "id asc",
                                "fq",
                                "{!bitset operator=or,not,xor v=$inline}");
        var searcher = request.getSearcher();
        byte[] bits = new byte[(searcher.maxDoc() + 7) / 8];
        for (String id : List.of("set-b", "set-e")) {
            int doc = searcher.getFirstMatch(new Term("id", id));
            bits[doc / 8] |= (byte) (0x80 >> (doc % 8));
        }
        request.setParams(
                new ModifiableSolrParams(request.getParams())
                        .set("inline", Base64.getEncoder().encodeToString(bits)));
        request.setContentStreams(
                List.of(
                        csv("first", "alpha", "beta"),
                        csv("second", "beta", "gamma", "delta"),
                        csv("third", "gamma", "delta")));
        assertQ(
                request,
                "//*[@numFound='2']",
                "//result/doc[1]/str[@name='id'][.='set-a']",
                "//result/doc[2]/str[@name='id'][.='set-e']");
    }

    public void testOnlySelectedStreamsContributeToTheDefaultIntersection() {
        var request =
                (SolrQueryRequestBase)
                        req("q", "*:*", "fl", "id", "fq", "{!bitset streamId=selected}");
        request.setContentStreams(
                List.of(
                        csv("selected", "alpha", "beta"),
                        csv("ignored", "epsilon"),
                        csv("selected", "beta", "gamma")));
        assertQ(request, "//*[@numFound='1']", "//doc/str[@name='id'][.='set-b']");
    }

    public void testNoRecognizedInputAndDisjointInputsBothMatchNothing() {
        assertQ(req("q", "*:*", "fq", "{!bitset}"), "//*[@numFound='0']");
        var request = (SolrQueryRequestBase) req("q", "*:*", "fq", "{!bitset streamId=missing}");
        request.setContentStreams(List.of(csv("not-present", "alpha")));
        assertQ(request, "//*[@numFound='0']");
        var disjoint = (SolrQueryRequestBase) req("q", "*:*", "fq", "{!bitset}");
        disjoint.setContentStreams(List.of(csv("first", "alpha"), csv("second", "beta")));
        assertQ(disjoint, "//*[@numFound='0']");
    }

    public void testDocsRequiresTheNamedSelectionInsteadOfUsingAnUnrelatedStream() {
        try (var request = (SolrQueryRequestBase) req()) {
            request.setContentStreams(List.of(csv("other", "alpha")));
            var function = new AqpFunctionQParser("selected", null, request.getParams(), request);

            var error =
                    expectThrows(
                            SolrException.class,
                            () -> AqpAdsabsSubQueryProvider.parsers.get("docs").parse(function));
            assertEquals(400, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("missing stream"));
        }
    }

    public void testDocsAcceptsAnInlineSelectionWithoutAnAttachedStream() throws Exception {
        try (var request = (SolrQueryRequestBase) req()) {
            var searcher = request.getSearcher();
            int doc = searcher.getFirstMatch(new Term("id", "set-b"));
            byte[] bits = new byte[(searcher.maxDoc() + 7) / 8];
            bits[doc / 8] |= (byte) (0x80 >> (doc % 8));
            request.setParams(
                    new ModifiableSolrParams()
                            .set(
                                    "selected",
                                    "{!bitset compression=none}"
                                            + Base64.getEncoder().encodeToString(bits)));
            var function = new AqpFunctionQParser("selected", null, request.getParams(), request);

            var query = AqpAdsabsSubQueryProvider.parsers.get("docs").parse(function);
            var hits = searcher.search(query, 10).scoreDocs;
            assertEquals(1, hits.length);
            assertEquals("set-b", searcher.storedFields().document(hits[0].doc).get("id"));
        }
    }

    public void testInlineDeflateMaskSelectsTheEncodedDocuments() throws Exception {
        try (var request = req("q", "*:*", "fl", "id")) {
            var searcher = request.getSearcher();
            byte[] mask = new byte[(searcher.maxDoc() + 7) / 8];
            for (String id : List.of("set-b", "set-g")) {
                int doc = searcher.getFirstMatch(new Term("id", id));
                mask[doc / 8] |= (byte) (0x80 >> (doc % 8));
            }
            var bytes = new ByteArrayOutputStream();
            try (var deflater = new DeflaterOutputStream(bytes)) {
                deflater.write(mask);
            }
            request.setParams(
                    new ModifiableSolrParams(request.getParams())
                            .set(
                                    "fq",
                                    "{!bitset compression=zip}"
                                            + Base64.getEncoder()
                                                    .encodeToString(bytes.toByteArray())));
            assertQ(
                    request,
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='set-b']",
                    "//doc/str[@name='id'][.='set-g']");
        }
    }

    public void testHeaderOnlyCsvContributesAnEmptyMaskInsteadOfRemovingItsOperator() {
        var request =
                (SolrQueryRequestBase)
                        req("q", "*:*", "fl", "id", "fq", "{!bitset operator=and,or}");
        request.setContentStreams(
                List.of(csv("first", "alpha"), csv("empty"), csv("last", "gamma")));

        assertQ(request, "//*[@numFound='1']", "//doc/str[@name='id'][.='set-c']");
    }

    public void testMissingMaskFromDecoderExtensionStillConsumesItsOperator() throws Exception {
        var plugin =
                new BitSetQParserPlugin() {
                    @Override
                    protected FixedBitSet fromByteArray(byte[] bytes, int[] bitMask) {
                        return null;
                    }
                };
        try (var request = (SolrQueryRequestBase) req()) {
            var unavailable = new ContentStreamBase.StringStream("AA==");
            unavailable.setContentType("big-query/bitset; id=selected");
            request.setContentStreams(
                    List.of(csv("selected", "alpha"), unavailable, csv("selected", "gamma")));
            var localParams =
                    new ModifiableSolrParams()
                            .set("streamId", "selected")
                            .set("operator", "and,or")
                            .set("v", "AA==");
            var query = plugin.createParser("", localParams, request.getParams(), request).parse();
            var searcher = request.getSearcher();
            var hits = searcher.search(query, 10).scoreDocs;

            assertEquals(2, hits.length);
            var stored = searcher.storedFields();
            assertEquals(
                    Set.of("set-a", "set-c"),
                    Set.of(
                            stored.document(hits[0].doc).get("id"),
                            stored.document(hits[1].doc).get("id")));
        }
    }

    public void testMismatchedOperatorCountReportsTheRejectedCombination() throws Exception {
        assertRejected("or,not", "inconsistent number of operators");
    }

    public void testUnknownOperatorIsReportedInsteadOfReturningTheFirstStream() throws Exception {
        assertRejected("replace", "Unknown bitset operator: replace");
    }

    public void testCompleteStreamResponseUsesTheHandlerCachingPolicy() throws Exception {
        assertCachingForStreamResponse(false, true);
    }

    public void testPartialStreamResponseCannotBeCached() throws Exception {
        assertCachingForStreamResponse(true, false);
    }

    public void testHandlerConvertsRawSyntaxFailuresToBadRequests() throws Exception {
        var syntax = new SyntaxError("Unbalanced embedded query");
        var response = invokeWithFailure(syntax);
        var error = (SolrException) response.getException();
        assertEquals(400, error.code());
        assertSame(syntax, error.getCause());
    }

    public void testHandlerKeepsIoFailuresAndLogsTheirDiagnostic() throws Exception {
        var failure = new IOException("Stream read interrupted before producing results");
        try (var listener =
                LogListener.error(BigQuerySearchHandler.class).substring(failure.getMessage())) {
            assertSame(failure, invokeWithFailure(failure).getException());
            assertNotNull("stream failure was not logged", listener.pollMessage());
        }
    }

    public void testHandlerReturnsConflictsWithoutLoggingAnError() throws Exception {
        var conflict =
                new SolrException(SolrException.ErrorCode.CONFLICT, "Collection view has changed");
        try (var listener =
                LogListener.error(BigQuerySearchHandler.class).substring(conflict.getMessage())) {
            assertSame(conflict, invokeWithFailure(conflict).getException());
            assertEquals(0, listener.getCount());
        }
    }

    private static void assertCachingForStreamResponse(boolean partial, boolean cacheable)
            throws Exception {
        try (var request = (SolrQueryRequestBase) req("q", "*:*", "fq", "{!bitset}")) {
            request.setContentStreams(List.of(csv("selection", "alpha")));
            var response = new SolrQueryResponse();
            response.addResponseHeader(new SimpleOrderedMap<>());
            if (partial) {
                response.setPartialResults(request);
            }
            response.setHttpCaching(false);
            var handler = request.getCore().getRequestHandler(null);
            SolrRequestInfo.setRequestInfo(new SolrRequestInfo(request, response));
            try {
                handler.handleRequest(request, response);
            } finally {
                SolrRequestInfo.clearRequestInfo();
            }

            assertNull(response.getException());
            assertEquals(1, ((ResultContext) response.getResponse()).getDocList().matches());
            assertEquals(cacheable, response.isHttpCaching());
        }
    }

    private static SolrQueryResponse invokeWithFailure(Exception failure) throws Exception {
        var handler =
                new BigQuerySearchHandler() {
                    @Override
                    public void handleRequestBody(
                            SolrQueryRequest request, SolrQueryResponse response) throws Exception {
                        throw failure;
                    }
                };
        try (var request = req()) {
            var response = new SolrQueryResponse();
            handler.handleRequest(request, response);
            return response;
        }
    }

    private static void assertRejected(String operator, String reason) throws Exception {
        ignoreException(reason);
        try (var request =
                (SolrQueryRequestBase)
                        req("q", "*:*", "fq", "{!bitset operator=" + operator + "}")) {
            request.setContentStreams(List.of(csv("first", "alpha"), csv("second", "beta")));
            SolrException error = expectThrows(SolrException.class, () -> h.query(request));
            assertTrue(error.toString(), error.getMessage().contains(reason));
        } finally {
            resetExceptionIgnores();
        }
    }

    private static ContentStream csv(String streamId, String... rows) {
        var stream = new ContentStreamBase.StringStream("strid\n" + String.join("\n", rows) + "\n");
        stream.setContentType("big-query/csv; id=" + streamId);
        return stream;
    }
}
