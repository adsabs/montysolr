package org.apache.solr.handler.batch;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.TokenFilterFactory;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.TokenizerFactory;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.AttributeFactory;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.util.Utils;
import org.junit.BeforeClass;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class TestBatchPositionlessAnalysis extends SolrTestCaseJ4 {
    private static final ThreadLocal<PositionlessObservation> OBSERVED_POSITIONLESS_TOKENS =
            new ThreadLocal<>();

    private static final class PositionlessObservation implements AutoCloseable {
        private final List<String> terms = new ArrayList<>();
        private TokenStream openStream;

        @Override
        public void close() throws IOException {
            if (openStream != null) {
                openStream.close();
            }
        }
    }

    @BeforeClass
    public static void indexLabels() throws Exception {
        String conf = "solr/collection1/conf/";
        SolrTestSetup.initCore(
                conf + "solrconfig-basic.xml", conf + "schema-batch-positionless.xml");
        assertU(adoc("id", "labels", "author_label", "Maya Stone", "author_label", "Leo Finch"));
        assertU(adoc("id", "no-label"));
        assertU(
                adoc(
                        "id",
                        "positionless-match",
                        "author_label",
                        "maya",
                        "search_text",
                        "Maya neighbor"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testAnalyzedExportKeepsEachNormalizedValueWithoutPositionMetadata()
            throws Exception {
        var directory = createTempDir("positionless-export");
        try (var request =
                req(
                        "q",
                        "id:labels",
                        "fields",
                        "id,author_label",
                        "analyze",
                        "true",
                        "jobid",
                        "result.json",
                        "#workdir",
                        directory.toString())) {
            new BatchProviderDumpAnalyzedFields().run(request, new BatchHandlerRequestQueue());
        }

        var dump =
                (Map<?, ?>)
                        Utils.fromJSONString(Files.readString(directory.resolve("result.json")));
        assertEquals(
                List.of(
                        Map.of(
                                "id",
                                List.of("labels"),
                                "author_label",
                                List.of("maya stone", "leo finch"))),
                dump.get("data"));
    }

    public static final class EndCheckingFilterFactory extends TokenFilterFactory {
        public EndCheckingFilterFactory(Map<String, String> args) {
            super(args);
        }

        @Override
        public TokenStream create(TokenStream input) {
            return new TokenFilter(input) {
                private final CharTermAttribute term = getAttribute(CharTermAttribute.class);
                private boolean exhausted;

                @Override
                public void reset() throws IOException {
                    super.reset();
                    exhausted = false;
                }

                @Override
                public final boolean incrementToken() throws IOException {
                    if (exhausted) {
                        throw new IllegalStateException(
                                "Exporter continued after token stream exhaustion");
                    }
                    exhausted = !input.incrementToken();
                    var observer = OBSERVED_POSITIONLESS_TOKENS.get();
                    if (!exhausted && observer != null) {
                        observer.openStream = this;
                        observer.terms.add(term.toString());
                    }
                    return !exhausted;
                }

                @Override
                public void close() throws IOException {
                    super.close();
                    var observer = OBSERVED_POSITIONLESS_TOKENS.get();
                    if (observer != null && observer.openStream == this) {
                        observer.openStream = null;
                    }
                }
            };
        }
    }

    public void testAnalyzedExportLeavesAFieldEmptyWhenItsStreamHasNoTermAttribute()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "position-only-export",
                        "nonterm_analysis",
                        "stored",
                        "search_text",
                        "Safe Value"));
        assertU(commit("waitSearcher", "true"));
        var directory = createTempDir("position-only-export");
        try (var request =
                req(
                        "q",
                        "id:position-only-export",
                        "fields",
                        "nonterm_analysis,search_text",
                        "analyze",
                        "true",
                        "jobid",
                        "result.json",
                        "#workdir",
                        directory.toString())) {
            new BatchProviderDumpAnalyzedFields().run(request, new BatchHandlerRequestQueue());
        }

        var result =
                (Map<?, ?>)
                        Utils.fromJSONString(Files.readString(directory.resolve("result.json")));
        assertEquals(
                List.of(
                        Map.of(
                                "nonterm_analysis",
                                List.of(),
                                "search_text",
                                List.of("safe", "value"))),
                result.get("data"));
    }

    public void testWordGroupExportRetainsPositionedGroupsBesidePositionlessValues()
            throws Exception {
        var directory = createTempDir("positionless-word-groups");
        Files.writeString(directory.resolve("groups.input"), "maya\n");

        try (var request =
                req(
                        "jobid",
                        "groups",
                        "#workdir",
                        directory.toString(),
                        "fields",
                        "search_text,author_label",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0")) {
            new BatchProviderFindWordGroups().run(request, new BatchHandlerRequestQueue());
        }

        assertEquals(List.of("maya|neighbor\t1"), Files.readAllLines(directory.resolve("groups")));
    }

    public void testWordGroupExportReleasesItsInputBeforeCollectingDocuments() throws Exception {
        Path directory = createTempDir("word-group-input");
        Files.writeString(directory.resolve("groups.input"), "maya\n");

        try (var input = new BatchProviderTest.CloseTrackingInput();
                var request =
                        req(
                                "jobid",
                                "groups",
                                "#workdir",
                                directory.toString(),
                                "fields",
                                "search_text",
                                "maxlen",
                                "2",
                                "lowerLimit",
                                "0.0")) {
            var provider =
                    new BatchProviderFindWordGroups() {
                        @Override
                        BufferedReader openBatchInput(File file) throws IOException {
                            return input.track(super.openBatchInput(file));
                        }
                    };
            var queue =
                    new BatchHandlerRequestQueue() {
                        @Override
                        public boolean isStopped() {
                            input.assertClosed();
                            return super.isStopped();
                        }
                    };

            provider.run(request, queue);
        }

        assertEquals(List.of("maya|neighbor\t1"), Files.readAllLines(directory.resolve("groups")));
    }

    public void testPositionedEmptyTermDoesNotOccupyAWordGroupSlot() throws Exception {
        assertU(adoc("id", "punctuated-group", "punctuation_text", "Quartz --- Relay"));
        assertU(commit("waitSearcher", "true"));
        var directory = createTempDir("empty-positioned-term");
        Files.writeString(directory.resolve("groups.input"), "quartz\n");

        try (var request =
                req(
                        "jobid",
                        "groups",
                        "#workdir",
                        directory.toString(),
                        "fields",
                        "punctuation_text",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0")) {
            new BatchProviderFindWordGroups().run(request, new BatchHandlerRequestQueue());
        }

        assertEquals(List.of("quartz|relay\t1"), Files.readAllLines(directory.resolve("groups")));
    }

    public void testWordGroupExportSkipsAnalysisThatReportsPositionsWithoutTerms()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "nonterm-stream",
                        "nonterm_analysis",
                        "stored value",
                        "search_text",
                        "unique neighbor"));
        assertU(commit("waitSearcher", "true"));

        var directory = createTempDir("nonterm-analysis-stream");
        Files.writeString(directory.resolve("groups.input"), "unique\n");

        try (var request =
                req(
                        "jobid",
                        "groups",
                        "#workdir",
                        directory.toString(),
                        "fields",
                        "nonterm_analysis,search_text",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0")) {
            new BatchProviderFindWordGroups().run(request, new BatchHandlerRequestQueue());
        }

        assertEquals(
                List.of("unique|neighbor\t1"), Files.readAllLines(directory.resolve("groups")));
    }

    public void testRejectedNonpositiveWordWindowsDoNotAnalyzeSubsequentPositionlessValues()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "invalid-positionless-window",
                        "author_label",
                        "before anchor",
                        "author_label",
                        "anchor",
                        "search_text",
                        "anchor"));
        assertU(commit("waitSearcher", "true"));
        var directory = createTempDir("invalid-positionless-window");
        Files.writeString(directory.resolve("groups.input"), "anchor\n");
        for (String window : List.of("0", "-1")) {
            try (var request =
                            req(
                                    "jobid",
                                    "groups",
                                    "#workdir",
                                    directory.toString(),
                                    "fields",
                                    "author_label,search_text",
                                    "maxlen",
                                    window,
                                    "lowerLimit",
                                    "0.0");
                    var observed = new PositionlessObservation()) {
                assertEquals(
                        1,
                        request.getSearcher()
                                .count(new TermQuery(new Term("search_text", "anchor"))));
                OBSERVED_POSITIONLESS_TOKENS.set(observed);
                try {
                    expectThrows(
                            RuntimeException.class,
                            () ->
                                    new BatchProviderFindWordGroups()
                                            .run(request, new BatchHandlerRequestQueue()));
                } finally {
                    OBSERVED_POSITIONLESS_TOKENS.remove();
                }
                assertFalse(
                        "window " + window + " analyzed the later stored value: " + observed.terms,
                        observed.terms.contains("anchor"));
            }
        }
    }

    public void testPositionlessContinuationChangesLaterPositionedWindows() throws Exception {
        assertU(
                adoc(
                        "id",
                        "island",
                        "author_label",
                        "island",
                        "author_label",
                        "   ",
                        "search_text",
                        "left right"));
        assertU(
                adoc(
                        "id",
                        "peninsula",
                        "author_label",
                        "peninsula",
                        "author_label",
                        "noise",
                        "search_text",
                        "left right"));
        assertU(commit("waitSearcher", "true"));

        var directory = createTempDir("positionless-state");
        Files.writeString(directory.resolve("groups.input"), "island\npeninsula\n");

        // These field names give the stored-field HashSet order id, author_label, search_text.
        try (var request =
                req(
                        "jobid",
                        "groups",
                        "#workdir",
                        directory.toString(),
                        "fields",
                        "id,author_label,search_text",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0")) {
            new BatchProviderFindWordGroups().run(request, new BatchHandlerRequestQueue());
        }

        assertEquals(List.of("left|right\t1"), Files.readAllLines(directory.resolve("groups")));
    }

    public void testLaterPositionlessMatchRestartsAnExpiredPositionedWindow() throws Exception {
        assertU(
                adoc(
                        "id",
                        "quartz",
                        "author_label",
                        "quartz",
                        "author_label",
                        "a",
                        "author_label",
                        "b",
                        "author_label",
                        "quartz",
                        "search_text",
                        "revived pair"));
        assertU(
                adoc(
                        "id",
                        "pearl",
                        "author_label",
                        "pearl",
                        "author_label",
                        "a",
                        "author_label",
                        "b",
                        "search_text",
                        "expired pair"));
        assertU(commit("waitSearcher", "true"));

        var directory = createTempDir("positionless-restart");
        Files.writeString(directory.resolve("groups.input"), "quartz\npearl\n");
        try (var request =
                req(
                        "jobid",
                        "groups",
                        "#workdir",
                        directory.toString(),
                        "fields",
                        "id,author_label,search_text",
                        "maxlen",
                        "2",
                        "lowerLimit",
                        "0.0")) {
            new BatchProviderFindWordGroups().run(request, new BatchHandlerRequestQueue());
        }

        assertEquals(List.of("revived|pair\t1"), Files.readAllLines(directory.resolve("groups")));
    }

    public static final class PositionlessTokenizerFactory extends TokenizerFactory {
        public PositionlessTokenizerFactory(Map<String, String> args) {
            super(args);
        }

        @Override
        public Tokenizer create(AttributeFactory factory) {
            // Use separate attributes instead of the packed token that also supplies positions.
            return new KeywordTokenizer(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY, 256);
        }
    }

    public static final class PositionOnlyTokenizerFactory extends TokenizerFactory {
        public PositionOnlyTokenizerFactory(Map<String, String> args) {
            super(args);
        }

        @Override
        public Tokenizer create(AttributeFactory factory) {
            return new Tokenizer(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY) {
                private final PositionIncrementAttribute position =
                        addAttribute(PositionIncrementAttribute.class);
                private boolean emitted;

                @Override
                public void reset() throws IOException {
                    super.reset();
                    emitted = false;
                }

                @Override
                public boolean incrementToken() {
                    if (emitted) {
                        return false;
                    }
                    clearAttributes();
                    position.setPositionIncrement(1);
                    emitted = true;
                    return true;
                }
            };
        }
    }
}
