package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.search.Query;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class TestDismaxQueryRecovery extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initQueryFixture() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        SolrTestSetup.initCore(conf + "solrconfig.xml", conf + "schema.xml");

        assertU(
                adoc(
                        "id",
                        "8311",
                        "bibcode",
                        "literal-operator",
                        "title",
                        "bright nebula",
                        "keyword_facet",
                        "probe",
                        "keyword_facet",
                        "OR"));
        assertU(
                adoc(
                        "id",
                        "8312",
                        "bibcode",
                        "probe-only",
                        "title",
                        "bright distant nebula",
                        "keyword_facet",
                        "probe"));
        assertU(
                adoc(
                        "id",
                        "8313",
                        "bibcode",
                        "operator-only",
                        "title",
                        "distant asteroid",
                        "keyword_facet",
                        "OR"));
        assertU(
                adoc(
                        "id",
                        "8314",
                        "bibcode",
                        "comet-only",
                        "title",
                        "dull asteroid",
                        "keyword_facet",
                        "comet"));
        assertU(
                adoc(
                        "id",
                        "8315",
                        "bibcode",
                        "nebula-only",
                        "title",
                        "cold cloud",
                        "keyword_facet",
                        "nebula"));
        assertU(
                adoc(
                        "id",
                        "8316",
                        "bibcode",
                        "literal-disjunction",
                        "title",
                        "cold dark cloud",
                        "keyword_facet",
                        "comet",
                        "keyword_facet",
                        "or",
                        "keyword_facet",
                        "nebula"));
        assertU(adoc("id", "8317", "bibcode", "stopword-only", "keyword_facet", "the"));
        assertU(
                adoc(
                        "id",
                        "8318",
                        "bibcode",
                        "stopword-and-anchor",
                        "keyword_facet",
                        "the",
                        "keyword_facet",
                        "recoveryanchor"));
        assertU(
                adoc(
                        "id",
                        "8319",
                        "bibcode",
                        "literal-and",
                        "keyword_facet",
                        "operatorprobe",
                        "keyword_facet",
                        "AND"));
        assertU(
                adoc(
                        "id",
                        "8320",
                        "bibcode",
                        "literal-not",
                        "keyword_facet",
                        "operatorprobe",
                        "keyword_facet",
                        "NOT"));
        assertU(adoc("id", "8321", "bibcode", "anchor-only", "keyword_facet", "recoveryanchor"));
        assertU(
                adoc(
                        "id",
                        "8322",
                        "bibcode",
                        "fallback-both-required",
                        "keyword_facet",
                        "signedalpha",
                        "keyword_facet",
                        "signedbeta",
                        "keyword_facet",
                        "OR"));
        assertU(
                adoc(
                        "id",
                        "8323",
                        "bibcode",
                        "fallback-only-alpha",
                        "keyword_facet",
                        "signedalpha",
                        "keyword_facet",
                        "OR"));
        assertU(
                adoc(
                        "id",
                        "8324",
                        "bibcode",
                        "fallback-only-beta",
                        "keyword_facet",
                        "signedbeta",
                        "keyword_facet",
                        "OR"));
        assertU(
                adoc(
                        "id",
                        "8325",
                        "bibcode",
                        "signed-stopword-pair",
                        "keyword_facet",
                        "signedstart",
                        "keyword_facet",
                        "of",
                        "keyword_facet",
                        "+foo"));
        assertU(
                adoc(
                        "id",
                        "8326",
                        "bibcode",
                        "signed-stopword-pair-without-literal-plus",
                        "keyword_facet",
                        "signedstart",
                        "keyword_facet",
                        "of",
                        "keyword_facet",
                        "foo"));
        assertU(
                adoc(
                        "id",
                        "8327",
                        "bibcode",
                        "signed-stopword-missing-final",
                        "keyword_facet",
                        "signedstart",
                        "keyword_facet",
                        "+foo"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testEscapedFallbackTreatsADanglingOperatorAsARequiredLiteral() throws Exception {
        try (var request =
                req(
                        "q",
                        "keyword_facet:probe OR",
                        "qf",
                        "keyword_facet",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            var parser = parser(request);
            assertEquals(Set.of("literal-operator"), hits(request, parser.getQuery()).keySet());
        }
    }

    public void testEscapedFallbackKeepsARequiredPhraseTogether() throws Exception {
        try (var request =
                req("q", "+\"bright nebula\" OR", "qf", "title", "mm", "0%", "sow", "true")) {
            assertEquals(
                    Set.of("literal-operator"), hits(request, parser(request).getQuery()).keySet());
        }
    }

    public void testEscapedFallbackQuotesTrailingOperatorsAndPreservesUserFieldBoost()
            throws Exception {
        Map<String, Float> boosted;
        try (var request =
                req(
                        "q",
                        "keyword_facet:operatorprobe AND",
                        "qf",
                        "keyword_facet",
                        "uf",
                        "keyword_facet^3",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            boosted = hits(request, parser(request).getQuery());
            assertEquals(Set.of("literal-and"), boosted.keySet());
        }
        try (var request =
                req(
                        "q",
                        "keyword_facet:operatorprobe AND",
                        "qf",
                        "keyword_facet",
                        "uf",
                        "keyword_facet^1",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            var unboosted = hits(request, parser(request).getQuery());
            assertEquals(boosted.keySet(), unboosted.keySet());
            assertTrue(boosted.get("literal-and") > unboosted.get("literal-and"));
        }
        try (var request =
                req(
                        "q",
                        "keyword_facet:operatorprobe NOT",
                        "qf",
                        "keyword_facet",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            assertEquals(Set.of("literal-not"), hits(request, parser(request).getQuery()).keySet());
        }
    }

    public void testEscapedFallbackKeepsBothRequiredClausesBeforeADanglingOperator()
            throws Exception {
        try (var request =
                req(
                        "q",
                        "+signedalpha +signedbeta OR",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "mm",
                        "0%",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("fallback-both-required"),
                    hits(request, parser(request).getQuery()).keySet());
        }
    }

    public void testStopwordPolicyCanPreserveARequiredTokenInEitherClausePosition()
            throws Exception {
        try (var request =
                req(
                        "q",
                        "the recoveryanchor",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("anchor-only", "stopword-and-anchor"),
                    hits(request, parser(request).getQuery()).keySet());
        }
        for (String query : new String[] {"+the recoveryanchor", "recoveryanchor +the"}) {
            try (var request =
                    req("q", query, "qf", "keyword_facet", "q.op", "OR", "sow", "true")) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                query,
                                params("aqp.preserve.unfielded.stopwords", "true"),
                                request.getParams(),
                                request);
                assertEquals(
                        query,
                        Set.of("stopword-only", "stopword-and-anchor"),
                        hits(request, parser.getQuery()).keySet());
            }
        }
    }

    public void testStopwordOnlyQueryRetriesAfterTheInitialUnfieldedQueryIsEmpty()
            throws Exception {
        try (var request = req("q", "the", "qf", "keyword_facet", "sow", "true")) {
            assertEquals(
                    Set.of("stopword-only", "stopword-and-anchor"),
                    hits(request, parser(request).getQuery()).keySet());
        }
    }

    public void testTrailingSignedStopwordAndEscapedPlusRetainTheirLiteralMatches()
            throws Exception {
        try (var request =
                req(
                        "q",
                        "+signedstart \\+foo +of",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("signed-stopword-pair"),
                    hits(request, parser(request).getQuery()).keySet());
        }
    }

    public void testLowercaseDisjunctionCanBeEnabledWithoutForcingBothClauses() throws Exception {
        try (var request =
                req(
                        "q",
                        "comet or nebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "lowercaseOperators",
                        "true",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("comet-only", "nebula-only", "literal-disjunction"),
                    hits(request, parser(request).getQuery()).keySet());
        }
        try (var request =
                req(
                        "q",
                        "comet or nebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "lowercaseOperators",
                        "false",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("literal-disjunction"),
                    hits(request, parser(request).getQuery()).keySet());
        }
    }

    public void testExplicitMinimumMatchStillAppliesToDisjunction() throws Exception {
        try (var request =
                req("q", "comet OR nebula", "qf", "keyword_facet", "mm", "100%", "sow", "true")) {
            assertEquals(
                    Set.of("literal-disjunction"),
                    hits(request, parser(request).getQuery()).keySet());
        }
    }

    public void testAlternateQueryIsUsedForHitsAndHighlightingWithoutUserText() throws Exception {
        try (var request =
                req("q", " ", "q.alt", "keyword_facet:probe", "qf", "keyword_facet title")) {
            var parser = parser(request);
            assertEquals(
                    Set.of("literal-operator", "probe-only"),
                    hits(request, parser.getHighlightQuery()).keySet());
            assertEquals(
                    Set.of("literal-operator", "probe-only"),
                    hits(request, parser.getQuery()).keySet());
            assertEquals(
                    Set.of("keyword_facet", "title"), Set.of(parser.getDefaultHighlightFields()));
            var debug = new NamedList<Object>();
            parser.addDebugInfo(debug);
            assertEquals(parser.getHighlightQuery(), debug.get("altquerystring"));
        }
    }

    public void testAlternateQueryStillReceivesBoostQueries() throws Exception {
        Map<String, Float> unboosted;
        try (var request =
                req("q", " ", "q.alt", "keyword_facet:probe", "qf", "keyword_facet title")) {
            unboosted = hits(request, parser(request).getQuery());
        }

        try (var request =
                req(
                        "q",
                        " ",
                        "q.alt",
                        "keyword_facet:probe",
                        "qf",
                        "keyword_facet title",
                        "bq",
                        "{!term f=keyword_facet}OR")) {
            var boosted = hits(request, parser(request).getQuery());
            assertEquals(unboosted.keySet(), boosted.keySet());
            assertTrue(boosted.get("literal-operator") > unboosted.get("literal-operator"));
            assertEquals(unboosted.get("probe-only"), boosted.get("probe-only"), 0.0001f);
        }
    }

    public void testMultiplicativeBoostsCombineWithoutChangingWhichDocumentsMatch()
            throws Exception {
        Map<String, Float> unboosted;
        try (var request = req("q", "probe", "qf", "keyword_facet")) {
            unboosted = hits(request, parser(request).getQuery());
        }
        assertEquals(Set.of("literal-operator", "probe-only"), unboosted.keySet());
        try (var request = req("q", "probe", "qf", "keyword_facet", "boost", "2", "boost", "3")) {
            var boosted = hits(request, parser(request).getQuery());
            assertEquals(unboosted.keySet(), boosted.keySet());
            boosted.forEach(
                    (id, score) -> assertEquals(id, unboosted.get(id) * 6f, score, 0.0001f));
        }
    }

    public void testPhraseShingleBoostRanksAdjacentTermsWithoutRemovingDistantMatches()
            throws Exception {
        try (var request =
                req(
                        "q",
                        "bright nebula",
                        "qf",
                        "title",
                        "pf2",
                        "title^20",
                        "ps2",
                        "0",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            var matched = hits(request, parser(request).getQuery());
            assertEquals(Set.of("literal-operator", "probe-only"), matched.keySet());
            assertTrue(
                    matched.toString(),
                    matched.get("literal-operator") > matched.get("probe-only"));
        }
    }

    public void testQueryPhraseSlopIsForwardedToTheExtendedParser() throws Exception {
        try (var request = req("q", "\"bright nebula\"", "qf", "title", "qs", "0", "sow", "true")) {
            assertEquals(
                    Set.of("literal-operator"), hits(request, parser(request).getQuery()).keySet());
        }
        try (var request = req("q", "\"bright nebula\"", "qf", "title", "qs", "1", "sow", "true")) {
            assertEquals(
                    Set.of("literal-operator", "probe-only"),
                    hits(request, parser(request).getQuery()).keySet());
        }
    }

    private static AqpExtendedDismaxQParser parser(SolrQueryRequest request) {
        return new AqpExtendedDismaxQParser(
                request.getParams().get("q"), null, request.getParams(), request);
    }

    private static Map<String, Float> hits(SolrQueryRequest request, Query query) throws Exception {
        var searcher = request.getSearcher();
        var hits = new HashMap<String, Float>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            hits.put(searcher.storedFields().document(hit.doc).get("bibcode"), hit.score);
        }
        return hits;
    }
}
