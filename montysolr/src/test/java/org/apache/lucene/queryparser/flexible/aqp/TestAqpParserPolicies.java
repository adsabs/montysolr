package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedback;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackEventHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackImpl;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpDefopQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNonAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardLuceneParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsMODIFIERProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQIDENTIFIERProcessor;
import org.apache.lucene.queryparser.flexible.aqp.util.AqpQueryParserUtil;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.QueryNodeParseException;
import org.apache.lucene.queryparser.flexible.core.messages.QueryParserMessages;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.BoostQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode.Modifier;
import org.apache.lucene.queryparser.flexible.core.nodes.OpaqueQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.Operator;
import org.apache.lucene.queryparser.flexible.standard.nodes.SynonymQueryNode;
import org.apache.lucene.search.BooleanClause.Occur;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.FuzzyQuery;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.SynonymQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.WildcardQuery;
import org.apache.lucene.tests.analysis.CannedTokenStream;
import org.apache.lucene.tests.analysis.Token;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.tests.util.TestRuleLimitSysouts.Limit;

import java.util.ArrayList;
import java.util.List;

@Limit(bytes = 32_768)
public class TestAqpParserPolicies extends LuceneTestCase {
    public void testWildcardPermissionAndRewritePolicyApplyToParsedQueries() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            parser.getQueryConfigHandler()
                    .unset(StandardQueryConfigHandler.ConfigurationKeys.ALLOW_LEADING_WILDCARD);
            assertFalse(parser.getAllowLeadingWildcard());

            parser.setAllowLeadingWildcard(true);
            parser.setMultiTermRewriteMethod(MultiTermQuery.SCORING_BOOLEAN_REWRITE);
            var wildcard = (WildcardQuery) parser.parse("*scope", "title");
            var prefix = (PrefixQuery) parser.parse("tele*", "title");
            assertTrue(parser.getAllowLeadingWildcard());
            assertEquals(parser.getMultiTermRewriteMethod(), wildcard.getRewriteMethod());
            assertEquals(MultiTermQuery.SCORING_BOOLEAN_REWRITE, prefix.getRewriteMethod());
            assertEquals(new Term("title", "*scope"), wildcard.getTerm());

