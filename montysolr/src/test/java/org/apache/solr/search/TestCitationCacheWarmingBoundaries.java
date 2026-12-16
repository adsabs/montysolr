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

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;

public class TestCitationCacheWarmingBoundaries extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-citations-transformer.xml";
        configString = "solr/collection1/conf/citation-cache-solrconfig.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void tearDown() throws Exception {
        try {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        } finally {
            super.tearDown();
        }
    }

    @Test
    public void referencesResolveAsTargetsEnterAndLeaveLaterSearcherGenerations() throws Exception {
        assertU(adoc("id", "1", "bibcode", "source", "reference", "target"));
        assertU(commit("waitSearcher", "true"));

        CitationLRUCache<String, Integer> previousCache;
        try (SolrQueryRequest request = req("test")) {
            previousCache = citationCache(request.getSearcher());
            assertNull(previousCache.get("target"));
            assertNull(previousCache.getReferences("source"));
        }

        assertU(adoc("id", "2", "bibcode", "target"));
        assertU(commit("waitSearcher", "true"));

        try (SolrQueryRequest request = req("test")) {
            CitationLRUCache<String, Integer> warmedCache = citationCache(request.getSearcher());
            assertNotSame(previousCache, warmedCache);
            int sourceDoc = warmedCache.get("source");
            int targetDoc = warmedCache.get("target");
            assertArrayEquals(new int[] {targetDoc}, warmedCache.getReferences("source"));
            assertArrayEquals(new int[] {sourceDoc}, warmedCache.getCitations("target"));
        }

        assertU(delQ("id:2"));
        assertU(commit("waitSearcher", "true"));

        try (SolrQueryRequest request = req("test")) {
            CitationLRUCache<String, Integer> warmedCache = citationCache(request.getSearcher());
            assertNull(warmedCache.get("target"));
            assertNull(warmedCache.getReferences("source"));
        }
    }

    @Test
    public void referenceOnlyAndCitationOnlyCachesInferFromTheirConfiguredFields()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "1",
                        "bibcode",
                        "source",
                        "reference",
                        "reference-target",
                        "citation",
                        "citation-target"));
        assertU(adoc("id", "2", "bibcode", "reference-target"));
        assertU(adoc("id", "3", "bibcode", "citation-target"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test")) {
            var searcher = request.getSearcher();
            var referenceCache = citationCache(searcher);
            @SuppressWarnings("unchecked")
            CitationLRUCache<String, Integer> citationCache =
                    (CitationLRUCache<String, Integer>)
                            searcher.getCache("citations-cache-from-citations");
            assertEquals(
                    "CitationLRUCache(idfields:[bibcode, alternate_bibcode])",
                    citationCache.identifierString());

            int source = referenceCache.get("source");
            int referenceTarget = referenceCache.get("reference-target");
            int citationTarget = referenceCache.get("citation-target");

            assertArrayEquals(new int[] {referenceTarget}, referenceCache.getReferences(source));
            assertArrayEquals(new int[] {source}, referenceCache.getCitations(referenceTarget));
            assertNull(referenceCache.getReferences(citationTarget));
            assertNull(referenceCache.getCitations(citationTarget));

            assertArrayEquals(new int[] {citationTarget}, citationCache.getCitations(source));
            assertArrayEquals(new int[] {source}, citationCache.getReferences(citationTarget));
            assertNull(citationCache.getReferences(source));
            assertNull(citationCache.getCitations(referenceTarget));
        }
    }

    private static void assertEdges(int[] actual, int... expected) {
        Arrays.sort(expected);
        assertArrayEquals(expected, Arrays.stream(actual).sorted().toArray());
    }

    @Test
    public void relationshipIteratorRetainsEdgesAfterPerDocumentListsGrow() throws Exception {
        assertU(
                adoc(
                        "id",
                        "1",
                        "bibcode",
                        "source-a",
                        "reference",
                        "target",
                        "reference",
                        "auxiliary"));
        assertU(adoc("id", "2", "bibcode", "source-b", "reference", "target"));
        assertU(adoc("id", "3", "bibcode", "target"));
        assertU(adoc("id", "4", "bibcode", "auxiliary"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test")) {
            var searcher = request.getSearcher();
            var cache = citationCache(searcher);
            int sourceA = cache.get("source-a");
            int sourceB = cache.get("source-b");
            int target = cache.get("target");
            int auxiliary = cache.get("auxiliary");

            assertEdges(cache.getReferences("source-a"), target, auxiliary);
            assertEdges(cache.getCitations("target"), sourceA, sourceB);
            assertArrayEquals(new int[] {sourceA}, cache.getCitations("auxiliary"));

            int graphSize = cache.getCitationsIteratorSize();
            assertEquals(searcher.getIndexReader().maxDoc(), graphSize);
            int[][][] rows = new int[graphSize][][];
            var graph = cache.getCitationGraph();
            int row = 0;
            while (graph.hasNext()) {
                rows[row++] = graph.next();
            }
            assertEquals(graphSize, row);
            assertEdges(rows[sourceA][0], target, auxiliary);
            assertArrayEquals(new int[0], rows[sourceA][1]);
            assertEdges(rows[target][1], sourceA, sourceB);
            assertArrayEquals(new int[] {sourceA}, rows[auxiliary][1]);
        }
    }

    @Test
    public void blankRelationshipFieldListsLeaveTheGraphUninitialized() throws Exception {
        assertU(adoc("id", "1", "bibcode", "isolated"));
        assertU(commit("waitSearcher", "true"));

        var arguments =
                Map.of(
                        "identifierFields",
                        "bibcode",
                        "referenceFields",
                        "  ",
                        "citationFields",
                        "\t",
                        "autowarmCount",
                        "100%");
        try (var request = req("test")) {
            var cache = new CitationLRUCache<String, Integer>();
            cache.init(arguments, null, null);
            cache.warm(request.getSearcher(), null);

            assertEquals(0, cache.getCitationsIteratorSize());
            assertFalse(cache.getCitationGraph().hasNext());
        }
    }

    @Test
    public void graphStatisticsDistinguishResolvedEdgesFromDocumentsWithNoEdges() throws Exception {
        assertU(adoc("id", "1", "bibcode", "source", "reference", "target"));
        assertU(adoc("id", "2", "bibcode", "target"));
        assertU(adoc("id", "3", "bibcode", "isolated"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test")) {
            var cache = citationCache(request.getSearcher());
            int source = cache.get("source");
            int target = cache.get("target");
            int isolated = cache.get("isolated");
            var before = cache.getStatistics();

            assertArrayEquals(new int[] {target}, cache.getReferences("source"));
            assertArrayEquals(new int[] {target}, cache.getReferences(source));
            assertArrayEquals(new int[] {source}, cache.getCitations("target"));
            assertArrayEquals(new int[] {source}, cache.getCitations(target));

            assertNull(cache.getReferences("isolated"));
            assertNull(cache.getReferences(isolated));
            assertNull(cache.getCitations("isolated"));
            assertNull(cache.getCitations(isolated));

            var after = cache.getStatistics();
            assertEquals(8, statistic(after, "lookups") - statistic(before, "lookups"));
            assertEquals(4, statistic(after, "hits") - statistic(before, "hits"));
            assertEquals(
                    8,
                    statistic(after, "cumulative_lookups")
                            - statistic(before, "cumulative_lookups"));
            assertEquals(
                    4, statistic(after, "cumulative_hits") - statistic(before, "cumulative_hits"));
        }
    }

    @Test
    public void testCacheStatisticsResetLocallyButCarryForwardAcrossWarmGenerations()
            throws Exception {
        assertU(adoc("id", "1", "bibcode", "source", "reference", "target"));
        assertU(adoc("id", "2", "bibcode", "target"));
        assertU(commit("waitSearcher", "true"));

        var arguments =
                Map.of(
                        "name",
                        "citation-stats",
                        "identifierFields",
                        "bibcode",
                        "referenceFields",
                        "reference",
                        "size",
                        "50%",
                        "initialSize",
                        "2",
                        "autowarmCount",
                        "1");
        try (var request = req("test");
                var first = new CitationLRUCache<String, Integer>();
                var replacement = new CitationLRUCache<String, Integer>()) {
            var searcher = request.getSearcher();
            Object persistence = first.init(arguments, null, null);
            first.warm(searcher, null);
            first.setState(SolrCache.State.LIVE);
            assertEquals(
                    "CitationLRUCache(idfields:[bibcode], valfields:[reference])",
                    first.identifierString());
            assertTrue(first.getDescription(), first.getDescription().contains("maxSize=50"));
            assertTrue(first.getDescription(), first.getDescription().contains("autowarmCount=1"));

            Integer source = first.get("source");
            Integer target = first.get("target");
            assertNotNull(source);
            assertNotNull(target);
            assertNull(first.get("unknown"));
            assertNull(first.put("alias", source));
            assertEquals(source, first.put("alias", target));

            replacement.init(arguments, persistence, null);
            long observedStart = System.nanoTime();
            replacement.warm(searcher, null);
            long observedDuration =
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - observedStart);
            replacement.setState(SolrCache.State.LIVE);
            assertEquals(source, replacement.get("source"));
            assertNull(replacement.get("alias"));

            var statistics = replacement.getStatistics();
            assertEquals(2, statistic(statistics, "lookups"));
            assertEquals(1, statistic(statistics, "hits"));
            assertEquals(5, statistic(statistics, "cumulative_lookups"));
            assertEquals(3, statistic(statistics, "cumulative_hits"));
            assertEquals(0.5f, ((Number) statistics.get("hitratio")).floatValue(), 0.0f);
            assertEquals(0.6f, ((Number) statistics.get("cumulative_hitratio")).floatValue(), 0.0f);
            assertEquals(2, statistic(statistics, "inserts"));
            assertEquals(0, statistic(statistics, "evictions"));
            assertEquals(2, statistic(statistics, "size"));
            assertEquals(2, statistic(statistics, "cumulative_inserts"));
            assertEquals(0, statistic(statistics, "cumulative_evictions"));
            long reportedDuration = statistic(statistics, "warmupTime");
            assertTrue(
                    "warmup time "
                            + reportedDuration
                            + " ms exceeds the observed "
                            + observedDuration
                            + " ms",
                    reportedDuration >= 0 && reportedDuration <= observedDuration);
            assertTrue(replacement.toString(), replacement.toString().contains("citation-stats"));
        }
    }

    private static long statistic(NamedList<?> statistics, String name) {
        return ((Number) statistics.get(name)).longValue();
    }

    @SuppressWarnings("unchecked")
    private CitationLRUCache<String, Integer> citationCache(SolrIndexSearcher searcher) {
        return (CitationLRUCache<String, Integer>)
                searcher.getCache("citations-cache-from-references");
    }
}
