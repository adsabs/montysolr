package org.apache.lucene.analysis.core;

import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.solr.core.SolrResourceLoader;

import java.io.StringReader;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TestAqpStopFilterResources extends BaseTokenStreamTestCase {
    public void testDefaultEnglishWordsHonorCaseSensitivity() throws Exception {
        try (var loader = new SolrResourceLoader(createTempDir())) {
            var exact = factory(Map.of("ignoreCase", "false"));
            var folded = factory(Map.of("ignoreCase", "true"));
            exact.inform(loader);
            folded.inform(loader);

            assertFalse(exact.isIgnoreCase());
            assertTrue(folded.isIgnoreCase());
            assertTrue(folded.getStopWords().contains("THE"));
            assertFalse(exact.getStopWords().contains("THE"));
            assertTokenStreamContents(
                    exact.create(whitespaceMockTokenizer(new StringReader("the THE heliosphere"))),
                    new String[] {"THE", "heliosphere"});
            assertTokenStreamContents(
                    folded.create(whitespaceMockTokenizer(new StringReader("the THE heliosphere"))),
                    new String[] {"heliosphere"});
        }
    }

    public void testWordsetRemovesListedTermsButCanKeepInteriorPositionGaps() throws Exception {
        var root = createTempDir();
        var conf = Files.createDirectory(root.resolve("conf"));
        Files.writeString(conf.resolve("filter-words.txt"), "comet\norbit\n");
        try (var loader = new SolrResourceLoader(root)) {
            var collapse = factory(Map.of("words", "filter-words.txt", "ignoreCase", "true"));
            var preserve =
                    factory(
                            Map.of(
                                    "words",
                                    "filter-words.txt",
                                    "ignoreCase",
                                    "true",
                                    "ignorePosition",
                                    "false"));
            collapse.inform(loader);
            preserve.inform(loader);

            String text = "COMET map ORBIT chart";
            assertTokenStreamContents(
                    collapse.create(whitespaceMockTokenizer(new StringReader(text))),
                    new String[] {"map", "chart"},
                    new int[] {2, 1});
            assertTokenStreamContents(
                    preserve.create(whitespaceMockTokenizer(new StringReader(text))),
                    new String[] {"map", "chart"},
                    new int[] {2, 2});
        }
    }

    public void testSnowballFileSupportsMultipleWordsPerLineAndComments() throws Exception {
        var root = createTempDir();
        var conf = Files.createDirectory(root.resolve("conf"));
        Files.writeString(conf.resolve("snowball.txt"), "comet orbit | note about the catalogue\n");
        try (var loader = new SolrResourceLoader(root)) {
            var factory = factory(Map.of("words", "snowball.txt", "format", "snowball"));
            factory.inform(loader);
            assertTokenStreamContents(
                    factory.create(whitespaceMockTokenizer(new StringReader("comet orbit note"))),
                    new String[] {"note"});
        }
    }

    public void testInvalidFileOptionsAreRejectedDuringConfiguration() throws Exception {
        try (var loader = new SolrResourceLoader(createTempDir())) {
            var noWords = factory(Map.of("format", "snowball"));
            var noWordsError =
                    expectThrows(IllegalArgumentException.class, () -> noWords.inform(loader));
            assertTrue(
                    noWordsError.getMessage(),
                    noWordsError.getMessage().contains("explicit 'words'"));
            var invalidFormat = factory(Map.of("words", "ignored.txt", "format", "invalid-format"));
            var formatError =
                    expectThrows(
                            IllegalArgumentException.class, () -> invalidFormat.inform(loader));
            assertTrue(
                    formatError.getMessage(), formatError.getMessage().contains("invalid-format"));
        }
        var parameterError =
                expectThrows(
                        IllegalArgumentException.class,
                        () -> factory(Map.of("unknownOption", "true")));
        assertTrue(
                parameterError.getMessage(), parameterError.getMessage().contains("unknownOption"));
    }

    public void testPreservedTrailingStopwordPositionsReachTheEndOfTheStream() throws Exception {
        try (var filter =
                new AqpStopFilter(
                        whitespaceMockTokenizer(new StringReader("science the and")),
                        AqpStopFilter.makeStopSet("the", "and"),
                        false)) {
            var position = filter.addAttribute(PositionIncrementAttribute.class);
            filter.reset();
            assertTrue(filter.incrementToken());
            assertEquals(1, position.getPositionIncrement());
            assertFalse(filter.incrementToken());
            filter.end();
            assertEquals(2, position.getPositionIncrement());
        }
    }

    public void testProgrammaticStopSetsAreCaseSensitiveUnlessRequestedOtherwise()
            throws Exception {
        String text = "ORBIT orbit chart";
        assertTokenStreamContents(
                new AqpStopFilter(
                        whitespaceMockTokenizer(new StringReader(text)),
                        AqpStopFilter.makeStopSet(List.of("orbit")),
                        true),
                new String[] {"ORBIT", "chart"});
        assertTokenStreamContents(
                new AqpStopFilter(
                        whitespaceMockTokenizer(new StringReader(text)),
                        AqpStopFilter.makeStopSet(List.of("orbit"), true),
                        true),
                new String[] {"chart"});
    }

    private static AqpStopFilterFactory factory(Map<String, String> args) {
        return new AqpStopFilterFactory(new HashMap<>(args));
    }
}
