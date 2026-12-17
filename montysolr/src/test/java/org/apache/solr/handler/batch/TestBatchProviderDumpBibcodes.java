package org.apache.solr.handler.batch;

import org.apache.solr.common.SolrException;
import org.apache.solr.common.params.CommonParams;
import org.apache.solr.common.util.Utils;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.util.LogListener;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestBatchProviderDumpBibcodes extends BatchProviderTest {
    private static final String JOB_ID = "bibcode-export";

    public void testExportsOnlyTheRequestedBibcodesAcrossSegments() throws Exception {
        createIndex();
        Path directory = createTempDir();
        Files.writeString(
                directory.resolve(JOB_ID + ".input"),
                "  XXXXXXXXXXXX5 \nmissing\nxxxxxxxxxxxx1\nxxxxxxxxxxxx8\nxxxxxxxxxxxx5\n");
        try (var warnings =
                        LogListener.warn(BatchProviderDumpBibcodes.class).substring("empty set");
                var request = dumpRequest(directory)) {
            var data = dump(request, directory);
            assertNull("partial matches are not an empty selection", warnings.pollMessage());
            assertEquals(3, data.size());
            assertEquals(
                    Set.of(
                            Map.of(
                                    "bibcode",
                                    List.of("xxxxxxxxxxxx1"),
                                    "title",
                                    List.of("green wall")),
                            Map.of(
                                    "bibcode",
                                    List.of("xxxxxxxxxxxx5"),
                                    "title",
                                    List.of("no fight")),
                            Map.of(
                                    "bibcode",
                                    List.of("xxxxxxxxxxxx8"),
                                    "title",
                                    List.of("for peace"))),
                    new HashSet<>(data));
        }
    }

    public void testExportReleasesItsBibcodeInputFile() throws Exception {
        createIndex();
        Path directory = createTempDir();
        Files.writeString(directory.resolve(JOB_ID + ".input"), "xxxxxxxxxxxx5\n");

        try (var input = new CloseTrackingInput();
                var request = dumpRequest(directory)) {
            var provider =
                    new BatchProviderDumpBibcodes() {
                        @Override
                        BufferedReader openBatchInput(File file) throws IOException {
                            return input.track(super.openBatchInput(file));
                        }
                    };

            provider.run(request, new BatchHandlerRequestQueue());

            input.assertClosed();
        }

        var result = (Map<?, ?>) Utils.fromJSONString(Files.readString(directory.resolve(JOB_ID)));
        assertEquals(
                List.of(Map.of("bibcode", List.of("xxxxxxxxxxxx5"), "title", List.of("no fight"))),
                result.get("data"));
    }

    public void testBibcodeExportMarksTheRequestAsAnIdSelectionRatherThanTheIgnoredQuery()
            throws Exception {
        createIndex();
        Path directory = createTempDir();
        Files.writeString(directory.resolve(JOB_ID + ".input"), "xxxxxxxxxxxx5\n");

        try (var request =
                req(
                        "jobid",
                        JOB_ID,
                        "#workdir",
                        directory.toString(),
                        "fields",
                        "bibcode,title",
                        "analyze",
                        "false",
                        CommonParams.Q,
                        "bibcode:xxxxxxxxxxxx1")) {
            assertEquals(
                    List.of(
                            Map.of(
                                    "bibcode",
                                    List.of("xxxxxxxxxxxx5"),
                                    "title",
                                    List.of("no fight"))),
                    dump(request, directory));
            assertEquals("custom ids", request.getParams().get(CommonParams.Q));
        }
    }

    public void testUnknownBibcodesProduceAnEmptyJsonDataArrayAndWarnTheOperator()
            throws Exception {
        createIndex();
        Path directory = createTempDir();
        Files.writeString(directory.resolve(JOB_ID + ".input"), "missing\n\n");
        try (var warnings =
                        LogListener.warn(BatchProviderDumpBibcodes.class).substring("empty set");
                var request = dumpRequest(directory)) {
            assertEquals(List.of(), dump(request, directory));
            assertNotNull("missing warning for an empty selection", warnings.pollMessage());
        }
    }

    public void testMissingInputNamesTheExpectedFile() throws Exception {
        Path directory = createTempDir();
        try (var request = dumpRequest(directory)) {
            var error =
                    expectThrows(
                            SolrException.class,
                            () ->
                                    new BatchProviderDumpBibcodes()
                                            .run(request, new BatchHandlerRequestQueue()));
            assertEquals(400, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains(JOB_ID + ".input"));
        }
    }

    public void testUnknownCacheNamesTheRequestedCache() throws Exception {
        Path directory = createTempDir();
        Files.writeString(directory.resolve(JOB_ID + ".input"), "xxxxxxxxxxxx1\n");
        try (var request =
                req(
                        "jobid",
                        JOB_ID,
                        "#workdir",
                        directory.toString(),
                        "cache_name",
                        "unavailable-cache")) {
            var error =
                    expectThrows(
                            SolrException.class,
                            () ->
                                    new BatchProviderDumpBibcodes()
                                            .run(request, new BatchHandlerRequestQueue()));
            assertEquals(500, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("unavailable-cache"));
        }
    }

    public void testDescriptionIdentifiesTheBibcodeInputAndJsonOutput() {
        String description = new BatchProviderDumpBibcodes().getDescription();

        assertTrue(description, description.contains("bibcodes"));
        assertTrue(description, description.contains("JSON"));
    }

    private static SolrQueryRequest dumpRequest(Path directory) {
        return req(
                "jobid",
                JOB_ID,
                "#workdir",
                directory.toString(),
                "fields",
                "bibcode,title",
                "analyze",
                "false");
    }

    private static List<?> dump(SolrQueryRequest request, Path directory) throws Exception {
        new BatchProviderDumpBibcodes().run(request, new BatchHandlerRequestQueue());
        var result = (Map<?, ?>) Utils.fromJSONString(Files.readString(directory.resolve(JOB_ID)));
        return (List<?>) result.get("data");
    }
}
