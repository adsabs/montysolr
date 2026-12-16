package org.apache.lucene.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.util.BytesRef;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.response.transform.CitationsTransformerFactory;
import org.apache.solr.search.CitationCache;
import org.apache.solr.search.CitationLRUCache;
import org.apache.solr.search.SolrIndexSearcher;
import org.apache.solr.uninverting.UninvertingReader;
import org.junit.BeforeClass;

import java.io.IOException;
import java.lang.ref.Reference;
import java.lang.ref.SoftReference;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public class TestCitationCollectorScores extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initGraph() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/citation-cache-solrconfig.xml",
                "solr/collection1/conf/schema-citations-transformer.xml");
        assertU(
                adoc(
                        "id",
                        "80101",
                        "bibcode",
                        "writer-a",
                        "boost_1",
                        "0.8",
                        "boost_alternate",
                        "4.0",
                        "reference",
                        "target-shared",
                        "reference",
                        "target-positive"));
        assertU(commit("waitSearcher", "true"));
        assertU(
                adoc(
                        "id",
                        "80102",
                        "bibcode",
                        "writer-b",
                        "boost_1",
                        "-3.0",
                        "reference",
                        "target-shared"));
        assertU(adoc("id", "80103", "bibcode", "writer-c", "reference", "target-missing"));
        assertU(adoc("id", "80104", "bibcode", "writer-no-edges"));
        assertU(adoc("id", "80105", "bibcode", "target-positive", "boost_1", "1.25"));
        assertU(adoc("id", "80106", "bibcode", "target-shared", "boost_1", "-1.0"));
        assertU(adoc("id", "80107", "bibcode", "target-missing"));
        assertU(adoc("id", "80108", "bibcode", "target-uncited", "boost_1", "4.0"));
        assertU(
                adoc(
                        "id",
                        "80109",
                        "bibcode",
                        "indexed-source-with-missing-reference",
                        "reference",
                        "writer-a",
                        "reference",
                        "missing-reference-target",
                        "citation",
                        "TARGET-SHARED"));
        assertU(
                adoc(
                        "id",
                        "80110",
                        "bibcode",
                        "neutral-source",
                        "boost_1",
                        "-0.0",
                        "reference",
                        "neutral-result"));
        assertU(adoc("id", "80111", "bibcode", "neutral-result"));
        assertU(
                adoc(
                        "id",
                        "80112",
                        "bibcode",
                        "mixed-case-field-source",
                        "xA",
                        "writer-a",
                        "xa",
                        "writer-b"));
        assertU(
                adoc(
                        "id",
                        "80113",
                        "bibcode",
                        "missing-reference-source",
                        "reference",
                        "unindexed-reference-target-a",
                        "reference",
                        "unindexed-reference-target-b"));
        assertU(
                adoc(
                        "id",
                        "80114",
                        "bibcode",
                        "valid-reference-source",
                        "reference",
                        "resolved-reference-target"));
        assertU(adoc("id", "80115", "bibcode", "resolved-reference-target"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testCitingSearchKeepsDocumentZeroAndUsesOnlyPositivePopularity() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var firstWriter =
                    searcher.search(new TermQuery(new Term("bibcode", "writer-a")), 1).scoreDocs[0];
            assertEquals(
                    "fixture puts the first citing paper at the first Lucene document",
                    0,
                    firstWriter.doc);
            var citation = new SolrCacheWrapper.CitationsCache(cache(searcher));
            var citeCollector =
                    new SecondOrderCollectorCitingTheMostCited(citation, boost(searcher));
            var query =
                    new SecondOrderQuery(
                            new PrefixQuery(new Term("bibcode", "target-")), citeCollector);
            assertScores(
                    searcher, query, Map.of("writer-a", 1.75f, "writer-b", 0.5f, "writer-c", 0.5f));
        }
    }

    public void testUnresolvedCitationCannotChangeTheHighestScoreUsedForNormalization()
            throws Exception {
        try (var request = req();
                var graph = new CitationLRUCache<Object, Integer>()) {
            var searcher = request.getSearcher();
            int high = searcher.getFirstMatch(new Term("bibcode", "target-positive"));
            int low = searcher.getFirstMatch(new Term("bibcode", "target-shared"));
            int citing = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            graph.init(
                    Map.of("identifierFields", "bibcode", "citationFields", "citation"),
                    null,
                    null);
            graph.initializeCitationCache(searcher.maxDoc());
            graph.insertCitation(high, -1);
            graph.insertCitation(low, citing);
            var collector =
                    new SecondOrderCollectorCitingTheMostCited(
                            new SolrCacheWrapper.CitationsCache(graph), boost(searcher));
            collector.setFinalValueType(SecondOrderCollector.FinalValueType.GEOM_MEAN_NORM);

            searcher.search(new PrefixQuery(new Term("bibcode", "target-")), collector);

            var results = collector.getSubReaderResults(0, searcher.maxDoc());
            assertEquals(1, results.size());
            assertEquals(citing, results.getFirst().doc);
            assertEquals(1f, results.getFirst().score, 0f);
        }
    }

    public void testGeometricMeanPreservesTheSourceFanOutForAnUncombinedCitation()
            throws Exception {
        try (var request = req();
                var graph = new CitationLRUCache<Object, Integer>()) {
            var searcher = request.getSearcher();
            int firstWriter = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            int secondWriter = searcher.getFirstMatch(new Term("bibcode", "writer-b"));
            int shared = searcher.getFirstMatch(new Term("bibcode", "target-shared"));
            int positive = searcher.getFirstMatch(new Term("bibcode", "target-positive"));
            graph.init(
                    Map.of("identifierFields", "bibcode", "citationFields", "citation"),
                    null,
                    null);
            graph.initializeCitationCache(searcher.maxDoc());
            graph.insertCitation(shared, firstWriter);
            graph.insertCitation(shared, secondWriter);
            graph.insertCitation(positive, secondWriter);
            var collector =
                    new SecondOrderCollectorCitingTheMostCited(
                            new SolrCacheWrapper.CitationsCache(graph), boost(searcher));
            collector.setFinalValueType(SecondOrderCollector.FinalValueType.GEOM_MEAN);

            searcher.search(new PrefixQuery(new Term("bibcode", "target-")), collector);

            var results = collector.getSubReaderResults(0, searcher.maxDoc());
            assertEquals(2, results.size());
            assertEquals(firstWriter, results.getFirst().doc);
            assertEquals(0.5f, results.getFirst().score, 0f);
            assertEquals(2, results.getFirst().shardIndex);
            assertEquals(secondWriter, results.getLast().doc);
            assertEquals((float) Math.sqrt(0.5f * 1.75f), results.getLast().score, 0.00001f);
        }
    }

    public void testExpertSearchNormalizesBoostsAndKeepsMissingBoostAtZero() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var references = new SolrCacheWrapper.ReferencesCache(cache(searcher));
            var expertCollector =
                    new SecondOrderCollectorOperatorExpertsCiting(references, boost(searcher));
            var query =
                    new SecondOrderQuery(
                            new PrefixQuery(new Term("bibcode", "writer-")), expertCollector);
            // writer-a contributes 0.8 / 2; negative and missing boosts contribute zero.
            assertScores(
                    searcher,
                    query,
                    Map.of("target-positive", 0.4f, "target-shared", 0.2f, "target-missing", 0f));
        }
    }

    public void testExpertSearchTreatsNegativeZeroPopularityAsNeutral() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var seed = new TermQuery(new Term("bibcode", "neutral-source"));
            var collector =
                    new SecondOrderCollectorOperatorExpertsCiting(
                            new SolrCacheWrapper.ReferencesCache(cache(searcher)), boost(searcher));
            collector.setFinalValueType(SecondOrderCollector.FinalValueType.MAX_VALUE);
            var hits = searcher.search(new SecondOrderQuery(seed, collector), 10).scoreDocs;

            assertEquals(1, hits.length);
            assertEquals(
                    "neutral-result", searcher.storedFields().document(hits[0].doc).get("bibcode"));
            assertEquals(Float.valueOf(0f), Float.valueOf(hits[0].score));
        }
    }

    public void testExpertQueriesKeepConfiguredPopularitySourcesSeparate() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var graph = new SolrCacheWrapper.ReferencesCache(cache(searcher));
            var seed = new TermQuery(new Term("bibcode", "writer-a"));

            var defaultPopularity =
                    new SecondOrderCollectorOperatorExpertsCiting(graph, boost(searcher));
            defaultPopularity.boostField = "boost_1";
            String alternateField = "boost_alternate";
            var alternatePopularity =
                    new SecondOrderCollectorOperatorExpertsCiting(
                            graph,
                            LuceneCacheWrapper.getFloatCache(
                                    alternateField,
                                    UninvertingReader.Type.FLOAT_POINT,
                                    searcher.getSlowAtomicReader()));
            alternatePopularity.boostField = alternateField;

            var ordinary = new SecondOrderQuery(seed, defaultPopularity);
            var alternate = new SecondOrderQuery(seed, alternatePopularity);
            assertNotEquals(
                    "different popularity sources cannot share a cached ranking",
                    ordinary,
                    alternate);
            assertScores(
                    searcher, ordinary, Map.of("target-positive", 0.4f, "target-shared", 0.4f));
            assertScores(searcher, alternate, Map.of("target-positive", 2f, "target-shared", 2f));
        }
    }

    public void testConfiguredExpertQueriesKeepGraphAndPopularityInTheirCacheKeys()
            throws Exception {
        // Fixed stress keys for separately loaded graphs. Assert results, not hash integers.
        try (var request = req();
                var firstGraph = graphWithCacheKey(21);
                var secondGraph = graphWithCacheKey(22);
                var thirdGraph = graphWithCacheKey(104540)) {
            var searcher = request.getSearcher();
            var seed = new TermQuery(new Term("bibcode", "writer-a"));
            int writer = searcher.getFirstMatch(seed.getTerm());
            firstGraph.initializeCitationCache(searcher.maxDoc());
            firstGraph.insertReference(
                    writer, searcher.getFirstMatch(new Term("bibcode", "target-positive")));
            secondGraph.initializeCitationCache(searcher.maxDoc());
            secondGraph.insertReference(
                    writer, searcher.getFirstMatch(new Term("bibcode", "target-shared")));
            thirdGraph.initializeCitationCache(searcher.maxDoc());
            thirdGraph.insertReference(
                    writer, searcher.getFirstMatch(new Term("bibcode", "target-uncited")));

            var first = configuredExpertQuery(searcher, seed, firstGraph, "boost_1");
            var second = configuredExpertQuery(searcher, seed, secondGraph, "boost_1");
            var third = configuredExpertQuery(searcher, seed, thirdGraph, "boost_alternate");
            assertScores(searcher, first, Map.of("target-positive", 0.8f));
            assertScores(searcher, second, Map.of("target-shared", 0.8f));
            assertScores(searcher, third, Map.of("target-uncited", 4f));

            for (Query other : List.of(second, third)) {
                var intersection =
                        new BooleanQuery.Builder()
                                .add(first, BooleanClause.Occur.FILTER)
                                .add(other, BooleanClause.Occur.FILTER)
                                .build();
                assertEquals(
                        "distinct configured graphs must not be merged as duplicate filters",
                        0,
                        searcher.count(intersection));
            }
        }
    }

    private static Query configuredExpertQuery(
            SolrIndexSearcher searcher,
            Query seed,
            CitationCache<Object, Integer> graph,
            String popularityField)
            throws IOException {
        var popularity =
                LuceneCacheWrapper.getFloatCache(
                        popularityField,
                        UninvertingReader.Type.FLOAT_POINT,
                        searcher.getSlowAtomicReader());
        var collector =
                new SecondOrderCollectorOperatorExpertsCiting(
                        new SolrCacheWrapper.ReferencesCache(graph), popularity);
        collector.boostField = popularityField;
        return new SecondOrderQuery(seed, collector);
    }

    public void testExpertQueriesKeepDistinctReferenceGraphsSeparate() throws Exception {
        try (var request = req();
                var first = new CitationLRUCache<Object, Integer>();
                var second = new CitationLRUCache<Object, Integer>()) {
            var searcher = request.getSearcher();
            var seed = new TermQuery(new Term("bibcode", "writer-a"));
            int writer = searcher.getFirstMatch(seed.getTerm());
            int positive = searcher.getFirstMatch(new Term("bibcode", "target-positive"));
            int shared = searcher.getFirstMatch(new Term("bibcode", "target-shared"));
            first.initializeCitationCache(searcher.maxDoc());
            first.insertReference(writer, positive);
            second.initializeCitationCache(searcher.maxDoc());
            second.insertReference(writer, shared);

            // Give the live graph adapters stable hash inputs without relying on object identity.
            var left =
                    new SolrCacheWrapper.ReferencesCache(first) {
                        @Override
                        public int internalHashCode() {
                            return 2;
                        }
                    };
            var right =
                    new SolrCacheWrapper.ReferencesCache(second) {
                        @Override
                        public int internalHashCode() {
                            return 4;
                        }
                    };
            var positiveQuery =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorOperatorExpertsCiting(left, boost(searcher)));
            var sharedQuery =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorOperatorExpertsCiting(right, boost(searcher)));

            assertNotEquals(
                    "different graphs cannot share a cached ranking", positiveQuery, sharedQuery);
            assertScores(searcher, positiveQuery, Map.of("target-positive", 0.8f));
            assertScores(searcher, sharedQuery, Map.of("target-shared", 0.8f));
        }
    }

    public void testUncitedSeedDoesNotProduceAnEdge() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var citation = new SolrCacheWrapper.CitationsCache(cache(searcher));
            var query =
                    new SecondOrderQuery(
                            new TermQuery(new Term("bibcode", "target-uncited")),
                            new SecondOrderCollectorCitingTheMostCited(citation, boost(searcher)));
            assertEquals(0, searcher.count(query));
        }
    }

    public void testIndexedCitesSkipsUnknownReferenceAndKeepsDocumentZero() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var references = new SolrCacheWrapper.ReferencesCache(cache(searcher));
            var source =
                    searcher.search(
                                    new TermQuery(
                                            new Term(
                                                    "bibcode",
                                                    "indexed-source-with-missing-reference")),
                                    1)
                            .scoreDocs[0];

            assertEquals(0, references.getLuceneDocId(source.doc, "writer-a"));
            assertEquals(-1, references.getLuceneDocId(source.doc, "missing-reference-target"));

            var query =
                    new SecondOrderQuery(
                            new TermQuery(
                                    new Term("bibcode", "indexed-source-with-missing-reference")),
                            new SecondOrderCollectorCites(references, new String[] {"reference"}));
            var hits = searcher.search(query, 10).scoreDocs;
            assertEquals(1, hits.length);
            assertEquals(0, hits[0].doc);
            assertEquals("writer-a", searcher.storedFields().document(hits[0].doc).get("bibcode"));
        }
    }

    public void testCitesFieldsWithDifferentTargetsRemainDifferentQueries() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var relationships = keyedReferences(cache(searcher), 0);
            Query seed =
                    new ConstantScoreQuery(
                            new TermQuery(new Term("bibcode", "mixed-case-field-source")));
            var upperField =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorCites(relationships, new String[] {"xA"}));
            var lowerField =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorCites(relationships, new String[] {"xa"}));

            assertNotEquals(
                    "different stored relationship fields cannot share a query-cache key",
                    upperField,
                    lowerField);
            assertScores(searcher, upperField, Map.of("writer-a", 1f));
            assertScores(searcher, lowerField, Map.of("writer-b", 1f));
        }
    }

    public void testMissingCitesDoNotAffectNormalizedVoteCounts() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var seed =
                    new BooleanQuery.Builder()
                            .add(
                                    new ConstantScoreQuery(
                                            new TermQuery(
                                                    new Term(
                                                            "bibcode",
                                                            "missing-reference-source"))),
                                    BooleanClause.Occur.SHOULD)
                            .add(
                                    new ConstantScoreQuery(
                                            new TermQuery(
                                                    new Term("bibcode", "valid-reference-source"))),
                                    BooleanClause.Occur.SHOULD)
                            .build();
            var collector =
                    new SecondOrderCollectorCites(
                            new SolrCacheWrapper.ReferencesCache(cache(searcher)),
                            new String[] {"reference"});
            collector.setFinalValueType(SecondOrderCollector.FinalValueType.ABS_COUNT_NORM);

            searcher.search(seed, collector);

            var results = collector.getSubReaderResults(0, searcher.maxDoc());
            assertEquals(1, results.size());
            assertEquals(
                    "resolved-reference-target",
                    searcher.storedFields().document(results.getFirst().doc).get("bibcode"));
            assertEquals(1f, results.getFirst().score, 0f);
        }
    }

    public void testRamReferencesKeepValidEdgesWhenOtherSeedPapersHaveNone() throws Exception {
        try (var request = req();
                var graph = new CitationLRUCache<Object, Integer>()) {
            var searcher = request.getSearcher();
            graph.init(
                    Map.of("identifierFields", "bibcode", "referenceFields", "reference"),
                    null,
                    null);
            graph.initializeCitationCache(searcher.maxDoc());
            int seed = searcher.getFirstMatch(new Term("bibcode", "writer-b"));
            int target = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            graph.insertReference(seed, -1);
            graph.insertReference(seed, target);

            var seeds =
                    new TermInSetQuery(
                            "bibcode", new BytesRef("writer-b"), new BytesRef("writer-no-edges"));
            var collector =
                    new SecondOrderCollectorCitesRAM(new SolrCacheWrapper.ReferencesCache(graph));
            assertScores(searcher, new SecondOrderQuery(seeds, collector), Map.of("writer-a", 1f));
        }
    }

    public void testRamReferenceNormalizationDoesNotCountUnresolvedEdges() throws Exception {
        try (var request = req();
                var graph = new CitationLRUCache<Object, Integer>()) {
            var searcher = request.getSearcher();
            var seed = new TermQuery(new Term("bibcode", "writer-b"));
            int source = searcher.getFirstMatch(seed.getTerm());
            int target = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            graph.init(
                    Map.of("identifierFields", "bibcode", "referenceFields", "reference"),
                    null,
                    null);
            graph.initializeCitationCache(searcher.maxDoc());
            graph.insertReference(source, -1);
            graph.insertReference(source, -1);
            graph.insertReference(source, target);

            var collector =
                    new SecondOrderCollectorCitesRAM(new SolrCacheWrapper.ReferencesCache(graph));
            collector.setFinalValueType(SecondOrderCollector.FinalValueType.ABS_COUNT_NORM);

            assertScores(searcher, new SecondOrderQuery(seed, collector), Map.of("writer-a", 1f));
        }
    }

    public void testExpertScoringDoesNotReadPopularityForAnEmptyReferenceList() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            int empty = searcher.getFirstMatch(new Term("bibcode", "writer-no-edges"));
            int source = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            int target = searcher.getFirstMatch(new Term("bibcode", "writer-b"));

            try (var graph =
                    new CitationLRUCache<Object, Integer>() {
                        @Override
                        public int[] getReferences(int doc) {
                            return doc == empty ? new int[0] : super.getReferences(doc);
                        }
                    }) {
                graph.init(
                        Map.of("identifierFields", "bibcode", "referenceFields", "reference"),
                        null,
                        null);
                graph.initializeCitationCache(searcher.maxDoc());
                graph.insertReference(source, target);
                var popularity = boost(searcher);
                var requiredOnlyForEdges =
                        new LuceneCacheWrapper<NumericDocValues>(popularity.cache) {
                            @Override
                            public String internalToString() {
                                return popularity.internalToString();
                            }

                            @Override
                            public float getFloat(int doc) throws IOException {
                                if (doc == empty) {
                                    throw new IOException(
                                            "popularity is unavailable for the paper with no references");
                                }
                                return popularity.getFloat(doc);
                            }
                        };
                var seeds =
                        new TermInSetQuery(
                                "bibcode",
                                new BytesRef("writer-a"),
                                new BytesRef("writer-no-edges"));
                var collector =
                        new SecondOrderCollectorOperatorExpertsCiting(
                                new SolrCacheWrapper.ReferencesCache(graph), requiredOnlyForEdges);

                assertScores(
                        searcher, new SecondOrderQuery(seeds, collector), Map.of("writer-b", 0.8f));
            }
        }
    }

    public void testCachedCitationAndReferenceQueriesDoNotConflateGraphVersions() throws Exception {
        try (var request = req();
                var left = new CitationLRUCache<Object, Integer>();
                var right = new CitationLRUCache<Object, Integer>()) {
            var searcher = request.getSearcher();
            var seedTerm = new Term("bibcode", "target-positive");
            var seed = new ConstantScoreQuery(new TermQuery(seedTerm));
            int input = searcher.getFirstMatch(seedTerm);
            int writerA = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            int writerB = searcher.getFirstMatch(new Term("bibcode", "writer-b"));
            left.initializeCitationCache(searcher.maxDoc());
            right.initializeCitationCache(searcher.maxDoc());
            left.insertCitation(input, writerA);
            left.insertReference(input, writerB);
            right.insertCitation(input, writerB);
            right.insertReference(input, writerA);

            var citingKeys = new HashSet<Query>();
            var referenceKeys = new HashSet<Query>();
            var citingHashes = new HashSet<Integer>();
            var referenceHashes = new HashSet<Integer>();
            for (int bit = 0; bit <= Integer.SIZE; bit++) {
                int key = bit == Integer.SIZE ? 0 : 1 << bit;
                var graph = (bit & 1) == 0 ? left : right;
                var citing =
                        new SecondOrderQuery(
                                seed, new SecondOrderCollectorCitedBy(keyedCitations(graph, key)));
                var references =
                        new SecondOrderQuery(
                                seed,
                                new SecondOrderCollectorCitesRAM(keyedReferences(graph, key)));
                assertTrue("citing cache versions compare equal", citingKeys.add(citing));
                assertTrue("reference cache versions compare equal", referenceKeys.add(references));
                citingHashes.add(citing.hashCode());
                referenceHashes.add(references.hashCode());
                if (bit < 2) {
                    assertScores(searcher, citing, Map.of(bit == 0 ? "writer-a" : "writer-b", 1f));
                    assertScores(
                            searcher, references, Map.of(bit == 0 ? "writer-b" : "writer-a", 1f));
                }
            }
            assertEquals(
                    "citing cache keys are concentrated in the same hash buckets",
                    citingKeys.size(),
                    citingHashes.size());
            assertEquals(
                    "reference cache keys are concentrated in the same hash buckets",
                    referenceKeys.size(),
                    referenceHashes.size());
        }
    }

    public void testReferenceQueriesForIndependentlyLoadedGraphsKeepTheirOwnSearchResults()
            throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var term = new Term("bibcode", "target-positive");
            Query seed = new ConstantScoreQuery(new TermQuery(term));
            int source = searcher.getFirstMatch(term);
            int first = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            int second = searcher.getFirstMatch(new Term("bibcode", "writer-b"));

            var memoizedResults = new HashMap<Query, String>();
            int conflatedResults = 0;
            for (int i = 0; i < 32; i++) {
                try (var graph = new CitationLRUCache<Object, Integer>()) {
                    graph.init(
                            Map.of("identifierFields", "bibcode", "referenceFields", "reference"),
                            null,
                            null);
                    graph.initializeCitationCache(searcher.maxDoc());
                    graph.insertReference(source, i % 2 == 0 ? first : second);
                    var query =
                            new SecondOrderQuery(
                                    seed,
                                    new SecondOrderCollectorCitesRAM(
                                            new SolrCacheWrapper.ReferencesCache(graph)));
                    var matches = memoizedResults.get(query);
                    if (matches == null) {
                        var hit = searcher.search(query, 2).scoreDocs;
                        assertEquals("this graph has one outgoing edge", 1, hit.length);
                        matches = searcher.storedFields().document(hit[0].doc).get("bibcode");
                        memoizedResults.put(query, matches);
                    }
                    if (!matches.equals(i % 2 == 0 ? "writer-a" : "writer-b")) {
                        conflatedResults++;
                    }
                }
            }
            // A 32-bit identity can collide. Reject widespread reuse, not a chance collision.
            assertTrue(
                    conflatedResults + " of 32 queries reused a different graph's results",
                    conflatedResults < 4);
        }
    }

    private static SolrCacheWrapper.ReferencesCache keyedReferences(
            CitationCache<Object, Integer> graph, int key) {
        return new SolrCacheWrapper.ReferencesCache(graph) {
            @Override
            public int internalHashCode() {
                return key;
            }
        };
    }

    public void testCitesRetainsItsReferenceFieldWhenTheSeedQueryIsRewritten() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var references = new SolrCacheWrapper.ReferencesCache(cache(searcher));
            var query =
                    new SecondOrderQuery(
                            new PrefixQuery(new Term("bibcode", "indexed-source-with-missing-")),
                            new SecondOrderCollectorCites(references, new String[] {"reference"}));

            Query rewritten = searcher.rewrite(query);
            assertNotSame(query, rewritten);
            assertScores(searcher, rewritten, Map.of("writer-a", 1f));
        }
    }

    public void testClassicRankingHasNoResultsForAMissingSeed() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var popularity = boost(searcher);
            var classic = new SecondOrderCollectorAdsClassicScoringFormula(popularity, popularity);
            var missing = new TermQuery(new Term("bibcode", "nonexistent-seed"));

            searcher.search(missing, classic);
            assertNull(classic.getSubReaderResults(0, searcher.maxDoc()));

            searcher.search(new TermQuery(new Term("bibcode", "target-positive")), classic);
            var results = classic.getSubReaderResults(0, searcher.maxDoc());
            assertEquals(1, results.size());
            assertEquals(
                    "target-positive",
                    searcher.storedFields().document(results.getFirst().doc).get("bibcode"));
            assertEquals(1.125f, results.getFirst().score, 0.00001f);
        }
    }

    public void testClassicRankingReleasesTheResultLockForASecondReader() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var popularity = boost(searcher);
            var collector =
                    new SecondOrderCollectorAdsClassicScoringFormula(popularity, popularity);
            int first = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            int second = searcher.getFirstMatch(new Term("bibcode", "target-positive"));
            var seed =
                    new ConstantScoreQuery(
                            new TermInSetQuery(
                                    "bibcode",
                                    new BytesRef("writer-a"),
                                    new BytesRef("target-positive")));

            searcher.search(seed, collector);
            var result = collector.getSubReaderResults(first, first + 1).getFirst();
            assertEquals(first, result.doc);
            assertEquals(0.9f, result.score, 0.00001f);

            var followUp =
                    new FutureTask<>(
                            () -> {
                                // Fail immediately on a leaked lock without leaving a blocked
                                // reader thread.
                                assertTrue(
                                        "the first result reader retained the collector lock",
                                        collector.lock.tryLock());
                                try {
                                    return collector
                                            .getSubReaderResults(second, second + 1)
                                            .getFirst();
                                } finally {
                                    collector.lock.unlock();
                                }
                            });
            Thread.ofVirtual().start(followUp);
            var next = followUp.get(5, TimeUnit.SECONDS);
            assertEquals(second, next.doc);
            assertEquals(1.125f, next.score, 0.00001f);
        }
    }

    public void testCitingQueryCopyCanShareCachedResultsButIsNotAnUnrelatedQuery()
            throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var cache = new SolrCacheWrapper.CitationsCache(cache(searcher));
            var collector = new SecondOrderCollectorCitingTheMostCited(cache, boost(searcher));
            var seed = new TermQuery(new Term("bibcode", "target-positive"));
            var query = new SecondOrderQuery(seed, collector);
            var copied = new SecondOrderQuery(seed, collector.copy());

            assertEquals(query, copied);
            assertEquals(query.hashCode(), copied.hashCode());
            assertFalse(collector.equals(seed));
        }
    }

    public void testMostCitedQueriesDoNotShareCachedResultsAcrossDifferentCitationGraphs()
            throws Exception {
        try (var request = req();
                var first = new CitationLRUCache<Object, Integer>();
                var second = new CitationLRUCache<Object, Integer>()) {
            var searcher = request.getSearcher();
            var seed = new TermQuery(new Term("bibcode", "target-positive"));
            int source = searcher.getFirstMatch(seed.getTerm());
            int writerA = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            int writerB = searcher.getFirstMatch(new Term("bibcode", "writer-b"));
            for (var graph : java.util.List.of(first, second)) {
                graph.init(
                        Map.of("identifierFields", "bibcode", "citationFields", "citation"),
                        null,
                        null);
                graph.initializeCitationCache(searcher.maxDoc());
            }
            first.insertCitation(source, writerA);
            second.insertCitation(source, writerB);

            var popularity = boost(searcher);
            int differentGraphKey = Integer.lowestOneBit(~popularity.hashCode());
            // Use independent, deterministic graph keys. Prefer a bit absent from
            // the shared popularity source so masking it would conflate the graphs.
            var firstQuery =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorCitingTheMostCited(
                                    keyedCitations(first, 0), popularity));
            var secondQuery =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorCitingTheMostCited(
                                    keyedCitations(
                                            second, differentGraphKey == 0 ? 1 : differentGraphKey),
                                    popularity));

            assertNotEquals(
                    "different citing documents cannot share a cached query key",
                    firstQuery,
                    secondQuery);
            assertScores(searcher, firstQuery, Map.of("writer-a", 1.75f));
            assertScores(searcher, secondQuery, Map.of("writer-b", 1.75f));
        }
    }

    private static SolrCacheWrapper.CitationsCache keyedCitations(
            CitationCache<Object, Integer> graph, int key) {
        return new SolrCacheWrapper.CitationsCache(graph) {
            @Override
            public int internalHashCode() {
                return key;
            }
        };
    }

    public void testCitesQueryDescriptionNamesTheChosenGraphAndReferenceField() throws Exception {
        try (var request = req()) {
            var references = new SolrCacheWrapper.ReferencesCache(cache(request.getSearcher()));
            var query =
                    new SecondOrderQuery(
                            new TermQuery(new Term("bibcode", "writer-a")),
                            new SecondOrderCollectorCites(references, new String[] {"reference"}));
            String description = query.toString();
            assertTrue(description, description.contains("citations-cache-from-references"));
            assertTrue(description, description.contains("field:[reference]"));
        }
    }

    public void testStoredRelationshipFieldIsPartOfTheSecondOrderQueryKey() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            var relationships = new SolrCacheWrapper.ReferencesCache(cache(searcher));
            var seed =
                    new ConstantScoreQuery(
                            new TermQuery(
                                    new Term("bibcode", "indexed-source-with-missing-reference")));
            var references =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorCites(
                                    relationships, new String[] {"reference"}));
            var citations =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorCites(
                                    relationships, new String[] {"citation"}));
            var referenceCopy = new SecondOrderQuery(seed, references.getcollector().copy());

            assertEquals(references, referenceCopy);
            assertEquals(references.hashCode(), referenceCopy.hashCode());
            assertNotEquals(
                    "different stored edges cannot share a query-cache key", references, citations);
            assertScores(searcher, references, Map.of("writer-a", 1f));
            assertScores(searcher, citations, Map.of("target-shared", 1f));
        }
    }

    public void testClosingAnIteratorWrapperReleasesItWithoutClosingTheReader() throws Exception {
        try (var request = req()) {
            var searcher = request.getSearcher();
            int doc = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            var wrapper = boost(searcher);
            assertEquals(0.8f, wrapper.getFloat(doc), 0.00001f);
            var oldValues = wrapper.cache.get();

            wrapper.close();

            assertNull(wrapper.cache.get());
            assertEquals(0.8f, wrapper.getFloat(doc), 0.00001f);
            Reference.reachabilityFence(oldValues);
        }
    }

    public void testReleasedValueSourcesKeepSeparateCacheFingerprints() {
        // Stable source keys make this independent of JVM object identity and GC timing.
        var citations = keyedValueSource("citations");
        var readership = keyedValueSource("readership");
        int citationKey = citations.hashCode();
        int readershipKey = readership.hashCode();

        citations.close();
        readership.close();

        assertNotEquals(
                "different value sources need distinguishable cache fingerprints",
                citationKey,
                readershipKey);
        assertEquals(citationKey, citations.hashCode());
        assertEquals(readershipKey, readership.hashCode());
    }

    private static LuceneCacheWrapper<String> keyedValueSource(String source) {
        return new LuceneCacheWrapper<>(new SoftReference<>(source)) {
            @Override
            public String internalToString() {
                return source;
            }
        };
    }

    public void testFiltersUsingDifferentCitationGraphsAreNotMergedAsDuplicateQueries()
            throws Exception {
        try (var request = req();
                var firstGraph = graphWithCacheKey(17);
                var secondGraph = graphWithCacheKey(31)) {
            var searcher = request.getSearcher();
            var seed = new TermQuery(new Term("bibcode", "target-shared"));
            int target = searcher.getFirstMatch(seed.getTerm());
            int firstWriter = searcher.getFirstMatch(new Term("bibcode", "writer-a"));
            int secondWriter = searcher.getFirstMatch(new Term("bibcode", "writer-b"));
            firstGraph.initializeCitationCache(searcher.maxDoc());
            firstGraph.insertCitation(target, firstWriter);
            secondGraph.initializeCitationCache(searcher.maxDoc());
            secondGraph.insertCitation(target, secondWriter);

            var first =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorCitesRAM(
                                    new SolrCacheWrapper.CitationsCache(firstGraph)));
            var second =
                    new SecondOrderQuery(
                            seed,
                            new SecondOrderCollectorCitesRAM(
                                    new SolrCacheWrapper.CitationsCache(secondGraph)));
            assertEquals(firstWriter, searcher.search(first, 1).scoreDocs[0].doc);
            assertEquals(secondWriter, searcher.search(second, 1).scoreDocs[0].doc);

            var intersection =
                    new BooleanQuery.Builder()
                            .add(first, BooleanClause.Occur.FILTER)
                            .add(second, BooleanClause.Occur.FILTER)
                            .build();
            assertEquals(0, searcher.count(intersection));
        }
    }

    private static CitationLRUCache<Object, Integer> graphWithCacheKey(int key) {
        return new CitationLRUCache<>() {
            @Override
            public int hashCode() {
                return key;
            }
        };
    }

    public void testClosingARelationshipWrapperDoesNotClearTheSearchersSharedGraph()
            throws Exception {
        try (var request = req()) {
            var relationships = cache(request.getSearcher());
            var wrapper = new SolrCacheWrapper.ReferencesCache(relationships);
            int writer = relationships.get("writer-a");
            int[] targets = wrapper.getLuceneDocIds(writer);
            assertTrue(targets.length > 0);

            wrapper.close();

            assertNull(wrapper.cache.get());
            assertArrayEquals(targets, relationships.getReferences(writer));
        }
    }

    public void testCitationProjectionRejectsAMissingConfiguredGraph() {
        var args = new NamedList<>();
        args.add("cache-name", "missing-citations-graph");
        args.add("resolution-field", "bibcode");
        var factory = new CitationsTransformerFactory();
        factory.init(args);

        try (var request = req()) {
            var error =
                    expectThrows(
                            SolrException.class, () -> factory.create("links", params(), request));
            assertEquals(500, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("missing-citations-graph"));
        }
    }

    private static void assertScores(
            SolrIndexSearcher searcher, Query query, Map<String, Float> expected)
            throws IOException {
        Map<String, Float> actual = new HashMap<>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            actual.put(searcher.storedFields().document(hit.doc).get("bibcode"), hit.score);
        }
        assertEquals(expected.keySet(), actual.keySet());
        expected.forEach((id, score) -> assertEquals(id, score, actual.get(id), 0.00001f));
    }

    @SuppressWarnings("unchecked")
    private static CitationCache<Object, Integer> cache(SolrIndexSearcher searcher) {
        return (CitationCache<Object, Integer>)
                searcher.getCache("citations-cache-from-references");
    }

    private static LuceneCacheWrapper<NumericDocValues> boost(SolrIndexSearcher searcher)
            throws IOException {
        return LuceneCacheWrapper.getFloatCache(
                "boost_1", UninvertingReader.Type.FLOAT_POINT, searcher.getSlowAtomicReader());
    }
}
