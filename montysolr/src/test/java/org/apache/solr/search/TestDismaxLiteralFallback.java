package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.search.Query;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class TestDismaxLiteralFallback extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initFixture() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        SolrTestSetup.initCore(conf + "solrconfig.xml", conf + "schema.xml");

        assertU(
                adoc(
                        "id",
                        "93201",
                        "bibcode",
                        "bracket-literal-and-operator",
                        "keyword_facet",
                        "[asteroid",
                        "keyword_facet",
                        "OR"));
        assertU(
                adoc(
                        "id",
                        "93202",
                        "bibcode",
                        "bracket-literal-only",
                        "keyword_facet",
                        "[asteroid"));
        assertU(adoc("id", "93203", "bibcode", "operator-only", "keyword_facet", "OR"));

        assertU(adoc("id", "93211", "bibcode", "plus-comet-only", "keyword_facet", "pluscomet"));
        assertU(
                adoc(
                        "id",
                        "93212",
                        "bibcode",
                        "plus-comet-nebula",
                        "keyword_facet",
                        "pluscomet",
                        "keyword_facet",
                        "plusnebula"));
        assertU(adoc("id", "93213", "bibcode", "plus-nebula-only", "keyword_facet", "plusnebula"));

        assertU(adoc("id", "93221", "bibcode", "minus-comet-only", "keyword_facet", "minuscomet"));
        assertU(
                adoc(
                        "id",
                        "93222",
                        "bibcode",
                        "minus-asteroid-only",
                        "keyword_facet",
                        "minusasteroid"));
        assertU(
                adoc(
                        "id",
                        "93223",
                        "bibcode",
                        "minus-comet-asteroid",
                        "keyword_facet",
                        "minuscomet",
                        "keyword_facet",
                        "minusasteroid"));
        assertU(
                adoc(
                        "id",
                        "93224",
                        "bibcode",
                        "minus-excluded-by-nebula",
                        "keyword_facet",
                        "minuscomet",
                        "keyword_facet",
                        "minusasteroid",
                        "keyword_facet",
                        "minusnebula"));

        assertU(
                adoc(
                        "id",
                        "93231",
                        "bibcode",
                        "operator-both",
                        "keyword_facet",
                        "casecomet",
                        "keyword_facet",
                        "casenebula"));
        assertU(
                adoc(
                        "id",
                        "93233",
                        "bibcode",
                        "operator-comet-only",
                        "keyword_facet",
                        "casecomet"));
        assertU(
                adoc(
                        "id",
                        "93234",
                        "bibcode",
                        "operator-nebula-only",
                        "keyword_facet",
                        "casenebula"));
        assertU(
                adoc(
                        "id",
                        "93241",
                        "bibcode",
                        "alias-chain-target",
                        "keyword_facet",
                        "nestedprobe"));
        assertU(adoc("id", "93242", "bibcode", "alias-chain-decoy", "title", "nestedprobe"));
        assertU(adoc("id", "93243", "bibcode", "alias-case-target", "keyword_facet", "caseprobe"));
        assertU(adoc("id", "93244", "bibcode", "alias-case-decoy", "title", "caseprobe"));
        assertU(
                adoc(
                        "id",
                        "93245",
                        "bibcode",
                        "phrase-boost-target",
                        "title",
                        "boostcomet boostnebula"));
        assertU(
                adoc(
                        "id",
                        "93246",
                        "bibcode",
                        "phrase-boost-decoy",
                        "title",
                        "boostnebula boostcomet"));
        assertU(adoc("id", "93247", "bibcode", "and"));
        assertU(
                adoc(
                        "id",
                        "93248",
                        "bibcode",
                        "dismax-not-blocked",
                        "keyword_facet",
                        "notalpha",
                        "keyword_facet",
                        "notbeta",
                        "keyword_facet",
                        "notblocked"));
        assertU(
                adoc(
                        "id",
                        "93251",
                        "bibcode",
                        "dismax-not-both",
                        "keyword_facet",
                        "notalpha",
                        "keyword_facet",
                        "notbeta"));
        assertU(
                adoc(
                        "id",
                        "93252",
                        "bibcode",
                        "dismax-not-alpha-only",
                        "keyword_facet",
                        "notalpha"));
        assertU(adoc("id", "93253", "bibcode", "dismax-not-beta-only", "keyword_facet", "notbeta"));
        assertU(
                adoc(
                        "id",
                        "93260",
                        "bibcode",
                        "leading-wildcard-target",
                        "keyword_facet",
                        "leadingwildcardprobe"));
        assertU(
                adoc(
                        "id",
                        "93261",
                        "bibcode",
                        "leading-wildcard-decoy",
                        "keyword_facet",
                        "leadingwildcardother"));
        assertU(
                adoc(
                        "id",
                        "93249",
                        "bibcode",
                        "punctuated-stopword-target",
                        "keyword_facet",
                        "cursorseed",
                        "keyword_facet",
                        "THE."));
        assertU(
                adoc(
                        "id",
                        "93250",
                        "bibcode",
                        "punctuated-stopword-decoy",
                        "keyword_facet",
                        "cursorseed"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testNativeWildcardExtensionHonorsLeadingWildcardConfiguration() throws Exception {
        try (var request = req("q", "keyword_facet:*wildcardprobe", "qf", "keyword_facet")) {
            var parser =
                    new AqpExtendedDismaxQParser(
                            request.getParams().get("q"), null, request.getParams(), request) {
                        @Override
                        protected ExtendedSolrQueryParser createEdismaxQueryParser(
                                QParser owner, String field) {
                            var nativeExtension =
                                    new ExtendedSolrQueryParser(owner, field) {
                                        @Override
                                        protected Query getWildcardQuery(String field, String value)
                                                throws SyntaxError {
                                            var nativeParser =
                                                    new org.apache.lucene.queryparser.classic
                                                            .QueryParser(
                                                            field,
                                                            request.getSchema()
                                                                    .getFieldType(field)
                                                                    .getQueryAnalyzer());
                                            nativeParser.setAllowLeadingWildcard(
                                                    getAllowLeadingWildcard());
                                            try {
                                                return nativeParser.parse(value);
                                            } catch (
                                                    org.apache.lucene.queryparser.classic
                                                                    .ParseException
                                                            e) {
                                                throw new SyntaxError(e.getMessage());
                                            }
                                        }
                                    };
                            // The reusable native extension defaults to denying broad wildcards.
                            nativeExtension.setAllowLeadingWildcard(false);
                            return nativeExtension;
                        }
                    };

            assertEquals(Set.of("leading-wildcard-target"), hits(request, parser.getQuery()));
        }
    }

    public void testSplitMarksLiteralBracketSyntaxForFallbackEscaping() {
        try (var request = req("q", "keyword_facet:[asteroid OR", "qf", "keyword_facet")) {
            var clauses = parser(request).splitIntoClauses("keyword_facet:[asteroid OR", false);
            assertEquals(2, clauses.size());
            assertEquals("keyword_facet", clauses.getFirst().field);
            assertEquals("\\[asteroid", clauses.getFirst().val);
            assertTrue(clauses.getFirst().hasSpecialSyntax);
            assertEquals("OR", clauses.getLast().val);
            assertTrue(clauses.getLast().isBareWord());
        }
    }

    public void testEscapedFallbackMatchesPunctuatedLiteralBesideOperatorWord() throws Exception {
        try (var request =
                req(
                        "q",
                        "keyword_facet:[asteroid OR",
                        "qf",
                        "keyword_facet",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("bracket-literal-and-operator"),
                    hits(request, parser(request).getQuery()));
        }
    }

    public void testEscapedFallbackRetainsTheRequiredFieldedClause() throws Exception {
        try (var request =
                req(
                        "q",
                        "+keyword_facet:[asteroid OR",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("bracket-literal-and-operator", "bracket-literal-only"),
                    hits(request, parser(request).getQuery()));
        }
    }

    public void testUppercaseOrOverridesImplicitConjunctionButNotExplicitMinimumMatch()
            throws Exception {
        try (var request =
                req(
                        "q",
                        "casecomet OR casenebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("operator-both", "operator-comet-only", "operator-nebula-only"),
                    hits(request, parser(request).getQuery()));
        }
        try (var request =
                req(
                        "q",
                        "casecomet OR casenebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            assertEquals(Set.of("operator-both"), hits(request, parser(request).getQuery()));
        }
    }

    public void testPunctuationNormalizedStopwordDoesNotNarrowAnUnfieldedMatch() throws Exception {
        try (var request =
                req(
                        "q",
                        "cursorseed +THE.",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "mm",
                        "0%",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("punctuated-stopword-target", "punctuated-stopword-decoy"),
                    hits(request, parser(request).getQuery()));
        }
    }

    public void testUppercaseNotOverridesInheritedMinimumMatchForDisjunction() throws Exception {
        var localParams = new ModifiableSolrParams().set("mm", "100%");
        try (var request = req("qf", "keyword_facet", "q.op", "OR", "mm", "0%", "sow", "true")) {
            var parser =
                    new AqpExtendedDismaxQParser(
                            "notalpha notbeta NOT notblocked",
                            localParams,
                            request.getParams(),
                            request);
            assertEquals(
                    Set.of("dismax-not-both", "dismax-not-alpha-only", "dismax-not-beta-only"),
                    hits(request, parser.getQuery()));
        }
    }

    public void testExplicitPlusAndMinusKeepTheirOptionalTermsFromBecomingRequired()
            throws Exception {
        try (var request =
                req(
                        "q",
                        "+pluscomet plusnebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("plus-comet-only", "plus-comet-nebula"),
                    hits(request, parser(request).getQuery()));
        }
        try (var request =
                req(
                        "q",
                        "-minusnebula minuscomet minusasteroid",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("minus-comet-only", "minus-asteroid-only", "minus-comet-asteroid"),
                    hits(request, parser(request).getQuery()));
        }
    }

    public void testExplicitMinimumMatchStillAppliesAlongsideSignedClauses() throws Exception {
        try (var request =
                req(
                        "q",
                        "+pluscomet plusnebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            assertEquals(Set.of("plus-comet-nebula"), hits(request, parser(request).getQuery()));
        }
        try (var request =
                req(
                        "q",
                        "-minusnebula minuscomet minusasteroid",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "mm",
                        "100%",
                        "sow",
                        "true")) {
            assertEquals(Set.of("minus-comet-asteroid"), hits(request, parser(request).getQuery()));
        }
    }

    public void testLowercaseBooleanStopwordCannotStealTheFollowingRequiredClause()
            throws Exception {
        try (var request =
                req(
                        "q",
                        "and +and",
                        "qf",
                        "bibcode",
                        "q.op",
                        "OR",
                        "lowercaseOperators",
                        "false",
                        "sow",
                        "true")) {
            assertTrue(hits(request, parser(request).getQuery()).isEmpty());
        }
    }

    public void testLowercaseOrUsesTheVersionSensitiveDefaultWhenNotConfigured() throws Exception {
        try (var request =
                req(
                        "q",
                        "casecomet or casenebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "sow",
                        "true")) {
            assertEquals(Set.of("operator-both"), hits(request, parser(request).getQuery()));
        }
    }

    public void testLowercaseOrRelaxesTheDefaultConjunctionOnlyWhenEnabled() throws Exception {
        try (var request =
                req(
                        "q",
                        "casecomet or casenebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "lowercaseOperators",
                        "true",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("operator-both", "operator-comet-only", "operator-nebula-only"),
                    hits(request, parser(request).getQuery()));
        }
        try (var request =
                req(
                        "q",
                        "casecomet or casenebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "lowercaseOperators",
                        "false",
                        "sow",
                        "true")) {
            assertEquals(Set.of("operator-both"), hits(request, parser(request).getQuery()));
        }
    }

    public void testLowercaseFieldedOrHonorsTheLowercaseOperatorSwitch() throws Exception {
        String fieldedDisjunction = "keyword_facet:casecomet or keyword_facet:casenebula";
        try (var request =
                req(
                        "q",
                        fieldedDisjunction,
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "lowercaseOperators",
                        "true",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("operator-both", "operator-comet-only", "operator-nebula-only"),
                    hits(request, parser(request).getQuery()));
        }
        try (var request =
                req(
                        "q",
                        fieldedDisjunction,
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "lowercaseOperators",
                        "false",
                        "sow",
                        "true")) {
            assertEquals(Set.of("operator-both"), hits(request, parser(request).getQuery()));
        }
    }

    public void testFieldedPlusKeepsItsOptionalDisjunctOptional() throws Exception {
        try (var request =
                req(
                        "q",
                        "+keyword_facet:casecomet keyword_facet:casenebula",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "OR",
                        "sow",
                        "true")) {
            assertEquals(
                    Set.of("operator-both", "operator-comet-only"),
                    hits(request, parser(request).getQuery()));
        }
    }

    public void testFieldedMinusStillExcludesOnlyItsOperand() throws Exception {
        try (var request =
                req(
                        "q",
                        "-keyword_facet:casenebula OR keyword_facet:casecomet",
                        "qf",
                        "keyword_facet",
                        "q.op",
                        "AND",
                        "sow",
                        "true")) {
            assertEquals(Set.of("operator-comet-only"), hits(request, parser(request).getQuery()));
        }
    }

    public void testNamedFieldAliasesResolveThroughAnotherAlias() throws Exception {
        try (var request =
                req(
                        "q",
                        "outerAlias:nestedprobe",
                        "qf",
                        "bibcode",
                        "f.outerAlias.qf",
                        "innerAlias",
                        "f.innerAlias.qf",
                        "keyword_facet")) {
            assertEquals(Set.of("alias-chain-target"), hits(request, parser(request).getQuery()));
        }
    }

    public void testBlankRequestAliasDoesNotReplaceTheParsersConfiguredRoute() throws Exception {
        String text = "title:nestedprobe";
        try (var request = req("q", text, "qf", "title", "f.title.qf", " ")) {
            var parser =
                    new AqpExtendedDismaxQParser(text, null, request.getParams(), request) {
                        @Override
                        protected ExtendedSolrQueryParser createEdismaxQueryParser(
                                QParser owner, String field) {
                            var extended = super.createEdismaxQueryParser(owner, field);
                            extended.addAlias("title", 0f, Map.of("keyword_facet", 1f));
                            return extended;
                        }
                    };
            assertEquals(Set.of("alias-chain-target"), hits(request, parser.getQuery()));
        }
    }

    public void testNamedFieldAliasLookupPreservesFieldNameCase() throws Exception {
        try (var request =
                req(
                        "q",
                        "CaseAlias:caseprobe",
                        "qf",
                        "bibcode",
                        "f.CaseAlias.qf",
                        "keyword_facet")) {
            assertEquals(Set.of("alias-case-target"), hits(request, parser(request).getQuery()));
        }
        try (var request =
                req(
                        "q",
                        "casealias:caseprobe",
                        "qf",
                        "bibcode",
                        "f.CaseAlias.qf",
                        "keyword_facet")) {
            assertTrue(hits(request, parser(request).getQuery()).isEmpty());
        }
    }

    public void testPhraseFieldBoostRaisesExactPhraseAboveTermOnlyDecoy() throws Exception {
        try (var request = req("q", "boostcomet boostnebula", "qf", "title", "pf", "title^10")) {
            var searcher = request.getSearcher();
            var scoreByBibcode = new HashMap<String, Float>();
            for (var hit : searcher.search(parser(request).getQuery(), 10).scoreDocs) {
                scoreByBibcode.put(
                        searcher.storedFields().document(hit.doc).get("bibcode"), hit.score);
            }
            assertEquals(
                    Set.of("phrase-boost-target", "phrase-boost-decoy"), scoreByBibcode.keySet());
            assertTrue(
                    scoreByBibcode.get("phrase-boost-target")
                            > scoreByBibcode.get("phrase-boost-decoy"));
        }
    }

    private static AqpExtendedDismaxQParser parser(SolrQueryRequest request) {
        return new AqpExtendedDismaxQParser(
                request.getParams().get("q"), null, request.getParams(), request);
    }

    private static Set<String> hits(SolrQueryRequest request, Query query) throws Exception {
        var searcher = request.getSearcher();
        Set<String> matches = new HashSet<>();
        for (var hit : searcher.search(query, 20).scoreDocs) {
            matches.add(searcher.storedFields().document(hit.doc).get("bibcode"));
        }
        return matches;
    }
}
