package org.apache.solr.handler.batch;

import org.apache.solr.common.SolrException;
import org.junit.BeforeClass;
import org.noggit.JSONParser;
import org.noggit.ObjectBuilder;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class TestBatchProviderDumpIndexFields extends BatchProviderTest {
    @BeforeClass
    public static void indexAnalyzedFixtures() {
        assertU(
                adoc(
                        "id",
                        "71",
                        "bibcode",
                        "analyzed-compound",
                        "text",
                        "Alpha-Beta\nGamma",
                        "floatf",
                        "1.5"));
        assertU(commit("waitSearcher", "true"));
        assertU(adoc("id", "72", "bibcode", "missing-fields"));
        assertU(adoc("id", "73", "bibcode", "not-selected", "text", "other"));
        assertU(adoc("id", "74", "bibcode", "no-analyzed-terms", "text", "!!!"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testAnalyzedExportKeepsStackedTermsAtOnePositionAndNoValuesForMissingFields()
            throws Exception {
        var records = records(export("id:[71 TO 72]", "id,text,floatf", true));
        assertEquals(Set.of("71", "72"), records.keySet());
        var compound = records.get("71");
        var positions = (List<?>) compound.get("text");
        assertEquals(3, positions.size());
        var first = Set.of(positions.get(0).toString().split("\\|"));
        var second = Set.of(positions.get(1).toString().split("\\|"));
        assertTrue(first.contains("alpha"));
        assertTrue(second.contains("beta"));
        assertTrue(first.contains("alphabeta") || second.contains("alphabeta"));
        assertEquals("gamma", positions.get(2));
        assertEquals(List.of("1.5"), compound.get("floatf"));
        assertEquals(
                Map.of("id", List.of("72"), "text", List.of(), "floatf", List.of()),
                records.get("72"));
    }

    public void testRawExportPreservesTheStoredValueIncludingItsLineBreak() throws Exception {
        var records = records(export("id:71", "id,text", false));
        assertEquals(
                Map.of("71", Map.of("id", List.of("71"), "text", List.of("Alpha-Beta\nGamma"))),
                records);
    }

    public void testStoredPunctuationSurvivesRawExportButHasNoAnalyzedTokens() throws Exception {
        var analyzed = records(export("id:74", "id,text", true));
        assertEquals(List.of(), analyzed.get("74").get("text"));

        var stored = records(export("id:74", "id,text", false));
        assertEquals(List.of("!!!"), stored.get("74").get("text"));
    }

    public void testEmptySelectionStillWritesACompleteExportWithMetadata() throws Exception {
        var result = export("id:999", "id,text", true);
        assertEquals(List.of(), result.get("data"));
        var description = (Map<?, ?>) result.get("description");
        assertTrue(description.containsKey("query"));
        assertEquals("4", description.get("maxDoc"));
    }

    public void testMissingAndUnstoredFieldSelectionsAreRejected() throws Exception {
        var workDir = createTempDir();
        try (var request = req("jobid", "dump", "#workdir", workDir.toString(), "q", "*:*")) {
            var error =
                    expectThrows(
                            SolrException.class,
                            () ->
                                    new BatchProviderDumpAnalyzedFields()
                                            .run(request, new BatchHandlerRequestQueue()));
            assertEquals(400, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("'fields'"));
        }
        try (var request =
                req(
                        "jobid",
                        "dump",
                        "#workdir",
                        workDir.toString(),
                        "q",
                        "*:*",
                        "fields",
                        "author_collector")) {
            var error =
                    expectThrows(
                            SolrException.class,
                            () ->
                                    new BatchProviderDumpAnalyzedFields()
                                            .run(request, new BatchHandlerRequestQueue()));
            assertEquals(400, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("author_collector"));
        }
    }

    public void testMissingSelectionQueryIsRejectedBeforeTheExportFileIsCreated() throws Exception {
        var workDir = createTempDir("analyzed-export-without-query");
        try (var request = req("jobid", "dump", "#workdir", workDir.toString(), "fields", "id")) {
            var error =
                    expectThrows(
                            SolrException.class,
                            () ->
                                    new BatchProviderDumpAnalyzedFields()
                                            .run(request, new BatchHandlerRequestQueue()));

            assertEquals(400, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("'q' parameter is missing"));
            assertFalse(Files.exists(workDir.resolve("dump")));
        }
    }

    private static Map<?, ?> export(String query, String fields, boolean analyze) throws Exception {
        var workDir = createTempDir();
        try (var request =
                req(
                        "jobid",
                        "dump",
                        "#workdir",
                        workDir.toString(),
                        "q",
                        query,
                        "fields",
                        fields,
                        "analyze",
                        Boolean.toString(analyze))) {
            new BatchProviderDumpAnalyzedFields().run(request, new BatchHandlerRequestQueue());
        }
        var parser = new JSONParser(Files.readString(workDir.resolve("dump")));
        parser.setFlags(0);
        return (Map<?, ?>) new ObjectBuilder(parser).getValStrict();
    }

    private static Map<String, Map<?, ?>> records(Map<?, ?> result) {
        return ((List<?>) result.get("data"))
                .stream()
                        .map(row -> (Map<?, ?>) row)
                        .collect(
                                Collectors.toMap(
                                        row -> ((List<?>) row.get("id")).getFirst().toString(),
                                        row -> row));
    }
}
