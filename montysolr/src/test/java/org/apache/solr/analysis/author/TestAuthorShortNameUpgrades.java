package org.apache.solr.analysis.author;

import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.KeywordTokenizerFactory;
import org.apache.lucene.analysis.synonym.NewSynonymFilterFactory;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.util.ResourceLoader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class TestAuthorShortNameUpgrades extends BaseTokenStreamTestCase {

    public void testExplicitRulesGenerateOneFullInitialAliasAndKeepResourceLifecycle()
            throws Exception {
        StringRulesLoader loader =
                new StringRulesLoader(
                        "doe jane jennifer=>jones, mary;roe, ann\n"
                                + "observatory,=>jones, mary;roe, ann\n"
                                + "brown, elizabeth=>anonymous, x\n");
        NewSynonymFilterFactory factory = createFactory(loader, "semicolon");

        assertEquals("author-short-names.txt", loader.openedResource);
        assertTrue("synonym resource was not closed", loader.closed);
        assertEquals(
                Set.of(
                        "doe j j",
                        "doe jane jennifer",
                        "jones, mary",
                        "jones, m",
                        "roe, ann",
                        "roe, a"),
                readTerms(factory.create(keywordTokenizer("doe j j"))));
        assertEquals(Set.of("doe j"), readTerms(factory.create(keywordTokenizer("doe j"))));
        assertEquals(
                Set.of("observatory,"),
                readTerms(factory.create(keywordTokenizer("observatory,"))));
        assertEquals(Set.of("brown, e"), readTerms(factory.create(keywordTokenizer("brown, e"))));
    }

    public void testExportedExplicitRuleExpandsOnlyItsWholeInitialSequence() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory("DE ZEEUW, P TIM=>DE ZEEUW, TIM;DE ZEEUW,\n", "semicolon");

        Set<String> fullInitials = readTerms(factory.create(keywordTokenizer("DE ZEEUW, P T")));
        assertTrue(fullInitials.toString(), fullInitials.contains("DE ZEEUW, P T"));
        assertTrue(fullInitials.toString(), fullInitials.contains("de zeeuw, tim"));
        assertEquals(
                Set.of("DE ZEEUW, P"), readTerms(factory.create(keywordTokenizer("DE ZEEUW, P"))));
    }

    public void testCommentedExportedRuleDoesNotUpgradeAnAuthor() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory(
                        "\n#ghost, helen=>MÜLLER, WILLIAM\nMULLER, WILLIAM => MÜLLER, WILLIAM\n",
                        "semicolon");

        Set<String> transliteratedName = readTerms(factory.create(keywordTokenizer("MULLER, W")));
        assertTrue(transliteratedName.toString(), transliteratedName.contains("müller, william"));
        assertEquals(Set.of("#ghost, h"), readTerms(factory.create(keywordTokenizer("#ghost, h"))));
    }

    public void testCommaFormatUnescapesNamesAndEmitsTheirInitialForms() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory("smith jane jennifer=>jones\\, mary,roe ann\n", null);

        assertEquals(
                Set.of(
                        "smith j j",
                        "smith jane jennifer",
                        "jones, mary",
                        "jones, m",
                        "roe ann",
                        "roe a"),
                readTerms(factory.create(keywordTokenizer("smith j j"))));
    }

    public void testSingleLongFormEquivalenceRuleDoesNotCreateAnAlias() throws Exception {
        NewSynonymFilterFactory factory = createFactory("smith, jane jennifer\n", "semicolon");

        assertEquals(
                Set.of("smith, j j"), readTerms(factory.create(keywordTokenizer("smith, j j"))));
        assertEquals(
                Set.of("smith, jane jennifer"),
                readTerms(factory.create(keywordTokenizer("smith, jane jennifer"))));
    }

    public void testEquivalenceBetweenOneFullNameAndAnInitialDoesNotUpgradeEitherName()
            throws Exception {
        NewSynonymFilterFactory factory = createFactory("smith jane;jones r\n", "semicolon");

        assertEquals(Set.of("smith j"), readTerms(factory.create(keywordTokenizer("smith j"))));
        assertEquals(Set.of("jones r"), readTerms(factory.create(keywordTokenizer("jones r"))));
    }

    public void testEquivalenceBetweenInitialFormsDoesNotGenerateShortNameRules() throws Exception {
        NewSynonymFilterFactory factory = createFactory("smith, j;jones, m\n", "semicolon");

        assertEquals(Set.of("smith, j"), readTerms(factory.create(keywordTokenizer("smith, j"))));
        assertEquals(Set.of("jones, m"), readTerms(factory.create(keywordTokenizer("jones, m"))));
    }

    private NewSynonymFilterFactory createFactory(String rules, String format) throws IOException {
        return createFactory(new StringRulesLoader(rules), format);
    }

    private NewSynonymFilterFactory createFactory(StringRulesLoader loader, String format)
            throws IOException {
        Map<String, String> args = new HashMap<>();
        args.put("synonyms", "author-short-names.txt");
        if (format != null) {
            args.put("format", format);
        }
        args.put("ignoreCase", "true");
        args.put("expand", "true");
        args.put("tokenizerFactory", KeywordTokenizerFactory.class.getCanonicalName());
        args.put(
                "builderFactory",
                AuthorShortNameUpgradeFilterFactory.MakeShortNames.class.getName());

        NewSynonymFilterFactory factory = new NewSynonymFilterFactory(args);
        factory.inform(loader);
        return factory;
    }

    private KeywordTokenizer keywordTokenizer(String text) {
        KeywordTokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader(text));
        return tokenizer;
    }

    private Set<String> readTerms(TokenStream stream) throws IOException {
        Set<String> terms = new HashSet<>();
        try (TokenStream tokens = stream) {
            tokens.reset();
            while (tokens.incrementToken()) {
                terms.add(
                        tokens.getAttribute(
                                        org.apache.lucene.analysis.tokenattributes.CharTermAttribute
                                                .class)
                                .toString());
            }
            tokens.end();
        }
        return terms;
    }

    private static class StringRulesLoader implements ResourceLoader {
        private final String rules;
        private boolean closed;
        private String openedResource;

        private StringRulesLoader(String rules) {
            this.rules = rules;
        }

        @Override
        public <T> T newInstance(String cname, Class<T> expectedType) {
            try {
                return Class.forName(cname)
                        .asSubclass(expectedType)
                        .getDeclaredConstructor()
                        .newInstance();
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        public InputStream openResource(String resource) {
            openedResource = resource;
            return new ByteArrayInputStream(rules.getBytes(StandardCharsets.UTF_8)) {
                @Override
                public void close() throws IOException {
                    closed = true;
                    super.close();
                }
            };
        }

        @Override
        public <T> Class<? extends T> findClass(String cname, Class<T> expectedType) {
            try {
                return Class.forName(cname, true, Thread.currentThread().getContextClassLoader())
                        .asSubclass(expectedType);
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("Cannot load class: " + cname, e);
            }
        }
    }
}
