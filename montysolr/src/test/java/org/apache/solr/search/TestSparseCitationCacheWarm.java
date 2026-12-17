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
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TestSparseCitationCacheWarm extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/solrconfig-citation-sparse-warm.xml",
                "solr/collection1/conf/schema-citation-cache-docvalues.xml");
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        assertU(
                """
                <add>
                  <doc>
                    <field name="id">a</field>
                    <field name="identifier">Alpha</field>
                    <field name="identifier">Alpha-Alt</field>
                    <field name="numericIdentifier">101</field>
                    <field name="numericIdentifier">102</field>
                    <field name="singleIdentifier">111</field>
                    <field name="reference">beta</field>
                    <field name="citation">303</field>
                  </doc>
                  <doc>
                    <field name="id">b</field>
                    <field name="identifier">Beta</field>
                    <field name="numericIdentifier">202</field>
                    <field name="reference">alpha</field>
                    <field name="citation">alpha-alt</field>
                  </doc>
                  <doc>
                    <field name="id">c</field>
                    <field name="identifier">Gamma</field>
                    <field name="numericIdentifier">303</field>
                    <field name="singleIdentifier">333</field>
                  </doc>
                </add>
                """);
        assertU(commit("waitSearcher", "true"));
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
    public void warmedCachesMapMixedIdentifiersAndIndependentGraphsAcrossLeaves() throws Exception {
        try (var request = req("test")) {
            var searcher = request.getSearcher();
            assertEquals(1, searcher.getIndexReader().leaves().size());
            assertNull(citationCache(searcher).get("delta"));
            assertNull(docValuesCache(searcher).get("delta"));
        }

        assertU(
                adoc(
                        "id",
                        "d",
                        "identifier",
                        "Delta",
                        "numericIdentifier",
                        "404",
                        "numericIdentifier",
                        "405",
                        "reference",
                        "alpha",
                        "reference",
                        "202",
                        "citation",
                        "beta",
                        "citation",
                        "333"));
        assertU(
                adoc(
                        "id",
                        "e",
                        "identifier",
                        "Epsilon",
                        "numericIdentifier",
                        "505",
                        "reference",
                        "303",
                        "citation",
                        "111"));
        assertU(commit("waitSearcher", "true"));

        try (SolrQueryRequest request = req("test")) {
            SolrIndexSearcher searcher = request.getSearcher();
            assertEquals(2, searcher.getIndexReader().leaves().size());

            var classic = citationCache(searcher);
            var docValues = docValuesCache(searcher);
            NamedList<?> classicBefore = classic.getStatistics();
            NamedList<?> docValuesBefore = docValues.getStatistics();
            int a = luceneDocId(searcher, "a");
            int b = luceneDocId(searcher, "b");
            int c = luceneDocId(searcher, "c");
            int d = luceneDocId(searcher, "d");
            int e = luceneDocId(searcher, "e");
            String[] identifiers = {
                "alpha",
                "alpha-alt",
                "101",
                "102",
                "111",
                "beta",
                "202",
                "gamma",
                "303",
                "333",
                "delta",
                "404",
                "405",
                "epsilon",
                "505"
            };
            int[] owners = {a, a, a, a, a, b, b, c, c, c, d, d, d, e, e};
            assertMappings(classic, identifiers, owners);
            assertMappings(docValues, identifiers, owners);
            assertNull(classic.get("Alpha"));
            assertNull(docValues.get("Alpha"));
            assertEquals(15, classic.size());
            assertEquals(15, docValues.size());

            assertArrayEquals(new int[] {b}, classic.getReferences("alpha"));
            assertArrayEquals(new int[] {a}, classic.getReferences("beta"));
            assertArrayEquals(new int[] {b, a}, classic.getReferences("delta"));
            assertArrayEquals(new int[] {c}, classic.getReferences("epsilon"));
            assertArrayEquals(new int[] {c}, classic.getCitations("alpha"));
            assertArrayEquals(new int[] {a}, classic.getCitations("beta"));
            assertArrayEquals(new int[] {c, b}, classic.getCitations("delta"));
            assertArrayEquals(new int[] {a}, classic.getCitations("epsilon"));
            assertNull(classic.getReferences("gamma"));
            assertNull(classic.getCitations("gamma"));

            assertCacheStatDeltas(classicBefore, classic.getStatistics(), 26, 23);
            assertCacheStatDeltas(docValuesBefore, docValues.getStatistics(), 16, 15);
        }
    }

    @Test
    public void warmingSingleRelationshipFieldInfersTheOppositeDirection() throws Exception {
        try (var request = req("test")) {
            var searcher = request.getSearcher();
            int a = luceneDocId(searcher, "a");
            int b = luceneDocId(searcher, "b");
            int c = luceneDocId(searcher, "c");

            var referenceOnly = warmLegacyCache(searcher, "reference");
            assertArrayEquals(new int[] {b}, referenceOnly.getReferences("alpha"));
            assertArrayEquals(new int[] {a}, referenceOnly.getCitations("beta"));
            assertNull(referenceOnly.getReferences("gamma"));

            var citationOnly = warmLegacyCache(searcher, "citation");
            assertArrayEquals(new int[] {c}, citationOnly.getCitations("alpha"));
            assertArrayEquals(new int[] {b}, citationOnly.getReferences("alpha"));
        }
    }

    private CitationLRUCache<String, Integer> warmLegacyCache(
            SolrIndexSearcher searcher, String relationField) {
        var cache = new CitationLRUCache<String, Integer>();
        cache.init(
                Map.of(
                        "identifierFields",
                        "identifier,numericIdentifier",
                        relationField + "Fields",
                        relationField,
                        "autowarmCount",
                        "1"),
                null,
                null);
        cache.warm(searcher, null);
        return cache;
    }

    @Test
    public void duplicateIdentifiersRetargetWarmRelationshipsAndDisappearAfterDeletion()
            throws Exception {
        try (var request = req("test")) {
            var searcher = request.getSearcher();
            int a = luceneDocId(searcher, "a");
            int b = luceneDocId(searcher, "b");
            assertEquals(Integer.valueOf(a), citationCache(searcher).get("alpha"));
            assertEquals(Integer.valueOf(a), docValuesCache(searcher).get("alpha"));
            assertArrayEquals(new int[] {a}, citationCache(searcher).getReferences(b));
        }

        assertU(
                adoc(
                        "id",
                        "duplicate",
                        "identifier",
                        "Alpha",
                        "identifier",
                        "duplicate-only",
                        "reference",
                        "alpha",
                        "reference",
                        "beta",
                        "reference",
                        "unmapped-reference",
                        "citation",
                        "alpha-alt",
                        "citation",
                        "unmapped-citation"));
        assertU(commit("waitSearcher", "true"));

        int duplicate;
        try (var request = req("test")) {
            var searcher = request.getSearcher();
            assertEquals(2, searcher.getIndexReader().leaves().size());
            var classic = citationCache(searcher);
            var docValues = docValuesCache(searcher);
            int a = luceneDocId(searcher, "a");
            int b = luceneDocId(searcher, "b");
            duplicate = luceneDocId(searcher, "duplicate");

            assertEquals(Integer.valueOf(duplicate), classic.get("alpha"));
            assertEquals(Integer.valueOf(duplicate), docValues.get("alpha"));
            assertEquals(Integer.valueOf(a), classic.get("alpha-alt"));
            assertEquals(Integer.valueOf(a), docValues.get("alpha-alt"));
            assertEquals(Integer.valueOf(duplicate), classic.get("duplicate-only"));
            assertEquals(Integer.valueOf(duplicate), docValues.get("duplicate-only"));

            assertArrayEquals(new int[] {duplicate, b}, classic.getReferences(duplicate));
            assertArrayEquals(new int[] {a}, classic.getCitations(duplicate));
            assertArrayEquals(new int[] {duplicate}, classic.getReferences(b));
            assertArrayEquals(new int[] {a}, classic.getCitations(b));
        }

        assertU(delI("duplicate"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test")) {
            var searcher = request.getSearcher();
            var classic = citationCache(searcher);
            var docValues = docValuesCache(searcher);
            int a = luceneDocId(searcher, "a");
            int b = luceneDocId(searcher, "b");

            assertEquals(Integer.valueOf(a), classic.get("alpha"));
            assertEquals(Integer.valueOf(a), docValues.get("alpha"));
            assertNull(classic.get("duplicate-only"));
            assertNull(docValues.get("duplicate-only"));
            assertArrayEquals(new int[] {a}, classic.getReferences(b));
            assertNull(classic.getReferences(duplicate));
            assertNull(classic.getCitations(duplicate));
            assertArrayEquals(new int[] {a}, classic.getCitations(b));
        }
    }

    private static void assertMappings(
            CitationCache<String, Integer> cache, String[] identifiers, int[] owners) {
        assertEquals(identifiers.length, owners.length);
        for (int i = 0; i < identifiers.length; i++) {
            assertEquals(
                    "mapping for " + identifiers[i],
                    Integer.valueOf(owners[i]),
                    cache.get(identifiers[i]));
        }
    }

    private static void assertCacheStatDeltas(
            NamedList<?> before, NamedList<?> after, long lookups, long hits) {
        assertEquals(lookups, statistic(after, "lookups") - statistic(before, "lookups"));
        assertEquals(hits, statistic(after, "hits") - statistic(before, "hits"));
        assertEquals(
                lookups,
                statistic(after, "cumulative_lookups") - statistic(before, "cumulative_lookups"));
        assertEquals(
                hits, statistic(after, "cumulative_hits") - statistic(before, "cumulative_hits"));
    }

    private static long statistic(NamedList<?> statistics, String name) {
        return ((Number) statistics.get(name)).longValue();
    }

    @SuppressWarnings("unchecked")
    private CitationLRUCache<String, Integer> citationCache(SolrIndexSearcher searcher) {
        return (CitationLRUCache<String, Integer>) searcher.getCache("citations-cache-sparse");
    }

    @SuppressWarnings("unchecked")
    private CitationLRUCacheDocValues<String, Integer> docValuesCache(SolrIndexSearcher searcher) {
        return (CitationLRUCacheDocValues<String, Integer>)
                searcher.getCache("citations-cache-sparse-docvalues");
    }

    private int luceneDocId(SolrIndexSearcher searcher, String id) throws IOException {
        var hits = searcher.search(new TermQuery(new Term("id", id)), 1);
        assertEquals(1, hits.scoreDocs.length);
        return hits.scoreDocs[0].doc;
    }
}
