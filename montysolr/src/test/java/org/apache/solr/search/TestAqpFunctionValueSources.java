package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.function.FunctionQuery;
import org.apache.lucene.queries.function.ValueSource;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor.OriginalInput;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class TestAqpFunctionValueSources extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initFunctionFixture() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/solrconfig-citation-cache-docvalues.xml",
                "solr/collection1/conf/schema-citation-cache-docvalues.xml");
        assertU(adoc("id", "one", "identifier", "alpha", "singleIdentifier", "7"));
        assertU(adoc("id", "two", "identifier", "beta", "singleIdentifier", "11"));
        assertU(adoc("id", "mixed", "identifier", "alpha”", "identifier", "alph*"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testNumericFieldArgumentUsesEachDocumentsValue() throws Exception {
        try (var request = req("test")) {
            ValueSource field =
                    parser(request, "singleIdentifier").parseValueSourceList().getFirst();
            assertEquals(
                    Map.of("one", 7f, "two", 11f, "mixed", 0f),
                    scores(request, new FunctionQuery(field)));
        }
    }

    public void testParameterCanResolveEitherAFunctionOrAQueryBasedValue() throws Exception {
        try (var request = req("$constant", "sum(5,2)", "$filter", "{!term f=id}one")) {
            var sources = parser(request, "$constant", "$filter").parseValueSourceList();
            assertEquals(2, sources.size());
            assertEquals(
                    Map.of("one", 7f, "two", 7f, "mixed", 7f),
                    scores(request, new FunctionQuery(sources.getFirst())));

            var queryScores = scores(request, new FunctionQuery(sources.getLast()));
            assertEquals(Set.of("one", "two", "mixed"), queryScores.keySet());
            assertTrue(queryScores.toString(), queryScores.get("one") > 0f);
            assertEquals(0f, queryScores.get("two"), 0f);
            assertEquals(0f, queryScores.get("mixed"), 0f);
        }
    }

    public void testMissingParameterReportsTheNameInsteadOfConstructingAValueSource()
            throws Exception {
        try (var request = req("$present", "7")) {
            var source = parser(request, "$absentScore");
            var error = expectThrows(SyntaxError.class, source::parseValueSourceList);

            assertTrue(
                    error.getMessage(), error.getMessage().contains("Missing param $absentScore"));
        }
    }

    public void testDelegatedNumericParameterRetainsLongPrecisionInsteadOfUsingAFloatScore()
            throws Exception {
        long identifier = 9_007_199_254_740_993L;
        try (var request = req("$identifier", Long.toString(identifier))) {
            var source = parser(request, "$identifier").parseValueSourceList().getFirst();
            var searcher = request.getSearcher();
            var context = ValueSource.newContext(searcher);
            source.createWeight(context, searcher);
            var leaf = searcher.getIndexReader().leaves().getFirst();

            assertEquals(identifier, source.getValues(context, leaf).longVal(0));
        }
    }

    public void testOmittedDelegatedQueryRemainsAbsent() throws Exception {
        try (var request = req("test")) {
            var parser = new AqpFunctionQParser("", null, request.getParams(), request);
            var delegated = parser.subQuery(null, "lucene");
            assertNull(delegated.getString());
            assertNull(delegated.getQuery());
        }
    }

    public void testSubqueryDepthBoundaryRejectsTheNextNestedParser() throws Exception {
        try (var request = req("test")) {
            var lastAllowed = parser(request, "id:one");
            lastAllowed.recurseCount = 99;
            assertEquals(Set.of("one"), scores(request, lastAllowed.parseNestedQuery()).keySet());

            var overLimit = parser(request, "id:one");
            overLimit.recurseCount = 100;
            var error = expectThrows(SyntaxError.class, overLimit::parseNestedQuery);
            assertTrue(error.getMessage(), error.getMessage().contains("Infinite Recursion"));
        }
    }

    public void testTypographicNormalizationStopsAtTheNestedQueryDepthLimit() throws Exception {
        try (var request = req("test")) {
            var withinLimit = parser(request, "identifier:„alpha“ AND id:one");
            withinLimit.recurseCount = 98;
            assertEquals(Set.of("one"), scores(request, withinLimit.parseNestedQuery()).keySet());

            var overLimit = parser(request, "identifier:„alpha“ AND id:one");
            overLimit.recurseCount = 99;
            var error = expectThrows(SyntaxError.class, overLimit::parseNestedQuery);
            assertTrue(error.getMessage(), error.getMessage().contains("nested query values"));
        }
    }

    public void testNestedParserReceivesTheCompleteLocalParameterExpression() throws Exception {
        try (var request = req("requestedId", "two")) {
            Query query = parser(request, " {!term f=id v=$requestedId} ").parseNestedQuery();
            assertEquals(new TermQuery(new Term("id", "two")), query);
            assertEquals(Set.of("two"), scores(request, query).keySet());
        }
    }

    public void testTypographicQuotesPreserveALiteralAsteriskInNestedLuceneQuery()
            throws Exception {
        try (var request = req("defType", "lucene")) {
            Query query = parser(request, "identifier:„alph*“").parseNestedQuery();
            assertEquals(Set.of("mixed"), scores(request, query).keySet());
        }
    }

    public void testTypographicQuoteInsideLocalHeaderCountsTowardNormalizationDepth()
            throws Exception {
        try (var request = req("defType", "lucene")) {
            var parser = parser(request, "id:one OR {!lucene v='identifier:„alpha“'}");
            parser.recurseCount = 98;
            var error = expectThrows(SyntaxError.class, parser::parseNestedQuery);

            assertTrue(error.getMessage(), error.getMessage().contains("nested query values"));
        }
    }

    public void testNestedLuceneQueryNormalizesTypographicQuoteInLocalParams() throws Exception {
        try (var request = req("defType", "lucene")) {
            Query query =
                    parser(request, "{!type=lucene df=identifier v='„alpha“'}").parseNestedQuery();
            var matches = scores(request, query);
            assertEquals(Set.of("one"), matches.keySet());
            assertTrue(matches.get("one") > 0f);
        }
    }

    public void testNormalizingAPhraseDoesNotExpandAdjacentLocalParameterReferences()
            throws Exception {
        try (var request = req("defType", "lucene", "selected", "two")) {
            var function = new AqpFunctionQParser("", null, request.getParams(), request);
            var delegated =
                    function.subQuery("identifier:„alpha“ OR {!term f=id v=$selected}", null);

            assertEquals("identifier:\"alpha\" OR {!term f=id v=$selected}", delegated.getString());
            assertEquals(Set.of("one", "two"), scores(request, delegated.getQuery()).keySet());
        }
    }

    public void testAlreadyQuotedNestedLocalValueKeepsItsParameterReference() throws Exception {
        try (var request = req("defType", "lucene", "selected", "\"alpha”\"")) {
            var function = new AqpFunctionQParser("", null, request.getParams(), request);
            String input = "id:one OR {!lucene df=identifier v=$selected}";
            var delegated = function.subQuery(input, null);

            // The typographic character is literal inside ASCII quotes. The nested
            // value needs no rewrite, so its parameter reference stays deferred.
            assertEquals(input, delegated.getString());
            assertEquals(Set.of("one", "mixed"), scores(request, delegated.getQuery()).keySet());
        }
    }

    public void testDelegatedParserExposesNormalizedQueryInItsLocalValue() throws Exception {
        try (var request = req("defType", "lucene")) {
            var function = new AqpFunctionQParser("", null, request.getParams(), request);
            var delegated = function.subQuery("{!lucene df=identifier v='„alph*“'}", null);

            assertEquals("\"alph*\"", delegated.getLocalParams().get(QueryParsing.V));
            assertEquals("identifier", delegated.getLocalParams().get("df"));
            assertEquals(Set.of("mixed"), scores(request, delegated.getQuery()).keySet());
        }
    }

    public void testParameterValueSourceNormalizesItsNestedQueryAndScoresMatches()
            throws Exception {
        try (var request =
                req(
                        "defType",
                        "lucene",
                        "$quotedQuery",
                        "{!type=lucene df=identifier v='„alpha“'}")) {
            ValueSource source = parser(request, "$quotedQuery").parseValueSourceList().getFirst();
            var matches = scores(request, new FunctionQuery(source));
            assertTrue(matches.get("one") > 0f);
            assertEquals(0f, matches.get("two"), 0f);
            assertEquals(0f, matches.get("mixed"), 0f);
        }
    }

    public void testDelegatedLocalHeaderKeepsItsImplicitTrailingValue() throws Exception {
        try (var request = req("innerSpec", "{!lucene df=identifier}alpha")) {
            var function = new AqpFunctionQParser("", null, request.getParams(), request);
            var delegated = function.subQuery("{!lucene v=$innerSpec}", "lucene");
            var query = QParser.getParser(delegated.getString(), "lucene", request).getQuery();

            assertEquals(Set.of("one"), scores(request, query).keySet());
        }
    }

    public void testDelegatedLocalHeaderPreservesTheDefaultFieldWhenNormalizingItsValue()
            throws Exception {
        try (var request = req("innerSpec", "{!lucene df=identifier v='„alpha“'}")) {
            var parser = new AqpFunctionQParser("", null, request.getParams(), request);
            var delegated = parser.subQuery("{!lucene v=$innerSpec}", "lucene");
            var inner = QParser.getParser(delegated.getString(), "lucene", request).getQuery();

            assertEquals(Set.of("one"), scores(request, inner).keySet());
        }
    }

    public void testDelegatedLocalHeaderRetainsTheDefaultFieldWithAMissingOptionalValue()
            throws Exception {
        try (var request =
                req("innerSpec", "{!lucene df=identifier df=$missingField v='„alpha“'}")) {
            var parser = new AqpFunctionQParser("", null, request.getParams(), request);
            var delegated = parser.subQuery("{!lucene v=$innerSpec}", "lucene");
            var inner = QParser.getParser(delegated.getString(), "lucene", request).getQuery();

            assertEquals(Set.of("one"), scores(request, inner).keySet());
        }
    }

    public void testExplicitLocalValueAndMixedQuoteSyntaxKeepTheirMeaning() throws Exception {
        try (var request = req("defType", "lucene")) {
            Query explicit = parser(request, "{!term f=id v=two}").parseNestedQuery();
            assertEquals(Set.of("two"), scores(request, explicit).keySet());

            Query mixed = parser(request, "identifier:\"alpha”\"").parseNestedQuery();
            assertEquals(Set.of("mixed"), scores(request, mixed).keySet());
        }
    }

    public void testMalformedNestedArgumentsAreRejected() throws Exception {
        try (var request = req("defType", "lucene")) {
            SyntaxError malformed =
                    expectThrows(
                            SyntaxError.class,
                            () -> parser(request, "identifier:„unterminated").parseNestedQuery());
            assertTrue(malformed.getMessage(), malformed.getMessage().contains("unterminated"));
        }
    }

    public void testLiteralAndNumericValueSourcesDoNotRequireASchema() throws Exception {
        var sources = parser(null, "'literal'", "7", "notAField").parseValueSourceList();
        assertEquals("'literal'", sources.get(0).getValues(Map.of(), null).strVal(0));
        assertEquals(7f, sources.get(1).getValues(Map.of(), null).floatVal(0), 0f);
        assertEquals("notAField", sources.get(2).getValues(Map.of(), null).strVal(0));
    }

    public void testQuotedValueSourcesRemainLiteralsWithALiveSchema() throws Exception {
        try (var request = req("test")) {
            String doubleQuoted = "\"literal text\"";
            String singleQuoted = "'quoted material'";
            var sources =
                    parser(request, doubleQuoted, singleQuoted, "singleIdentifier")
                            .parseValueSourceList();

            assertEquals(doubleQuoted, sources.get(0).getValues(Map.of(), null).strVal(0));
            assertEquals(singleQuoted, sources.get(1).getValues(Map.of(), null).strVal(0));
            assertEquals(
                    Map.of("one", 7f, "two", 11f, "mixed", 0f),
                    scores(request, new FunctionQuery(sources.get(2))));
        }
    }

    private static AqpFunctionQParser parser(SolrQueryRequest request, String... arguments)
            throws Exception {
        var parser =
                new AqpFunctionQParser(
                        "", null, request == null ? params() : request.getParams(), request);
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "function",
                        null,
                        Arrays.stream(arguments)
                                .map(value -> new OriginalInput(value, 0, value.length()))
                                .toList()));
        return parser;
    }

    private static Map<String, Float> scores(SolrQueryRequest request, Query query)
            throws Exception {
        var searcher = request.getSearcher();
        Map<String, Float> result = new HashMap<>();
        for (var hit : searcher.search(query, 8).scoreDocs) {
            result.put(searcher.storedFields().document(hit.doc).get("id"), hit.score);
        }
        return result;
    }
}
