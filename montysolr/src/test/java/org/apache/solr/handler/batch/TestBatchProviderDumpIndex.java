package org.apache.solr.handler.batch;

import org.apache.lucene.index.Term;
import org.apache.lucene.util.FixedBitSet;
import org.apache.solr.common.util.SimpleOrderedMap;
import org.apache.solr.response.JSONDumper;
import org.apache.solr.response.SolrQueryResponse;
import org.junit.BeforeClass;
import org.noggit.JSONParser;
import org.noggit.ObjectBuilder;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class TestBatchProviderDumpIndex extends BatchProviderTest {
    @BeforeClass
    public static void indexExportDocuments() {
        for (int i = 1; i <= 8; i++) {
            assertU(
                    adoc(
                            "id",
                            Integer.toString(i),
                            "bibcode",
                            "snapshot-" + i,
                            "title",
                            "title " + i));
        }
        assertU(commit("waitSearcher", "true"));
        assertU(adoc("id", "9", "bibcode", "snapshot-9", "title", "title 9"));
        assertU(commit("waitSearcher", "true"));
        assertU(delI("2"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testDefaultExportWritesEachLiveDocumentExactlyOnce() throws Exception {
        var documents = parseDocuments(export(null, null));
        assertEquals(8, documents.size());
        assertEquals(
                Set.of(
                        "snapshot-1",
                        "snapshot-3",
                        "snapshot-4",
                        "snapshot-5",
                        "snapshot-6",
                        "snapshot-7",
                        "snapshot-8",
                        "snapshot-9"),
                documents.stream()
                        .map(document -> document.get("bibcode"))
                        .collect(Collectors.toSet()));
        for (var doc : documents) {
            assertEquals("title " + doc.get("id"), doc.get("title"));
        }
    }

    public void testExplicitMaskExportsOnlySelectedDocumentsAndRequestedFields() throws Exception {
        var documents =
                parseDocuments(export(List.of("snapshot-1", "snapshot-9"), "bibcode,title"));
        assertEquals(2, documents.size());
        assertEquals(
                Set.of(
                        Map.of("bibcode", "snapshot-1", "title", "title 1"),
                        Map.of("bibcode", "snapshot-9", "title", "title 9")),
                Set.copyOf(documents));
    }

    public void testAnExplicitEmptyMaskStillWritesAnEmptyTerminatedExport() throws Exception {
        String dump = export(List.of(), "bibcode");
        assertEquals(List.of(), parseDocuments(dump));
        assertTrue(dump.endsWith("\n"));
    }

    public void testCallerResponseHeaderIsOmittedOnlyWhenRequested() throws Exception {
        for (String omitHeader : new String[] {null, "false", "true"}) {
            try (var request = omitHeader == null ? req() : req("omitHeader", omitHeader)) {
                var response = new SolrQueryResponse();
                var header = new SimpleOrderedMap<Object>();
                header.add("status", 0);
                response.addResponseHeader(header);

                var output = new StringWriter();
                new JSONDumper(output, request, response).writeResponse();
                assertEquals(
                        "true".equals(omitHeader) ? null : header, response.getResponseHeader());
                assertEquals(8, parseDocuments(output.toString()).size());
            }
        }
    }

    public void testHeaderOmissionUsesTheRequestOptionsAtWriteTime() throws Exception {
        try (var request = req("omitHeader", "false")) {
            var response = new SolrQueryResponse();
            var header = new SimpleOrderedMap<Object>();
            header.add("status", 0);
            response.addResponseHeader(header);
            var output = new StringWriter();
            var dumper = new JSONDumper(output, request, response);

            request.setParams(params("omitHeader", "true"));
            dumper.writeResponse();

            assertNull(response.getResponseHeader());
            assertEquals(8, parseDocuments(output.toString()).size());
        }
    }

    private static String export(List<String> selectedBibcodes, String fields) throws Exception {
        Path workDir = createTempDir();
        try (var request =
                fields == null
                        ? req("jobid", "dump", "#workdir", workDir.toString())
                        : req("jobid", "dump", "#workdir", workDir.toString(), "fl", fields)) {
            var provider = new BatchProviderDumpIndex();
            if (selectedBibcodes != null) {
                var searcher = request.getSearcher();
                var mask = new FixedBitSet(searcher.maxDoc());
                for (String bibcode : selectedBibcodes) {
                    int doc = searcher.getFirstMatch(new Term("bibcode", bibcode));
                    assertTrue(bibcode, doc >= 0);
                    mask.set(doc);
                }
                provider.setDocsToCollect(mask);
            }
            provider.run(request, new BatchHandlerRequestQueue());
        }
        return Files.readString(workDir.resolve("dump"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> parseDocuments(String dump) throws IOException {
        // The provider emits comma-separated documents without an outer array.
        var parser = new JSONParser("[" + dump + "]");
        parser.setFlags(0);
        return (List<Map<String, Object>>) new ObjectBuilder(parser).getValStrict();
    }
}
