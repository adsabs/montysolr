package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.util.List;

public class TestDismaxClauseBoundaries extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initFixture() throws Exception {
        SolrTestSetup.initCore("solrconfig.xml", "schema.xml");
        assertU(adoc("id", "79933", "bibcode", "dismax-triangulum", "title", "triangulum"));
        assertU(adoc("id", "79931", "bibcode", "dismax-andromeda", "title", "andromeda"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testSplitPreservesQuotedPhrasesAndEscapedWhitespace() {
        assertEquals(
                List.of("one", "\"two words\"", "three\\ four", "last"),
                AqpExtendedDismaxQParser.split("one \"two words\" three\\ four last", false));
        assertEquals(
                List.of("one", "\"two", "words\"", "last"),
                AqpExtendedDismaxQParser.split("one \"two words\" last", true));
    }

    public void testSplitDoesNotTreatAnInchMarkAsTheStartOfAPhrase() {
        assertEquals(
                List.of("5\"", "lens", "\"wide field\""),
                AqpExtendedDismaxQParser.split("5\" lens \"wide field\"", false));
    }

    public void testSplitRecoversFromUnbalancedQuotesAndKeepsTrailingBackslash() {
        assertEquals(
                List.of("one", "\"two", "three\\"),
                AqpExtendedDismaxQParser.split("one \"two three\\", false));
        assertEquals(List.of(), AqpExtendedDismaxQParser.split("", false));
    }

    public void testFieldRecognitionRequiresASchemaFieldAliasOrMagicField() {
        try (var request =
                req("q", "probe", "qf", "identifier", "f.report-name.v2.qf", "identifier")) {
            var parser = parser(request);
            assertEquals("identifier", field(parser, "(+identifier:probe"));
            assertEquals("report-name.v2", field(parser, "report-name.v2:probe"));
            assertEquals("_query_", field(parser, "_query_:{!term"));
            assertNull(field(parser, "unknown:probe"));
            assertNull(field(parser, "id: probe"));
            assertNull(field(parser, "id:"));
            assertNull(field(parser, ":probe"));
            assertNull(field(parser, "i d:probe"));
            assertNull(field(parser, "report@name:probe"));
            assertNull(field(parser, "@report-name.v2:probe"));
            assertNull(parser.getFieldName("id:probe", 8, 8));
        }
    }

    public void testDeclaredAliasCannotBypassFieldNameSyntax() {
        try (var request =
                req(
                        "q",
                        "probe",
                        "qf",
                        "title",
                        "f.@report.qf",
                        "title",
                        "f.report@name.qf",
                        "title",
                        "f.report-name.v2.qf",
                        "title")) {
            var parser = parser(request);
            assertNull(field(parser, "@report:probe"));
            assertNull(field(parser, "report@name:probe"));
            assertEquals("report-name.v2", field(parser, "-report-name.v2:probe"));
        }
    }

    public void testClauseSplittingKeepsSignsPhraseTextAndEscapedPayloads() {
        try (var request = req("q", "probe", "qf", "identifier", "uf", "id identifier")) {
            var clauses =
                    parser(request)
                            .splitIntoClauses("  +id:\"a b\"\t-identifier:c\\ d  tail\\", false);
            assertEquals(3, clauses.size());
            var phrase = clauses.getFirst();
            assertEquals('+', phrase.must);
            assertEquals("id", phrase.field);
            assertEquals("a b", phrase.val);
            assertTrue(phrase.isPhrase);
            assertTrue(phrase.hasWhitespace);
            assertFalse(phrase.hasSpecialSyntax);
            assertEquals('-', clauses.get(1).must);
            assertEquals("identifier", clauses.get(1).field);
            assertEquals("c\\ d", clauses.get(1).val);
            assertEquals("tail\\\\", clauses.getLast().val);
        }
    }

    public void testDetachedSignsBecomeLiteralsRatherThanModifiersOnTheNextTerm() {
        try (var request = req("q", "probe", "qf", "identifier")) {
            var clauses = parser(request).splitIntoClauses("+ cargo - fuel", false);
            assertEquals(
                    List.of("\\+", "cargo", "\\-", "fuel"),
                    clauses.stream().map(clause -> clause.val).toList());
            for (var clause : clauses) {
                assertEquals(
                        "detached signs do not require or prohibit " + clause.val, 0, clause.must);
            }
        }
    }

    public void testFinalSignWithoutAnOperandIsRetainedAsLiteralText() {
        try (var request = req("q", "probe", "qf", "identifier")) {
            var parser = parser(request);
            for (String sign : List.of("+", "-")) {
                var clauses = parser.splitIntoClauses("cargo " + sign, false);
                assertEquals(
                        List.of("cargo", "\\" + sign),
                        clauses.stream().map(clause -> clause.val).toList());
                assertEquals(0, clauses.getLast().must);
            }
        }
    }

    public void testWhitespaceAtEndOfInputDoesNotEmitAnotherClause() {
        try (var request = req("q", "probe", "qf", "identifier")) {
            var parser = parser(request);
            assertTrue(parser.splitIntoClauses(" \t\r\n", false).isEmpty());
            var clauses = parser.splitIntoClauses("id:probe \t\r\n", false);
            assertEquals(List.of("probe"), clauses.stream().map(clause -> clause.val).toList());
            assertEquals("id", clauses.getFirst().field);
        }
    }

    public void testDisallowedFieldLikeTextIsEscapedButMatchAllRemainsIntact() {
        try (var request = req("q", "probe", "qf", "identifier", "uf", "id")) {
            var clauses =
                    parser(request).splitIntoClauses("identifier:probe *:* id:allowed", false);
            assertEquals(3, clauses.size());
            assertNull(clauses.getFirst().field);
            assertEquals("identifier\\:probe", clauses.getFirst().raw);
            assertEquals("*:*", clauses.get(1).raw);
            assertEquals("id", clauses.getLast().field);
        }
    }

    public void testUnbalancedInputFallsBackToLiteralQuoteClauses() {
        try (var request = req("q", "probe", "qf", "identifier")) {
            var clauses = parser(request).splitIntoClauses("\"alpha beta", false);
            assertEquals(2, clauses.size());
            assertEquals("\\\"alpha", clauses.getFirst().val);
            assertFalse(clauses.getFirst().isPhrase);
            assertTrue(clauses.getFirst().hasSpecialSyntax);
            assertEquals("beta", clauses.getLast().val);
        }
    }

    public void testWildcardFieldAllowancesAndExclusionsAffectActualHits() throws Exception {
        for (String allowed : List.of("*", "tit*", "*itle", "title")) {
            assertTrue(allowed, triangulumScore("title:triangulum", allowed) > 0);
        }
        for (String denied : List.of("id", "tit* -*itle", "* -tit*", "* -*itle", "title -title")) {
            assertEquals(denied, 0f, triangulumScore("title:triangulum", denied), 0f);
        }
    }

    public void testUserFieldsExplicitlyAllowNestedQueryParsers() throws Exception {
        String nestedQuery = "_query_:{!term f=title}triangulum";

        assertEquals(0f, triangulumScore(nestedQuery, "title"), 0f);
        assertEquals(
                "a wildcard field allowance is not explicit permission for a nested query",
                0f,
                triangulumScore(nestedQuery, "*"),
                0f);
        assertTrue(triangulumScore(nestedQuery, "_query_") > 0);
    }

    public void testMostSpecificFieldBoostAndUserSpecifiedBoostWin() throws Exception {
        float unboosted = triangulumScore("title:triangulum", "title");
        assertTrue(unboosted > 0);
        String overlapping = "*^2 ti*^3 *itle^5";
        assertEquals(unboosted * 5, triangulumScore("title:triangulum", overlapping), 0.00001f);
        assertEquals(
                unboosted * 7,
                triangulumScore("title:triangulum", overlapping + " title^7"),
                0.00001f);
        assertEquals(unboosted * 11, triangulumScore("title:triangulum^11", overlapping), 0.00001f);
    }

    public void testOnlyInteriorLowercaseOperatorsAreRebuiltAsBooleanOperators() {
        try (var request = req("q", "probe", "qf", "title")) {
            var parser = parser(request);
            var clauses = parser.splitIntoClauses("or probe and candidate or and", false);

            assertEquals(
                    List.of("or", "probe", "AND", "candidate", "OR", "and"),
                    List.of(parser.rebuildUserQuery(clauses, true).strip().split("\\s+")));
            assertEquals(
                    List.of("or", "probe", "and", "candidate", "or", "and"),
                    List.of(parser.rebuildUserQuery(clauses, false).strip().split("\\s+")));
        }
    }

    public void testFieldNameCannotReadTheValuePastTheEndOfItsClause() {
        try (var request = req("q", "probe", "qf", "title")) {
            var parser = parser(request);
            String text = "noise +(title:probe)";
            int begin = text.indexOf('+');
            int value = text.indexOf(':') + 1;

            assertNull(parser.getFieldName(text, begin, value));
            assertEquals("title", parser.getFieldName(text, begin, value + 1));
        }
    }

    public void testDeployedRequestWithATrailingFieldColonDoesNotMatchEverything() {
        assertQ(
                req(
                        "defType",
                        "adismax",
                        "q",
                        "title:",
                        "qf",
                        "abstract",
                        "uf",
                        "title",
                        "fl",
                        "bibcode"),
                "//*[@numFound='0']");
    }

    public void testUnrelatedWildcardExclusionsDoNotBlockTheAllowedField() throws Exception {
        float exact = triangulumScore("title:triangulum", "title");
        assertTrue(exact > 0);
        assertEquals(exact, triangulumScore("title:triangulum", "* -other* -*other"), 0.00001f);
        assertEquals(0f, triangulumScore("title:triangulum", "other* *other"), 0f);
    }

    public void testEmptyBoostParameterArraysAreNotActiveBoosts() {
        try (var request = req("q", "triangulum", "qf", "title")) {
            var overrides =
                    new ModifiableSolrParams().set("bq", new String[0]).set("boost", new String[0]);
            var empty =
                    new AqpExtendedDismaxQParser.ExtendedDismaxConfiguration(
                            overrides, request.getParams(), request);
            assertFalse(empty.hasBoostParams());
            assertFalse(empty.hasMultiplicativeBoosts());

            overrides.set("bq", "title:triangulum").set("boost", "2");
            var supplied =
                    new AqpExtendedDismaxQParser.ExtendedDismaxConfiguration(
                            overrides, request.getParams(), request);
            assertTrue(supplied.hasBoostParams());
            assertTrue(supplied.hasMultiplicativeBoosts());
        }
    }

    public void testExplicitOperatorsOverrideMinimumMatchInheritedFromLocalParams()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "79935",
                        "bibcode",
                        "dismax-operator-required",
                        "title",
                        "meridianmarker capellamarker"));
        assertU(
                adoc(
                        "id",
                        "79936",
                        "bibcode",
                        "dismax-operator-prohibited",
                        "title",
                        "meridianmarker"));
        assertU(commit("waitSearcher", "true"));
        try {
            var localParams = new ModifiableSolrParams().set("mm", "100%");
            try (var request = req("qf", "title", "q.op", "OR", "sow", "true")) {
                var required =
                        new AqpExtendedDismaxQParser(
                                "meridianmarker +capellamarker occultationmarker",
                                localParams,
                                request.getParams(),
                                request);
                assertEquals(1, request.getSearcher().count(required.getQuery()));

                var prohibited =
                        new AqpExtendedDismaxQParser(
                                "meridianmarker -capellamarker occultationmarker",
                                localParams,
                                request.getParams(),
                                request);
                assertEquals(1, request.getSearcher().count(prohibited.getQuery()));

                var unmodified =
                        new AqpExtendedDismaxQParser(
                                "meridianmarker occultationmarker",
                                localParams,
                                request.getParams(),
                                request);
                assertEquals(0, request.getSearcher().count(unmodified.getQuery()));
            }
        } finally {
            assertU(delI("79935"));
            assertU(delI("79936"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testPluginOnlyUsesMinimumMatchDefaultWhenTheRequestOmitsIt() throws Exception {
        var defaults = new NamedList<String>();
        defaults.add("df", "title");
        defaults.add("mm", "100%");
        var options = new NamedList<Object>();
        options.add("defaults", defaults);
        var plugin = new AqpExtendedDismaxQParserPlugin();
        plugin.init(options);
        String input = "triangulum andromeda";
        try (var inherited = req("qf", "title", "q.op", "OR", "sow", "true");
                var explicit = req("qf", "title", "q.op", "OR", "sow", "true", "mm", "1")) {
            var required =
                    plugin.createParser(input, null, inherited.getParams(), inherited).getQuery();
            assertEquals(0, inherited.getSearcher().count(required));

            var relaxed =
                    plugin.createParser(input, null, explicit.getParams(), explicit).getQuery();
            assertEquals(2, explicit.getSearcher().count(relaxed));
        }
    }

    private static float triangulumScore(String query, String userFields) throws Exception {
        try (var request = req("q", query, "qf", "abstract", "uf", userFields)) {
            var searcher = request.getSearcher();
            var hits = searcher.search(parser(request).parse(), 10).scoreDocs;
            if (hits.length == 0) {
                return 0f;
            }
            assertEquals(1, hits.length);
            assertEquals(
                    "dismax-triangulum",
                    searcher.storedFields().document(hits[0].doc).get("bibcode"));
            return hits[0].score;
        }
    }

    private static AqpExtendedDismaxQParser parser(SolrQueryRequest request) {
        return new AqpExtendedDismaxQParser(
                request.getParams().get("q"), null, request.getParams(), request);
    }

    private static String field(AqpExtendedDismaxQParser parser, String source) {
        return parser.getFieldName(source, 0, source.length());
    }
}
