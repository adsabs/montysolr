package org.apache.solr.handler.batch;

import org.apache.lucene.tests.util.LuceneTestCase;

import java.nio.file.Files;
import java.util.List;
import java.util.Set;

public class TestAuthorNameExportMap extends LuceneTestCase {
    public void testReloadKeepsSeparateAuthorsAndPersistsTheirUnicodeSpellings() throws Exception {
        var directory = createTempDir("author-rules");
        var input = directory.resolve("reload.rules");
        var output = directory.resolve("export.rules");
        Files.write(
                input,
                List.of(
                        "muller\\,\\ bill=>müller\\,\\ bill",
                        "nunez\\,\\ beatriz=>núñez\\,\\ beatriz"));

        var map = new BatchProviderDumpAuthorNames().createSynonymMap();
        map.setOutput(output.toString());
        map.populateMap(Files.readAllLines(input));

        assertEquals(Set.of("müller, bill"), map.get("muller, bill"));
        assertEquals(Set.of("núñez, beatriz"), map.get("nunez, beatriz"));
        map.persist();
        var written = Files.readAllLines(output);
        assertTrue(written.toString(), written.contains("muller, bill=>müller, bill"));
        assertTrue(written.toString(), written.contains("nunez, beatriz=>núñez, beatriz"));
    }

    public void testMalformedRuleDoesNotPreventTheNextMappingFromLoading() throws Exception {
        var map = new BatchProviderDumpAuthorNames().createSynonymMap();
        map.setOutput(createTempDir("malformed-author-rules").resolve("export.rules").toString());
        map.populateMap(
                List.of(
                        "missing separator",
                        "extra=>arrow=>discarded",
                        "peissker\\,\\ leonie=>peißker\\,\\ leonie"));

        assertNull(map.get("missing separator"));
        assertNull(map.get("extra"));
        assertEquals(Set.of("peißker, leonie"), map.get("peissker, leonie"));
        map.persist();
    }
}
