package org.adsabs.solr.analysis;

import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.File;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class TestCuratedAuthorSynonymsUsage extends LuceneTestCase {
    public void testMissingOutputPrintsUsageAndExitsWithoutACrash() throws Exception {
        var work = createTempDir();
        var input = work.resolve("authors.txt");
        Files.writeString(input, "KEELER, JAMES\nKEELER, JIM\n");

        assertCommand(work, 1, input.toString());

        assertEquals(
                "Usage: ProcessCuratedAuthorSynonyms <infile> <outfile>" + System.lineSeparator(),
                Files.readString(work.resolve("stdout")));
        String errors = Files.readString(work.resolve("stderr"));
        assertFalse(errors, errors.contains("Exception in thread"));
    }

    public void testTwoArgumentsWriteUsableRules() throws Exception {
        var work = createTempDir();
        var input = work.resolve("authors.txt");
        var output = work.resolve("synonyms.txt");
        Files.writeString(input, "KEELER, JAMES\nKEELER, JIM\n");

        assertCommand(work, 0, input.toString(), output.toString());

        var rules = TestProcessCuratedAuthorSynonyms.loadRules(output);
        assertTrue(rules.get("KEELER, JIM").contains("KEELER, JAMES"));
        assertTrue(rules.get("KEELER, JAMES").contains("KEELER, JIM"));
    }

    private static void assertCommand(Path work, int status, String... args) throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var command =
                new ArrayList<>(
                        List.of(
                                java.toString(),
                                "-cp",
                                childClasspath(),
                                ProcessCuratedAuthorSynonyms.class.getName()));
        Collections.addAll(command, args);
        var errors = work.resolve("stderr");
        var child =
                new ProcessBuilder(command)
                        .directory(work.toFile())
                        .redirectOutput(work.resolve("stdout").toFile())
                        .redirectError(errors.toFile())
                        .start();
        try {
            assertTrue("curated synonym command did not exit", child.waitFor(10, TimeUnit.SECONDS));
            assertEquals(Files.readString(errors), status, child.exitValue());
        } finally {
            if (child.isAlive()) {
                assertTrue(
                        "curated synonym command could not be stopped",
                        child.destroyForcibly().waitFor(5, TimeUnit.SECONDS));
            }
        }
    }

    private static String childClasspath() throws Exception {
        var entries = new LinkedHashSet<String>();
        String mutant = System.getProperty("montysolr.pit.cli.mutantClasspath");
        if (mutant != null) {
            entries.add(mutant);
        }
        for (ClassLoader loader = TestCuratedAuthorSynonymsUsage.class.getClassLoader();
                loader != null;
                loader = loader.getParent()) {
            if (loader instanceof URLClassLoader urls) {
                for (var url : urls.getURLs()) {
                    if ("file".equals(url.getProtocol())) {
                        entries.add(Path.of(url.toURI()).toString());
                    }
                }
            }
        }
        Collections.addAll(
                entries, System.getProperty("java.class.path").split(File.pathSeparator));
        return String.join(File.pathSeparator, entries);
    }
}