            parser.setAllowLeadingWildcard(false);
            assertFalse(parser.getAllowLeadingWildcard());
            expectThrows(QueryNodeException.class, () -> parser.parse("*scope", "title"));
        }
    }

    public void testStarAndQuestionWildcardsMustBeSeparatedByALiteral() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            for (String query : List.of("title:scope*?end", "title:scope?*end")) {
                var error =
                        expectThrows(QueryNodeException.class, () -> parser.parse(query, "body"));
                assertTrue(
                        error.getMessage(),
                        error.getMessage().contains("It is not allowed to put * next to ?"));
            }
            var separated = parser.parse("title:scope*x?end", "body");
            assertTrue(matches(separated, analyzer, "title", "scopexyend"));
            assertFalse(matches(separated, analyzer, "title", "scopexend"));
        }
    }

    public void testFuzzyPrefixAndImplicitEditDistanceChangeMatching() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            parser.getQueryConfigHandler()
                    .unset(StandardQueryConfigHandler.ConfigurationKeys.FUZZY_CONFIG);
            assertEquals(2f, parser.getFuzzyMinSim(), 0f);
            assertEquals(0, parser.getFuzzyPrefixLength());
            parser.setFuzzyMinSim(1f);
            assertEquals(1f, parser.getFuzzyMinSim(), 0f);
            parser.getQueryConfigHandler()
                    .unset(StandardQueryConfigHandler.ConfigurationKeys.FUZZY_CONFIG);
            parser.setFuzzyPrefixLength(2);
            parser.setImplicitFuzzy(1f);
            var query = (FuzzyQuery) parser.parse("scope~", "title");
            assertEquals(2, parser.getFuzzyPrefixLength());
            assertEquals(2, query.getPrefixLength());
            assertEquals(1, query.getMaxEdits());
            assertEquals(1f, parser.getImplicitFuzzy(), 0f);
            assertTrue(matches(query, analyzer, "title", "scoke"));
            assertFalse(matches(query, analyzer, "title", "slope"));
        }
    }

    public void testDefaultPhraseSlopDoesNotOverrideAnExplicitSlop() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            parser.getQueryConfigHandler()
                    .unset(StandardQueryConfigHandler.ConfigurationKeys.PHRASE_SLOP);
            assertEquals(0, parser.getPhraseSlop());
            parser.setPhraseSlop(3);
            var implicit = (PhraseQuery) parser.parse("\"red planet\"", "title");
            var explicit = (PhraseQuery) parser.parse("\"red planet\"~1", "title");
            assertEquals(3, parser.getPhraseSlop());
            assertTrue(matches(implicit, analyzer, "title", "red rather distant planet"));
            assertFalse(matches(explicit, analyzer, "title", "red rather distant planet"));
        }
    }

    public void testFractionalPhraseSlopWarnsAndUsesOnlyItsIntegerPart() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            var warnings = new ArrayList<String>();
            var feedback = new AqpFeedbackImpl();
            parser.setFeedback(feedback);
            assertSame(feedback, parser.getFeedback());
            feedback.registerEventHandler(
                    event -> {
                        if (event.getType() == AqpFeedback.TYPE.WARN) {
                            warnings.add(event.getMessage());
                        }
                        return AqpFeedbackEventHandler.ACTION.SAVE_EVENT;
                    });

            Query integer = parser.parse("\"red planet\"~1", "title");
            assertTrue("integral slop should not warn: " + warnings, warnings.isEmpty());
            Query fractional = parser.parse("\"red planet\"~1.5", "title");
            assertEquals(1, warnings.size());
            assertTrue(warnings.getFirst(), warnings.getFirst().contains("1.5"));
            assertEquals(integer, fractional);
            assertTrue(matches(fractional, analyzer, "title", "red dwarf planet"));
            assertFalse(matches(fractional, analyzer, "title", "red distant dwarf planet"));
        }
    }

    public void testUnsignedModifierAcceptsAnAlreadyParsedExtensionOperand() throws Exception {
        var syntax = (AqpANTLRNode) new ADSSyntaxParser().parse("title:probe", "body");
        var modifier = (AqpANTLRNode) syntax.findChild("MODIFIER");
        modifier.set(List.of(new FieldQueryNode("title", "sentinel", 6, 11)));

        Query query =
                new AqpAdsabsQueryTreeBuilder()
                        .build(new AqpAdsabsMODIFIERProcessor().process(modifier));

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "title", "sentinel"));
            assertFalse(matches(query, analyzer, "title", "probe", "body", "sentinel"));
        }
    }

    public void testAnExtensionCanReuseItsTextBufferAfterIdentifierNormalization()
            throws Exception {
        var syntax = (AqpANTLRNode) new ADSSyntaxParser().parse("doi:\"10.5230/original\"", "body");
        var identifier = (AqpANTLRNode) syntax.findChild("QIDENTIFIER");
        var buffer = new StringBuilder("10.5230/original");
        identifier.set(
                List.of(
                        identifier.getChildren().getFirst(),
                        new FieldQueryNode("body", buffer, 5, 21)));
        var processor = new AqpQIDENTIFIERProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());

        QueryNode captured = processor.process(identifier);
        buffer.replace(0, buffer.length(), "10.5230/reused");
        Query query = new AqpAdsabsQueryTreeBuilder().build(captured);

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "doi", "10.5230/original"));
            assertFalse(
                    matches(query, analyzer, "doi", "10.5230/reused", "body", "10.5230/original"));
        }
    }

    public void testFieldlessIdentifierExtensionSearchesTheDefaultIdentifierField()
            throws Exception {
        String value = "10.5230/unspecified";
        var syntax = (AqpANTLRNode) new ADSSyntaxParser().parse("doi:\"" + value + "\"", "body");
        var identifier = (AqpANTLRNode) syntax.findChild("QIDENTIFIER");
        // The extension's offsets belong to a field-local buffer until the identifier is routed.
        identifier.set(
                List.of(
                        new FieldQueryNode("body", value, 5, 5 + value.length()) {
                            @Override
                            public void setField(CharSequence field) {
                                super.setField(field);
                                setBegin(0);
                                setEnd(value.length());
                            }
                        }));
        var processor = new AqpQIDENTIFIERProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());

        var normalized = (FieldQueryNode) processor.process(identifier);
        assertEquals(5, normalized.getBegin());
        assertEquals(5 + value.length(), normalized.getEnd());
        var query = new AqpAdsabsQueryTreeBuilder().build(normalized);

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "identifier", value));
            assertFalse(matches(query, analyzer, "doi", value, "body", value));
        }
    }

    public void testImplicitBoostIsAppliedToTheOperandNotTheField() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            parser.setImplicitBoost(3.5f);
            var boosted = (BoostQuery) parser.parse("probe^", "title");
            assertEquals(3.5f, parser.getImplicitBoost(), 0f);
            assertEquals(3.5f, boosted.getBoost(), 0f);
            assertEquals(new TermQuery(new Term("title", "probe")), boosted.getQuery());
        }
    }

    public void testMissingImplicitBoostSettingDoesNotBreakExplicitBoosts() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            parser.getQueryConfigHandler()
                    .unset(AqpStandardQueryConfigHandler.ConfigurationKeys.IMPLICIT_BOOST);

            var error =
                    expectThrows(QueryNodeException.class, () -> parser.parse("probe^", "title"));
            assertEquals(
                    "Configuration error: IMPLICIT_BOOST value is missing",
                    error.getMessageObject().getArguments()[0]);
            Query term = new TermQuery(new Term("title", "probe"));
            assertEquals(new BoostQuery(term, 2f), parser.parse("probe^2", "title"));
            assertEquals(term, parser.parse("probe", "title"));
        }
    }

    public void testExplicitFuzzyBoostKeepsBothOperandsWithoutImplicitDefaults() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            var config = parser.getQueryConfigHandler();
            config.unset(AqpStandardQueryConfigHandler.ConfigurationKeys.IMPLICIT_BOOST);
            config.unset(AqpStandardQueryConfigHandler.ConfigurationKeys.IMPLICIT_FUZZY);

            var boosted = (BoostQuery) parser.parse("scope~1^2.5", "title");
            assertEquals(2.5f, boosted.getBoost(), 0f);
            var fuzzy = (FuzzyQuery) boosted.getQuery();
            assertEquals(1, fuzzy.getMaxEdits());
            assertTrue(matches(boosted, analyzer, "title", "scoke"));
            assertFalse(matches(boosted, analyzer, "title", "slate"));
        }
    }

    public void testDebugToggleKeepsParsedQuerySemantics() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            Query expected = parser.parse("survey AND title:probe*", "body");
            assertFalse(parser.getDebug());
            parser.setDebug(true);
            assertTrue(parser.getDebug());
            assertEquals(expected, parser.parse("survey AND title:probe*", "body"));
            parser.setDebug(false);
            assertFalse(parser.getDebug());
            assertEquals(expected, parser.parse("survey AND title:probe*", "body"));
        }
    }

    public void testFieldFlagsApplyToTheSameQueryOnEachField() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query =
                    AqpQueryParserUtil.parse(
                            parser(analyzer),
                            "mars",
                            new String[] {"title", "body", "blocked"},
                            new Occur[] {Occur.MUST, Occur.SHOULD, Occur.MUST_NOT},
                            analyzer);
            assertTrue(matches(query, analyzer, "title", "mars"));
            assertFalse(matches(query, analyzer, "body", "mars"));
            assertFalse(matches(query, analyzer, "title", "mars", "blocked", "mars"));
        }
    }

    public void testFieldFlagsApplyToDistinctQueryStrings() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query =
                    AqpQueryParserUtil.parse(
                            parser(analyzer),
                            new String[] {"mars", "fiction"},
                            new String[] {"title", "genre"},
                            new Occur[] {Occur.MUST, Occur.MUST_NOT},
                            analyzer);
            assertTrue(matches(query, analyzer, "title", "mars", "genre", "history"));
            assertFalse(matches(query, analyzer, "title", "mars", "genre", "fiction"));
            assertFalse(matches(query, analyzer, "title", "fiction", "genre", "mars"));
        }
    }

    public void testEachUnflaggedFieldKeepsItsOwnCompoundQuery() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query =
                    AqpQueryParserUtil.parse(
                            parser(analyzer),
                            new String[] {"red AND blue", "quiet AND comet"},
                            new String[] {"title", "body"});
            assertTrue(matches(query, analyzer, "title", "red blue"));
            assertTrue(matches(query, analyzer, "body", "quiet comet"));
            assertFalse(matches(query, analyzer, "title", "red comet", "body", "blue quiet"));
        }
    }

    public void testRequiredAndProhibitedFieldsApplyToTheWholeSharedQuery() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query =
                    AqpQueryParserUtil.parse(
                            parser(analyzer),
                            "red AND blue",
                            new String[] {"title", "blocked"},
                            new Occur[] {Occur.MUST, Occur.MUST_NOT},
                            analyzer);
            assertTrue(matches(query, analyzer, "title", "red blue", "blocked", "red"));
            assertFalse(matches(query, analyzer, "title", "red blue", "blocked", "red blue"));
            assertFalse(matches(query, analyzer, "title", "red", "blocked", "green"));
        }
    }

    public void testDistinctCompoundQueriesKeepTheirOwnFieldAndOccurrence() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query =
                    AqpQueryParserUtil.parse(
                            parser(analyzer),
                            new String[] {"red AND blue", "space AND opera"},
                            new String[] {"title", "genre"},
                            new Occur[] {Occur.MUST, Occur.MUST_NOT},
                            analyzer);
            assertTrue(matches(query, analyzer, "title", "red blue", "genre", "space nonfiction"));
            assertFalse(matches(query, analyzer, "title", "red blue", "genre", "space opera"));
            assertFalse(matches(query, analyzer, "title", "space opera", "genre", "red blue"));
        }
    }

    public void testMultifieldDisjunctionOmitsFieldsThatBuildNoClause() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query =
                    AqpQueryParserUtil.parse(
                            parserWithOmittedFields(analyzer),
                            new String[] {"alpha", "beta", "probe"},
                            new String[] {"disabled", "empty", "title"});
            var expected =
                    new BooleanQuery.Builder()
                            .add(new TermQuery(new Term("title", "probe")), Occur.SHOULD)
                            .build();
            assertEquals(expected, query);
        }
    }

    public void testEmptyRequiredFieldsDoNotSuppressAnotherFieldWithTheSameInput()
            throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query =
                    AqpQueryParserUtil.parse(
                            parserWithOmittedFields(analyzer),
                            "probe",
                            new String[] {"disabled", "empty", "title"},
                            new Occur[] {Occur.MUST, Occur.MUST, Occur.MUST},
                            analyzer);
            assertTrue(matches(query, analyzer, "title", "probe"));
            assertFalse(matches(query, analyzer, "title", "other"));
        }
    }

    public void testDistinctRequiredInputsIgnoreMissingClausesButKeepProhibitedTerms()
            throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query =
                    AqpQueryParserUtil.parse(
                            parserWithOmittedFields(analyzer),
                            new String[] {"alpha", "beta", "probe", "discard"},
                            new String[] {"disabled", "empty", "title", "genre"},
                            new Occur[] {Occur.MUST, Occur.MUST, Occur.MUST, Occur.MUST_NOT},
                            analyzer);
            assertTrue(matches(query, analyzer, "title", "probe", "genre", "include"));
            assertFalse(matches(query, analyzer, "title", "probe", "genre", "discard"));
        }
    }

    public void testMisalignedQueryFieldAndFlagArraysAreRejected() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            expectThrows(
                    IllegalArgumentException.class,
                    () ->
                            AqpQueryParserUtil.parse(
                                    parser,
                                    "mars",
                                    new String[] {"title"},
                                    new Occur[0],
                                    analyzer));
            expectThrows(
                    IllegalArgumentException.class,
                    () ->
                            AqpQueryParserUtil.parse(
                                    parser,
                                    new String[] {"mars"},
                                    new String[] {"title", "body"},
                                    new Occur[] {Occur.MUST},
                                    analyzer));
            expectThrows(
                    IllegalArgumentException.class,
                    () ->
                            AqpQueryParserUtil.parse(
                                    parser,
                                    new String[] {"mars"},
                                    new String[] {"title"},
                                    new Occur[0],
                                    analyzer));
        }
    }

    public void testDequoteDistinguishesTypographicPairsAndLiteralSingleQuotes() {
        assertNull(AqpQueryParserUtil.dequote(null));
        assertEquals("\"", AqpQueryParserUtil.dequote("\""));
        assertEquals("", AqpQueryParserUtil.dequote("\"\""));
        assertEquals("mars", AqpQueryParserUtil.dequoteDoubleQuoted("„mars”"));
        assertEquals("mars", AqpQueryParserUtil.dequoteDoubleQuoted("“mars\""));
        assertEquals("\"mars”", AqpQueryParserUtil.dequoteDoubleQuoted("\"mars”"));
        assertEquals("'mars'", AqpQueryParserUtil.dequoteDoubleQuoted("'mars'"));
        assertEquals("mars", AqpQueryParserUtil.dequote("'mars'"));
        assertEquals("'mars\"", AqpQueryParserUtil.dequote("'mars\""));
        assertEquals("mars'", AqpQueryParserUtil.dequote("mars'"));
        assertEquals("\"mars", AqpQueryParserUtil.dequote("\"mars"));
        assertEquals("mars\"", AqpQueryParserUtil.dequote("mars\""));
        assertEquals("“mars", AqpQueryParserUtil.dequote("“mars"));
    }

    public void testLiteralEscapingPreservesPrefixAndSuffixAroundSyntax() {
        assertEquals("x\\+y\\-z", AqpQueryParserUtil.escape("x+y-z"));
        assertEquals(
                "science \\“nu\\:beta\\” done\\?",
                AqpQueryParserUtil.escape("science “nu:beta” done?"));
        assertEquals("ordinary", AqpQueryParserUtil.escape("ordinary"));
        assertEquals(
                "α\\\\\\!\\(\\)\\^\\[\\]\\]\\\"\\{\\}\\~\\*\\|\\&ω",
                AqpQueryParserUtil.escape("α\\!()^[]]\"{}~*|&ω"));
    }

    public void testNamedGrammarRejectsRecoveredSyntaxWithTheOriginalQueryInItsDiagnostic()
            throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = AqpStandardLuceneParser.init("StandardLuceneGrammar");
            parser.setAnalyzer(analyzer);
            String malformed = "title:(red AND";
            var error =
                    expectThrows(
                            QueryNodeParseException.class, () -> parser.parse(malformed, "body"));
            assertEquals(malformed, error.getQuery());
            assertEquals(
                    QueryParserMessages.INVALID_SYNTAX_CANNOT_PARSE,
                    error.getMessageObject().getKey());
            assertFalse(error.getMessageObject().getArguments()[1].toString().isBlank());

            assertTrue(matches(parser.parse("title:red", "body"), analyzer, "title", "red"));
        }
    }

    public void testAQueryContainingOnlyStopwordsMatchesNoDocuments() throws Exception {
        try (var analyzer = new EnglishAnalyzer()) {
            Query query = parser(analyzer).parse("the", "title");
            assertFalse(matches(query, analyzer, "title", "near the blue star"));
        }
    }

    public void testImplicitOperatorCanBeInspectedAfterChangingHowTermsMatch() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            parser.setDefaultOperator(Operator.OR);
            assertEquals(Operator.OR, parser.getDefaultOperator());
            assertTrue(matches(parser.parse("red planet", "title"), analyzer, "title", "red"));

            parser.setDefaultOperator(Operator.AND);
            assertEquals(Operator.AND, parser.getDefaultOperator());
            Query conjunction = parser.parse("red planet", "title");
            assertFalse(matches(conjunction, analyzer, "title", "red"));
            assertTrue(matches(conjunction, analyzer, "title", "red planet"));
        }
    }

    public void testNamedOptionsDistinguishMissingAndExplicitlyEmptyValues() throws Exception {
        var parser = AqpStandardLuceneParser.init();
        String option = "aqp.multiphrase.keep_one";
        assertNull(parser.getNamedParameter(option));

        parser.setNamedParameter(option, "");
        assertEquals("", parser.getNamedParameter(option));
        parser.setNamedParameter(option, "SYNONYM");
        assertEquals("SYNONYM", parser.getNamedParameter(option));
        assertNull(parser.getNamedParameter("unknownOption"));
    }

    public void testClearingMultiFieldsDropsThePreviousExpansionWithoutBreakingExplicitFields()
            throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = parser(analyzer);
            parser.setMultiFields(new String[] {"title", "abstract"});
            assertTrue(matches(parser.parse("planet", null), analyzer, "abstract", "planet"));

            parser.setMultiFields(null);
            assertArrayEquals(
                    new CharSequence[0],
                    parser.getQueryConfigHandler()
                            .get(StandardQueryConfigHandler.ConfigurationKeys.MULTI_FIELDS));
            assertEquals(
                    new TermQuery(new Term("title", "planet")), parser.parse("title:planet", null));
        }
    }

    public void testParserDiagnosticIdentifiesDedicatedAndDynamicallyLoadedGrammarImplementations()
            throws Exception {
        var dedicated = AqpStandardLuceneParser.init();
        var loadable = AqpStandardLuceneParser.init("StandardLuceneGrammar");
        assertTrue(
                dedicated.toString(),
                dedicated.toString().contains("StandardLuceneGrammarSyntaxParser"));
        assertTrue(
                loadable.toString(), loadable.toString().contains("AqpSyntaxParserLoadableImpl"));
    }

    public void testGroupedBooleanAlternativesMustSatisfyTheirOuterConstraint() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var query = parser(analyzer).parse("(red OR blue) AND planet", "title");
            assertTrue(matches(query, analyzer, "title", "blue planet"));
            assertFalse(matches(query, analyzer, "title", "red blue"));
            assertFalse(matches(query, analyzer, "title", "green planet"));
        }
    }

    public void testEmptyDefaultOperatorGroupIsRejectedBeforeQueryBuilding() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () -> new AqpDefopQueryNode(new ArrayList<>(), Operator.OR));
        assertTrue(error.getMessage(), error.getMessage().contains("at least one clause"));
    }

    public void testDefaultOrNodePreservesRequiredAndExcludedTermsWhenBuilt() throws Exception {
        var required =
                new ModifierQueryNode(new FieldQueryNode("title", "red", 0, 3), Modifier.MOD_REQ);
        var optional = new FieldQueryNode("title", "planet", 4, 10);
        var excluded =
                new ModifierQueryNode(
                        new FieldQueryNode("title", "blue", 11, 15), Modifier.MOD_NOT);
        var node =
                new AqpDefopQueryNode(
                        new ArrayList<>(List.<QueryNode>of(required, optional, excluded)),
                        Operator.OR);
        assertEquals("OR", node.getOperator());

        var query = new AqpAdsabsQueryTreeBuilder().build(node);
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "title", "red"));
            assertFalse(matches(query, analyzer, "title", "planet"));
            assertFalse(matches(query, analyzer, "title", "red planet blue"));
        }
    }

    public void testAnExtensionCanBoostDefaultOptionalOperandsWithoutBoostingRequiredOperands()
            throws Exception {
        var required =
                new ModifierQueryNode(new FieldQueryNode("title", "red", 0, 3), Modifier.MOD_REQ);
        var optional = new FieldQueryNode("title", "planet", 4, 10);
        var root =
                new AqpDefopQueryNode(
                        new ArrayList<>(List.<QueryNode>of(required, optional)), Operator.OR);
        var clauses = new ArrayList<QueryNode>();
        for (var clause : root.getChildren()) {
            if (clause instanceof ModifierQueryNode modifier
                    && modifier.getModifier() == Modifier.MOD_NONE) {
                clauses.add(new BoostQueryNode(modifier.getChild(), 5));
            } else {
                clauses.add(clause);
            }
        }
        root.set(clauses);
        var query = new AqpAdsabsQueryTreeBuilder().build(root);
        var ordinary =
                new AqpAdsabsQueryTreeBuilder()
                        .build(
                                new AqpDefopQueryNode(
                                        new ArrayList<>(
                                                List.<QueryNode>of(
                                                        new ModifierQueryNode(
                                                                new FieldQueryNode(
                                                                        "title", "red", 0, 3),
                                                                Modifier.MOD_REQ),
                                                        new FieldQueryNode(
                                                                "title", "planet", 4, 10))),
                                        Operator.OR));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var both = new MemoryIndex();
            both.addField("title", "red planet", analyzer);
            assertTrue(
                    "the optional match should receive the extension's boost",
                    both.search(query) > both.search(ordinary));
            assertFalse(
                    "boosting an optional operand must not make it sufficient",
                    matches(query, analyzer, "title", "planet"));
        }
    }

    public void testDefaultAndNodeRequiresEveryImplicitOperandWhenBuilt() throws Exception {
        var node =
                new AqpDefopQueryNode(
                        new ArrayList<>(
                                List.<QueryNode>of(
                                        new FieldQueryNode("title", "red", 0, 3),
                                        new FieldQueryNode("title", "planet", 4, 10))),
                        Operator.AND);
        var query = new AqpAdsabsQueryTreeBuilder().build(node);
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "title", "red planet"));
            assertFalse(matches(query, analyzer, "title", "red"));
            assertFalse(matches(query, analyzer, "title", "planet"));
        }
    }

    public void testCrossFieldSynonymsKeepBothFieldsSearchable() throws Exception {
        var alternatives =
                new AqpOrQueryNode(
                        List.of(
                                new FieldQueryNode("title", "quasar", 0, 6),
                                new FieldQueryNode("abstract", "qso", 0, 6)));
        alternatives.setTag(AqpQueryTreeBuilder.SYNONYMS, true);
        Query query = new AqpAdsabsQueryTreeBuilder().build(alternatives);
        assertTrue(query.toString(), query instanceof DisjunctionMaxQuery);

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "title", "quasar"));
            assertTrue(matches(query, analyzer, "abstract", "qso"));
            assertFalse(matches(query, analyzer, "title", "qso", "abstract", "quasar"));
        }
    }

    public void testSameFieldSynonymsAreScoredAsOneBlendedTerm() throws Exception {
        var alternatives =
                new AqpOrQueryNode(
                        List.of(
                                new FieldQueryNode("title", "quasar", 0, 6),
                                new FieldQueryNode("title", "qso", 0, 6)));
        alternatives.setTag(AqpQueryTreeBuilder.SYNONYMS, true);
        Query query = new AqpAdsabsQueryTreeBuilder().build(alternatives);
        assertTrue(query.toString(), query instanceof SynonymQuery);

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "title", "quasar"));
            assertTrue(matches(query, analyzer, "title", "qso"));
            assertFalse(matches(query, analyzer, "abstract", "quasar qso"));
        }
    }

    public void testStandardAnalyzerSynonymsMatchEitherSamePositionTerm() throws Exception {
        try (var analyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                var synonym = new Token("quasar", 0, 3);
                                synonym.setPositionIncrement(0);
                                return new TokenStreamComponents(
                                        reader -> {},
                                        new CannedTokenStream(new Token("qso", 0, 3), synonym));
                            }
                        };
                var indexed = new WhitespaceAnalyzer()) {
            var query = parser(analyzer).parse("qso", "title");
            assertTrue(matches(query, indexed, "title", "quasar"));
            assertTrue(matches(query, indexed, "title", "qso"));
            assertFalse(matches(query, indexed, "title", "pulsar"));
        }
    }

    public void testStandardBuilderRequiresTheSynonymGroupNotEveryExpandedTerm() throws Exception {
        // An extension expanding a required term can carry its modifier onto
        // each alternative. The synonym node still represents a disjunction.
        var first =
                new ModifierQueryNode(
                        new FieldQueryNode("title", "quasar", 0, 6), Modifier.MOD_REQ);
        var second =
                new ModifierQueryNode(new FieldQueryNode("title", "qso", 0, 6), Modifier.MOD_REQ);
        var requiredSynonyms =
                new ModifierQueryNode(
                        new GroupQueryNode(new SynonymQueryNode(List.of(first, second))),
                        Modifier.MOD_REQ);
        var requiredContext =
                new ModifierQueryNode(
                        new FieldQueryNode("title", "survey", 7, 13), Modifier.MOD_REQ);
        var query =
                new AqpStandardQueryTreeBuilder()
                        .build(new BooleanQueryNode(List.of(requiredSynonyms, requiredContext)));

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "title", "quasar survey"));
            assertTrue(matches(query, analyzer, "title", "qso survey"));
            assertFalse(matches(query, analyzer, "title", "quasar"));
            assertFalse(matches(query, analyzer, "title", "pulsar survey"));
        }
    }

    public void testOpaqueExtensionArgumentDoesNotBecomeASearchableClause() throws Exception {
        var group =
                new BooleanQueryNode(
                        List.of(
                                new OpaqueQueryNode("child#0", "metadata"),
                                new FieldQueryNode("title", "lensing", 0, 7)));
        var query = new AqpAdsabsQueryTreeBuilder().build(group);

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(query, analyzer, "title", "lensing"));
            assertFalse(matches(query, analyzer, "title", "metadata"));
        }
    }

    public void testLiteralOperandsBypassAnExtensionsQuotedOperandBuilder() throws Exception {
        var builder = new AqpAdsabsQueryTreeBuilder();
        builder.setBuilder(
                QuotedFieldQueryNode.class,
                node -> {
                    var quoted = (QuotedFieldQueryNode) node;
                    return new PrefixQuery(
                            new Term(quoted.getFieldAsString(), quoted.getTextAsString()));
                });
        var literal = builder.build(new AqpNonAnalyzedQueryNode("title", "lens", 0, 4));
        var quoted = builder.build(new QuotedFieldQueryNode("title", "lens", 0, 4));

        try (var analyzer = new WhitespaceAnalyzer()) {
            assertTrue(matches(literal, analyzer, "title", "lens"));
            assertFalse(matches(literal, analyzer, "title", "lensing"));
            assertTrue(matches(quoted, analyzer, "title", "lensing"));
        }
    }

    private static AqpQueryParser parser(Analyzer analyzer) throws QueryNodeException {
        var parser = AqpStandardLuceneParser.init();
        parser.setAnalyzer(analyzer);
        return parser;
    }

    private static AqpQueryParser parserWithOmittedFields(Analyzer analyzer)
            throws QueryNodeException {
        var parser = parser(analyzer);
        var builder = new AqpStandardQueryTreeBuilder();
        builder.setBuilder("disabled", node -> null);
        builder.setBuilder("empty", node -> new BooleanQuery.Builder().build());
        parser.setQueryBuilder(builder);
        return parser;
    }

    private static boolean matches(Query query, Analyzer analyzer, String... fieldsAndValues) {
        var index = new MemoryIndex();
        for (int i = 0; i < fieldsAndValues.length; i += 2) {
            index.addField(fieldsAndValues[i], fieldsAndValues[i + 1], analyzer);
        }
        return index.search(query) > 0;
    }
}
