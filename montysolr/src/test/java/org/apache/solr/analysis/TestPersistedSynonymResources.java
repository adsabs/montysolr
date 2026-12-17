package org.apache.solr.analysis;

import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.analysis.author.AuthorShortNameUpgradeFilterFactory;
import org.apache.solr.core.SolrResourceLoader;

import java.io.FilterWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestPersistedSynonymResources extends LuceneTestCase {
    public void testRelativeResourcesMergeMappingsAndRoundTripEscapedAliases() throws Exception {
        var root = createTempDir("synonym-resources");
        var config = Files.createDirectory(root.resolve("conf"));
        Files.writeString(config.resolve("part-one.txt"), "star\\, a=>etoile\nmoon=>lune\n");
        Files.writeString(config.resolve("part-two.txt"), "star\\, a=>estrella,bright\\ star\n");
        var output = root.resolve("combined.txt");
        try (var loader = new SolrResourceLoader(root)) {
            var factory =
                    factory(
                            Map.of(
                                    "synonyms",
                                    "part-one.txt,part-two.txt",
                                    "outFile",
                                    output.toString()));
            factory.inform(loader);
            var map = factory.getSynonymMap();
            assertEquals(Set.of("etoile", "estrella", "bright star"), map.get("star, a"));
            assertEquals(Set.of("lune"), map.get("moon"));
            assertTrue(map.isDirty());
            assertTrue(map.persist());
            assertFalse(map.isDirty());

            var reloaded =
                    factory(
                            Map.of(
                                    "synonyms",
                                    output.toString(),
                                    "outFile",
                                    root.resolve("copy.txt").toString()));
            reloaded.inform(loader);
            assertEquals(map.get("star, a"), reloaded.getSynonymMap().get("star, a"));
            assertEquals(Set.of("lune"), reloaded.getSynonymMap().get("moon"));
            assertNull(reloaded.getSynonymMap().get("lune"));
        }
    }

    public void testNewEquivalentMappingRetainsReverseLookupAndPersistsAsOneRule()
            throws Exception {
        var root = createTempDir("equivalent-synonyms");
        var input = root.resolve("equivalent.txt");
        Files.writeString(input, "müller,muller,mueller\n");
        var output = root.resolve("stored.txt");
        try (var loader = new SolrResourceLoader(root)) {
            var factory =
                    factory(
                            Map.of(
                                    "syntax",
                                    "equivalent",
                                    "synonyms",
                                    input.toString(),
                                    "outFile",
                                    output.toString()));
            // Reset the map to rebuild it using the factory's configured syntax.
            factory.setSynonymMap(null);
            var map = factory.getSynonymMap();
            factory.inform(loader);
            var aliases = Set.of("müller", "muller", "mueller");
            assertEquals(aliases, map.get("müller"));
            assertEquals(aliases, map.get("mueller"));
            assertTrue(map.persist());
            assertEquals("müller,muller,mueller\n", Files.readString(output));
        }
    }

    public void testExistingOutputCanBeAppendedWithoutDiscardingItsRules() throws Exception {
        var root = createTempDir("append-synonyms");
        var output = root.resolve("aliases.txt");
        Files.writeString(output, "old=>prior\n");
        try (var loader = new SolrResourceLoader(root)) {
            var factory = factory(Map.of("outFile", output.toString()));
            factory.inform(loader);
            var map = factory.getSynonymMap();
            assertFalse(map.isDirty());
            map.add("new", Set.of("fresh"));
            assertTrue(map.isDirty());
            assertTrue(map.persist(true));
            assertEquals("old=>prior\nnew=>fresh\n", Files.readString(output));
            assertFalse(map.isDirty());
        }
    }

    public void testMissingOutputParentIsReportedWhileOpeningTheSynonymFactory() throws Exception {
        var root = createTempDir("missing-output-parent");
        var output = root.resolve("uncreated").resolve("synonyms.txt");
        try (var loader = new SolrResourceLoader(root)) {
            var factory = factory(Map.of("outFile", output.toString()));
            var error = expectThrows(RuntimeException.class, () -> factory.inform(loader));

            assertTrue(error.toString(), error.getCause() instanceof IOException);
            assertFalse(Files.exists(output));
        }
    }

    public void testMissingInputResourceReportsItsFileName() throws Exception {
        var root = createTempDir("missing-synonyms");
        String missing = "not-installed.txt";
        try (var loader = new SolrResourceLoader(root)) {
            var factory =
                    factory(
                            Map.of(
                                    "synonyms",
                                    missing,
                                    "outFile",
                                    root.resolve("output.txt").toString()));
            var error = expectThrows(RuntimeException.class, () -> factory.inform(loader));
            assertTrue(error.toString(), error.getCause() instanceof IOException);
            assertTrue(
                    error.getCause().getMessage(), error.getCause().getMessage().contains(missing));
        }
    }

    public void testSynonymExportWritesAndFlushesEveryRuleAcrossBuffers() throws Exception {
        var destination = createTempDir().resolve("aliases.txt");
        var entries = new LinkedHashMap<String, Set<String>>();
        var expected = new StringBuilder();
        for (int i = 0; i < 2005; i++) {
            entries.put("alias" + i, Set.of("target" + i));
            expected.append("alias").append(i).append("=>target").append(i).append('\n');
        }
        var map = new WriteableExplicitSynonymMap();
        try (var writer =
                new FilterWriter(Files.newBufferedWriter(destination)) {
                    @Override
                    public void write(String text, int start, int length) throws IOException {
                        assertTrue(
                                "a large export must not be submitted as one giant write",
                                length < 30_000);
                        super.write(text, start, length);
                    }
                }) {
            map.writeSynonyms(entries, writer);
            // Consumers may read immediately: writing all rules also flushes the final partial
            // buffer.
            assertEquals(expected.toString(), Files.readString(destination));
        }
    }

    public void testPersistenceWithoutADestinationDoesNotRetainPendingAliases() throws Exception {
        var destination = createTempDir().resolve("aliases.txt");
        var map = new WriteableExplicitSynonymMap();
        map.add("discarded", Set.of("previous"));
        assertFalse(map.persist());

        map.setOutput(destination.toString());
        map.add("retained", Set.of("current"));
        assertTrue(map.persist());
        assertEquals("retained=>current\n", Files.readString(destination));
    }

    public void testEquivalenceRulesExtendThroughBothExistingMembersAndExistingKeys()
            throws Exception {
        var root = createTempDir("equivalence-chain");
        var snapshot = root.resolve("rules.txt");
        var map = new WriteableEquivalentSynonymMap();
        map.setOutput(snapshot.toString());
        map.add("source", Set.of("middle"));
        map.add("another", Set.of("middle"));
        map.add("source", Set.of("last"));
        assertTrue(map.persist());

        var restored = new WriteableEquivalentSynonymMap();
        restored.setOutput(root.resolve("restored.txt").toString());
        restored.populateMap(Files.readAllLines(snapshot));
        var expected = Set.of("source", "middle", "another", "last");
        for (String member : expected) {
            assertEquals(expected, restored.get(member));
        }
    }

    public void testClearingAnEquivalenceMapResetsRulesAndAppendHistory() throws Exception {
        var root = createTempDir("equivalence-reset");
        var map = new WriteableEquivalentSynonymMap();
        map.setOutput(root.resolve("original.txt").toString());
        map.add("current", Set.of("alias"));
        map.add("obsolete", Set.of("discarded"));
        assertTrue(map.persist());

        map.clear();
        var next = root.resolve("replacement.txt");
        map.setOutput(next.toString());
        map.add("current", Set.of("alias"));
        assertTrue(map.persist(true));
        assertEquals("current,alias\n", Files.readString(next));
    }

    public void testAnEquivalenceMapCannotReportPersistenceWithoutAnOutputPath() throws Exception {
        var map = new WriteableEquivalentSynonymMap();
        map.populateMap(List.of("source,alias"));
        assertFalse(map.persist());
    }

    private static AuthorShortNameUpgradeFilterFactory factory(Map<String, String> args) {
        return new AuthorShortNameUpgradeFilterFactory(new HashMap<>(args));
    }
}
