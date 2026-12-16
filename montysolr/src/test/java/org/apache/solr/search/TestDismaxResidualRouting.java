/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.search.Query;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestDismaxResidualRouting extends SolrTestCaseJ4 {
    @BeforeClass
    public static void beforeClass() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        SolrTestSetup.initCore(conf + "solrconfig.xml", conf + "schema.xml");

        assertU(
                adoc(
                        "id",
                        "9821",
                        "bibcode",
                        "phrase-exact",
                        "title",
                        "red comet blue star neutralprobe"));
        assertU(
                adoc(
                        "id",
                        "9822",
                        "bibcode",
                        "phrase-prefix",
                        "title",
                        "red comet blue neutralprobe star"));
        assertU(
                adoc(
                        "id",
                        "9823",
                        "bibcode",
                        "phrase-suffix",
                        "title",
                        "red neutralprobe comet blue star"));
        assertU(
                adoc(
                        "id",
                        "9824",
                        "bibcode",
                        "phrase-none",
                        "title",
                        "red neutralprobe comet star blue"));
        assertU(adoc("id", "9825", "bibcode", "weight-title", "title", "weightprobe"));
        assertU(adoc("id", "9826", "bibcode", "weight-abstract", "abstract", "weightprobe"));
        assertU(
                adoc(
                        "id",
                        "9827",
                        "bibcode",
                        "weight-both",
                        "title",
                        "weightprobe",
                        "abstract",
                        "weightprobe"));
        assertU(adoc("id", "9828", "bibcode", "mm-four-three", "title", "mmalpha mmbeta mmgamma"));
        assertU(adoc("id", "9829", "bibcode", "mm-four-two", "title", "mmalpha mmbeta"));
        assertU(
                adoc(
                        "id",
                        "9830",
                        "bibcode",
                        "mm-ten-seven",
                        "title",
                        "mmone mmtwo mmthree mmfour mmfive mmsix mmseven"));
        assertU(
                adoc(
                        "id",
                        "9831",
                        "bibcode",
                        "mm-ten-six",
                        "title",
                        "mmone mmtwo mmthree mmfour mmfive mmsix"));
        assertU(
                adoc(
                        "id",
                        "9832",
                        "bibcode",
                        "phrase-fielded-exact",
                        "title",
                        "boostred boostfield boostblue booststar"));
        assertU(
                adoc(
                        "id",
                        "9833",
                        "bibcode",
                        "phrase-fielded-reordered",
                        "title",
                        "booststar boostred boostfield boostblue"));
        assertU(
                adoc(
                        "id",
                        "9835",
                        "bibcode",
                        "fallback-operator-match",
                        "keyword_facet",
                        "fallbackprobe",
                        "keyword_facet",
                        "OR"));
        assertU(
                adoc(
                        "id",
                        "9836",
                        "bibcode",
                        "fallback-operator-missing",
                        "keyword_facet",
                        "fallbackprobe"));
        assertU(
                adoc(
                        "id",
                        "9837",
                        "read_count",
                        "2",
                        "bibcode",
                        "bf-rank-low",
                        "title",
                        "functionrankprobe"));
        assertU(
                adoc(
                        "id",
                        "9838",
                        "read_count",
                        "10",
                        "bibcode",
                        "bf-rank-high",
                        "title",
                        "functionrankprobe"));
        assertU(adoc("id", "9839", "bibcode", "not-branch", "title", "negationanchor"));
        assertU(adoc("id", "9840", "bibcode", "or-branch", "title", "negationcompanion"));
        assertU(
                adoc(
                        "id",
                        "9841",
                        "bibcode",
                        "excluded-branch",
                        "title",
                        "negationanchor negationveto"));
        assertU(
                adoc(
                        "id",
                        "9842",
                        "bibcode",
                        "operator-shingle-exact",
                        "title",
                        "opalpha opbeta opgamma"));
        assertU(
                adoc(
                        "id",
                        "9843",
                        "bibcode",
                        "operator-shingle-stopword",
                        "title",
                        "opalpha or opbeta opgamma"));
        assertU(adoc("id", "9844", "bibcode", "operator-shingle-left", "title", "opalpha opbeta"));
        assertU(adoc("id", "9845", "bibcode", "operator-shingle-right", "title", "opbeta opgamma"));
        assertU(
                adoc(
                        "id",
                        "9846",
                        "bibcode",
                        "operator-pf-exact",
                        "publisher",
                        "opalpha opbeta opgamma"));
        assertU(adoc("id", "9847", "bibcode", "operator-pf-left", "publisher", "opalpha OR"));
        assertU(adoc("id", "9848", "bibcode", "operator-pf-right", "publisher", "opbeta opgamma"));
        assertU(
                adoc(
                        "id",
                        "9849",
                        "bibcode",
                        "pair-only",
                        "title",
                        "pairred paircomet spacer pairstar pairblue"));
        assertU(
                adoc(
                        "id",
                        "9850",
                        "bibcode",
                        "triple-match",
                        "title",
                        "pairred paircomet pairblue pairstar spacer"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testPhraseFieldVariantsBoostOnlyTheirMatchingShingleLengths() throws Exception {
        List<String> wholePhrase = phraseResults("pf");
        assertEquals(
                Set.of("phrase-exact", "phrase-prefix", "phrase-suffix", "phrase-none"),
                new HashSet<>(wholePhrase));
        assertEquals("phrase-exact", wholePhrase.get(0));

        List<String> twoWordShingles = phraseResults("pf2");
        assertEquals(
                Set.of("phrase-exact", "phrase-prefix", "phrase-suffix", "phrase-none"),
                new HashSet<>(twoWordShingles));
        assertBefore(twoWordShingles, "phrase-exact", "phrase-prefix");
        assertBefore(twoWordShingles, "phrase-exact", "phrase-suffix");
        assertBefore(twoWordShingles, "phrase-prefix", "phrase-none");
        assertBefore(twoWordShingles, "phrase-suffix", "phrase-none");

        List<String> threeWordShingles = phraseResults("pf3");
        assertEquals(
                Set.of("phrase-exact", "phrase-prefix", "phrase-suffix", "phrase-none"),
                new HashSet<>(threeWordShingles));
        assertBefore(threeWordShingles, "phrase-exact", "phrase-prefix");
        assertBefore(threeWordShingles, "phrase-exact", "phrase-suffix");
        assertBefore(threeWordShingles, "phrase-prefix", "phrase-none");
        assertBefore(threeWordShingles, "phrase-suffix", "phrase-none");
    }

    public void testTwoWordOnlyMatchGainsNoThreeWordPhraseBoost() throws Exception {
        String query = "pairred paircomet pairblue pairstar";
        var base = shingleScores(query);
        var pairs = shingleScores(query, "pf2", "title^20");
        var triples = shingleScores(query, "pf3", "title^20");

        assertEquals(Set.of("pair-only", "triple-match"), base.keySet());
        assertEquals(base.keySet(), pairs.keySet());
        assertEquals(base.keySet(), triples.keySet());
        assertTrue(pairs.get("pair-only") > base.get("pair-only"));
        assertEquals(base.get("pair-only"), triples.get("pair-only"), 0f);
        assertTrue(triples.get("triple-match") > base.get("triple-match"));
    }

    private static Map<String, Float> shingleScores(String query, String... boost)
            throws Exception {
        var params =
                new ArrayList<>(List.of("q", query, "qf", "title", "mm", "100%", "sow", "true"));
        params.addAll(List.of(boost));
        try (var request = req(params.toArray(String[]::new))) {
            return resultScores(request);
        }
    }

    public void testPhraseBoostSlopAllowsOneGapButNotAReorderedPhrase() throws Exception {
        String query = "red comet blue star";
        try (var exact = req("q", query, "qf", "title", "pf", "title^20", "ps", "0", "mm", "100%");
                var loose =
                        req("q", query, "qf", "title", "pf", "title^20", "ps", "1", "mm", "100%")) {
            var exactScores = resultScores(exact);
            var looseScores = resultScores(loose);
            assertEquals(
                    Set.of("phrase-exact", "phrase-prefix", "phrase-suffix", "phrase-none"),
                    exactScores.keySet());
            assertEquals(exactScores.keySet(), looseScores.keySet());
            assertTrue(looseScores.get("phrase-prefix") > exactScores.get("phrase-prefix"));
            assertTrue(looseScores.get("phrase-suffix") > exactScores.get("phrase-suffix"));
            assertEquals(exactScores.get("phrase-none"), looseScores.get("phrase-none"), 0f);
        }
    }

    public void testWeightedMultiFieldAliasRoutesToEveryFieldAndRanksByItsBoost() throws Exception {
        try (SolrQueryRequest request =
                req(
                        "q",
                        "topic:weightprobe",
                        "qf",
                        "title abstract",
                        "f.topic.qf",
                        "title^4 abstract",
                        "tie",
                        "0.25")) {
            List<String> results = resultOrder(request);
            assertEquals(
                    Set.of("weight-title", "weight-abstract", "weight-both"),
                    new HashSet<>(results));
            assertEquals("weight-both", results.get(0));
            assertEquals("weight-title", results.get(1));
            assertEquals("weight-abstract", results.get(2));
        }
    }

    public void testFallbackKeepsATrailingOperatorLiteralUnderMinimumMatch() throws Exception {
        try (SolrQueryRequest request =
                req(
                        "q",
                        "+keyword_facet:fallbackprobe OR",
                        "qf",
                        "keyword_facet",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            AqpExtendedDismaxQParser parser =
                    new AqpExtendedDismaxQParser(
                            request.getParams().get("q"), null, request.getParams(), request);
            Query parsed = parser.getQuery();
            List<String> results = new ArrayList<>();
            var searcher = request.getSearcher();
            for (var hit : searcher.search(parsed, 10).scoreDocs) {
                results.add(searcher.storedFields().document(hit.doc).get("bibcode"));
            }
            assertEquals(List.of("fallback-operator-match"), results);
        }
    }

    public void testBoostQueriesAreParsedAppliedAndReportedInDebugInfo() throws Exception {
        String titleBoost = "{!term f=title}weightprobe";
        try (SolrQueryRequest request =
                req("q", "weightprobe", "qf", "abstract", "bq", "  ", "bq", titleBoost)) {
            AqpExtendedDismaxQParser parser =
                    new AqpExtendedDismaxQParser(
                            request.getParams().get("q"), null, request.getParams(), request);
            Query parsed = parser.getQuery();
            assertEquals(1, parser.getBoostQueries().size());
            List<String> results = new ArrayList<>();
            var searcher = request.getSearcher();
            for (var hit : searcher.search(parsed, 10).scoreDocs) {
                results.add(searcher.storedFields().document(hit.doc).get("bibcode"));
            }
            assertEquals(Set.of("weight-abstract", "weight-both"), new HashSet<>(results));
            assertEquals("weight-both", results.get(0));
            assertEquals("weight-abstract", results.get(1));

            NamedList<Object> debugInfo = new NamedList<>();
            parser.addDebugInfo(debugInfo);
            assertArrayEquals(
                    new String[] {"  ", titleBoost}, (String[]) debugInfo.get("boost_queries"));
            assertTrue(
                    String.valueOf(debugInfo.get("parsed_boost_queries")),
                    String.valueOf(debugInfo.get("parsed_boost_queries"))
                            .contains("title:weightprobe"));
        }
    }

    public void testDebugInfoIdentifiesTheParserAndTheRequestedBoostFunctions() throws Exception {
        try (var request = req("q", "weightprobe", "qf", "abstract", "bf", "sum(1,2)")) {
            var parser =
                    new AqpExtendedDismaxQParser(
                            request.getParams().get("q"), null, request.getParams(), request);
            parser.getQuery();

            var debug = new NamedList<Object>();
            parser.addDebugInfo(debug);
            assertEquals("AqpExtendedDismaxQParser", debug.get("QParser"));
            assertArrayEquals(new String[] {"sum(1,2)"}, (String[]) debug.get("boostfuncs"));
        }
    }

    public void testWeightedBoostFunctionChangesMatchedDocumentScores() throws Exception {
        Map<String, Float> unweighted;
        try (var request =
                req("q", "functionrankprobe", "qf", "title", "bf", "field(read_count)")) {
            unweighted = resultScores(request);
        }

        Map<String, Float> weighted;
        try (var request =
                req("q", "functionrankprobe", "qf", "title", "bf", "field(read_count)^2")) {
            weighted = resultScores(request);
        }

        assertEquals(Set.of("bf-rank-low", "bf-rank-high"), unweighted.keySet());
        assertEquals(unweighted.keySet(), weighted.keySet());
        assertEquals(unweighted.get("bf-rank-low") + 2f, weighted.get("bf-rank-low"), 0.0001f);
        assertEquals(unweighted.get("bf-rank-high") + 10f, weighted.get("bf-rank-high"), 0.0001f);
        assertTrue(weighted.get("bf-rank-high") > weighted.get("bf-rank-low"));
    }

    public void testEmptyMultiplicativeBoostDoesNotDiscardTheNextBoost() throws Exception {
        try (var request =
                req(
                        "q",
                        "functionrankprobe",
                        "qf",
                        "title",
                        "boost",
                        "",
                        "boost",
                        "field(read_count)")) {
            assertEquals(List.of("bf-rank-high", "bf-rank-low"), resultOrder(request));
        }
    }

    public void testMultiplicativeQueryBoostPreservesNonmatchingScores() throws Exception {
        Map<String, Float> base;
        try (var request = req("q", "functionrankprobe", "qf", "title")) {
            base = resultScores(request);
        }

        String boost = "{!term f=id}9838";
        try (var request = req("q", "functionrankprobe", "qf", "title", "boost", boost)) {
            var boostQuery = QParser.getParser(boost, request).getQuery();
            float factor = request.getSearcher().search(boostQuery, 1).scoreDocs[0].score;
            var boosted = resultScores(request);
            assertEquals(Set.of("bf-rank-low", "bf-rank-high"), boosted.keySet());
            assertEquals(base.get("bf-rank-low"), boosted.get("bf-rank-low"), 0f);
            assertEquals(base.get("bf-rank-high") * factor, boosted.get("bf-rank-high"), 0.0001f);
        }
    }

    public void testSingleMultiplicativeBoostRetainsDoublePrecisionUntilScoring() throws Exception {
        // Rounding this multiplier to float first gives 1.0. Multiplying the
        // double by a score of 3 first gives the next representable float.
        double multiplier = 1.00000005;
        String seed = "{!boost b=3}{!terms f=id}9837";
        try (var ordinary = req("q", "", "q.alt", seed, "qf", "title");
                var boosted =
                        req(
                                "q",
                                "",
                                "q.alt",
                                seed,
                                "qf",
                                "title",
                                "boost",
                                Double.toString(multiplier))) {
            assertEquals(Map.of("bf-rank-low", 3f), resultScores(ordinary));
            assertEquals(Map.of("bf-rank-low", Math.nextUp(3f)), resultScores(boosted));
        }
    }

    public void testMultiplicativeFunctionsCombineSignedFactorsBeforeScoring() throws Exception {
        Map<String, Float> base;
        try (var request = req("q", "functionrankprobe", "qf", "title")) {
            base = resultScores(request);
        }

        try (var request =
                req(
                        "q",
                        "functionrankprobe",
                        "qf",
                        "title",
                        "boost",
                        "sub(0,field(read_count))",
                        "boost",
                        "sub(0,2)")) {
            var boosted = resultScores(request);
            assertEquals(Set.of("bf-rank-low", "bf-rank-high"), boosted.keySet());
            assertEquals(4f * base.get("bf-rank-low"), boosted.get("bf-rank-low"), 0.0001f);
            assertEquals(20f * base.get("bf-rank-high"), boosted.get("bf-rank-high"), 0.0001f);
        }
    }

    public void testExplicitOrOverridesImplicitAndWithoutAnExplicitMinimumMatch() throws Exception {
        try (var implicit = req("q", "mmalpha mmgamma", "qf", "title", "q.op", "AND");
                var explicit = req("q", "mmalpha OR mmgamma", "qf", "title", "q.op", "AND")) {
            assertEquals(Set.of("mm-four-three"), resultScores(implicit).keySet());
            assertEquals(Set.of("mm-four-three", "mm-four-two"), resultScores(explicit).keySet());
        }
    }

    public void testNotInsideAnOrBranchDoesNotApplyTheImplicitAndMinimumToBothBranches()
            throws Exception {
        try (var request =
                req(
                        "q",
                        "(negationanchor NOT negationveto) OR negationcompanion",
                        "qf",
                        "title",
                        "q.op",
                        "AND",
                        "sow",
                        "true")) {
            assertEquals(Set.of("not-branch", "or-branch"), resultScores(request).keySet());
        }
    }

    public void testExplicitOperatorsAreExcludedFromPhraseShinglesIncludingAdjacentStopwords()
            throws Exception {
        String query = "opalpha OR opbeta opgamma";
        Map<String, Float> base;
        try (var request =
                req("q", query, "qf", "title", "q.op", "OR", "mm", "0%", "sow", "true")) {
            base = resultScores(request);
        }

        Map<String, Float> phraseBoosted;
        try (var request =
                req(
                        "q",
                        query,
                        "qf",
                        "title",
                        "q.op",
                        "OR",
                        "mm",
                        "0%",
                        "sow",
                        "true",
                        "pf2",
                        "title^20",
                        "ps2",
                        "0")) {
            phraseBoosted = resultScores(request);
        }

        assertEquals(
                Set.of(
                        "operator-shingle-exact",
                        "operator-shingle-stopword",
                        "operator-shingle-left",
                        "operator-shingle-right"),
                base.keySet());
        assertEquals(base.keySet(), phraseBoosted.keySet());

        float exactGain =
                phraseBoosted.get("operator-shingle-exact") - base.get("operator-shingle-exact");
        float stopwordGain =
                phraseBoosted.get("operator-shingle-stopword")
                        - base.get("operator-shingle-stopword");
        float leftPairGain =
                phraseBoosted.get("operator-shingle-left") - base.get("operator-shingle-left");
        float rightPairGain =
                phraseBoosted.get("operator-shingle-right") - base.get("operator-shingle-right");
        assertEquals(exactGain, stopwordGain, 0.0001f);
        assertTrue(exactGain > leftPairGain);
        assertTrue(exactGain > rightPairGain);
    }

    public void testPhraseShinglesExcludeExplicitOperatorsWhenTheFieldKeepsThem() throws Exception {
        String query = "opalpha OR opbeta opgamma";
        Map<String, Float> base;
        try (var request =
                req("q", query, "qf", "publisher", "q.op", "OR", "mm", "0%", "sow", "true")) {
            base = resultScores(request);
        }

        Map<String, Float> phraseBoosted;
        try (var request =
                req(
                        "q",
                        query,
                        "qf",
                        "publisher",
                        "q.op",
                        "OR",
                        "mm",
                        "0%",
                        "sow",
                        "true",
                        "pf2",
                        "publisher^20")) {
            phraseBoosted = resultScores(request);
        }

        assertEquals(
                Set.of("operator-pf-exact", "operator-pf-left", "operator-pf-right"),
                base.keySet());
        assertEquals(base.keySet(), phraseBoosted.keySet());
        float exactGain = phraseBoosted.get("operator-pf-exact") - base.get("operator-pf-exact");
        float leftGain = phraseBoosted.get("operator-pf-left") - base.get("operator-pf-left");
        float rightGain = phraseBoosted.get("operator-pf-right") - base.get("operator-pf-right");
        assertTrue(exactGain > rightGain);
        assertEquals(0f, leftGain, 0.0001f);
    }

    public void testDynamicMinimumMatchUsesTheClauseCountThresholds() throws Exception {
        try (SolrQueryRequest request =
                req(
                        "q",
                        "mmalpha mmbeta mmgamma mmunused",
                        "qf",
                        "title",
                        "q.op",
                        "OR",
                        "mm",
                        "2<-25% 9<-3",
                        "sow",
                        "true")) {
            assertEquals(Set.of("mm-four-three"), Set.copyOf(resultOrder(request)));
        }

        try (SolrQueryRequest request =
                req(
                        "q",
                        "mmone mmtwo mmthree mmfour mmfive mmsix mmseven mmeight mmnine mmten",
                        "qf",
                        "title",
                        "q.op",
                        "OR",
                        "mm",
                        "2<-25% 9<-3",
                        "sow",
                        "true")) {
            assertEquals(Set.of("mm-ten-seven"), Set.copyOf(resultOrder(request)));
        }
    }

    public void testPhraseFieldBoostsIgnoreFieldedAndQuotedClauses() throws Exception {
        assertPhraseBoostDoesNotChangeScores("boostred title:boostfield boostblue booststar");
        assertPhraseBoostDoesNotChangeScores("boostred \"boostfield boostblue\" booststar");
    }

    public void testExplicitFieldBoostOverridesTheUserFieldDefault() throws Exception {
        try (var implicit = req("q", "title:weightprobe", "uf", "title^4", "qf", "title");
                var explicit = req("q", "title:weightprobe^0.1", "uf", "title^4", "qf", "title")) {
            var defaultScores = resultScores(implicit);
            var explicitScores = resultScores(explicit);

            assertEquals(Set.of("weight-title", "weight-both"), defaultScores.keySet());
            assertEquals(defaultScores.keySet(), explicitScores.keySet());
            assertEquals(
                    defaultScores.get("weight-title") * (0.1f / 4f),
                    explicitScores.get("weight-title"),
                    0.0001f);
        }
    }

    private static List<String> phraseResults(String phraseParam) throws Exception {
        try (SolrQueryRequest request =
                req(
                        "q",
                        "red comet blue star",
                        "qf",
                        "title",
                        "mm",
                        "100%",
                        "sow",
                        "true",
                        phraseParam,
                        "title^20")) {
            List<String> results = resultOrder(request);
            assertEquals(4, results.size());
            return results;
        }
    }

    private static void assertPhraseBoostDoesNotChangeScores(String query) throws Exception {
        Map<String, Float> baseScores = resultScores(query, false);
        Map<String, Float> phraseBoostScores = resultScores(query, true);
        assertEquals(
                Set.of("phrase-fielded-exact", "phrase-fielded-reordered"), baseScores.keySet());
        assertEquals(baseScores.keySet(), phraseBoostScores.keySet());
        for (String bibcode : baseScores.keySet()) {
            assertEquals(bibcode, baseScores.get(bibcode), phraseBoostScores.get(bibcode), 0.0001f);
        }
    }

    private static Map<String, Float> resultScores(String query, boolean addPhraseBoost)
            throws Exception {
        String[] params =
                addPhraseBoost
                        ? new String[] {
                            "q",
                            query,
                            "qf",
                            "title",
                            "uf",
                            "title",
                            "mm",
                            "100%",
                            "sow",
                            "true",
                            "pf3",
                            "title^1000"
                        }
                        : new String[] {
                            "q", query, "qf", "title", "uf", "title", "mm", "100%", "sow", "true"
                        };
        try (SolrQueryRequest request = req(params)) {
            return resultScores(request);
        }
    }

    private static Map<String, Float> resultScores(SolrQueryRequest request) throws Exception {
        Query parsed =
                new AqpExtendedDismaxQParser(
                                request.getParams().get("q"), null, request.getParams(), request)
                        .getQuery();
        var searcher = request.getSearcher();
        Map<String, Float> scores = new HashMap<>();
        for (var hit : searcher.search(parsed, 10).scoreDocs) {
            scores.put(searcher.storedFields().document(hit.doc).get("bibcode"), hit.score);
        }
        return scores;
    }

    private static List<String> resultOrder(SolrQueryRequest request) throws Exception {
        AqpExtendedDismaxQParser parser =
                new AqpExtendedDismaxQParser(
                        request.getParams().get("q"), null, request.getParams(), request);
        Query query = parser.getQuery();
        var searcher = request.getSearcher();
        List<String> result = new ArrayList<>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            result.add(searcher.storedFields().document(hit.doc).get("bibcode"));
        }
        return result;
    }

    private static void assertBefore(List<String> results, String higher, String lower) {
        assertTrue(results.toString(), results.indexOf(higher) < results.indexOf(lower));
    }
}
