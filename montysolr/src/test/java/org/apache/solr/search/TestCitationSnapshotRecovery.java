package org.apache.solr.search;

import org.apache.lucene.store.OutputStreamDataOutput;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

public class TestCitationSnapshotRecovery extends LuceneTestCase {
    public void testLoadingReportsMissingRelationshipFiles() throws Exception {
        for (String file : new String[] {"citation_cache.cit", "citation_cache.refs"}) {
            var directory = createTempDir();
            var snapshots = new CitationCacheReaderWriter(directory.toFile());
            var source = new CitationLRUCache<String, Integer>();
            source.initializeCitationCache(1);
            source.put("doc", 0);
            snapshots.persist(source, 8);
            Files.delete(directory.resolve(file));

            var error =
                    expectThrows(
                            IOException.class,
                            () -> snapshots.load(new CitationLRUCache<String, Integer>()));
            assertTrue(error.getMessage(), error.getMessage().contains(file));
        }
    }

    public void testPersistReportsANonWritableGenerationPath() throws Exception {
        var directory = createTempDir();
        var blocked = Files.createDirectory(directory.resolve("citation_cache.gen"));
        var retained = Files.writeString(blocked.resolve("keep"), "existing content");
        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var source = new CitationLRUCache<String, Integer>();
        source.initializeCitationCache(1);

        var error = expectThrows(IOException.class, () -> snapshots.persist(source, 9));
        assertTrue(error.getMessage(), error.getMessage().contains("citation_cache.gen"));
        assertEquals("existing content", Files.readString(retained));
    }

    public void testGenerationReadersReportAnUnreadableGenerationPath() throws Exception {
        var directory = createTempDir();
        Files.createDirectory(directory.resolve("citation_cache.gen"));

        assertEquals(-2, CitationCacheReaderWriter.getCacheGeneration(directory.toFile()));
        expectThrows(
                IOException.class,
                () -> new CitationCacheReaderWriter(directory.toFile()).loadMetadata());
    }

    public void testMetadataClaimingAnUnpersistedGraphRowReturnsAnEmptyTrailingRow()
            throws Exception {
        var directory = createTempDir();
        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var source = new CitationLRUCache<String, Integer>();
        source.initializeCitationCache(2);
        source.put("first", 0);
        source.put("last", 1);
        source.insertReference(0, 1);
        source.insertCitation(1, 0);
        snapshots.persist(source, 31);

        appendEmptyDictionaryRow(directory.resolve("citation_cache.dict"));
        writeMetadata(directory, 31, 2, 2);

        var restored = new CitationLRUCache<String, Integer>();
        snapshots.load(restored);
        assertArrayEquals(new int[] {1}, restored.getReferences("first"));
        assertArrayEquals(new int[] {0}, restored.getCitations("last"));
        assertNull(restored.getReferences(2));
        assertNull(restored.getCitations(2));
        var rows = restored.getCitationGraph();
        rows.next();
        rows.next();
        assertTrue(rows.hasNext());
        int[][] trailing = rows.next();
        assertArrayEquals(new int[0], trailing[0]);
        assertArrayEquals(new int[0], trailing[1]);
        assertFalse(rows.hasNext());
    }

    public void testLoadingIgnoresRelationshipRowsBeyondMetadataDocumentRange() throws Exception {
        var directory = createTempDir();
        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var source = new CitationLRUCache<String, Integer>();
        source.initializeCitationCache(2);
        source.put("first", 0);
        source.put("last", 1);
        source.insertReference(0, 1);
        source.insertCitation(1, 0);
        snapshots.persist(source, 32);

        appendGraphRow(directory.resolve("citation_cache.refs"), 0);
        appendGraphRow(directory.resolve("citation_cache.cit"), 1);

        var restored = new CitationLRUCache<String, Integer>();
        snapshots.load(restored);
        assertArrayEquals(new int[] {1}, restored.getReferences("first"));
        assertArrayEquals(new int[] {0}, restored.getCitations("last"));
        assertNull(restored.getReferences(2));
        assertNull(restored.getCitations(2));
        var rows = restored.getCitationGraph();
        assertTrue(rows.hasNext());
        rows.next();
        assertTrue(rows.hasNext());
        rows.next();
        assertFalse(rows.hasNext());
    }

