package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.uhighlight.UnifiedHighlighter;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.common.util.Utils;
import org.apache.solr.highlight.MaxLengthHighlighter;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.response.ResultContext;
import org.junit.BeforeClass;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestMaxLengthHighlighting extends SolrTestCaseJ4 {
    @BeforeClass
    public static void indexDocuments() throws Exception {
        SolrTestSetup.initCore("solrconfig.xml", "schema.xml");
        assertU(adoc("id", "95001", "bibcode", "highlight-short", "title", "orbitprobe map"));
        assertU(
                adoc(
                        "id",
                        "95002",
                        "bibcode",
                        "highlight-long",
                        "title",
                        "orbitprobe reveals several previously uncharted systems"));
        assertU(adoc("id", "95003", "bibcode", "highlight-no-title", "abstract", "orbitprobe"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testSnippetAtTheExactLimitSurvivesWhileALongerSnippetIsDropped() throws Exception {
        var unlimited = snippets(-1);
        assertEquals(Set.of("95001", "95002"), unlimited.keySet());
        String shortSnippet = unlimited.get("95001");
        String longSnippet = unlimited.get("95002");
        assertTrue(shortSnippet, shortSnippet.contains("<mark>orbitprobe</mark>"));
        assertTrue(longSnippet, longSnippet.contains("<mark>orbitprobe</mark>"));
        assertTrue(longSnippet.length() > shortSnippet.length());
        assertEquals(unlimited, snippets(longSnippet.length()));
        assertEquals(Map.of("95001", shortSnippet), snippets(shortSnippet.length()));
    }

    public void testZeroLimitSuppressesSnippetsWithoutRemovingSearchHits() throws Exception {
        assertEquals(Map.of(), snippets(0));
    }

    public void testDisabledHighlightingOmitsSnippets() throws Exception {
        try (var request =
                req("q", "title:orbitprobe", "wt", "json", "hl", "false", "hl.fl", "title")) {
            var result = (Map<?, ?>) Utils.fromJSONString(h.query(request));
            assertFalse(result.containsKey("highlighting"));
        }
    }

    public void testHighlighterInvokedDirectlyStillHonorsTheDisabledFlag() throws Exception {
        try (var request = req("q", "title:orbitprobe", "hl", "false")) {
            var result = (ResultContext) h.queryAndResponse(null, request).getResponse();
            assertEquals(2, result.getDocList().matches());
            assertNull(
                    new MaxLengthHighlighter()
                            .doHighlighting(
                                    result.getDocList(),
                                    result.getQuery(),
                                    request,
                                    new String[] {"title"}));
        }
    }

    public void testLengthLimitKeepsAShortSnippetWhenAnExtensionOmitsAnotherField()
            throws Exception {
        var highlighter =
                new MaxLengthHighlighter() {
                    @Override
                    protected UnifiedHighlighter getHighlighter(SolrQueryRequest request) {
                        var delegate = super.getHighlighter(request);
                        return new UnifiedHighlighter(
                                UnifiedHighlighter.builder(
                                        request.getSearcher(),
                                        request.getSchema().getIndexAnalyzer())) {
                            @Override
                            public Map<String, String[]> highlightFields(
                                    String[] fields, Query query, int[] ids, int[] maxPassages)
                                    throws IOException {
                                // This extension supports titles but provides no array for
                                // abstracts.
                                int title = Arrays.asList(fields).indexOf("title");
                                var snippets =
                                        new HashMap<>(
                                                delegate.highlightFields(
                                                        new String[] {"title"},
                                                        query,
                                                        ids,
                                                        new int[] {maxPassages[title]}));
                                snippets.put("abstract", null);
                                return snippets;
                            }
                        };
                    }

                    @Override
                    protected NamedList<Object> encodeSnippets(
                            String[] keys, String[] fields, Map<String, String[]> snippets) {
                        String[] present =
                                Arrays.stream(fields)
                                        .filter(field -> snippets.get(field) != null)
                                        .toArray(String[]::new);
                        return super.encodeSnippets(keys, present, snippets);
                    }
                };
        try (var request =
                req(
                        "q",
                        "title:orbitprobe OR abstract:orbitprobe",
                        "hl",
                        "true",
                        "hl.fl",
                        "title,abstract",
                        "hl.fragsize",
                        "0",
                        "hl.requireFieldMatch",
                        "true",
                        "hl.tag.pre",
                        "<mark>",
                        "hl.tag.post",
                        "</mark>",
                        "hl.maxHighlightCharacters",
                        "30")) {
            var result = (ResultContext) h.queryAndResponse(null, request).getResponse();
            var output =
                    highlighter.doHighlighting(
                            result.getDocList(),
                            result.getQuery(),
                            request,
                            new String[] {"title", "abstract"});

            var selected = (NamedList<?>) output.get("95001");
            assertEquals(1, selected.size());
            var title = (String[]) selected.get("title");
            assertTrue(Arrays.toString(title), title[0].contains("<mark>orbitprobe</mark>"));
            assertEquals(0, ((NamedList<?>) output.get("95002")).size());
            assertEquals(0, ((NamedList<?>) output.get("95003")).size());
        }
    }

    public void testUnmatchedHighlightFieldPatternReturnsHitsWithoutSnippets() throws Exception {
        try (var request =
                req(
                        "q",
                        "title:orbitprobe",
                        "wt",
                        "json",
                        "hl",
                        "true",
                        "hl.method",
                        "unified",
                        "hl.fl",
                        "absent_highlight_field_*",
                        "hl.maxHighlightCharacters",
                        "24")) {
            var result = (Map<?, ?>) Utils.fromJSONString(h.query(request));
            var response = (Map<?, ?>) result.get("response");
            assertEquals(2, ((Number) response.get("numFound")).intValue());
            assertEquals(Map.of("95001", Map.of(), "95002", Map.of()), result.get("highlighting"));
        }
    }

    private static Map<String, String> snippets(int limit) throws Exception {
        try (var request =
                req(
                        "q",
                        "title:orbitprobe OR abstract:orbitprobe",
                        "fl",
                        "id",
                        "wt",
                        "json",
                        "hl",
                        "true",
                        "hl.method",
                        "unified",
                        "hl.fl",
                        "title",
                        "hl.fragsize",
                        "0",
                        "hl.requireFieldMatch",
                        "true",
                        "hl.tag.pre",
                        "<mark>",
                        "hl.tag.post",
                        "</mark>",
                        "hl.maxHighlightCharacters",
                        Integer.toString(limit))) {
            var result = (Map<?, ?>) Utils.fromJSONString(h.query(request));
            var response = (Map<?, ?>) result.get("response");
            assertEquals(3, ((Number) response.get("numFound")).intValue());
            var highlights = (Map<?, ?>) result.get("highlighting");
            var snippets = new HashMap<String, String>();
            highlights.forEach(
                    (id, fields) -> {
                        if (((Map<?, ?>) fields).get("title") instanceof List<?> values
                                && !values.isEmpty()) {
                            snippets.put(id.toString(), values.getFirst().toString());
                        }
                    });
            return snippets;
        }
    }
}
