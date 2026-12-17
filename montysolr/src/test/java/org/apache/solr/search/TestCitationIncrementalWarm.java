package org.apache.solr.search;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.SolrCacheWrapper;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.common.SolrException;
import org.apache.solr.util.LogListener;
import org.junit.BeforeClass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Supplier;

public class TestCitationIncrementalWarm extends MontySolrAbstractTestCase {
    @BeforeClass
    public static void initCoreWithIdentifiers() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/solrconfig-citation-incremental.xml",
                "solr/collection1/conf/schema-citation-cache-docvalues.xml");
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        assertU(
                """
                <add>
                  <doc>
                    <field name="id">one</field>
                    <field name="identifier">alpha</field>
                    <field name="numericIdentifier">101</field>
                    <field name="numericIdentifier">102</field>
                    <field name="lateIdentifier">late-alpha</field>
                    <field name="reference">beta</field>
                  </doc>
                  <doc>
                    <field name="id">two</field>
                    <field name="identifier">beta</field>
                    <field name="numericIdentifier">202</field>
                    <field name="lateIdentifier">late-beta</field>
                    <field name="citation">alpha</field>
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

    public void testIncrementalWarmKeepsMostRecentAliasesAndRebuildsIndexIdentifiers()
            throws Exception {
        for (var variant : Variant.values()) {
            try (var request = req("test");
                    var old = variant.create();
                    var next = variant.create()) {
                var regenerator = variant.regenerator;
                var searcher = request.getSearcher();
                int first = docId(searcher, "one");
                int second = docId(searcher, "two");
                Object persistence = old.init(config(2), null, regenerator);
                next.init(config(2), persistence, regenerator);
                old.put("promoted", first);
                old.put("least-recent", second);
                old.put("latest-insert", second);
                assertEquals(Integer.valueOf(first), old.get("promoted"));

                next.warm(searcher, old);

                assertTrue(next.isWarmingOrWarmed());
                assertEquals(Integer.valueOf(first), next.get("alpha"));
                assertEquals(Integer.valueOf(second), next.get("beta"));
                assertEquals(Integer.valueOf(second), next.get("latest-insert"));
                assertEquals(Integer.valueOf(first), next.get("promoted"));
                assertNull(next.get("least-recent"));
            }
        }
    }

    public void testIncrementalWarmResolvesSortedIdentifierField() throws Exception {
        try (var request = req("test");
                var old = new CitationLRUCache<String, Integer>();
                var next = new CitationLRUCache<String, Integer>()) {
            var searcher = request.getSearcher();
            int first = docId(searcher, "one");
            int second = docId(searcher, "two");
            var regenerator = new CitationLRUCache.SimpleRegenerator();
            Object persistence =
                    old.init(config(2, "lateIdentifier:sorted", true), null, regenerator);
            next.init(config(2, "lateIdentifier:sorted", true), persistence, regenerator);

            next.warm(searcher, old);

            assertEquals(Integer.valueOf(first), next.get("late-alpha"));
            assertEquals(Integer.valueOf(second), next.get("late-beta"));
            assertEquals(
                    "CitationLRUCache(idfields:[lateIdentifier:sorted], valfields:[reference])",
                    next.identifierString());
            assertFalse(next.treatsIdentifiersAsText());
        }
    }

    public void testRebuildUsesTextIdentifiersAndBuildsRelationships() throws Exception {
        try (var request = req("test");
                var cache = new CitationLRUCache<String, Integer>()) {
            var searcher = request.getSearcher();
            int first = docId(searcher, "one");
            int second = docId(searcher, "two");

            cache.init(
                    config(2, "identifier,numericIdentifier,lateIdentifier:sorted", false),
                    null,
                    null);
            cache.warm(searcher, null);

            assertTrue(cache.treatsIdentifiersAsText());
            assertEquals(Integer.valueOf(first), cache.get("alpha"));
            assertEquals(Integer.valueOf(first), cache.get("101"));
            assertEquals(Integer.valueOf(first), cache.get("102"));
            assertEquals(Integer.valueOf(first), cache.get("late-alpha"));
            assertEquals(Integer.valueOf(second), cache.get("beta"));
            assertEquals(Integer.valueOf(second), cache.get("202"));
            assertEquals(Integer.valueOf(second), cache.get("late-beta"));

            assertArrayEquals(new int[] {second}, cache.getReferences("alpha"));
            assertArrayEquals(new int[] {first}, cache.getCitations("beta"));
            assertEquals(
                    "CitationLRUCache(idfields:[identifier, numericIdentifier, lateIdentifier:sorted], valfields:[reference])",
                    cache.identifierString());
            assertEquals(CitationLRUCache.class.getName(), cache.getName());
            assertTrue(cache.getDescription().contains("maxSize=1024"));
            assertEquals(cache.size(), cache.getStatistics().get("size"));
        }
    }

    public void testUpdatedRelationshipGraphSurvivesDiskSnapshotRestore() throws Exception {
        assertU(
                adoc(
                        "id",
                        "three",
                        "identifier",
                        "gamma",
                        "reference",
                        "beta",
                        "citation",
                        "alpha"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test");
                var written = new CitationLRUCache<String, Integer>();
                var restored = new CitationLRUCache<String, Integer>()) {
            var searcher = request.getSearcher();
            Files.createDirectories(Path.of(searcher.getCore().getResourceLoader().getConfigDir()));
            int first = docId(searcher, "one");
            int second = docId(searcher, "two");
            int third = docId(searcher, "three");

            written.init(
                    cacheStorageConfig("identifier,numericIdentifier", true, false), null, null);
            written.warm(searcher, null);

            restored.init(cacheStorageConfig("id", false, true), null, null);
            restored.warm(searcher, null);

            assertEquals(Integer.valueOf(first), restored.get("alpha"));
            assertEquals(Integer.valueOf(third), restored.get("gamma"));
            assertNull(restored.get("three"));
            assertArrayEquals(new int[] {second}, restored.getReferences(third));
            assertArrayEquals(new int[] {first}, restored.getCitations(third));
        }
    }

    public void testRebuildAfterDeletionOnlyMapsLiveIndexIdentifiers() throws Exception {
        assertU(delI("two"));
        assertU(commit("waitSearcher", "true"));

        for (var variant : Variant.values()) {
            try (var request = req("test");
                    var cache = variant.create()) {
                var searcher = request.getSearcher();
                assertNotNull(searcher.getSlowAtomicReader().getLiveDocs());
                int first = docId(searcher, "one");

                cache.init(config(2, "identifier,numericIdentifier", false), null, null);
                cache.warm(searcher, null);

                assertEquals(Integer.valueOf(first), cache.get("alpha"));
                assertEquals(Integer.valueOf(first), cache.get("101"));
                assertEquals(Integer.valueOf(first), cache.get("102"));
                assertNull(cache.get("beta"));
                assertNull(cache.get("202"));
                assertEquals(3, cache.size());
            }
        }
    }

    public void testRegeneratorCanStopBeforeTransferringAnotherAlias() throws Exception {
        for (var variant : Variant.values()) {
            try (var request = req("test");
                    var old = variant.create();
                    var next = variant.create()) {
                var searcher = request.getSearcher();
                int first = docId(searcher, "one");
                int second = docId(searcher, "two");
                Object persistence = old.init(config(2), null, null);
                next.init(config(2), persistence, aliasRegenerator(false, null));
                old.put("excluded-oldest", second);
                old.put("first-of-selected", first);
                old.put("last-of-selected", second);

                next.warm(searcher, old);

                assertEquals(Integer.valueOf(first), next.get("first-of-selected"));
                assertNull(next.get("last-of-selected"));
                assertNull(next.get("excluded-oldest"));
            }
        }
    }

    public void testAliasAddedDuringRegenerationWaitsForTheNextWarm() throws Exception {
        for (var variant : Variant.values()) {
            try (var request = req("test");
                    var old = variant.create();
                    var next = variant.create()) {
                var searcher = request.getSearcher();
                int first = docId(searcher, "one");
                int second = docId(searcher, "two");
                Object persistence = old.init(config(3), null, null);
                next.init(
                        config(3),
                        persistence,
                        new CacheRegenerator() {
                            @Override
                            public <K, V> boolean regenerateItem(
                                    SolrIndexSearcher newSearcher,
                                    SolrCache<K, V> target,
                                    SolrCache<K, V> previous,
                                    K key,
                                    V value) {
                                if ("first-alias".equals(key)) {
                                    old.put("added-during-warm", second);
                                }
                                target.put(key, value);
                                return true;
                            }
                        });
                old.put("first-alias", first);
                old.put("second-alias", second);

                next.warm(searcher, old);

                assertEquals(Integer.valueOf(first), next.get("first-alias"));
                assertEquals(Integer.valueOf(second), next.get("second-alias"));
                assertNull(next.get("added-during-warm"));
                assertEquals(Integer.valueOf(second), old.get("added-during-warm"));
            }
        }
    }

    public void testAFailingRegenerationDoesNotSuppressTheNextAlias() throws Exception {
        for (var variant : Variant.values()) {
            try (var request = req("test");
                    var old = variant.create();
                    var next = variant.create()) {
                var searcher = request.getSearcher();
                int first = docId(searcher, "one");
                Object persistence = old.init(config(2), null, null);
                next.init(config(2), persistence, aliasRegenerator(true, "failed"));
                old.put("failed", first);
                old.put("retained", first);

                try (var diagnostics =
                        LogListener.error(next.getClass())
                                .substring("Error during auto-warming of key:failed")) {
                    next.warm(searcher, old);

                    assertNull(next.get("failed"));
                    assertEquals(Integer.valueOf(first), next.get("retained"));
                    assertNotNull(
                            "cache warming must diagnose the failed alias",
                            diagnostics.pollMessage());
                }
            }
        }
    }

    public void testIncrementalWarmWithoutARegeneratorDoesNotBuildOrCopyEntries() throws Exception {
        for (var variant : Variant.values()) {
            try (var request = req("test");
                    var old = variant.create();
                    var next = variant.create()) {
                var searcher = request.getSearcher();
                Object persistence = old.init(config(2), null, null);
                next.init(config(2), persistence, null);
                old.put("alias", docId(searcher, "one"));

                next.warm(searcher, old);

                assertNull(next.get("alias"));
                assertNull(next.get("alpha"));
            }
        }
    }

    public void testDisabledAutowarmDoesNotBuildOrCopyEntries() throws Exception {
        for (var variant : Variant.values()) {
            try (var request = req("test");
                    var old = variant.create();
                    var next = variant.create()) {
                var regenerator = variant.regenerator;
                var searcher = request.getSearcher();
                Object persistence = old.init(config(2), null, regenerator);
                next.init(config(0), persistence, regenerator);
                old.put("alias", docId(searcher, "one"));

                next.warm(searcher, old);

                assertFalse(next.isWarmingOrWarmed());
                assertNull(next.get("alias"));
                assertNull(next.get("alpha"));
            }
        }
    }

    public void testIncrementalWarmWithADeletionCanRegenerateALiveAlias() throws Exception {
        assertU(delI("two"));
        assertU(commit("waitSearcher", "true"));
        for (var variant : Variant.values()) {
            try (var request = req("test");
                    var old = variant.create();
                    var next = variant.create()) {
                var regenerator = variant.regenerator;
                var searcher = request.getSearcher();
                assertNotNull(
                        "fixture must retain the deletion in its segment",
                        searcher.getSlowAtomicReader().getLiveDocs());
                Integer first = docId(searcher, "one");
                Object persistence = old.init(config(2), null, regenerator);
                next.init(config(2), persistence, regenerator);
                old.put("live-alias", first);

                next.warm(searcher, old);

                assertNull(next.get("beta"));
                assertEquals(first, next.get("live-alias"));
            }
        }
    }

    public void testIncrementalWarmKeepsRecentAliasWhenAnOldSegmentWasDropped() throws Exception {
        // Put the stale ID past the end of the current live-docs bitset's
        // backing word, not just past the end of its valid bit range.
        var batch = new StringBuilder("<add>");
        for (int i = 0; i < 70; i++) {
            batch.append(doc("id", "tail-" + i).xml);
        }
        assertU(batch.append("</add>").toString());
        assertU(commit("waitSearcher", "true"));

        try (var oldRequest = req("test")) {
            var oldSearcher = oldRequest.getSearcher();
            Integer survivingDoc = docId(oldSearcher, "one");
            Integer droppedDoc = docId(oldSearcher, "tail-69");
            assertU(delI("two"));
            assertU(delQ("id:tail-*"));
            assertU(commit("waitSearcher", "true"));

            try (var currentRequest = req("test")) {
                var searcher = currentRequest.getSearcher();
                var liveDocs = searcher.getSlowAtomicReader().getLiveDocs();
                assertNotNull("the surviving segment must still have a deletion", liveDocs);
                assertTrue(
                        "the stale ID must be outside the live-docs backing word",
                        droppedDoc >= liveDocs.length() + Long.SIZE);
                assertEquals(survivingDoc.intValue(), docId(searcher, "one"));

                for (var variant : Variant.values()) {
                    try (var old = variant.create();
                            var next = variant.create()) {
                        var options = config(1);
                        var persistence = old.init(options, null, variant.regenerator);
                        next.init(options, persistence, variant.regenerator);
                        old.put("old-segment-alias", droppedDoc);
                        old.put("current-alias", survivingDoc);

                        next.warm(searcher, old);

                        assertNull(next.get("old-segment-alias"));
                        assertEquals(survivingDoc, next.get("current-alias"));
                    }
                }
            }
        }
    }

    public void testWarmDoesNotPublishAnAliasFromTheFirstOrdinalOutsideTheNewReader()
            throws Exception {
        // Two existing documents plus 62 retained documents end exactly on a live-docs word.
        var batch = new StringBuilder("<add>");
        for (int i = 0; i < Long.SIZE - 2; i++) {
            batch.append(doc("id", "retained-" + i).xml);
        }
        assertU(batch.append("</add>").toString());
        assertU(commit("waitSearcher", "true"));
        assertU(adoc("id", "retired-tail"));
        assertU(commit("waitSearcher", "true"));

        try (var previous = req("test")) {
            int retiredOrdinal = docId(previous.getSearcher(), "retired-tail");
            assertU(delI("retired-tail"));
            assertU(delI("two"));
            assertU(commit("waitSearcher", "true"));

            try (var current = req("test")) {
                var searcher = current.getSearcher();
                var liveDocs = searcher.getSlowAtomicReader().getLiveDocs();
                assertNotNull("the retained segment still has a deletion", liveDocs);
                assertEquals(Long.SIZE, liveDocs.length());
                assertEquals(liveDocs.length(), retiredOrdinal);

                for (var variant : Variant.values()) {
                    try (var old = variant.create();
                            var next = variant.create()) {
                        var options = config(2);
                        var persistence = old.init(options, null, variant.regenerator);
                        next.init(options, persistence, variant.regenerator);
                        old.put("retained-alias", docId(searcher, "one"));
                        old.put("retired-alias", retiredOrdinal);

                        try {
                            next.warm(searcher, old);
                        } catch (IndexOutOfBoundsException | AssertionError invalidOldOrdinal) {
                            // Rejecting the previous generation is safe too, provided nothing is
                            // published.
                            assertNull(next.get("retained-alias"));
                        }
                        assertNull(
                                variant + " published an alias outside its reader",
                                next.get("retired-alias"));
                    }
                }
            }
        }
    }

    public void testAnUnsupportedIdentifierCannotSilentlyPublishAPartialGeneration()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "mixed-identifier-schema",
                        "identifier",
                        "stored-alias",
                        "indexOnlyIdentifier",
                        "nonstored-alias"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test")) {
            var searcher = request.getSearcher();
            int document = docId(searcher, "mixed-identifier-schema");
            assertEquals(
                    1,
                    searcher.count(
                            new TermQuery(new Term("indexOnlyIdentifier", "nonstored-alias"))));
            var options = config(2, "identifier,indexOnlyIdentifier", false);

            for (var variant : Variant.values()) {
                try (var cache = variant.create()) {
                    cache.init(options, null, variant.regenerator);
                    try {
                        cache.warm(searcher, null);
                    } catch (NullPointerException invalidDocValuesFormat) {
                        // This schema is rejected before the cache publishes either alias.
                    } catch (SolrException unsupportedIdentifier) {
                        assertEquals(403, unsupportedIdentifier.code());
                    }

                    Integer stored = cache.get("stored-alias");
                    Integer nonstored = cache.get("nonstored-alias");
                    assertEquals(
                            variant + " published only part of the configured identity",
                            stored,
                            nonstored);
                    if (stored != null) {
                        assertEquals(Integer.valueOf(document), stored);
                    }
                }
            }
        }
    }

    public void testLegacyWarmDoesNotPublishPartialReferencesForAnUnsupportedSource()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "mixed-reference-schema",
                        "identifier",
                        "mixed-reference",
                        "reference",
                        "alpha",
                        "indexOnlyIdentifier",
                        "beta"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test");
                var allowed = Variant.CITATION.create();
                var cache = Variant.CITATION.create()) {
            var searcher = request.getSearcher();
            allowed.init(
                    Map.of(
                            "identifierFields",
                            "identifier",
                            "autowarmCount",
                            "2",
                            "referenceFields",
                            "reference"),
                    null,
                    Variant.CITATION.regenerator);
            allowed.warm(searcher, null);
            int alpha = docId(searcher, "one");
            int beta = docId(searcher, "two");
            assertArrayEquals(new int[] {alpha}, allowed.getReferences("mixed-reference"));

            var options =
                    Map.of(
                            "identifierFields",
                            "identifier",
                            "incremental",
                            "false",
                            "autowarmCount",
                            "2",
                            "referenceFields",
                            "reference,indexOnlyIdentifier");
            cache.init(options, null, Variant.CITATION.regenerator);
            try {
                cache.warm(searcher, null);
            } catch (NullPointerException invalidDocValuesFormat) {
                // Rejected before either reference source is traversed.
            } catch (SolrException unsupportedReference) {
                assertEquals(403, unsupportedReference.code());
            }

            int[] references = cache.getReferences("mixed-reference");
            if (references != null && references.length > 0) {
                assertArrayEquals(
                        new int[] {Math.min(alpha, beta), Math.max(alpha, beta)},
                        Arrays.stream(references).sorted().toArray());
            }
        }
    }

    public void
            testLegacyIncrementalWarmCannotSilentlyReuseAliasesForAnUnsupportedIdentifierSource()
                    throws Exception {
        assertU(adoc("id", "new-alias-source", "indexOnlyIdentifier", "new-identifier"));
        assertU(delI("two"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("test");
                var old = Variant.CITATION.create();
                var next = Variant.CITATION.create()) {
            var searcher = request.getSearcher();
            assertNotNull(searcher.getSlowAtomicReader().getLiveDocs());
            var persistence = old.init(config(2), null, Variant.CITATION.regenerator);
            old.put("previous-alias", docId(searcher, "one"));
            next.init(
                    config(2, "indexOnlyIdentifier", true),
                    persistence,
                    Variant.CITATION.regenerator);

            try {
                next.warm(searcher, old);
            } catch (NullPointerException invalidDocValuesFormat) {
                // The generation may reject the unsupported schema without preserving old aliases.
            } catch (SolrException unsupportedIdentifier) {
                assertEquals(403, unsupportedIdentifier.code());
            }

            if (next.get("previous-alias") != null) {
                assertEquals(
                        Integer.valueOf(docId(searcher, "new-alias-source")),
                        next.get("new-identifier"));
            }
        }
    }

    public void testDocValuesIncrementalWarmRetainsLiveMappingsAfterDeletion() throws Exception {
        try (var oldRequest = req("test");
                var old = new CitationLRUCacheDocValues<String, Integer>();
                var next = new CitationLRUCacheDocValues<String, Integer>()) {
            var oldSearcher = oldRequest.getSearcher();
            var fields = "identifier,numericIdentifier";
            Object persistence = old.init(config(20, fields, false), null, null);
            old.warm(oldSearcher, null);

            int liveDoc = docId(oldSearcher, "one");
            int deletedDoc = docId(oldSearcher, "two");
            assertEquals(Integer.valueOf(liveDoc), old.get("alpha"));
            assertEquals(Integer.valueOf(liveDoc), old.get("101"));
            assertEquals(Integer.valueOf(liveDoc), old.get("102"));
            assertEquals(Integer.valueOf(deletedDoc), old.get("beta"));

            next.init(
                    config(20, fields, true),
                    persistence,
                    new CitationLRUCacheDocValues.SimpleRegenerator());

            assertU(delI("two"));
            assertU(commit("waitSearcher", "true"));

            try (var currentRequest = req("test")) {
                var currentSearcher = currentRequest.getSearcher();
                assertNotSame(oldSearcher, currentSearcher);
                var liveDocs = currentSearcher.getSlowAtomicReader().getLiveDocs();
                assertNotNull(liveDocs);
                assertFalse(liveDocs.get(deletedDoc));

                next.warm(currentSearcher, old);

                assertTrue(next.treatsIdentifiersAsText());
                assertEquals(Integer.valueOf(liveDoc), next.get("alpha"));
                assertEquals(Integer.valueOf(liveDoc), next.get("101"));
                assertEquals(Integer.valueOf(liveDoc), next.get("102"));
            }
        }
    }

    public void testIncrementalWarmLookupsHandleAnUnknownCitationTargetAfterReopen()
            throws Exception {
        for (var variant : Variant.values()) {
            try (var oldRequest = req("test");
                    var old = variant.create();
                    var next = variant.create()) {
                var oldSearcher = oldRequest.getSearcher();
                Integer targetDoc = docId(oldSearcher, "two");
                Object persistence = old.init(config(2), null, variant.regenerator);
                next.init(config(2), persistence, variant.regenerator);
                old.put("known-target", targetDoc);

                assertU(adoc("id", "three", "identifier", "gamma"));
                assertU(commit("waitSearcher", "true"));

                try (var nextRequest = req("test")) {
                    var nextSearcher = nextRequest.getSearcher();
                    assertNotSame(oldSearcher, nextSearcher);

                    next.warm(nextSearcher, old);

                    @SuppressWarnings({"rawtypes", "unchecked"})
                    var citations = new SolrCacheWrapper.CitationsCache((CitationCache) next);
                    try {
                        assertEquals(
                                targetDoc.intValue(), citations.getLuceneDocId(-1, "known-target"));
                        assertEquals(
                                docId(nextSearcher, "three"),
                                citations.getLuceneDocId(-1, "gamma"));
                        assertEquals(-1, citations.getLuceneDocId(-1, "missing-target"));
                    } finally {
                        citations.close();
                    }
                }
            }
        }
    }

    private static CacheRegenerator aliasRegenerator(boolean continueWarming, String failedAlias) {
        return new CacheRegenerator() {
            @Override
            public <K, V> boolean regenerateItem(
                    SolrIndexSearcher searcher,
                    SolrCache<K, V> next,
                    SolrCache<K, V> old,
                    K key,
                    V value)
                    throws IOException {
                if (key.equals(failedAlias)) {
                    throw new IOException("test alias cannot be regenerated");
                }
                next.put(key, value);
                return continueWarming;
            }
        };
    }

    private static Map<String, String> cacheStorageConfig(
            String identifierFields, boolean dump, boolean load) {
        return Map.of(
                "identifierFields",
                identifierFields,
                "referenceFields",
                "reference",
                "citationFields",
                "citation",
                "incremental",
                "false",
                "autowarmCount",
                "100",
                "dumpCache",
                Boolean.toString(dump),
                "loadDumpedCache",
                Boolean.toString(load));
    }

    private static Map<String, String> config(int warmCount) {
        return config(warmCount, "identifier", true);
    }

    private static Map<String, String> config(
            int warmCount, String identifierFields, boolean incremental) {
        return Map.of(
                "identifierFields",
                identifierFields,
                "referenceFields",
                "reference",
                "citationFields",
                "citation",
                "incremental",
                Boolean.toString(incremental),
                "autowarmCount",
                Integer.toString(warmCount));
    }

    private static int docId(SolrIndexSearcher searcher, String id) throws IOException {
        var hits = searcher.search(new TermQuery(new Term("id", id)), 1);
        assertEquals(1, hits.scoreDocs.length);
        return hits.scoreDocs[0].doc;
    }

    private enum Variant {
        CITATION(CitationLRUCache::new, new CitationLRUCache.SimpleRegenerator()),
        DOC_VALUES(
                CitationLRUCacheDocValues::new, new CitationLRUCacheDocValues.SimpleRegenerator());

        private final Supplier<CitationCache<String, Integer>> constructor;
        private final CacheRegenerator regenerator;

        Variant(
                Supplier<CitationCache<String, Integer>> constructor,
                CacheRegenerator regenerator) {
            this.constructor = constructor;
            this.regenerator = regenerator;
        }

        CitationCache<String, Integer> create() {
            return constructor.get();
        }
    }
}
