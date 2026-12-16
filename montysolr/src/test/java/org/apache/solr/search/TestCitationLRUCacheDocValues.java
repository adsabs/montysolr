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
import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.ReaderUtil;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.common.SolrException;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@SuppressWarnings({"rawtypes", "unchecked"})
public class TestCitationLRUCacheDocValues extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        Path sourceSchema =
                Path.of(
                        SolrTestSetup.getRepoUrl(
                                        Path.of(
                                                "montysolr/src/test/resources/solr/collection1/conf/schema-citation-cache-docvalues.xml"))
                                .toURI());
        Path isolatedSchema = createTempDir().resolve("schema-citation-cache-docvalues.xml");
        Files.writeString(
                isolatedSchema,
                Files.readString(sourceSchema)
                        .replace(
                                "</types>",
                                """
                        <fieldType name="docvalues_string" class="solr.StrField" docValuesFormat="Lucene90"/>
                        </types>
                        """)
                        .replace(
                                "</fields>",
                                """
                        <field name="docValueOnlyIdentifier" type="docvalues_string" indexed="false" stored="false"
                               multiValued="true" docValues="true"/>
                        <field name="indexedLegacyIdentifier" type="string" indexed="true" stored="true"
                               docValues="false" uninvertible="false"/>
                        </fields>
                        """));
        schemaString = isolatedSchema.toString();
        configString = "solr/collection1/conf/solrconfig-citation-cache-docvalues.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        assertU(
                adoc(
                        "id",
                        "one",
                        "identifier",
                        "Alpha",
                        "identifier",
                        "alpha-alt",
                        "numericIdentifier",
                        "101",
                        "numericIdentifier",
                        "102",
                        "singleIdentifier",
                        "111",
                        "docValueOnlyIdentifier",
                        "Doc-One",
                        "docValueOnlyIdentifier",
                        "doc-one-alt",
                        "reference",
                        "beta",
                        "reference",
                        "not-indexed",
                        "citation",
                        "gamma"));
        assertU(
                adoc(
                        "id",
                        "two",
                        "identifier",
                        "Beta",
                        "numericIdentifier",
                        "202",
                        "docValueOnlyIdentifier",
                        "doc-two",
                        "reference",
                        "alpha",
                        "citation",
                        "alpha-alt"));
        assertU(
                adoc(
                        "id",
                        "three",
                        "identifier",
                        "Gamma",
                        "numericIdentifier",
                        "303",
                        "singleIdentifier",
                        "333",
                        "docValueOnlyIdentifier",
                        "doc-three",
                        "reference",
                        "beta",
                        "citation",
                        "beta"));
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
    public void testWarmBuildsMappingsFromStringAndNumericDocValues() throws Exception {
        SolrQueryRequest request = req("test");
        try {
            SolrIndexSearcher searcher = request.getSearcher();
            CitationLRUCacheDocValues<String, Integer> cache = citationCache(searcher);

            int one = luceneDocId(searcher, "one");
            int two = luceneDocId(searcher, "two");
            int three = luceneDocId(searcher, "three");
            assertEquals(Integer.valueOf(one), cache.get("alpha"));
            assertEquals(Integer.valueOf(one), cache.get("alpha-alt"));
            assertEquals(Integer.valueOf(two), cache.get("beta"));
            assertEquals(Integer.valueOf(three), cache.get("gamma"));
            assertEquals(Integer.valueOf(one), cache.get("101"));
            assertEquals(Integer.valueOf(one), cache.get("102"));
            assertEquals(Integer.valueOf(one), cache.get("111"));
            assertEquals(Integer.valueOf(two), cache.get("202"));
            assertEquals(Integer.valueOf(three), cache.get("303"));
            assertEquals(Integer.valueOf(three), cache.get("333"));
            assertNull(cache.get("Alpha"));
            assertNull(cache.get("missing-id"));
            assertNull(cache.get("not-indexed"));
            assertNull(cache.getReferences("missing-id"));
            assertNull(cache.getCitations("missing-id"));
            assertNull(cache.getReferences(Integer.MAX_VALUE));
            assertNull(cache.getCitations(Integer.MAX_VALUE));
            assertTrue(cache.treatsIdentifiersAsText());
            assertEquals(10, cache.size());
        } finally {
            request.close();
        }
    }

    @Test
    public void testUnstoredSortedSetDocValuesBuildIdentifierMappings() throws Exception {
        try (var request = req("test")) {
            var searcher = request.getSearcher();
            var cache = new CitationLRUCacheDocValues<String, Integer>();
            cache.init(
                    Map.of(
                            "identifierFields", "docValueOnlyIdentifier:sorted",
                            "referenceFields", "",
                            "citationFields", "",
                            "autowarmCount", "1"),
                    null,
                    null);
            cache.warm(searcher, null);

            assertFalse(cache.treatsIdentifiersAsText());
            assertEquals(Integer.valueOf(luceneDocId(searcher, "one")), cache.get("doc-one"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "one")), cache.get("doc-one-alt"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "two")), cache.get("doc-two"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "three")), cache.get("doc-three"));
            assertNull(cache.get("alpha"));
        }
    }

    @Test
    public void testConfiguredCitationFieldIsValidatedBeforeTheCacheGoesLive() throws Exception {
        try (var request = req("test")) {
            String missing = "undefined_citation_field";
            var cache = new CitationLRUCacheDocValues<String, Integer>();
            cache.init(
                    Map.of(
                            "identifierFields",
                            "identifier",
                            "citationFields",
                            missing,
                            "autowarmCount",
                            "100%"),
                    null,
                    null);

            var error =
                    expectThrows(
                            SolrException.class, () -> cache.warm(request.getSearcher(), null));
            assertTrue(error.getMessage(), error.getMessage().contains(missing));
        }
    }

    @Test
    public void testFreshLeafSingleValuedStringDocValuesAreMapped() throws Exception {
        assertU(adoc("id", "late-zero", "lateIdentifier", "0"));
        assertU(adoc("id", "late-one", "lateIdentifier", "1"));
        assertU(adoc("id", "late-two", "lateIdentifier", "2"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test")) {
            var searcher = request.getSearcher();
            assertEquals(2, searcher.getIndexReader().leaves().size());
            int zero = luceneDocId(searcher, "late-zero");
            int one = luceneDocId(searcher, "late-one");
            int two = luceneDocId(searcher, "late-two");

            var cache = new CitationLRUCacheDocValues<String, Integer>();
            cache.init(
                    Map.of(
                            "identifierFields", "lateIdentifier:sorted",
                            "referenceFields", "",
                            "citationFields", "",
                            "autowarmCount", "1"),
                    null,
                    null);
            cache.warm(searcher, null);

            assertFalse(cache.treatsIdentifiersAsText());
            assertEquals(Integer.valueOf(zero), cache.get("0"));
            assertEquals(Integer.valueOf(one), cache.get("1"));
            assertEquals(Integer.valueOf(two), cache.get("2"));
            assertNull(cache.get("alpha"));
            assertEquals(3, cache.size());
        }
    }

    @Test
    public void testIndexedLegacyIdentifierDoesNotPreventWarmingDocValuesIdentifiers()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "legacy",
                        "identifier",
                        "supported-alias",
                        "indexedLegacyIdentifier",
                        "legacy-alias"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test");
                var cache = new CitationLRUCacheDocValues<String, Integer>();
                var legacyOnly = new CitationLRUCacheDocValues<String, Integer>()) {
            var searcher = request.getSearcher();
            int document = luceneDocId(searcher, "legacy");
            assertEquals(
                    document,
                    searcher.getFirstMatch(new Term("indexedLegacyIdentifier", "legacy-alias")));
            var leaves = searcher.getIndexReader().leaves();
            var leaf = leaves.get(ReaderUtil.subIndex(document, leaves)).reader();
            var fieldInfo = leaf.getFieldInfos().fieldInfo("indexedLegacyIdentifier");
            assertNotNull(fieldInfo);
            assertEquals(DocValuesType.NONE, fieldInfo.getDocValuesType());

            legacyOnly.init(
                    Map.of("identifierFields", "indexedLegacyIdentifier", "autowarmCount", "1"),
                    null,
                    null);
            legacyOnly.warm(searcher, null);
            assertNull(legacyOnly.get("legacy-alias"));
            assertEquals(0, legacyOnly.size());

            cache.init(
                    Map.of(
                            "identifierFields",
                            "indexedLegacyIdentifier,identifier",
                            "autowarmCount",
                            "1"),
                    null,
                    null);
            cache.warm(searcher, null);

            assertEquals(Integer.valueOf(document), cache.get("supported-alias"));
            assertNull(cache.get("legacy-alias"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "one")), cache.get("alpha"));
        }
    }

    @Test
    public void testClassicCacheSkipsIndexedOnlyIdentifierAndBuildsTheRemainingGraph()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "mixed",
                        "identifier",
                        "docvalues-alias",
                        "indexedLegacyIdentifier",
                        "indexed-alias",
                        "reference",
                        "docvalues-target"));
        assertU(adoc("id", "linked", "identifier", "docvalues-target"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test");
                var cache = new CitationLRUCache<String, Integer>()) {
            var searcher = request.getSearcher();
            int source = luceneDocId(searcher, "mixed");
            int target = luceneDocId(searcher, "linked");
            assertEquals(
                    source,
                    searcher.getFirstMatch(new Term("indexedLegacyIdentifier", "indexed-alias")));

            cache.init(
                    Map.of(
                            "identifierFields",
                            "indexedLegacyIdentifier,identifier",
                            "referenceFields",
                            "reference",
                            "autowarmCount",
                            "1"),
                    null,
                    null);
            cache.warm(searcher, null);

            assertNull(cache.get("indexed-alias"));
            assertEquals(Integer.valueOf(source), cache.get("docvalues-alias"));
            assertArrayEquals(new int[] {target}, cache.getReferences(source));
            assertArrayEquals(new int[] {source}, cache.getCitations(target));
        }
    }

    @Test
    public void testIncrementalWarmBuildsStringDocValuesMappingsFromFreshIndexSnapshot()
            throws Exception {
        try (var request = req("test")) {
            var searcher = request.getSearcher();
            var previous = new CitationLRUCacheDocValues<String, Integer>();
            var next = new CitationLRUCacheDocValues<String, Integer>();
            Map<String, String> args =
                    Map.of(
                            "identifierFields", "identifier",
                            "referenceFields", "reference",
                            "citationFields", "citation",
                            "incremental", "true",
                            "autowarmCount", "1");
            Object persistence =
                    previous.init(args, null, new CitationLRUCacheDocValues.SimpleRegenerator());
            assertNotNull(
                    "first initialization must create reusable cumulative statistics", persistence);
            assertSame(
                    persistence,
                    next.init(
                            args, persistence, new CitationLRUCacheDocValues.SimpleRegenerator()));

            int one = luceneDocId(searcher, "one");
            previous.put("recent-alias", one);

            next.warm(searcher, previous);

            assertEquals(Integer.valueOf(one), next.get("alpha"));
            assertNull(next.get("Alpha"));
            assertEquals(Integer.valueOf(one), next.get("alpha-alt"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "two")), next.get("beta"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "three")), next.get("gamma"));
            assertEquals(Integer.valueOf(one), next.get("recent-alias"));
        }
    }

    @Test
    public void testLiveCacheCountsSuccessfulAndUnsuccessfulIdentifierLookups() throws Exception {
        try (var request = req("test")) {
            var cache = citationCache(request.getSearcher());
            var before = cache.getStatistics();

            assertNotNull(cache.get("alpha"));
            assertNull(cache.get("not-indexed"));
            cache.put("alternate", luceneDocId(request.getSearcher(), "one"));
            assertEquals(cache.get("alpha"), cache.get("alternate"));

            var after = cache.getStatistics();
            assertEquals(4, count(after, "lookups") - count(before, "lookups"));
            assertEquals(3, count(after, "hits") - count(before, "hits"));
            assertEquals(
                    4, count(after, "cumulative_lookups") - count(before, "cumulative_lookups"));
            assertEquals(3, count(after, "cumulative_hits") - count(before, "cumulative_hits"));
            assertEquals(1, count(after, "inserts") - count(before, "inserts"));
            assertEquals(
                    1, count(after, "cumulative_inserts") - count(before, "cumulative_inserts"));
            assertEquals(1, count(after, "size") - count(before, "size"));
            assertEquals(0, count(after, "evictions") - count(before, "evictions"));
            assertEquals(
                    0,
                    count(after, "cumulative_evictions") - count(before, "cumulative_evictions"));
            assertNotNull(after.get("warmupTime"));
            // Solr rounds displayed ratios to two decimal places.
            assertEquals(
                    (double) count(after, "hits") / count(after, "lookups"),
                    ((Number) after.get("hitratio")).doubleValue(),
                    0.005001d);
            assertEquals(
                    (double) count(after, "cumulative_hits") / count(after, "cumulative_lookups"),
                    ((Number) after.get("cumulative_hitratio")).doubleValue(),
                    0.005001d);
        }
    }

    @Test
    public void testDocValuesLookupMetricsSeparateWarmAccessAndUnresolvedRelations() {
        var arguments = Map.of("identifierFields", "identifier");
        try (var first = new CitationLRUCacheDocValues<String, Integer>();
                var next = new CitationLRUCacheDocValues<String, Integer>()) {
            Object persistence = first.init(arguments, null, null);
            first.setState(SolrCache.State.AUTOWARMING);
            first.put("known", 3);
            assertEquals(Integer.valueOf(3), first.get("known"));
            assertNull(first.getCitations("known"));
            assertEquals(0, count(first.getStatistics(), "cumulative_lookups"));

            first.setState(SolrCache.State.LIVE);
            assertEquals(Integer.valueOf(3), first.get("known"));
            assertNull(first.get("missing"));
            assertNull(first.getCitations("missing"));
            assertNull(first.getReferences("missing"));
            assertNull(first.getCitations("known"));
            assertNull(first.getReferences(3));

            var statistics = first.getStatistics();
            assertEquals(4, count(statistics, "lookups"));
            assertEquals(1, count(statistics, "hits"));

            next.init(arguments, persistence, null);
            next.put("other", 4);
            next.setState(SolrCache.State.LIVE);
            assertEquals(Integer.valueOf(4), next.get("other"));

            var replacement = next.getStatistics();
            assertEquals(1, count(replacement, "lookups"));
            assertEquals(1, count(replacement, "hits"));
            assertEquals(5, count(replacement, "cumulative_lookups"));
            assertEquals(2, count(replacement, "cumulative_hits"));
        }
    }

    @Test
    public void testResolvedIdentifierAndDocumentNumberLookupsBothRecordRelationshipMisses()
            throws Exception {
        assertU(adoc("id", "isolated", "identifier", "isolated"));
        assertU(commit("waitSearcher", "true"));
        try (var request = req("test")) {
            var cache = citationCache(request.getSearcher());
            int doc = luceneDocId(request.getSearcher(), "isolated");
            var before = cache.getStatistics();

            assertNull(cache.getReferences("isolated"));
            assertNull(cache.getReferences(doc));
            assertNull(cache.getCitations("isolated"));
            assertNull(cache.getCitations(doc));

            var after = cache.getStatistics();
            assertEquals(4, count(after, "lookups") - count(before, "lookups"));
            assertEquals(
                    4, count(after, "cumulative_lookups") - count(before, "cumulative_lookups"));
            assertEquals(count(before, "hits"), count(after, "hits"));
            assertEquals(count(before, "cumulative_hits"), count(after, "cumulative_hits"));
        }
    }

    @Test
    public void testWarmingAfterDeletionDoesNotResurrectOldIdentifiers() throws Exception {
        assertU(delI("two"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test")) {
            var searcher = request.getSearcher();
            var cache = citationCache(searcher);
            assertNull(cache.get("beta"));
            assertNull(cache.get("202"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "three")), cache.get("333"));
            assertEquals(Integer.valueOf(luceneDocId(searcher, "one")), cache.get("alpha-alt"));
        }
    }

    private static long count(org.apache.solr.common.util.NamedList<?> values, String key) {
        return ((Number) values.get(key)).longValue();
    }

    @Test
    public void testCacheMetadataDescribesItsConfiguration() throws Exception {
        try (var request = req("test")) {
            var cache = citationCache(request.getSearcher());
            assertEquals(CitationLRUCache.class.getName(), cache.getName());
            assertTrue(
                    cache.getDescription()
                            .startsWith("CitationLRUDocValues Cache(maxSize=32, initialSize=8"));
            assertTrue(cache.getDescription().contains("autowarm"));
            assertEquals(
                    "CitationLRUCache(idfields:[identifier, numericIdentifier, singleIdentifier], valfields:[reference])",
                    cache.identifierString());

            assertEquals(0, cache.getCitationsIteratorSize());
            Iterator<int[][]> graph = cache.getCitationGraph();
            assertNotNull(graph);
            assertFalse(graph.hasNext());
            assertTrue(cache.getSource().contains("LRUCache.java"));
        }

        CitationLRUCacheDocValues<String, Integer> withoutRelationships =
                new CitationLRUCacheDocValues<>();
        withoutRelationships.init(
                Map.of(
                        "identifierFields", "id",
                        "referenceFields", "",
                        "citationFields", "",
                        "size", "3%",
                        "initialSize", "5",
                        "autowarmCount", "0"),
                null,
                null);
        assertEquals(
                "CitationLRUDocValues Cache(maxSize=3, initialSize=3)",
                withoutRelationships.getDescription());
        assertEquals("CitationLRUCache(idfields:[id])", withoutRelationships.identifierString());
        withoutRelationships.put("alias", 7);
        String snapshot = withoutRelationships.toString();
        assertTrue(snapshot, snapshot.contains("size=1"));
    }

    @Test
    public void testHashCodeChangesWithTheWarmedReader() throws Exception {
        try (var request = req("test")) {
            var searcher = request.getSearcher();
            var cache = new CitationLRUCacheDocValues<String, Integer>();
            cache.init(
                    Map.of(
                            "identifierFields", "identifier",
                            "referenceFields", "",
                            "citationFields", "",
                            "autowarmCount", "1"),
                    null,
                    null);
            int beforeWarm = cache.hashCode();
            long warmStarted = System.nanoTime();

            cache.warm(searcher, null);

            long measuredMillis = (System.nanoTime() - warmStarted) / 1_000_000L;
            long reportedMillis = ((Number) cache.getStatistics().get("warmupTime")).longValue();
            assertTrue(reportedMillis >= 0);
            assertTrue(reportedMillis <= measuredMillis);
            assertEquals(beforeWarm ^ searcher.hashCode(), cache.hashCode());
        }
    }

    @Test
    public void testPutReturnsThePreviousMapping() {
        var cache = new CitationLRUCacheDocValues<String, Integer>();
        cache.init(Map.of("identifierFields", "identifier"), null, null);

        assertNull(cache.put("alias", 1));
        assertEquals(Integer.valueOf(1), cache.put("alias", 2));
        assertEquals(Integer.valueOf(2), cache.get("alias"));
    }

    @Test
    public void testCloseReleasesMappingsWarmedFromTheIndex() throws Exception {
        SolrQueryRequest request = req("test");
        try {
            CitationLRUCacheDocValues<String, Integer> cache = citationCache(request.getSearcher());
            assertEquals(10, cache.size());
            assertEquals(
                    Integer.valueOf(luceneDocId(request.getSearcher(), "one")), cache.get("alpha"));

            cache.close();

            assertEquals(0, cache.size());
            assertNull(cache.get("alpha"));
        } finally {
            request.close();
        }
    }

    @Test
    public void testClearRemovesMappingsWarmedFromTheIndex() throws Exception {
        try (var request = req("test")) {
            var cache = citationCache(request.getSearcher());
            assertEquals(10, cache.size());
            assertEquals(
                    Integer.valueOf(luceneDocId(request.getSearcher(), "one")), cache.get("alpha"));

            cache.clear();

            assertEquals(0, cache.size());
            assertNull(cache.get("alpha"));
        }
    }

    @Test
    public void testSingleReferenceInfersCitationInOppositeDirection() {
        CitationLRUCacheDocValues<String, Integer> owner = new CitationLRUCacheDocValues<>();
        CitationLRUCacheDocValues<String, Integer>.RelationshipLinkedHashMap<String, Integer>
                graph = owner.new RelationshipLinkedHashMap<>(4, 0.75f, false, 4, null);
        graph.initializeCitationCache(3);
        graph.put("doc-a", 0);
        graph.put("doc-b", 1);
        graph.put("doc-c", 2);

        graph.addReference(2, "doc-a");
        graph.inferCitationsFromReferences();

        assertArrayEquals(new int[] {0}, graph.getReferences(2));
        assertArrayEquals(new int[] {2}, graph.getCitations(0));
        assertNull(graph.getReferences(0));
        assertNull(graph.getReferences(1));
        assertNull(graph.getCitations(1));
        assertNull(graph.getCitations(2));
    }

    @Test
    public void testRelationshipMapResolvesEdgesAndIteratesBothDirections() {
        CitationLRUCacheDocValues<String, Integer> owner = new CitationLRUCacheDocValues<>();
        CitationLRUCacheDocValues<String, Integer>.RelationshipLinkedHashMap<String, Integer>
                graph = owner.new RelationshipLinkedHashMap<>(4, 0.75f, false, 4, null);
        graph.initializeCitationCache(3);
        assertEquals(3, graph.relationshipsDataSize());
        graph.put("doc-a", 0);
        graph.put("doc-b", 1);
        graph.put("doc-c", 2);

        graph.addReference(0, "doc-b");
        graph.addReference(0, "not-indexed");
        graph.addReference(1, "doc-a");
        graph.inferCitationsFromReferences();

        assertArrayEquals(new int[] {1}, graph.getReferences(0));
        assertArrayEquals(new int[] {0}, graph.getReferences(1));
        assertArrayEquals(new int[] {1}, graph.getCitations(0));
        assertArrayEquals(new int[] {0}, graph.getCitations(1));
        assertNull(graph.getReferences(3));
        assertNull(graph.getCitations(3));

        Iterator<int[][]> rows = graph.getRelationshipsIterator();
        assertTrue(rows.hasNext());
        int[][] first = rows.next();
        assertArrayEquals(new int[] {1}, first[0]);
        assertArrayEquals(new int[] {1}, first[1]);
        assertTrue(rows.hasNext());
        int[][] second = rows.next();
        assertArrayEquals(new int[] {0}, second[0]);
        assertArrayEquals(new int[] {0}, second[1]);
        assertTrue(rows.hasNext());
        int[][] third = rows.next();
        assertArrayEquals(new int[0], third[0]);
        assertArrayEquals(new int[0], third[1]);
        assertTrue(!rows.hasNext());

        CitationLRUCacheDocValues<String, Integer>.RelationshipLinkedHashMap<String, Integer>
                fromCitations = owner.new RelationshipLinkedHashMap<>(4, 0.75f, false, 4, null);
        fromCitations.initializeCitationCache(3);
        fromCitations.put("doc-a", 0);
        fromCitations.put("doc-c", 2);
        fromCitations.addCitation(2, "doc-a");
        fromCitations.inferReferencesFromCitations();
        assertArrayEquals(new int[] {2}, fromCitations.getReferences(0));
        assertArrayEquals(new int[] {0}, fromCitations.getCitations(2));
    }

    private CitationLRUCacheDocValues<String, Integer> citationCache(SolrIndexSearcher searcher) {
        return (CitationLRUCacheDocValues<String, Integer>)
                searcher.getCache("citations-cache-docvalues");
    }

    private int luceneDocId(SolrIndexSearcher searcher, String id) throws IOException {
        var hits = searcher.search(new TermQuery(new Term("id", id)), 1);
        assertEquals(1, hits.scoreDocs.length);
        return hits.scoreDocs[0].doc;
    }
}
