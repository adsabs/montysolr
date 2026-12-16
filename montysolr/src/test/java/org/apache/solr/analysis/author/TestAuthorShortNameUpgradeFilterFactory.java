package org.apache.solr.analysis.author;

import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.KeywordTokenizerFactory;
import org.apache.lucene.analysis.synonym.NewSolrSynonymParser;
import org.apache.lucene.analysis.synonym.NewSynonymFilterFactory;
import org.apache.lucene.analysis.synonym.SynonymFilter;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.util.ResourceLoader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class TestAuthorShortNameUpgradeFilterFactory extends BaseTokenStreamTestCase {

    public void testUnconfiguredFactoryDoesNotRewriteAnAuthor() throws Exception {
        var factory = new AuthorShortNameUpgradeFilterFactory(new HashMap<>());
        assertTokenStreamContents(
                factory.create(keywordTokenizer("smith, jane")), new String[] {"smith, jane"});
    }

    public void testExplicitLongFormRuleGeneratesInitialAliases() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory("smith, jane jennifer=>jones, mary;roe, ann\n");

        for (String abbreviation : Arrays.asList("smith, j", "smith, j j")) {
            Set<String> actual = readTerms(factory.create(keywordTokenizer(abbreviation)));
            assertTrue(
                    abbreviation + ": " + actual,
                    actual.containsAll(
                            Arrays.asList(
                                    abbreviation,
                                    "jones, mary",
                                    "jones, m",
                                    "roe, ann",
                                    "roe, a")));
        }
    }

    public void testSurnameOnlySourceDoesNotGenerateFullNameAliases() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory("collaboration,=>other, person;third, person\n");

        assertEquals(
                new HashSet<>(Arrays.asList("collaboration,")),
                readTerms(factory.create(keywordTokenizer("collaboration,"))));
    }

    public void testEquivalenceRuleWithOnlyOneGivenNameDoesNotMergeSurnames() throws Exception {
        NewSynonymFilterFactory factory = createFactory("smith, jane;jones,\n");
        assertEquals(Set.of("smith, j"), readTerms(factory.create(keywordTokenizer("smith, j"))));
    }

    public void testEquivalenceRuleWithTwoFullNamesAddsTheirInitialAliases() throws Exception {
        NewSynonymFilterFactory factory = createFactory("smith, jane jennifer;smith, john\n");
        Set<String> actual = readTerms(factory.create(keywordTokenizer("smith, j")));
        Set<String> expected =
                Set.of("smith, j", "smith, j j", "smith, jane jennifer", "smith, john");
        assertEquals(expected, actual);
        assertEquals(expected, readTerms(factory.create(keywordTokenizer("smith, j j"))));
    }

    public void testCommentContainingAnExplicitRuleDoesNotGenerateAnAlias() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory("#smith, jane=>jones, mary\nbrown, elizabeth=>roe, ann\n");

        assertEquals(Set.of("#smith, j"), readTerms(factory.create(keywordTokenizer("#smith, j"))));
        assertTrue(readTerms(factory.create(keywordTokenizer("brown, e"))).contains("roe, ann"));
    }

    public void testCommentedEquivalenceDoesNotUpgradeItsSecondAuthor() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory("#smith, jane;jones, mary\nbrown, elizabeth;roe, ann\n");

        assertEquals(Set.of("jones, m"), readTerms(factory.create(keywordTokenizer("jones, m"))));
        assertTrue(
                readTerms(factory.create(keywordTokenizer("roe, a"))).contains("brown, elizabeth"));
    }

    public void testExplicitMappingToASurnameWithoutGivenNameDoesNotExpandInitials()
            throws Exception {
        NewSynonymFilterFactory factory = createFactory("smith, jane=>jones,\n");

        assertEquals(Set.of("smith, j"), readTerms(factory.create(keywordTokenizer("smith, j"))));
    }

    public void testSurnameOnlyMemberOfAFullNameGroupDoesNotInitiateExpansion() throws Exception {
        NewSynonymFilterFactory factory = createFactory("smith, jane;jones, mary;observatory,\n");

        assertEquals(
                Set.of("observatory,"),
                readTerms(factory.create(keywordTokenizer("observatory,"))));
        assertTrue(readTerms(factory.create(keywordTokenizer("smith, j"))).contains("jones, mary"));
    }

    public void testMakeShortNamesRequiresTwoFullNamesToGenerateAnEquivalenceRule()
            throws Exception {
        NewSynonymFilterFactory factory =
                createFactory(
                        "smith, jane;observatory,\n",
                        AuthorShortNameUpgradeFilterFactory.MakeShortNames.class);

        assertEquals(
                Set.of("observatory,"),
                readTerms(factory.create(keywordTokenizer("observatory,"))));
        assertEquals(Set.of("smith, j"), readTerms(factory.create(keywordTokenizer("smith, j"))));
    }

    public void testMakeShortNamesDoesNotExpandASingleNameEquivalenceRule() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory(
                        "smith jane jennifer\n",
                        AuthorShortNameUpgradeFilterFactory.MakeShortNames.class);

        assertEquals(Set.of("smith j j"), readTerms(factory.create(keywordTokenizer("smith j j"))));
    }

    public void testMakeShortNamesDoesNotInferAnAliasFromASingleLongFormLine() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory(
                        "smith jane\n", AuthorShortNameUpgradeFilterFactory.MakeShortNames.class);

        assertEquals(Set.of("smith j"), readTerms(factory.create(keywordTokenizer("smith j"))));
    }

    public void testMakeShortNamesSkipsBlankAndCommentedRules() throws Exception {
        NewSynonymFilterFactory factory =
                createFactory(
                        "\n#ghost helen=>muller william\n#smith jane;jones mary\nbrown elizabeth=>roe ann\n",
                        AuthorShortNameUpgradeFilterFactory.MakeShortNames.class);

        assertEquals(Set.of("#ghost h"), readTerms(factory.create(keywordTokenizer("#ghost h"))));
        assertEquals(Set.of("jones m"), readTerms(factory.create(keywordTokenizer("jones m"))));
        Set<String> actual = readTerms(factory.create(keywordTokenizer("brown e")));
        assertTrue(
                actual.toString(),
                actual.containsAll(
                        Arrays.asList("brown e", "brown elizabeth", "roe ann", "roe a")));
    }

    public void testMakeShortNamesRejectsAnExplicitRuleWithNoTarget() {
        StringRulesLoader loader =
                new StringRulesLoader("brown elizabeth=>roe ann\nsmith jane;jones mary=>\n");

        expectThrows(
                Exception.class,
                () ->
                        createFactory(
                                loader, AuthorShortNameUpgradeFilterFactory.MakeShortNames.class));
        assertTrue("rejected rules stream was not closed", loader.closed);
    }

    public void testAnInitialsOnlySourceCannotAddTargetsToAnExistingShortForm() throws Exception {
        var factory =
                createFactory(
                        "smith jane elizabeth=>jones mary\nsmith j e=>rogers ana\n",
                        AuthorShortNameUpgradeFilterFactory.MakeShortNames.class);

        assertEquals(
                Set.of("smith j e", "smith jane elizabeth", "jones mary", "jones m"),
                readTerms(factory.create(keywordTokenizer("smith j e"))));
    }

    public void testMakeShortNamesExpandsTheCompleteInitialSequenceForAnExplicitFullName()
            throws Exception {
        var factory =
                createFactory(
                        "smith jane elizabeth=>jones mary;roe ann\n",
                        AuthorShortNameUpgradeFilterFactory.MakeShortNames.class);

        assertEquals(
                Set.of(
                        "smith j e",
                        "smith jane elizabeth",
                        "jones mary",
                        "jones m",
                        "roe ann",
                        "roe a"),
                readTerms(factory.create(keywordTokenizer("smith j e"))));
        assertEquals(Set.of("smith j"), readTerms(factory.create(keywordTokenizer("smith j"))));
    }

    public void testMakeShortNamesRequiresFullNamesOnBothSidesOfAnExplicitRule() throws Exception {
        var factory =
                createFactory(
                        "smith jane=>jones m\nbrown j=>rogers ann\n",
                        AuthorShortNameUpgradeFilterFactory.MakeShortNames.class);

        assertEquals(Set.of("smith j"), readTerms(factory.create(keywordTokenizer("smith j"))));
        assertEquals(Set.of("brown j"), readTerms(factory.create(keywordTokenizer("brown j"))));
    }

    public void testCompiledImplicitRuleExpandsThePreparedAuthorGroup() throws Exception {
        var rules = new StringBuffer("control=>control-output\n");
        AuthorShortNameUpgradeFilterFactory.MakeShortNames.appendImplicitShortNameRule(
                rules,
                AuthorUtils.splitName("smith jane elizabeth"),
                "smith\\ jane\\ elizabeth,jones\\ mary");
        AuthorShortNameUpgradeFilterFactory.MakeShortNames.appendImplicitShortNameRule(
                rules, AuthorUtils.splitName("brown e"), "roe\\ ann");

        try (var analyzer = new KeywordAnalyzer()) {
            var parser = new NewSolrSynonymParser(true, true, analyzer);
            parser.add(new StringReader(rules.toString()));
            var map = parser.build();
            assertEquals(
                    Set.of("smith jane elizabeth", "jones mary"),
                    readTerms(new SynonymFilter(keywordTokenizer("smith j e"), map, false)));
            assertEquals(
                    Set.of("brown e"),
                    readTerms(new SynonymFilter(keywordTokenizer("brown e"), map, false)));
        }
    }

    public void testRejectedImplicitRuleReloadKeepsThePreviousInitialAliases() throws Exception {
        var factory =
                createFactory(
                        "smith jane=>jones mary\n",
                        AuthorShortNameUpgradeFilterFactory.MakeShortNames.class);
        Set<String> before = readTerms(factory.create(keywordTokenizer("smith j")));
        assertTrue(before.contains("jones mary"));
        var replacement =
                new StringRulesLoader("smith jane=>roe ann\nbrown elizabeth  jane;green cecile\n");

        expectThrows(Exception.class, () -> factory.inform(replacement));

        assertTrue("rejected rules stream was not closed", replacement.closed);
        assertEquals(before, readTerms(factory.create(keywordTokenizer("smith j"))));
    }

    public void testExplicitRuleClosesTheOriginalRulesStream() throws Exception {
        StringRulesLoader loader =
                new StringRulesLoader("\n# skip this comment\nsmith, jane=>jones, mary\n");
        NewSynonymFilterFactory factory = createFactory(loader);
        assertTrue(readTerms(factory.create(keywordTokenizer("smith, j"))).contains("jones, mary"));
        assertTrue("synonym rules stream was not closed", loader.closed);
    }

    private NewSynonymFilterFactory createFactory(String rules) throws IOException {
        return createFactory(
                new StringRulesLoader(rules),
                AuthorShortNameUpgradeFilterFactory.MakeAllShortNames.class);
    }

    private NewSynonymFilterFactory createFactory(String rules, Class<?> builderFactory)
            throws IOException {
        return createFactory(new StringRulesLoader(rules), builderFactory);
    }

    private NewSynonymFilterFactory createFactory(StringRulesLoader loader) throws IOException {
        return createFactory(loader, AuthorShortNameUpgradeFilterFactory.MakeAllShortNames.class);
    }

    private NewSynonymFilterFactory createFactory(StringRulesLoader loader, Class<?> builderFactory)
            throws IOException {
        Map<String, String> args = new HashMap<>();
        args.put("synonyms", "author-short-names.txt");
        args.put("format", "semicolon");
        args.put("ignoreCase", "true");
        args.put("expand", "true");
        args.put("tokenizerFactory", KeywordTokenizerFactory.class.getCanonicalName());
        args.put("builderFactory", builderFactory.getName());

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
