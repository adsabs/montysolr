package org.apache.solr.handler.batch;

import org.apache.lucene.index.Term;
import org.apache.lucene.util.FixedBitSet;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.common.util.Utils;
import org.apache.solr.response.JSONDumper;
import org.apache.solr.response.SolrQueryResponse;
import org.apache.solr.search.SolrReturnFields;
import org.junit.BeforeClass;

import java.io.FilterWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestBatchJsonExports extends BatchProviderTest {
    @BeforeClass
    public static void createDocuments() throws Exception {
        assertU(
                adoc(
                        "id",
                        "83001",
                        "bibcode",
                        "deleted-code",
                        "title",
                        "deleted",
                        "references",
                        "obsolete"));
        assertU(
                adoc(
                        "id",
                        "83002",
                        "bibcode",
                        "spectral-code",
                        "title",
                        "red \"sky\"\nsecond line",
                        "references",
                        "first",
                        "references",
                        "second",
                        "author",
                        "Fox-Cloud Trail",
                        "author",
                        "Nova",
                        "floatf",
                        "1.5",
                        "intf",
                        "42"));
        assertU(
                adoc(
                        "id",
                        "83003",
                        "bibcode",
                        "infrared-code",
                        "title",
                        "still live",
                        "references",
                        "single",
                        "intf",
                        "42"));
        assertU(adoc("id", "83004", "title", "outside the selection", "intf", "99"));
        assertU(commit("waitSearcher", "true"));
        assertU(delI("83001"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testIndexDumpSkipsDeletedDocumentsAndPreservesJsonFieldTypes() throws Exception {
        var data =
                byId(lines(run(new BatchProviderDumpIndex(), "fl", "id,title,references,floatf")));
        assertEquals(Set.of(83002, 83003, 83004), data.keySet());
        var first = data.get(83002);
        assertEquals("red \"sky\"\nsecond line", first.get("title"));
        assertEquals(List.of("first", "second"), first.get("references"));
        assertEquals(1.5, ((Number) first.get("floatf")).doubleValue(), 0.0);
        assertEquals(Set.of("id", "title", "references", "floatf"), first.keySet());
        assertEquals(List.of("single"), data.get(83003).get("references"));
        assertFalse(data.get(83004).containsKey("references"));
    }

    public void testIndexDumpPreservesItsRecordWhenTheFinalBlankLineExceedsTheSinkQuota()
            throws Exception {
        String record = "{\"id\":83002}\n";
        var output = new StringWriter();
        var quota =
                new FilterWriter(output) {
                    private int remaining = record.length();

                    @Override
                    public void write(char[] text, int offset, int length) throws IOException {
                        if (length > remaining) {
                            throw new IOException("export quota exceeded");
                        }
                        super.write(text, offset, length);
                        remaining -= length;
                    }
                };
        try (var request = req("fl", "id")) {
            var searcher = request.getSearcher();
            var onlySpectral = new FixedBitSet(searcher.maxDoc());
            onlySpectral.set(searcher.getFirstMatch(new Term("bibcode", "spectral-code")));
            var response = new SolrQueryResponse();
            response.setReturnFields(new SolrReturnFields(request));
            var dump = new JSONDumper(quota, request, response);
            dump.setBitset(onlySpectral);

            var failure = expectThrows(IOException.class, dump::writeResponse);
            assertEquals("export quota exceeded", failure.getMessage());
            assertEquals(record, output.toString());
        }
    }

    public void testQueryDumpWritesEachSelectedDocumentAsASeparateRecord() throws Exception {
        var data =
                byId(
                        lines(
                                run(
                                        new BatchProviderDumpDocsByQuery(),
                                        "q",
                                        "intf:42",
                                        "fl",
                                        "id,references")));
        assertEquals(Set.of(83002, 83003), data.keySet());
        assertEquals(Set.of("id", "references"), data.get(83002).keySet());
        assertEquals(List.of("first", "second"), data.get(83002).get("references"));
        assertEquals(List.of("single"), data.get(83003).get("references"));
    }

    public void testConfiguredShortProviderNameCanRunAQueryExport() throws Exception {
        var directory = createTempDir("short-batch-provider");
        var defaults = new NamedList<Object>();
        defaults.add("workdir", directory.toString());
        defaults.add("asynchronous", false);
        var providers = new NamedList<String>();
        providers.add("export-by-query", BatchProviderDumpDocsByQuery.class.getSimpleName());
        var config = new NamedList<Object>();
        config.add("defaults", defaults);
        config.add("providers", providers);
        var handler = new BatchHandler();
        handler.init(config);

        try (var registration =
                req(
                        "command",
                        "export-by-query",
                        "jobid",
                        "short-name",
                        "q",
                        "intf:42",
                        "fl",
                        "id,references")) {
            var response = new SolrQueryResponse();
            handler.handleRequestBody(registration, response);
            assertEquals("short-name", response.getValues().get("jobid"));
        }
        try (var start = req("command", "start")) {
            handler.handleRequestBody(start, new SolrQueryResponse());
        }

        var result = byId(lines(directory.resolve("short-name")));
        assertEquals(Set.of(83002, 83003), result.keySet());
        assertEquals(List.of("first", "second"), result.get(83002).get("references"));
    }

    public void testAnalyzedDumpGroupsStackedTokensAndClearsMissingFieldsBetweenDocuments()
            throws Exception {
        var data = analyzedDump(true);
        var first = data.get("83002");
        List<?> authors = (List<?>) first.get("author");
        assertEquals(4, authors.size());
        assertEquals(
                Set.of("fox", "foxcloud"),
                Set.copyOf(Arrays.asList(authors.get(0).toString().split("\\|"))));
        assertEquals(List.of("cloud", "trail", "nova"), authors.subList(1, 4));
        assertEquals(List.of("1.5"), first.get("floatf"));
        assertEquals(List.of(), data.get("83003").get("author"));
        assertEquals(List.of(), data.get("83003").get("floatf"));
    }

    public void testUnanalyzedDumpPreservesCompleteStoredValues() throws Exception {
        var data = analyzedDump(false);
        assertEquals(List.of("Fox-Cloud Trail", "Nova"), data.get("83002").get("author"));
        assertEquals(List.of("1.5"), data.get("83002").get("floatf"));
        assertEquals(List.of(), data.get("83003").get("author"));
    }

    public void testBibcodeExportNormalizesDeduplicatesAndSkipsUnresolvedIds() throws Exception {
        var directory = createTempDir("bibcode-export");
        Files.writeString(
                directory.resolve("selected.input"),
                "  SPECTRAL-CODE  \ninfrared-code\nspectral-code\ndeleted-code\nunknown-code\n");
        try (var request =
                req(
                        "jobid",
                        "selected",
                        "#workdir",
                        directory.toString(),
                        "fields",
                        "id,bibcode",
                        "analyze",
                        "false",
                        "q",
                        "id:83004")) {
            new BatchProviderDumpBibcodes().run(request, new BatchHandlerRequestQueue());
        }

        var dump =
                (Map<?, ?>) Utils.fromJSONString(Files.readString(directory.resolve("selected")));
        var rows = (List<?>) dump.get("data");
        assertEquals(2, rows.size());
        assertEquals(
                Set.of(
                        Map.of("id", List.of("83002"), "bibcode", List.of("spectral-code")),
                        Map.of("id", List.of("83003"), "bibcode", List.of("infrared-code"))),
                Set.copyOf(rows));
    }

    public void testJsonExportDescriptionsExplainWhatEachProviderSelects() {
        String analyzed = new BatchProviderDumpAnalyzedFields().getDescription();
        String byQuery = new BatchProviderDumpDocsByQuery().getDescription();
        String index = new BatchProviderDumpIndex().getDescription();
        assertTrue(analyzed, analyzed.contains("selected fields") && analyzed.contains("JSON"));
        assertTrue(byQuery, byQuery.contains("query") && byQuery.contains("JSON"));
        assertTrue(index, index.contains("selected docs") && index.contains("JSON"));
    }

    private Map<String, Map<?, ?>> analyzedDump(boolean analyze) throws Exception {
        var file =
                run(
                        new BatchProviderDumpAnalyzedFields(),
                        "q",
                        "intf:42",
                        "fields",
                        "id,author,floatf",
                        "analyze",
                        Boolean.toString(analyze));
        Map<?, ?> dump = (Map<?, ?>) Utils.fromJSONString(Files.readString(file));
        var rows = (List<?>) dump.get("data");
        assertEquals(2, rows.size());
        var result = new HashMap<String, Map<?, ?>>();
        for (Object value : rows) {
            var row = (Map<?, ?>) value;
            assertEquals(Set.of("id", "author", "floatf"), row.keySet());
            String id = ((List<?>) row.get("id")).getFirst().toString();
            assertNull("duplicate document in the export", result.put(id, row));
        }
        assertEquals(Set.of("83002", "83003"), result.keySet());
        return result;
    }

    private Path run(BatchProvider provider, String... options) throws Exception {
        var directory = createTempDir("batch-export");
        var params = params(options);
        params.set("jobid", "result.json").set("#workdir", directory.toString());
        try (var request = req(params)) {
            provider.run(request, new BatchHandlerRequestQueue());
        }
        return directory.resolve("result.json");
    }

    private static List<String> lines(Path file) throws Exception {
        return Files.readAllLines(file).stream().filter(line -> !line.isBlank()).toList();
    }

    private static Map<Integer, Map<?, ?>> byId(List<String> lines) {
        // The exporter writes the contents of a JSON array, without the surrounding brackets.
        var records = (List<?>) Utils.fromJSONString("[" + String.join("\n", lines) + "]");
        assertEquals("one document per nonblank line", records.size(), lines.size());
        var documents = new HashMap<Integer, Map<?, ?>>();
        for (Object record : records) {
            var document = (Map<?, ?>) record;
            assertNull(
                    "duplicate document in the export",
                    documents.put(((Number) document.get("id")).intValue(), document));
        }
        return documents;
    }
}