    public void testCompletedSnapshotOperationsReleaseTheirFiles() throws Exception {
        Path descriptors = Path.of("/proc/self/fd");
        assumeTrue("requires readable process file descriptors", Files.isReadable(descriptors));
        Path directory = Path.of(createTempDir().toRealPath().toString());
        Path probe = Files.createFile(directory.resolve("descriptor-probe"));
        try (var stream = Files.newInputStream(probe)) {
            assertEquals(-1, stream.read());
            assertEquals(Set.of(probe), openFiles(descriptors, directory));
        }

        var snapshots = new CitationCacheReaderWriter(directory.toFile());
        var source = new CitationLRUCache<String, Integer>();
        source.initializeCitationCache(2);
        source.put("first", 0);
        source.put("last", 1);
        source.insertReference(0, 1);
        source.insertCitation(1, 0);

        snapshots.persist(source, 41);
        assertEquals(
                "persist leaves an open descriptor", Set.of(), openFiles(descriptors, directory));
        assertEquals(41, CitationCacheReaderWriter.getCacheGeneration(directory.toFile()));
        var metadata = snapshots.loadMetadata();
        assertEquals(41, metadata.generation);
        assertEquals(1, metadata.maxDocs);
        assertEquals(
                "generation lookup leaves an open descriptor",
                Set.of(),
                openFiles(descriptors, directory));

        var restored = new CitationLRUCache<String, Integer>();
        snapshots.load(restored);
        assertEquals(Integer.valueOf(0), restored.get("first"));
        assertEquals(Integer.valueOf(1), restored.get("last"));
        assertArrayEquals(new int[] {1}, restored.getReferences("first"));
        assertArrayEquals(new int[] {0}, restored.getCitations("last"));
        assertEquals("load leaves an open descriptor", Set.of(), openFiles(descriptors, directory));

        Files.delete(directory.resolve("citation_cache.gen"));
        assertEquals(-1, snapshots.loadMetadata().generation);
        assertEquals(
                "metadata fallback leaves an open descriptor",
                Set.of(),
                openFiles(descriptors, directory));
    }

    public void testSnapshotReleasesGenerationHandleBeforeWalkingTheDictionary() throws Exception {
        var directory = createTempDir();
        var snapshots =
                new CitationCacheReaderWriter(directory.toFile()) {
                    private OutputStreamDataOutput generation;

                    @Override
                    OutputStreamDataOutput getOutputStream(String filename)
                            throws FileNotFoundException {
                        var stream = super.getOutputStream(filename);
                        if (filename.equals("citation_cache.gen")) {
                            generation = stream;
                        }
                        return stream;
                    }
                };
        var source =
                new CitationLRUCache<String, Integer>() {
                    private IOException writeFailure;

                    @Override
                    public Iterator<Map.Entry<String, Integer>> getDictionary() {
                        try {
                            snapshots.generation.writeByte((byte) 0);
                        } catch (IOException e) {
                            writeFailure = e;
                        }
                        return super.getDictionary();
                    }
                };
        try (source;
                var restored = new CitationLRUCache<String, Integer>()) {
            source.initializeCitationCache(1);
            source.put("first", 0);

            snapshots.persist(source, 42);

            assertNotNull(
                    "generation file still accepted writes during the dictionary walk",
                    source.writeFailure);
            snapshots.load(restored);
            assertEquals(42, snapshots.loadMetadata().generation);
            assertEquals(Integer.valueOf(0), restored.get("first"));
        }
    }

    private static Set<Path> openFiles(Path descriptors, Path directory) throws IOException {
        Set<Path> files = new HashSet<>();
        try (var stream = Files.newDirectoryStream(descriptors)) {
            for (Path descriptor : stream) {
                try {
                    Path file = Files.readSymbolicLink(descriptor);
                    if (file.startsWith(directory)) {
                        files.add(file);
                    }
                } catch (NoSuchFileException closedWhileListing) {
                    // Unrelated descriptors may close as we enumerate the directory.
                }
            }
        }
        return files;
    }

    private static void writeMetadata(Path directory, long generation, int maxDocs, int rowCount)
            throws IOException {
        try (var output =
                new OutputStreamDataOutput(
                        Files.newOutputStream(directory.resolve("citation_cache.gen")))) {
            output.writeLong(generation);
            output.writeInt(maxDocs);
            output.writeInt(rowCount);
        }
    }

    private static void appendEmptyDictionaryRow(Path dictionary) throws IOException {
        try (var output =
                new OutputStreamDataOutput(
                        Files.newOutputStream(dictionary, StandardOpenOption.APPEND))) {
            output.writeSetOfStrings(java.util.Collections.emptySet());
        }
    }

    private static void appendGraphRow(Path graph, int relationship) throws IOException {
        try (var output =
                new OutputStreamDataOutput(
                        Files.newOutputStream(graph, StandardOpenOption.APPEND))) {
            output.writeInt(relationship);
            output.writeInt(-1);
        }
    }
}
