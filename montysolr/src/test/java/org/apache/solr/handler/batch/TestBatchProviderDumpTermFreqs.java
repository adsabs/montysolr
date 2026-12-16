package org.apache.solr.handler.batch;

import org.apache.lucene.tests.util.LuceneTestCase.SuppressCodecs;
import org.apache.solr.common.SolrException;
import org.junit.BeforeClass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@SuppressCodecs({"Lucene3x", "SimpleText"})
public class TestBatchProviderDumpTermFreqs extends BatchProviderTest {
    @BeforeClass
    public static void indexTermFixture() {
        assertU(adoc("id", "84001", "bibcode", "freq-first", "text", "Photon photon orbit"));
        assertU(commit("waitSearcher", "true"));
        assertU(adoc("id", "84002", "bibcode", "freq-second", "text", "photon"));
        assertU(adoc("id", "84003", "bibcode", "freq-third", "text", "spectra"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testExportReportsTermFrequencyAndDocumentFrequencySeparateFromOtherFields()
            throws Exception {
        var sections = readSections(export(new BatchHandlerRequestQueue(), "text,bibcode text"));
        assertEquals(
                Map.of(
                        "text", List.of("orbit\t1\t1", "photon\t3\t2", "spectra\t1\t1"),
                        "bibcode",
                                List.of(
                                        "freq-first\t1\t1",
                                        "freq-second\t1\t1",
                                        "freq-third\t1\t1")),
                sections);
    }

    public void testConfiguredShortNameLoadsTheExportAndAdvertisesBothFrequencies()
            throws Exception {
        var directory = createTempDir("term-frequencies-by-provider-name");
        var queue = new BatchHandlerRequestQueue();
        var provider = new BatchHandler().new BatchProviderLazyLoader();
        provider.setName("BatchProviderDumpTermFreqs");
        provider.setQueue(queue);
        try (var request =
                req("jobid", "freqs.tsv", "#workdir", directory.toString(), "fields", "text")) {
            provider.run(request, queue);
        }

        assertEquals(
                List.of("orbit\t1\t1", "photon\t3\t2", "spectra\t1\t1"),
                readSections(directory.resolve("freqs.tsv")).get("text"));
        var description = provider.getDescription();
        assertTrue(
                description, description.contains("termFreq") && description.contains("docFreq"));
    }

    public void testIndexedFieldWithNoTermsStillHasItsOwnSection() throws Exception {
        var sections = readSections(export(new BatchHandlerRequestQueue(), "text_sw,text"));
        assertEquals(
                List.of("# term stats is not available for this field"), sections.get("text_sw"));
        assertEquals(List.of("orbit\t1\t1", "photon\t3\t2", "spectra\t1\t1"), sections.get("text"));
    }

    public void testUnindexedFieldIsRejectedBeforeWritingItsExport() {
        var error =
                expectThrows(
                        SolrException.class,
                        () -> export(new BatchHandlerRequestQueue(), "text,author_collector"));
        assertEquals(400, error.code());
        assertTrue(error.getMessage(), error.getMessage().contains("author_collector"));
    }

    public void testStoppedJobAbortsAtTheTermScanCancellationBoundary() throws Exception {
        var tokens = new StringBuilder();
        for (int term = 0; term < 10_000; term++) {
            tokens.append('t').append(term).append(' ');
        }
        assertU(
                adoc(
                        "id",
                        "84004",
                        "bibcode",
                        "freq-cancellable",
                        "unique_terms",
                        tokens.toString()));
        assertU(commit("waitSearcher", "true"));
        try {
            var queue = new BatchHandlerRequestQueue();
            queue.stop();
            IOException error =
                    expectThrows(IOException.class, () -> export(queue, "unique_terms"));
            assertTrue(error.getMessage(), error.getMessage().contains("interrupted"));
        } finally {
            assertU(delI("84004"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    private Path export(BatchHandlerRequestQueue queue, String fields) throws Exception {
        var directory = createTempDir("term-frequencies");
        try (var request =
                req("jobid", "freqs.tsv", "#workdir", directory.toString(), "fields", fields)) {
            new BatchProviderDumpTermFreqs().run(request, queue);
        }
        return directory.resolve("freqs.tsv");
    }

    private static Map<String, List<String>> readSections(Path file) throws IOException {
        var lines = Files.readAllLines(file);
        assertEquals("term\ttermFreq\tdocFreq", lines.getFirst());
        var sections = new HashMap<String, List<String>>();
        for (int i = 1; i < lines.size(); ) {
            final String line = lines.get(i++);
            if (line.isBlank()) {
                continue;
            }
            assertTrue("expected a field section, got " + line, line.startsWith("# "));
            int start = i;
            while (i < lines.size() && !lines.get(i).isBlank()) {
                i++;
            }
            assertNull(
                    "duplicate field section",
                    sections.put(line.substring(2), lines.subList(start, i)));
        }
        return sections;
    }
}
