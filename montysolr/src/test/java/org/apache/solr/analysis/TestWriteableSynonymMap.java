package org.apache.solr.analysis;

import org.apache.commons.io.FileUtils;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public class TestWriteableSynonymMap extends LuceneTestCase {


    public void testExplicitMap() throws IOException, InterruptedException {

        String expected = "Foo\\,\\ Bär=>Foo\\,\\ Bar,Foo\\,\\ Baer\n" +
                "Boo\\,\\ Bär=>Boo\\,\\ Bar,Boo\\,\\ Baer";

        File tmpFile = createTempFile(expected);

        // create a synonym map
        WriteableSynonymMap synMap = new WriteableExplicitSynonymMap();
        synMap.setOutput(tmpFile.getAbsolutePath());
        synMap.populateMap(synMap.getLines(tmpFile.getAbsolutePath()));


        assertTrue(synMap.containsKey("Foo, Bär"));
        assertFalse(synMap.containsKey("Foo, Bar"));
        assertFalse(synMap.containsKey("Foo, Baer"));
        assertTrue(synMap.get("Foo, Bär").contains("Foo, Bar"));
        assertTrue(synMap.get("Foo, Bär").contains("Foo, Baer"));

        assertTrue(synMap.containsKey("Boo, Bär"));
        assertFalse(synMap.containsKey("Boo, Bar"));
        assertFalse(synMap.containsKey("Boo, Baer"));
        assertTrue(synMap.get("Boo, Bär").contains("Boo, Bar"));
        assertTrue(synMap.get("Boo, Bär").contains("Boo, Baer"));


        synMap.persist();
        String fc = readFile(tmpFile);

        assertTrue(fc.contains("Foo\\,\\ Bär=>Foo\\,\\ Bar,Foo\\,\\ Baer\n"));
        assertTrue(fc.contains("Boo\\,\\ Bär=>Boo\\,\\ Bar,Boo\\,\\ Baer"));


        // add some synonyms
        synMap.add("Foo, Bär", new LinkedHashSet<String>() {{
            add("Fuu, Bar");
            add("Foo, Baer");
        }});
        synMap.add("Fuu, Bar", new LinkedHashSet<String>() {{
            add("Fuj, Taj");
        }});

        assertTrue(synMap.containsKey("Fuu, Bar"));
        assertTrue(synMap.get("Fuu, Bar").contains("Fuj, Taj"));
        assertFalse(synMap.get("Foo, Bär").contains("Fuj, Taj"));
        assertTrue(synMap.get("Foo, Bär").contains("Fuu, Bar"));


        synMap.persist();
        fc = readFile(tmpFile);

        assertTrue(fc.contains("Foo\\,\\ Bär=>Foo\\,\\ Bar,Foo\\,\\ Baer,Fuu\\,\\ Bar\n"));
        assertTrue(fc.contains("Boo\\,\\ Bär=>Boo\\,\\ Bar,Boo\\,\\ Baer"));

        FileUtils.deleteQuietly(tmpFile);
    }

    public void testEquivalentMap() throws IOException, InterruptedException {

        String expected = "Foo\\,\\ Bär,Foo\\,\\ Bar,Foo\\,\\ Baer\n" +
                "Boo\\,\\ Bär,Boo\\,\\ Bar,Boo\\,\\ Baer";

        File tmpFile = createTempFile(expected);

        // create a synonym map
        WriteableSynonymMap synMap = new WriteableEquivalentSynonymMap();
        synMap.setOutput(tmpFile.getAbsolutePath());
        synMap.populateMap(synMap.getLines(tmpFile.getAbsolutePath()));


        // values are stored inside the same set
        assertTrue(synMap.containsKey("Foo, Bär"));
        assertEquals(synMap.get("Foo, Bär"), synMap.get("Foo, Bar"));
        assertEquals(synMap.get("Foo, Bär"), synMap.get("Foo, Baer"));
        assertSame(synMap.get("Foo, Bär"), synMap.get("Foo, Bar"));
        assertSame(synMap.get("Foo, Bär"), synMap.get("Foo, Baer"));
        assertSame(synMap.get("Foo, Bar"), synMap.get("Foo, Baer"));

        assertTrue(synMap.containsKey("Boo, Bär"));
        assertEquals(synMap.get("Boo, Bär"), synMap.get("Boo, Bar"));
        assertEquals(synMap.get("Boo, Bär"), synMap.get("Boo, Baer"));
        assertSame(synMap.get("Boo, Bär"), synMap.get("Boo, Bar"));
        assertSame(synMap.get("Boo, Bar"), synMap.get("Boo, Baer"));

        synMap.persist();
        String fc = readFile(tmpFile);

        assertTrue(fc.contains("Foo\\,\\ Bär,Foo\\,\\ Bar,Foo\\,\\ Baer\n"));
        assertTrue(fc.contains("Boo\\,\\ Bär,Boo\\,\\ Bar,Boo\\,\\ Baer"));


        // add some synonyms
        synMap.add("Foo, Bär", new HashSet<String>() {{
            add("Fuu, Bar");
            add("Foo, Baer");
        }});

        assertTrue(synMap.containsKey("Fuu, Bar"));
        assertEquals(synMap.get("Fuu, Bar"), synMap.get("Foo, Bär"));
        assertEquals(synMap.get("Fuu, Bar"), synMap.get("Foo, Bar"));
        assertEquals(synMap.get("Fuu, Bar"), synMap.get("Foo, Baer"));
        assertSame(synMap.get("Fuu, Bar"), synMap.get("Foo, Bär"));
        assertSame(synMap.get("Fuu, Bar"), synMap.get("Foo, Bar"));
        assertSame(synMap.get("Fuu, Bar"), synMap.get("Foo, Baer"));

        synMap.persist();
        fc = readFile(tmpFile);

        assertTrue(fc.contains("Foo\\,\\ Bär,Foo\\,\\ Bar,Foo\\,\\ Baer,Fuu\\,\\ Bar\n"));
        assertTrue(fc.contains("Boo\\,\\ Bär,Boo\\,\\ Bar,Boo\\,\\ Baer"));

        FileUtils.deleteQuietly(tmpFile);

    }

    public void testASecondRuleWithTheSameKeyExtendsTheWholeEquivalenceGroup() {
        var map = new WriteableEquivalentSynonymMap();
        map.setOutput(createTempDir().resolve("synonyms.txt").toString());
        map.add("quasar", Set.of("quasi-stellar object"));
        map.add("quasar", Set.of("QSO"));

        var expected = Set.of("quasar", "quasi-stellar object", "QSO");
        for (String alias : expected) {
            assertEquals(alias, expected, map.get(alias));
        }
    }

    public void testGetLinesCleansBOMCommentsAndWhitespace() throws IOException {
        File tmpFile = createTempFile().toFile();
        try {
            try (FileOutputStream out = new FileOutputStream(tmpFile)) {
                out.write(
                        "\n\uFEFF alpha \n# comment\n\n beta \n".getBytes(StandardCharsets.UTF_8));
            }

            WriteableSynonymMap synMap = new WriteableExplicitSynonymMap();
            assertEquals(
                    Arrays.asList("alpha", "beta"), synMap.getLines(tmpFile.getAbsolutePath()));
        } finally {
            FileUtils.deleteQuietly(tmpFile);
        }
    }

    public void testPatternLookupIncludesEveryMatchingKeyAndRefreshesTheirSynonyms() {
        var synonyms = new WriteableExplicitSynonymMap();
        synonyms.setOutput(createTempDir().resolve("synonyms.txt").toString());
        synonyms.put("alpha-one", Set.of("first"));
        synonyms.put("alpha-two", Set.of("second"));
        synonyms.put("other-alpha", Set.of("unrelated"));
        Pattern pattern = Pattern.compile("alpha-.*");
        var dictionary =
                new HashMap<String, Set<String>>(synonyms.map) {
                    private boolean cold = true;

                    @Override
                    public Set<String> keySet() {
                        assertTrue(
                                "a warm pattern lookup must not scan the whole dictionary again",
                                cold);
                        cold = false;
                        return super.keySet();
                    }
                };
        synonyms.map = dictionary;

        assertEquals(Set.of("alpha-one", "alpha-two", "first", "second"), synonyms.get(pattern));
        synonyms.put("alpha-two", Set.of("updated"));
        assertEquals(Set.of("alpha-one", "alpha-two", "first", "updated"), synonyms.get(pattern));
    }

    public void testPatternWithoutMatchesReturnsNullOnRepeatedLookup() {
        var synonyms = new WriteableExplicitSynonymMap();
        synonyms.setOutput(createTempDir().resolve("synonyms.txt").toString());
        synonyms.put("known", Set.of("other"));
        Pattern missing = Pattern.compile("unknown.*");

        assertNull(synonyms.get(missing));
        assertNull(synonyms.get(missing));
    }

    public void testMalformedExplicitRulesDoNotPreventLaterRulesFromLoading() {
        var synonyms = new WriteableExplicitSynonymMap();
        synonyms.setOutput(createTempDir().resolve("explicit-synonyms.txt").toString());
        synonyms.populateMap(
                List.of("red=>scarlet", "no arrow", "broken=>too=>many", "blue=>azure,indigo"));

        assertEquals(Set.of("scarlet"), synonyms.get("red"));
        assertEquals(Set.of("azure", "indigo"), synonyms.get("blue"));
        assertNull(synonyms.get("no arrow"));
        assertNull(synonyms.get("broken"));
    }

    public void testFinalizationPersistsPendingSynonymUpdates() throws IOException {
        Path file = createTempDir().resolve("pending-synonyms.txt");
        var map = new WriteableExplicitSynonymMap();
        map.setOutput(file.toString());
        map.put("red", Set.of("scarlet"));
        assertTrue(map.persist());

        map.put("blue", Set.of("azure"));
        // Invoke the cleanup hook directly rather than relying on garbage collection.
        map.finalize();

        var restored = new WriteableExplicitSynonymMap();
        restored.setOutput(file.toString());
        restored.populateMap(restored.getLines(file.toString()));
        assertEquals(Set.of("scarlet"), restored.get("red"));
        assertEquals(Set.of("azure"), restored.get("blue"));
    }

    public void testPersistWithoutAnOutputPathReportsThatNothingWasWritten() throws IOException {
        assertFalse(new WriteableExplicitSynonymMap().persist(true));
    }

    public void testMissingSynonymFileReportsTheOpenFailure() {
        Path missing = createTempDir().resolve("no-synonyms.txt");
        expectThrows(
                FileNotFoundException.class,
                () -> new WriteableExplicitSynonymMap().getLines(missing.toString()));
    }

    public void testInvalidRuleDoesNotPublishAnIncompleteFirstSynonymBatch() {
        var rules = new LinkedHashMap<String, Set<String>>();
        for (int i = 0; i < 1000; i++) {
            rules.put("term" + i, Set.of("alias" + i));
        }
        rules.put("invalid-entry", Collections.singleton(null));
        var output = new StringWriter();

        expectThrows(
                RuntimeException.class,
                () -> new WriteableExplicitSynonymMap().writeSynonyms(rules, output));

        assertEquals(
                "rejecting the first batch must not write a partial batch", "", output.toString());
    }

    public void testReadingSynonymsReleasesTheFileDescriptor() throws IOException {
        Path descriptors = Path.of("/proc/self/fd");
        assumeTrue(
                "requires a readable procfs descriptor directory", Files.isReadable(descriptors));
        Path input = Path.of(createTempDir().toAbsolutePath().toString(), "synonyms.txt");
        Files.writeString(input, "alpha,beta\n");
        try (InputStream open = Files.newInputStream(input)) {
            assertEquals('a', open.read());
            assertTrue(
                    "the descriptor check must see a known open file", isOpen(descriptors, input));
        }

        assertEquals(
                List.of("alpha,beta"),
                new WriteableExplicitSynonymMap().getLines(input.toString()));
        assertFalse("synonym file was left open", isOpen(descriptors, input));
    }

    public void testPersistClosesItsWriterAndLeavesReloadableRules() throws IOException {
        Path file = createTempDir().resolve("synonyms.txt");
        var map =
                new WriteableExplicitSynonymMap() {
                    private Writer output;

                    @Override
                    public void writeSynonyms(Map<String, Set<String>> synonyms, Writer writer) {
                        output = writer;
                        super.writeSynonyms(synonyms, writer);
                    }
                };
        map.setOutput(file.toString());
        map.put("repeated signal", Set.of("periodic", "recurring"));

        try {
            assertTrue(map.persist());
            expectThrows(IOException.class, map.output::flush);
        } finally {
            if (map.output != null) {
                map.output.close();
            }
        }
        var reloaded = new WriteableExplicitSynonymMap();
        reloaded.setOutput(file.resolveSibling("reloaded.txt").toString());
        reloaded.populateMap(reloaded.getLines(file.toString()));
        assertEquals(Set.of("periodic", "recurring"), reloaded.get("repeated signal"));
    }

    private static boolean isOpen(Path descriptors, Path file) throws IOException {
        try (var entries = Files.newDirectoryStream(descriptors)) {
            for (Path entry : entries) {
                try {
                    if (Files.isSameFile(entry, file)) {
                        return true;
                    }
                } catch (NoSuchFileException ignored) {
                    // A descriptor used by another thread may have closed.
                }
            }
        }
        return false;
    }

    private String readFile(File tmpFile) throws IOException {
        FileInputStream in = new FileInputStream(tmpFile);
        BufferedReader fi = new BufferedReader(new InputStreamReader(new DataInputStream(in), StandardCharsets.UTF_8));
        StringBuffer out = new StringBuffer();
        String strLine;
        while ((strLine = fi.readLine()) != null) {
            out.append(strLine);
            out.append("\n");
        }
        return out.toString();
    }

    private void checkOutput(File tmpFile, String expected) throws IOException {

        assertEquals(expected, readFile(tmpFile));
    }

    private File createTempFile(String... lines) throws IOException {
        File tmpFile = File.createTempFile("montySolr-unittest", null);
        if (lines.length > 0) {
            FileOutputStream fi = FileUtils.openOutputStream(tmpFile);
            StringBuffer out = new StringBuffer();
            for (String l : lines) {
                out.append(l + "\n");
            }
            FileUtils.writeStringToFile(tmpFile, out.toString(), "UTF-8");
        }
        return tmpFile;
    }

}
