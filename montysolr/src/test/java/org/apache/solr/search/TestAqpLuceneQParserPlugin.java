/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.solr.search;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.MontySolrSetup;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpExtendedLuceneParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpExtendedLuceneQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler.ConfigurationKeys;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessorImpl;
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.standard.processors.MultiFieldQueryNodeProcessor;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.SecondOrderCollectorTopN;
import org.apache.lucene.search.SecondOrderQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.params.CommonParams;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class TestAqpLuceneQParserPlugin extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-minimal.xml";

        configString = "solr/collection1/conf/solrconfig-extended-lucene-qparser.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }


    public void createIndex() {
        assertU(adoc("id", "1", "text", "who"));
        assertU(adoc("id", "2", "text", "is stopword"));
        assertU(adoc("id", "3", "text", "able"));
        assertU(adoc("id", "4", "text", "to stopword"));
        assertU(adoc("id", "5", "text", "exchange"));
        assertU(adoc("id", "16", "text", "liberty"));
        assertU(adoc("id", "17", "text", "for stopword"));
        assertU(adoc("id", "18", "text", "safety"));
        assertU(adoc("id", "19", "text", "deserves"));
        assertU(adoc("id", "20", "text", "neither"));
        assertU(adoc("id", "21", "text", "Benjamin Franklin must not be a hero of NSA officers!"));
        assertU(commit());
    }

    @Override
    public void setUp() throws Exception {
        super.setUp();
        createIndex();
    }


    @Test
    public void test() throws Exception {

        AqpLuceneQParserPlugin a = new AqpLuceneQParserPlugin();
        SolrQueryRequest r = req(CommonParams.Q, "franklin NEAR hero", CommonParams.DF, "text");
        QParser parser = a.createParser("franklin NEAR hero", r.getParams(), r.getParams(), r);
        Query query = parser.parse();
        assertEquals("spanNear([text:franklin, text:hero], 5, false)", query.toString());
        r.close();


        QParserPlugin qp = h.getCore().getQueryPlugin("lucene2");
        assertTrue("parserPlugin is not an instanceof " + AqpLuceneQParserPlugin.class, qp instanceof AqpLuceneQParserPlugin);


        assertQ(req("q", "*:*"),
                "//*[@numFound='11']"
        );
        assertQ(req("q", "text:\"benjamin franklin\""),
                "//*[@numFound='1']"
        );

        assertQ(req("q", "{!lucene2}franklin NEAR hero"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='21']"
        );

        assertQEx("Configuration for proximity search not heeded",
                req("q", "{!lucene2} franklin NEAR10 officers"),
                SolrException.ErrorCode.BAD_REQUEST);


        assertQ(req("q", "{!lucene2} benjamin NEAR2 nsa"),
                "//*[@numFound='0']"
        );

        assertQ(req("q", "{!lucene2} benjamin NEAR1 franklin"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='21']"
        );

    }

    @Test
    public void testImplicitDisjunctionAppliesTheSchemaAnalyzerToUnfieldedTerms() {
        assertQ(
                req("q", "{!lucene2}LIBERTY SAFETY"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='16']",
                "//doc/str[@name='id'][.='18']");
    }

    @Test
    public void testRequestOperatorCanRequireBothTermsInTheSelectedDefaultField() {
        try {
            assertU(adoc("id", "22", "alternative", "liberty safety"));
            assertU(adoc("id", "23", "alternative", "liberty"));
            assertU(adoc("id", "24", "text", "liberty safety"));
            assertU(commit());

            assertQ(
                    req("q", "{!lucene2}LIBERTY SAFETY", "df", "alternative", "q.op", "aNd"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='22']");
            assertQ(
                    req(
                            "q",
                            "{!lucene2 q.op=OR}LIBERTY SAFETY",
                            "df",
                            "alternative",
                            "q.op",
                            "AND"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='22']",
                    "//doc/str[@name='id'][.='23']");
        } finally {
            assertU(delI("22"));
            assertU(delI("23"));
            assertU(delI("24"));
            assertU(commit());
        }
    }

    @Test
    public void testSolrParserClearsStaleMultiFieldsBeforeParsing() throws Exception {
        var parser = AqpExtendedLuceneParser.init();
        parser.setDefaultField(null);
        parser.setMultiFields(new CharSequence[] {"id"});
        var pipeline = (QueryNodeProcessorPipeline) parser.getQueryNodeProcessor();
        int expansion = 0;
        while (!(pipeline.get(expansion) instanceof MultiFieldQueryNodeProcessor)) {
            expansion++;
        }
        // An extension assigns a schema field only if the clause is still unfielded.
        pipeline.add(
                expansion + 1,
                new QueryNodeProcessorImpl() {
                    @Override
                    protected QueryNode preProcessNode(QueryNode node) {
                        if (node instanceof FieldQueryNode field && field.getField() == null) {
                            field.setField("text");
                        }
                        return node;
                    }

                    @Override
                    protected QueryNode postProcessNode(QueryNode node) {
                        return node;
                    }

                    @Override
                    protected List<QueryNode> setChildrenOrder(List<QueryNode> children) {
                        return children;
                    }
                });

        try (var request = req()) {
            var solrParser =
                    new AqpLuceneQParser(parser, "LIBERTY", null, request.getParams(), request);

            assertEquals(new TermQuery(new Term("text", "liberty")), solrParser.getQuery());
        }
    }

    public void testReusedParserDefaultsToDisjunctionWhenTheRequestOmitsTheOperator()
            throws Exception {
        var parser = AqpExtendedLuceneParser.init();
        try (var conjunctive = req("df", "text", "q.op", "AND");
                var implicit = req("df", "text")) {
            String text = "LIBERTY SAFETY";
            var first =
                    new AqpLuceneQParser(parser, text, null, conjunctive.getParams(), conjunctive);
            assertEquals(0, conjunctive.getSearcher().count(first.getQuery()));

            var second = new AqpLuceneQParser(parser, text, null, implicit.getParams(), implicit);
            assertEquals(2, implicit.getSearcher().count(second.getQuery()));
        }
    }

    @Test
    public void testBareNearReportsTheMissingRequiredProximityDefault() throws Exception {
        var parser = AqpExtendedLuceneParser.init();
        parser.getQueryConfigHandler().unset(ConfigurationKeys.DEFAULT_PROXIMITY);
        try (var request = req("df", "text")) {
            var query =
                    new AqpLuceneQParser(
                            parser, "franklin NEAR hero", null, request.getParams(), request);
            var error = expectThrows(SyntaxError.class, query::getQuery);

            assertTrue(error.toString(), error.getCause() instanceof QueryNodeException);
            var cause = (QueryNodeException) error.getCause();
            assertEquals(
                    "Configuration error: DefaultProximity value is missing",
                    cause.getMessageObject().getArguments()[0]);
        }
    }

    @Test
    public void testMissingQueryIsRejectedAtParserCreation() throws Exception {
        try (var request = req(CommonParams.DF, "text")) {
            var plugin = h.getCore().getQueryPlugin("lucene2");
            var error =
                    expectThrows(
                            SolrException.class,
                            () -> plugin.createParser(null, null, request.getParams(), request));
            assertEquals(400, error.code());
            assertTrue(error.getMessage(), error.getMessage().contains("query is empty"));
        }
    }

    @Test
    public void testDebugConfiguresDiagnosticsWithoutChangingTheParsedQuery() throws Exception {
        var plugin = h.getCore().getQueryPlugin("lucene2");
        try (var ordinary = req("q", "LIBERTY", "debugQuery", "false");
                var diagnostic = req("q", "LIBERTY", "debugQuery", "true")) {
            var plainParser =
                    (AqpLuceneQParser)
                            plugin.createParser("LIBERTY", null, ordinary.getParams(), ordinary);
            var debugParser =
                    (AqpLuceneQParser)
                            plugin.createParser(
                                    "LIBERTY", null, diagnostic.getParams(), diagnostic);
            assertFalse(plainParser.getParser().getDebug());
            assertTrue(debugParser.getParser().getDebug());
            assertEquals(new TermQuery(new Term("text", "liberty")), plainParser.getQuery());
            assertEquals(plainParser.getQuery(), debugParser.getQuery());
        }
    }

    @Test
    public void testDebugReportsAnUnconstructableBuilderWithoutBreakingTheQuery() throws Exception {
        var standard = AqpExtendedLuceneParser.init();
        var requestBuilder = new AqpExtendedLuceneQueryTreeBuilder() {};
        standard.setQueryBuilder(requestBuilder);
        var output = new ByteArrayOutputStream();
        var previous = System.err;
        try (var request = req("df", "text", "debugQuery", "true");
                var diagnostics = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setErr(diagnostics);
            var parser =
                    new AqpLuceneQParser(standard, "LIBERTY", null, request.getParams(), request);
            assertEquals(new TermQuery(new Term("text", "liberty")), parser.getQuery());
            assertEquals(1, request.getSearcher().count(parser.getQuery()));
        } finally {
            System.setErr(previous);
        }

        String diagnostic = output.toString(StandardCharsets.UTF_8);
        assertTrue(
                diagnostic,
                diagnostic.contains("InstantiationException")
                        && diagnostic.contains(requestBuilder.getClass().getName()));
    }

    @Test
    public void testHighlightQueryPreservesMinimumShouldMatch() {
        Query nestedQuery = new SecondOrderQuery(
                new TermQuery(new Term("title", "exoplanet")),
                new SecondOrderCollectorTopN(1));
        BooleanQuery.Builder query = new BooleanQuery.Builder();
        query.setMinimumNumberShouldMatch(2);
        query.add(nestedQuery, BooleanClause.Occur.SHOULD);
        query.add(new TermQuery(new Term("title", "source")), BooleanClause.Occur.SHOULD);

        Query highlightQuery = AqpAdsabsQParser.unwrapHighlightQuery(query.build());

        assertTrue(highlightQuery instanceof BooleanQuery);
        BooleanQuery booleanHighlightQuery = (BooleanQuery) highlightQuery;
        assertEquals(2, booleanHighlightQuery.getMinimumNumberShouldMatch());
        assertEquals(new TermQuery(new Term("title", "exoplanet")),
                booleanHighlightQuery.clauses().get(0).getQuery());
    }

}


