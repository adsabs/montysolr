package org.apache.solr.search;

import org.apache.lucene.store.InputStreamDataInput;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.IOException;
import java.nio.file.Files;

public class TestCitationSnapshotBoundaries extends LuceneTestCase {
    public void testSnapshotRestoresAliasesAndEdgesAtTheHighestDocId() throws Exception {
        var directory = createTempDir();
        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var source = new CitationLRUCache<String, Integer>();
        source.initializeCitationCache(4);
        source.put("first", 0);
        source.put("last", 3);
        source.put("alternate-last", 3);
        source.insertReference(3, 0);
        source.insertReference(3, 0);
        source.insertCitation(0, 3);
        source.insertCitation(0, 3);

        snapshots.persist(source, 4_000_000_019L);
        assertEquals(directory.toString(), snapshots.getTargetDir());
        assertEquals(
                4_000_000_019L, CitationCacheReaderWriter.getCacheGeneration(directory.toFile()));
        var metadata = snapshots.loadMetadata();
        assertEquals(4_000_000_019L, metadata.generation);
        assertEquals(3, metadata.maxDocs);

        var restored = new CitationLRUCache<String, Integer>();
        snapshots.load(restored);
        assertEquals(Integer.valueOf(0), restored.get("first"));
        assertEquals(Integer.valueOf(3), restored.get("last"));
        assertEquals(Integer.valueOf(3), restored.get("alternate-last"));
        assertArrayEquals(new int[] {0, 0}, restored.getReferences("last"));
        assertArrayEquals(new int[] {3, 3}, restored.getCitations("first"));
        assertNull(restored.getReferences(1));
        assertNull(restored.getCitations(2));
    }

    public void testRestoredSnapshotTracksLiveLookupsWithoutASeparateCacheInitialization()
            throws Exception {
        var snapshots = new CitationCacheReaderWriter(createTempDir().toFile());
        try (var source = new CitationLRUCache<String, Integer>();
                var restored = new CitationLRUCache<String, Integer>()) {
            source.initializeCitationCache(1);
            source.put("paper", 0);
            snapshots.persist(source, 7L);
            snapshots.load(restored);
            restored.setState(SolrCache.State.LIVE);

            assertEquals(Integer.valueOf(0), restored.get("paper"));
            assertNull(restored.get("unknown"));
            var statistics = restored.getStatistics();
            assertEquals(2L, ((Number) statistics.get("cumulative_lookups")).longValue());
            assertEquals(1L, ((Number) statistics.get("cumulative_hits")).longValue());
        }
    }

    public void testReplacingSnapshotRemovesStaleAliasesAndEdges() throws Exception {
        var directory = createTempDir();
        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var old = new CitationLRUCache<String, Integer>();
        old.initializeCitationCache(3);
        old.put("old", 2);
        old.insertReference(2, 0);
        old.insertCitation(0, 2);
        snapshots.persist(old, 18);

        var replacement = new CitationLRUCache<String, Integer>();
        replacement.initializeCitationCache(1);
        replacement.put("new", 0);
        snapshots.persist(replacement, 19);

        var restored = new CitationLRUCache<String, Integer>();
        snapshots.load(restored);
        assertEquals(19, CitationCacheReaderWriter.getCacheGeneration(directory.toFile()));
        assertEquals(0, restored.getHighestDocid());
        assertEquals(Integer.valueOf(0), restored.get("new"));
        assertNull(restored.get("old"));
        assertNull(restored.getCitations(0));
        assertNull(restored.getReferences(0));
    }

    public void testReplacingSnapshotDoesNotRewriteAFilesystemLinkedBackup() throws Exception {
        var currentPath = createTempDir();
        var backupPath = createTempDir();
        var current = new CitationCacheReaderWriter(currentPath.toFile());
        var old = new CitationLRUCache<String, Integer>();
        old.initializeCitationCache(2);
        old.put("old", 0);
        old.put("old-target", 1);
        old.insertReference(0, 1);
        current.persist(old, 41);

        try (var parts = Files.newDirectoryStream(currentPath, "citation_cache.*")) {
            for (var part : parts) {
                Files.createLink(backupPath.resolve(part.getFileName()), part);
            }
        } catch (UnsupportedOperationException error) {
            assumeNoException("filesystem must support hard-linked backups", error);
        }

        var replacement = new CitationLRUCache<String, Integer>();
        replacement.initializeCitationCache(2);
        replacement.put("new", 1);
        replacement.insertReference(1, 0);
        current.persist(replacement, 42);

        assertEquals(42, CitationCacheReaderWriter.getCacheGeneration(currentPath.toFile()));
        assertEquals(41, CitationCacheReaderWriter.getCacheGeneration(backupPath.toFile()));

        var restored = new CitationLRUCache<String, Integer>();
        new CitationCacheReaderWriter(backupPath.toFile()).load(restored);
        assertArrayEquals(new int[] {1}, restored.getReferences("old"));
        assertNull(restored.get("new"));
    }

    public void testMetadataFallsBackToLegacyRelationshipRowsWithoutAGeneration() throws Exception {
        var directory = createTempDir();
        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var missing = expectThrows(IOException.class, snapshots::loadMetadata);
        assertTrue(
                missing.getMessage(),
                missing.getMessage().contains("Cannot find .gen or .cit or .ref"));
        assertEquals(-2, CitationCacheReaderWriter.getCacheGeneration(directory.toFile()));

        Files.writeString(directory.resolve("citation_cache.cit"), "3,4\n\n2\n");
        var citationsOnly = snapshots.loadMetadata();
        assertEquals(-1, citationsOnly.generation);
        assertEquals(3, citationsOnly.maxDocs);

        Files.writeString(directory.resolve("citation_cache.refs"), "2\n1,3\n");
        var refsPreferred = snapshots.loadMetadata();
        assertEquals(-1, refsPreferred.generation);
        assertEquals(2, refsPreferred.maxDocs);
    }

    public void testLoadingReportsWhichRequiredPartOfASnapshotIsMissing() throws Exception {
        var directory = createTempDir();
        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var source = new CitationLRUCache<String, Integer>();
        source.initializeCitationCache(1);
        source.put("doc", 0);
        snapshots.persist(source, 7);
        Files.delete(directory.resolve("citation_cache.dict"));

        var error =
                expectThrows(
                        IOException.class,
                        () -> snapshots.load(new CitationLRUCache<String, Integer>()));
        assertEquals(
                directory.resolve("citation_cache.dict") + " does not exist", error.getMessage());
    }

    public void testSnapshotGenerationFileIncludesRowCountForSparseGraphs() throws Exception {
        var directory = createTempDir();
        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var cache = new CitationLRUCache<String, Integer>();
        cache.initializeCitationCache(4);
        cache.put("last", 3);
        cache.insertReference(3, 0);
        snapshots.persist(cache, 41);

        try (var input =
                new InputStreamDataInput(
                        Files.newInputStream(directory.resolve("citation_cache.gen")))) {
            assertEquals(41L, input.readLong());
            assertEquals(3, input.readInt());
            assertEquals(4, input.readInt());
        }
    }
}
