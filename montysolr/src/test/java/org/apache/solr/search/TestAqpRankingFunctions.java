package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queries.mlt.MoreLikeThisQuery;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.Query;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class TestAqpRankingFunctions extends SolrTestCaseJ4 {
    @BeforeClass
    public static void indexRankingCorpus() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        SolrTestSetup.initCore(conf + "solrconfig.xml", conf + "schema.xml");
        assertU(
                adoc(
                        "id",
                        "77001",
                        "bibcode",
                        "ranking-source",
                        "title",
                        "zephprobe quartzenx",
                        "cite_read_boost",
                        "0.25",
                        "abstract",
                        "cobaltnebular",
                        "reference",
                        "ranking-one-term",
                        "reference",
                        "unindexed-target",
                        "citation",
                        "ranking-other-term",
                        "citation",
                        "unindexed-citer",
                        "reader",
                        "wave-r1",
                        "reader",
                        "wave-r2",
                        "reader",
                        "wave-r3",
                        "reader",
                        "wave-r4",
                        "reader",
                        "wave-r5",
                        "reader",
                        "wave-r6",
                        "reader",
                        "wave-r7"));
        assertU(
                adoc(
                        "id",
                        "77002",
                        "bibcode",
                        "ranking-one-term",
                        "title",
                        "zephprobe cobaltnebular",
                        "keyword_facet",
                        "ExactTag"));
        assertU(
                adoc(
                        "id",
                        "77003",
                        "bibcode",
                        "ranking-other-term",
                        "title",
                        "quartzenx",
                        "keyword_facet",
                        "exacttag"));
        assertU(
                adoc(
                        "id",
                        "77004",
                        "bibcode",
                        "ranking-both-terms",
                        "title",
                        "zephprobe zephprobe quartzenx"));
        for (int i = 1; i <= 7; i++) {
            assertU(
                    adoc(
                            "id",
                            Integer.toString(77100 + i),
                            "bibcode",
                            "ranking-reader-" + i,
                            "reader",
                            "wave-r" + i));
        }
        assertU(commit("waitSearcher", "true"));
    }

    public void testInputSimilarityRequiresTheRequestedFractionOfTerms() throws Exception {
        assertEquals(
                Set.of("77001", "77004"),
                ids("similar(zephprobe quartzenx, input title, 20, 5, 1, 1, 1.0)"));
        assertEquals(
                Set.of("77001", "77002", "77003", "77004"),
                ids("similar(zephprobe quartzenx, input title, 20, 5, 1, 1, 0.0)"));
    }

    public void testInputSimilarityIgnoresTermsBelowTheSpecifiedFrequency() throws Exception {
        assertEquals(
                Set.of("77001", "77002", "77004"),
                ids("similar(zephprobe zephprobe quartzenx, input title, 20, 5, 2, 1, 0.0)"));
    }

    public void testInputWithoutExplicitFieldsSearchesAbstractNotTitle() throws Exception {
        assertEquals(Set.of("77001"), ids("similar(cobaltnebular, input, 20, 5, 1, 1, 0.0)"));
    }

    public void testSingleSimilaritySeedRelaxesThresholdsButIsExcludedFromResults()
            throws Exception {
        assertEquals(Set.of("77001", "77004"), ids("similar(id:77003, title, 20, 5, 5, 5, 0.0)"));
    }

    public void testTwoSimilaritySeedsKeepTheRequestedFrequencyThresholds() throws Exception {
        assertEquals(Set.of(), ids("similar((id:77002 OR id:77003), title, 20, 5, 5, 5, 0.0)"));
    }

    public void testTrendingKeepsPapersReadByAnyOfTheSeedReaders() throws Exception {
        try (var request = req()) {
            var query = (BoostQuery) parse(request, "trending(id:77001)");
            var expected = new HashSet<>(Set.of("77001"));
            for (int i = 1; i <= 7; i++) {
                expected.add(Integer.toString(77100 + i));
            }
            assertEquals(expected, scores(request, query).keySet());
            assertEquals(0, ((MoreLikeThisQuery) query.getQuery()).getMinTermFrequency());
        }
    }

    public void testClassicRelevanceAcceptsBothInclusiveRatioEndpoints() throws Exception {
        try (var request = req()) {
            var popularity = scores(request, parse(request, "classic_relevance(id:77001, 0)"));
            var relevance = scores(request, parse(request, "classic_relevance(id:77001, 1)"));
            assertEquals(Set.of("77001"), popularity.keySet());
            assertEquals(Set.of("77001"), relevance.keySet());
            assertEquals(0.25f, popularity.get("77001"), 0.00001f);
            assertEquals(1f, relevance.get("77001"), 0.00001f);
        }
    }

    public void testClassicRelevanceRejectsRatiosOutsideTheUnitInterval() {
        try (var request = req()) {
            for (String ratio : new String[] {"-0.01", "1.01"}) {
                var error =
                        expectThrows(
                                SyntaxError.class,
                                () -> parse(request, "classic_relevance(id:77001, " + ratio + ")"));
                assertTrue(
                        error.getMessage(),
                        error.getMessage().contains("ratio must be in the range"));
            }
        }
    }

    public void testTweakChangesTheCollectorScoreWithoutChangingSelectedDocuments()
            throws Exception {
        try (var request = req()) {
            String source = "topn(2, (id:77001^4 OR id:77002))";
            var ordinary = scores(request, parse(request, source));
            var tuned =
                    scores(
                            request,
                            parse(
                                    request,
                                    "tweak(collector_final_value=ABS_COUNT, " + source + ")"));

            assertEquals(Set.of("77001", "77002"), ordinary.keySet());
            assertTrue(ordinary.get("77001") > ordinary.get("77002"));
            assertEquals(Map.of("77001", 1f, "77002", 1f), tuned);
        }
    }

    public void testTweakIgnoresCollectorOptionsWhenThereIsNoCollector() throws Exception {
        assertEquals(Set.of("77001"), ids("tweak(collector_final_value=ABS_COUNT, id:77001)"));
    }

    public void testTweakWithoutACollectorOptionLeavesTheQueryUsable() throws Exception {
        assertEquals(Set.of("77001"), ids("tweak(unrelated_option=ignored, topn(1, id:77001))"));
    }

    public void testCacheWarmupDoesNotContributeHitsToSearch() throws Exception {
        assertEquals(Set.of(), ids("warm_cache(ranking fixture)"));
        assertEquals(Set.of("77001"), ids("id:77001 OR warm_cache(ranking fixture)"));
    }

    public void testFunctionWrapperUsesTheSolrFunctionScoreForAllDocuments() throws Exception {
        try (var request = req()) {
            var result = scores(request, parse(request, "func(sum(2,3))"));
            assertEquals(request.getSearcher().getIndexReader().numDocs(), result.size());
            assertEquals(Set.of(5f), new HashSet<>(result.values()));
        }
    }

    public void testExplicitAqpWrapperPreservesTheNestedRequiredTermAndExclusion()
            throws Exception {
        assertEquals(Set.of("77001"), ids("aqp(title:quartzenx AND -id:77003 AND -id:77004)"));
    }

    public void testCitisReturnsOnlyResolvedReferencesFromTheStoredRecord() throws Exception {
        assertEquals(Set.of("77002"), ids("citis(id:77001)"));
    }

    public void testReviews2RanksPapersCitingTheTopSeedRatherThanItsReferences() throws Exception {
        assertEquals(Set.of("77003"), ids("reviews2(id:77001)"));
    }

    public void testNonAnalyzedDismaxWrapperPreservesTheLiteralTermCase() throws Exception {
        try (var request = req("qf", "keyword_facet")) {
            var input = new FunctionQParser("ExactTag", null, request.getParams(), request);
            var query = AqpAdsabsSubQueryProvider.parsers.get("edismax_nonanalyzed").parse(input);
            assertEquals(Set.of("77002"), scores(request, query).keySet());
        }
    }

    private static Set<String> ids(String input) throws Exception {
        try (var request = req()) {
            return scores(request, parse(request, input)).keySet();
        }
    }

    private static Query parse(SolrQueryRequest request, String input) throws SyntaxError {
        return QParser.getParser(input, "aqp", request).getQuery();
    }

    private static Map<String, Float> scores(SolrQueryRequest request, Query query)
            throws Exception {
        var searcher = request.getSearcher();
        var stored = searcher.storedFields();
        var scores = new HashMap<String, Float>();
        for (var hit : searcher.search(query, 20).scoreDocs) {
            scores.put(stored.document(hit.doc).get("id"), hit.score);
        }
        return scores;
    }
}
