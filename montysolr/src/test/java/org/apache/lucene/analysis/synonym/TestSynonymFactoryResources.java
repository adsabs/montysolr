package org.apache.lucene.analysis.synonym;

import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.TokenizerFactory;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.util.FilesystemResourceLoader;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.util.AttributeFactory;
import org.apache.lucene.util.ResourceLoader;
import org.apache.lucene.util.ResourceLoaderAware;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public class TestSynonymFactoryResources extends BaseTokenStreamTestCase {
    public void testExistingFileWithACommaInItsNameIsNotTreatedAsAList() throws Exception {
        Path base = createTempDir();
        Path rules = base.resolve("astronomy,aliases.txt");
        Files.writeString(rules, "quasar => bright\n");
        var factory = load(base, Map.of("synonyms", rules.toString()));
        assertTerms(factory, "quasar", "bright");
        assertTerms(factory, "quasarish", "quasarish");
    }

    public void testExplicitSolrFormatCanonicalizesCommaSeparatedAliases() throws Exception {
        Path base = createTempDir();
        Files.writeString(base.resolve("rules.txt"), "quasar,qso\n");
        var factory =
                load(base, Map.of("synonyms", "rules.txt", "format", "solr", "expand", "false"));

        assertTerms(factory, "qso", "quasar");
        assertTerms(factory, "quasar", "quasar");
    }

    public void testWordnetFormatSelectsTheSynsetParser() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var builder =
                    new NewSynonymFilterFactory.SynonymBuilderFactory(
                            new HashMap<>(Map.of("format", "wordnet", "expand", "false")));
            var parser = builder.getParser(analyzer);
            parser.parse(
                    new StringReader(
                            """
                    s(100000001,1,'quasar',n,1,0).
                    s(100000001,2,'qso',n,1,0).
                    s(100000002,1,'pulsar',n,1,0).
                    """));
            var tokenizer = new WhitespaceTokenizer();
            tokenizer.setReader(new StringReader("qso pulsar"));
            assertTokenStreamContents(
                    new SynonymGraphFilter(tokenizer, parser.build(), false),
                    new String[] {"quasar", "pulsar"});
        }
    }

    public void testSemicolonFormatKeepsCommaInsideAnAuthorAlias() throws Exception {
        Path base = createTempDir();
        Files.writeString(base.resolve("authors.txt"), "Doe, Jane; Roe, Jane\n");
        var factory =
                load(
                        base,
                        Map.of(
                                "synonyms",
                                "authors.txt",
                                "format",
                                "semicolon",
                                "expand",
                                "false",
                                "tokenizerFactory",
                                "org.apache.lucene.analysis.core.KeywordTokenizerFactory"));
        assertTerms(factory, "Roe, Jane", "Doe, Jane");
        assertTerms(factory, "Roe", "Roe");
    }

    public void testRuleTokenizerReceivesItsResourceBeforeBuildingTheSynonymMap() throws Exception {
        Path base = createTempDir();
        Files.writeString(base.resolve("mode.txt"), "keyword");
        Files.writeString(base.resolve("rules.txt"), "red planet => mars\n");
        var factory =
                load(
                        base,
                        Map.of(
                                "synonyms",
                                "rules.txt",
                                "tokenizerFactory",
                                ResourceSelectingTokenizer.class.getName()));
        assertTerms(factory, "red planet", "mars");
        assertTerms(factory, "red", "red");
    }

    public void testMissingSynonymResourceNameReportsTheConfigurationKey() throws Exception {
        Path base = createTempDir();
        var error = expectThrows(IllegalArgumentException.class, () -> load(base, Map.of()));
        assertTrue(error.getMessage(), error.getMessage().contains("'synonyms'"));
    }

    public static final class ResourceSelectingTokenizer extends TokenizerFactory
            implements ResourceLoaderAware {
        private boolean preservePhrase;

        public ResourceSelectingTokenizer(Map<String, String> args) {
            super(args);
        }

        @Override
        public void inform(ResourceLoader loader) throws IOException {
            try (var settings = loader.openResource("mode.txt")) {
                preservePhrase =
                        "keyword"
                                .equals(
                                        new String(
                                                settings.readAllBytes(), StandardCharsets.UTF_8));
            }
        }

        @Override
        public Tokenizer create(AttributeFactory factory) {
            return preservePhrase
                    ? new KeywordTokenizer(factory, 256)
                    : new WhitespaceTokenizer(factory);
        }
    }

    private static NewSynonymFilterFactory load(Path base, Map<String, String> args)
            throws IOException {
        var factory = new NewSynonymFilterFactory(new HashMap<>(args));
        factory.inform(
                new FilesystemResourceLoader(
                        base, TestSynonymFactoryResources.class.getClassLoader()));
        return factory;
    }

    private static void assertTerms(
            NewSynonymFilterFactory factory, String input, String... expected) throws IOException {
        try (var tokenizer = new KeywordTokenizer()) {
            tokenizer.setReader(new StringReader(input));
            assertTokenStreamContents(factory.create(tokenizer), expected);
        }
    }
}
