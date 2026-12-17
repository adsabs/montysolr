package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.function.FunctionQuery;
import org.apache.lucene.queries.function.ValueSource;
import org.apache.lucene.queries.spans.SpanPositionRangeQuery;
import org.apache.lucene.queryparser.flexible.aqp.NestedParseException;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpWhiteSpacedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor.OriginalInput;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpUnfieldedSearchProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestAqpFunctionArgumentModes extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initFunctionArgumentFixture() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/solrconfig-citation-cache-docvalues.xml",
                "solr/collection1/conf/schema-citation-cache-docvalues.xml");
        assertU(adoc("id", "one", "identifier", "alpha", "singleIdentifier", "7"));
        assertU(adoc("id", "two", "identifier", "beta", "singleIdentifier", "11"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testPositionalScalarThenDereferencedFunctionValueSource() throws Exception {
        try (var request = req("$constant", "sum(5,2)")) {
            var parser = parser(request, "3", "$constant");
            assertEquals(3, parser.parseInt());
            assertTrue(parser.hasMoreArguments());

            var remaining = parser.parseValueSourceList();
            assertEquals(1, remaining.size());
            assertEquals(
                    Map.of("one", 7f, "two", 7f),
                    scores(request, new FunctionQuery(remaining.getFirst())));
            assertFalse(parser.hasMoreArguments());
            assertTrue(parser.parseValueSourceList().isEmpty());
        }
    }

    public void testDereferencedFunctionEnablesAllSourcesOnASingleSourceDelegate()
            throws Exception {
        try (var request = req("$vector", "2,3")) {
            var parser =
                    new AqpFunctionQParser("", null, request.getParams(), request) {
                        @Override
                        public QParser subQuery(String input, String type) throws SyntaxError {
                            var delegate = (FunctionQParser) super.subQuery(input, type);
                            // A delegated parser may normally be configured to consume just one
                            // source.
                            delegate.setParseMultipleSources(false);
                            return delegate;
                        }
                    };
            parser.setQueryNode(
                    new AqpFunctionQueryNode(
                            "function", null, List.of(new OriginalInput("$vector", 0, 7))));
            var source = parser.parseValueSourceList().getFirst();
            var leaf = request.getSearcher().getIndexReader().leaves().getFirst();
            var components = new double[2];
            source.getValues(Map.of(), leaf).doubleVal(0, components);
            assertArrayEquals(new double[] {2, 3}, components, 0d);
        }
    }

    public void testPublicPosFunctionSplitsNestedQueryAndPositionArgument() throws Exception {
        try (var request = req("defType", "lucene", "q.op", "AND")) {
            Query query = adsQuery(request, "pos({!term f=identifier v=alpha},1)");

            assertTrue(query.toString(), query instanceof SpanPositionRangeQuery);
            assertTrue(query.toString(), query.toString().contains("identifier:alpha"));
        }
    }

    public void testPublicFunctionValueSourcesConsumeCommaSeparatedArguments() throws Exception {
        try (var request = req("defType", "lucene", "q.op", "AND", "$adjust", "sum(1,1)")) {
            Query query = adsQuery(request, "sum(singleIdentifier,$adjust)");

            assertEquals(Map.of("one", 9f, "two", 13f), scores(request, query));
        }
    }

    public void testDereferencedFilterProvidesAValueOnlyToMatchingDocuments() throws Exception {
        try (var request = req("$selector", "{!term f=id}one")) {
            var remaining = parser(request, "$selector").parseValueSourceList();
            var scored = scores(request, new FunctionQuery(remaining.getFirst()));
            assertTrue(scored.toString(), scored.get("one") > 0);
            assertEquals(0f, scored.get("two"), 0f);
        }
    }

    public void testNestedQueriesConsumeArgumentsInOrderAndRejectExhaustion() throws Exception {
        try (var request = req("defType", "lucene")) {
            var parser = parser(request, "{!term f=id v=one}", "{!term f=id v=two}");

            Query first = parser.parseNestedQuery();
            assertEquals(Set.of("one"), scores(request, first).keySet());
            assertTrue(parser.hasMoreArguments());

            Query second = parser.parseNestedQuery();
            assertEquals(Set.of("two"), scores(request, second).keySet());
            assertFalse(parser.hasMoreArguments());

            NestedParseException exhausted =
                    expectThrows(NestedParseException.class, parser::parseNestedQuery);
            assertTrue(
                    exhausted.getMessage(), exhausted.getMessage().contains("none is available"));
        }
    }

    public void testSequentialSubqueriesDoNotAccumulateRecursionDepth() throws Exception {
        try (var request = req("defType", "lucene")) {
            var arguments = new String[101];
            for (int i = 0; i < arguments.length; i++) {
                arguments[i] = "{!term f=id v=" + (i % 2 == 0 ? "one" : "two") + "}";
            }
            var parser = parser(request, arguments);

            for (int i = 0; i < arguments.length; i++) {
                assertEquals(
                        "nested argument " + i,
                        new TermQuery(new Term("id", i % 2 == 0 ? "one" : "two")),
                        parser.parseNestedQuery());
            }
            assertFalse(parser.hasMoreArguments());
        }
    }

    public void testDelegatedQueryParsersSelectTheExpectedIndexedValue() throws Exception {
        try (var request = req("defType", "lucene", "q.op", "AND", "df", "identifier")) {
            var inputs =
                    Map.of(
                            "lucene", "identifier:alpha",
                            "prefix", "{!f=identifier}al",
                            "field", "{!f=identifier}alpha",
                            "raw", "{!f=identifier}alpha",
                            "query", "{!v='identifier:alpha'}",
                            "dismax", "{!qf=identifier}alpha",
                            "edismax", "{!qf=identifier}alpha");
            for (var input : inputs.entrySet()) {
                Query query = delegatedQuery(request, input.getKey(), input.getValue());
                assertEquals(input.getKey(), Set.of("one"), scores(request, query).keySet());
            }
        }
    }

    public void testFunctionRangeAliasFiltersUsingItsDelegatedNumericField() throws Exception {
        try (var request = req("defType", "lucene", "q.op", "AND")) {
            Query query = adsQuery(request, "frange({!l=8 u=12}singleIdentifier)");
            assertEquals(Set.of("two"), scores(request, query).keySet());
        }
    }

    public void testDelegatedBoostParserMultipliesTheNestedQueryScore() throws Exception {
        try (var request = req("defType", "lucene", "q.op", "AND")) {
            var ordinary = scores(request, delegatedQuery(request, "lucene", "identifier:alpha"));
            var boosted =
                    scores(request, delegatedQuery(request, "boost", "{!b=2}identifier:alpha"));
            assertEquals(Set.of("one"), ordinary.keySet());
            assertEquals(ordinary.keySet(), boosted.keySet());
            assertTrue(ordinary.get("one") > 0);
            assertEquals(ordinary.get("one") * 2f, boosted.get("one"), 0.00001f);
        }
    }

    public void testTwoWordGroupedQueryUsesConfiguredFieldsWithoutAnAuthorIndex() throws Exception {
        try (var request = req("qf", "identifier", "q.op", "OR", "mm", "0%", "sow", "true")) {
            var config = new AqpAdsabsQueryConfigHandler();
            config.set(
                    AqpAdsabsQueryConfigHandler.ConfigurationKeys.UNFIELDED_SEARCH_FIELD,
                    "unfielded_search");
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST)
                    .setRequest(request);
            var builders =
                    config.get(
                            AqpAdsabsQueryConfigHandler.ConfigurationKeys
                                    .FUNCTION_QUERY_BUILDER_CONFIG);
            builders.setBuilder(
                    "edismax_combined_aqp",
                    node -> {
                        var input = ((AqpFunctionQueryNode) node).getFuncValues().getFirst().value;
                        try {
                            return QParser.getParser(input, "edismax", request).getQuery();
                        } catch (SyntaxError error) {
                            throw new QueryNodeException(error);
                        }
                    });

            var processor = new AqpUnfieldedSearchProcessor();
            processor.setQueryConfigHandler(config);
            var words = new AqpWhiteSpacedQueryNode("unfielded_search", "alpha beta", 0, 10);
            var routed = (AqpFunctionQueryNode) processor.process(words);
            var query = (Query) routed.getBuilder().build(routed);
            assertEquals(Set.of("one", "two"), scores(request, query).keySet());
        }
    }

    public void testTopnAcceptsOneResultAndUsesAnExplicitSortArgument() throws Exception {
        try (var request = req("defType", "lucene", "q.op", "AND")) {
            Query query = adsQuery(request, "topn(1,{!lucene v='id:one OR id:two'},\"id desc\")");

            assertEquals(Set.of("two"), scores(request, query).keySet());
        }
    }

    public void testTopnRejectsAnEmptyDelegatedDismaxQuery() {
        try (var request = req("defType", "lucene", "q.op", "AND", "qf", "identifier")) {
            var error =
                    expectThrows(
                            SyntaxError.class, () -> adsQuery(request, "topn(1,{!edismax v=''})"));
            assertTrue(error.getMessage(), error.getMessage().contains("This query is empty"));
        }
    }

    public void testTopnRejectsAZeroResultLimit() {
        try (var request = req("defType", "lucene", "q.op", "AND")) {
            var error =
                    expectThrows(
                            SyntaxError.class, () -> adsQuery(request, "topn(0,{!term f=id}one)"));
            assertTrue(error.getMessage(), error.getMessage().contains("positive number"));
        }
    }

    private static Query delegatedQuery(SolrQueryRequest request, String type, String input)
            throws SyntaxError {
        // Some names also identify value-source functions; exercise the query parser registry
        // directly.
        var nested = new AqpFunctionQParser(input, null, request.getParams(), request);
        return AqpAdsabsSubQueryProvider.parsers.get(type).parse(nested);
    }

    private static Query adsQuery(SolrQueryRequest request, String syntax) throws SyntaxError {
        var plugin = new AdsQParserPlugin();
        plugin.init(new NamedList<>());
        return plugin.createParser(syntax, null, request.getParams(), request).getQuery();
    }

    private static AqpFunctionQParser parser(SolrQueryRequest request, String... arguments)
            throws Exception {
        var parser = new AqpFunctionQParser("", null, request.getParams(), request);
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
