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

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.LowerCaseFilter;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.analysis.standard.StandardTokenizer;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryParser;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpRequestParamsImpl;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsRegexQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsSynonymQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNonAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.SlowFuzzyQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsCarefulAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsSynonymNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.builders.QueryBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.DeletedQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FuzzyQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.WildcardQueryNode;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.WildcardQuery;
import org.apache.lucene.tests.analysis.CannedTokenStream;
import org.apache.lucene.tests.analysis.Token;
import org.apache.lucene.util.AttributeFactory;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Focused observable contracts for the query analysis and rewrite stages. */
public class TestAqpAnalysisSurvivors extends MontySolrQueryTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = TestAqpAdsabsSolrSearch.getSchemaFile();
        var schema = Paths.get(schemaString);
        Files.writeString(
                schema,
                Files.readString(schema)
                        .replace(
                                "</fields>",
                                "<field name=\"title_regex\" type=\"string\" indexed=\"true\" stored=\"false\"/>\n</fields>"));
        configString =
                SolrTestSetup.getRepoUrl(
                                Paths.get(
                                        "deploy/adsabs/server/solr/collection1/conf/solrconfig.xml"))
                        .getFile();
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void tearDown() throws Exception {
        assertU(delQ("*:*"));
        assertU(commit("waitSearcher", "true"));
        super.tearDown();
    }

    public void testUnavailableDebugBuilderIsReportedAndTheOriginalBuilderStillParses()
            throws Exception {
        String query = "title:quartzprobe";
        try (SolrQueryRequest request = req("q", query, "debugQuery", "true", "q.op", "OR")) {
            var grammar = AqpAdsabsQueryParser.init();
            var customBuilder = new AqpAdsabsQueryTreeBuilder() {};
            grammar.setQueryBuilder(customBuilder);

            PrintStream previous = System.err;
            var output = new ByteArrayOutputStream();
            AqpAdsabsQParser parser;
            try (var diagnostic = new PrintStream(output, true, StandardCharsets.UTF_8)) {
                System.setErr(diagnostic);
                try {
                    parser =
                            new AqpAdsabsQParser(
                                    grammar,
                                    query,
                                    null,
                                    request.getParams(),
                                    request,
                                    new SolrParserConfigParams());
                } finally {
                    System.setErr(previous);
                }
            }

            String diagnostic = output.toString(StandardCharsets.UTF_8);
            assertTrue(diagnostic, diagnostic.contains(customBuilder.getClass().getName()));
            assertEquals(query, parser.getQuery().toString("default"));
        }
    }

    public void testPublicParserConstructorProvidesOriginalQueryToCustomNodeBuilder()
            throws Exception {
        assertU(adoc("id", "96401", "bibcode", "metadata-source", "title", "constructorprobe"));
        assertU(
                adoc(
                        "id",
                        "96402",
                        "bibcode",
                        "metadata-and-other",
                        "title",
                        "constructorprobe excludedprobe"));
        assertU(adoc("id", "96403", "bibcode", "request-source", "title", "requestprobe"));
        assertU(commit("waitSearcher", "true"));

        String source = "title:constructorprobe AND title:excludedprobe";
        try (SolrQueryRequest request = req("q", "title:requestprobe", "q.op", "AND")) {
            var grammar = AqpAdsabsQueryParser.init();
            var requestMetadata =
                    grammar.getQueryConfigHandler()
                            .get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST);
            var customBuilder = new AqpAdsabsQueryTreeBuilder() {};
            customBuilder.setBuilder(
                    FieldQueryNode.class,
                    new QueryBuilder() {
                        @Override
                        public Query build(QueryNode node) throws QueryNodeException {
                            String querySource = requestMetadata.getQueryString();
                            String sourceTerm =
                                    querySource.substring(querySource.indexOf(':') + 1)
                                            .split("\\s+", 2)[0];
                            return new TermQuery(new Term("title", sourceTerm));
                        }
                    });
            grammar.setQueryBuilder(customBuilder);

            var parser =
                    new AqpAdsabsQParser(
                            grammar,
                            source,
                            null,
                            request.getParams(),
                            request,
                            new SolrParserConfigParams());
            var searcher = request.getSearcher();
            TopDocs hits = searcher.search(parser.getQuery(), 10);
            Set<String> ids = new HashSet<>();
            for (var hit : hits.scoreDocs) {
                ids.add(searcher.doc(hit.doc).get("id"));
            }

            assertEquals(Set.of("96401", "96402"), ids);
        }
    }

    public void testSolrBoundGrammarUsesTheSchemaAnalyzerInsteadOfItsStandaloneAnalyzer()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "96421",
                        "bibcode",
                        "schema-analysis",
                        "title",
                        "quartzanchor harmonicprobe"));
        assertU(commit("waitSearcher", "true"));

        String source = "title:\"Quartzanchor harmonicprobe\"";
        try (var standaloneAnalyzer = new KeywordAnalyzer();
                SolrQueryRequest request = req("q", source, "q.op", "AND")) {
            var config = new AqpAdsabsQueryConfigHandler();
            var grammar =
                    new AqpAdsabsQueryParser(
                            config,
                            new ADSSyntaxParser(),
                            new AqpAdsabsNodeProcessorPipeline(config),
                            new AqpAdsabsQueryTreeBuilder()) {
                        @Override
                        public void setAnalyzer(Analyzer analyzer) {
                            super.setAnalyzer(standaloneAnalyzer);
                        }
                    };
            var parser =
                    new AqpAdsabsQParser(
                            grammar,
                            source,
                            null,
                            request.getParams(),
                            request,
                            new SolrParserConfigParams());

            Query query = parser.getQuery();
            var searcher = request.getSearcher();
            var hits = searcher.search(query, 2);
            assertEquals(
                    "schema analysis should find the indexed phrase: " + query,
                    1L,
                    hits.totalHits.value);
            assertEquals("96421", searcher.doc(hits.scoreDocs[0].doc).get("id"));
        }
    }

    public void testAnalyzerBindingConfiguresAnExtensionThatBuildsItsOwnFieldQueries()
            throws Exception {
        assertU(adoc("id", "96422", "bibcode", "extension-normalization", "title", "quartzanchor"));
        assertU(commit("waitSearcher", "true"));

        try (SolrQueryRequest request = req("q", "title:Quartzanchor", "q.op", "AND")) {
            var config = new AqpAdsabsQueryConfigHandler();
            var builder = new AqpAdsabsQueryTreeBuilder();
            var grammar =
                    new AqpAdsabsQueryParser(
                            config,
                            new ADSSyntaxParser() {
                                @Override
                                public QueryNode parse(
                                        CharSequence source, CharSequence defaultField) {
                                    String value = source.toString().substring("title:".length());
                                    return new FieldQueryNode(
                                            "title", value, "title:".length(), source.length());
                                }
                            },
                            new QueryNodeProcessorPipeline(config),
                            builder) {
                        @Override
                        public void setAnalyzer(Analyzer analyzer) {
                            super.setAnalyzer(analyzer);
                            builder.setBuilder(
                                    FieldQueryNode.class,
                                    node -> {
                                        var term = (FieldQueryNode) node;
                                        String field = term.getFieldAsString();
                                        return new TermQuery(
                                                new Term(
                                                        field,
                                                        analyzer.normalize(
                                                                field, term.getTextAsString())));
                                    });
                        }
                    };
            var parser =
                    new AqpAdsabsQParser(
                            grammar,
                            request.getParams().get("q"),
                            null,
                            request.getParams(),
                            request,
                            new SolrParserConfigParams());

            var searcher = request.getSearcher();
            var hits = searcher.search(parser.getQuery(), 2);
            assertEquals(1L, hits.totalHits.value);
            assertEquals("96422", searcher.doc(hits.scoreDocs[0].doc).get("id"));
        }
    }

    public void testPublicParserConstructorPromotesSolrReadyForDirectDateRanges() throws Exception {
        assertU(
                adoc(
                        "id",
                        "96411",
                        "bibcode",
                        "direct-date-lower",
                        "date",
                        "2012-06-01T00:00:00Z"));
        assertU(
                adoc(
                        "id",
                        "96412",
                        "bibcode",
                        "direct-date-upper",
                        "date",
                        "2013-12-31T23:59:59Z"));
        assertU(
                adoc(
                        "id",
                        "96413",
                        "bibcode",
                        "direct-date-outside",
                        "date",
                        "2014-01-01T00:00:00Z"));
        assertU(commit("waitSearcher", "true"));

        String source = "date:(2012-2013)";
        try (SolrQueryRequest request = req("q", source, "q.op", "AND", "aqp.dateFields", "date")) {
            var grammar = AqpAdsabsQueryParser.init();
            grammar.getQueryConfigHandler()
                    .set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_READY, false);

            var parser =
                    new AqpAdsabsQParser(
                            grammar,
                            source,
                            null,
                            request.getParams(),
                            request,
                            new SolrParserConfigParams());
            var searcher = request.getSearcher();
            TopDocs hits = searcher.search(parser.getQuery(), 10);
            Set<String> ids = new HashSet<>();
            for (var hit : hits.scoreDocs) {
                ids.add(searcher.doc(hit.doc).get("id"));
            }

            assertEquals(Set.of("96411", "96412"), ids);
        }
    }

    public void testCarefulAnalyzerLowercasesTermsAndPreservesWildcardOperators() throws Exception {
        Query normalized = getParser(req("defType", "aqp", "q", "title:Galaxy*")).parse();
        assertEquals("title:galaxy*", normalized.toString("field"));

        Query interiorWildcard = getParser(req("defType", "aqp", "q", "title:Galaxy?X")).parse();
        assertTrue(interiorWildcard instanceof WildcardQuery);
        assertEquals("galaxy?x", ((WildcardQuery) interiorWildcard).getTerm().text());

        Query trailingQuestion = getParser(req("defType", "aqp", "q", "title:Galaxy?")).parse();
        assertEquals("title:galaxy?", trailingQuestion.toString("field"));
        Query fuzzy = getParser(req("defType", "aqp", "q", "title:Galaxy~1")).parse();
        assertEquals("title:galaxy~1", fuzzy.toString("field"));
    }

    public void testCarefulAnalysisLeavesInteriorQuestionMarksForMultitermNormalization()
            throws Exception {
        try (var request = req();
                var analyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                var tokenizer = new KeywordTokenizer();
                                return new TokenStreamComponents(
                                        tokenizer, new LowerCaseFilter(tokenizer));
                            }
                        }) {
            var processor = carefulProcessor(analyzer, request);
            var interior =
                    (WildcardQueryNode)
                            processor.process(new WildcardQueryNode("title", "Ga?axy", 0, 6));
            var trailing =
                    (WildcardQueryNode)
                            processor.process(new WildcardQueryNode("title", "Galaxy?", 0, 7));
            assertEquals("Ga?axy", interior.getTextAsString());
            assertEquals("galaxy?", trailing.getTextAsString());
        }
    }

    public void testFuzzyAnalysisDropsTheClauseAndClosesTheStreamWhenResetFails() throws Exception {
        var closed = new AtomicBoolean();
        try (SolrQueryRequest request = req();
                Analyzer analyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                return new TokenStreamComponents(
                                        reader -> {},
                                        new TokenStream() {
                                            @Override
                                            public void reset() throws IOException {
                                                throw new IOException("fixture could not reset");
                                            }

                                            @Override
                                            public boolean incrementToken() {
                                                throw new AssertionError(
                                                        "analysis continued after reset failed");
                                            }

                                            @Override
                                            public void close() {
                                                closed.set(true);
                                            }
                                        });
                            }
                        }) {
            QueryNode result =
                    carefulProcessor(analyzer, request)
                            .process(new FuzzyQueryNode("title", "Galaxy", 1, 0, 6));

            assertTrue(result instanceof DeletedQueryNode);
            assertTrue("reset failure left the token stream open", closed.get());
        }
    }

    public void testFuzzyNormalizationPreservesTheSlowMatcherForThreeEdits() throws Exception {
        try (SolrQueryRequest request = req();
                Analyzer analyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                var tokenizer = new KeywordTokenizer();
                                return new TokenStreamComponents(
                                        tokenizer, new LowerCaseFilter(tokenizer));
                            }
                        }) {
            var normalized =
                    (SlowFuzzyQueryNode)
                            carefulProcessor(analyzer, request)
                                    .process(new SlowFuzzyQueryNode("title", "Galaxy", 3, 8, 14));

            assertEquals("galaxy", normalized.getTextAsString());
            assertEquals(3f, normalized.getSimilarity(), 0f);
            assertEquals(8, normalized.getBegin());
            assertEquals(14, normalized.getEnd());
        }
    }

    public void testRegexNormalizerReplacesExactlyOneTokenButLeavesSplitPatternsUntouched()
            throws Exception {
        try (Analyzer analyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                var tokenizer = new WhitespaceTokenizer();
                                return new TokenStreamComponents(
                                        tokenizer, new LowerCaseFilter(tokenizer));
                            }
                        };
                SolrQueryRequest request = req("q", "title:/Gal.*/")) {
            var processor = carefulProcessor(analyzer, request);
            var single =
                    (AqpAdsabsRegexQueryNode)
                            processor.process(new AqpAdsabsRegexQueryNode("title", "Gal.*", 7, 12));
            assertEquals("gal.*", single.getTextAsString());
            assertEquals(7, single.getBegin());
            assertEquals(12, single.getEnd());

            var split =
                    (AqpAdsabsRegexQueryNode)
                            processor.process(
                                    new AqpAdsabsRegexQueryNode("title", "Gal.* Neb.*", 7, 18));
            assertEquals("Gal.* Neb.*", split.getTextAsString());
        }
    }

    private static AqpAdsabsCarefulAnalyzerProcessor carefulProcessor(
            Analyzer analyzer, SolrQueryRequest request) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST).setRequest(request);
        var processor = new AqpAdsabsCarefulAnalyzerProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    public void testRewritePolicyAppliesToFieldedPrefixAndWildcardQueries() throws Exception {
        Query authorQuery =
                getParser(
                                req(
                                        "defType",
                                        "aqp",
                                        "q",
                                        "author:riess",
                                        "aqp.qprefix.scoring.author",
                                        "boolean"))
                        .parse();
        assertTrue(authorQuery instanceof BooleanQuery);
        PrefixQuery prefix = null;
        for (BooleanClause clause : ((BooleanQuery) authorQuery).clauses()) {
            if (clause.getQuery() instanceof PrefixQuery) {
                prefix = (PrefixQuery) clause.getQuery();
            }
        }
        assertNotNull(prefix);
        assertSame(MultiTermQuery.SCORING_BOOLEAN_REWRITE, prefix.getRewriteMethod());

        Query wildcard =
                getParser(
                                req(
                                        "defType",
                                        "aqp",
                                        "q",
                                        "title:pluto?x",
                                        "aqp.qwildcard.scoring.title",
                                        "boolean"))
                        .parse();
        assertTrue(wildcard instanceof WildcardQuery);
        assertSame(
                MultiTermQuery.SCORING_BOOLEAN_REWRITE,
                ((WildcardQuery) wildcard).getRewriteMethod());
    }

    public void testPhraseAnalysisKeepsMultiTokenSynonymSpanContiguous() throws Exception {
        assertU(
                adoc(
                        "id",
                        "96101",
                        "bibcode",
                        "analysis-positive",
                        "title",
                        "hubble space telescope proposal"));
        assertU(
                adoc(
                        "id",
                        "96102",
                        "bibcode",
                        "analysis-gap",
                        "title",
                        "hubble space telescope distant proposal"));
        assertU(
                adoc(
                        "id",
                        "96103",
                        "bibcode",
                        "analysis-order",
                        "title",
                        "telescope space hubble proposal"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "title:\"HST proposal\"", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='96101']",
                "not(//doc/str[@name='id'][.='96102'])",
                "not(//doc/str[@name='id'][.='96103'])");
    }

    public void testEdismaxExtractionAddsBoostCorrectedMultiTokenAlternatives() throws Exception {
        Query query =
                getParser(
                                req(
                                        "defType",
                                        "aqp",
                                        "q",
                                        "r s t",
                                        "qf",
                                        "title^2",
                                        "aqp.unfielded.tokens.strategy",
                                        "multiply",
                                        "aqp.unfielded.tokens.new.type",
                                        "simple",
                                        "aqp.unfielded.phrase.edismax.synonym.workaround",
                                        "true",
                                        "aqp.unfielded.phrase.edismax.synonym.workaround.boost.correction",
                                        "0.5"))
                        .parse();
        String rendered = query.toString("field");
        assertTrue(rendered, rendered.contains("(title:syn::r s t)^1.0"));
        assertTrue(rendered, rendered.contains("(title:acr::rst)^1.0"));
    }

    public void testUnfieldedDisjunctionUsesConfiguredTieBreaker() throws Exception {
        Query query =
                getParser(
                                req(
                                        "defType",
                                        "aqp",
                                        "q",
                                        "alpha beta",
                                        "qf",
                                        "title",
                                        "aqp.unfielded.tokens.strategy",
                                        "disjuncts",
                                        "aqp.unfielded.tokens.new.type",
                                        "simple",
                                        "aqp.unfielded.tokens.tiebreaker",
                                        "0.37"))
                        .parse();
        assertTrue(query instanceof DisjunctionMaxQuery);
        assertEquals(0.37f, ((DisjunctionMaxQuery) query).getTieBreakerMultiplier(), 0.0001f);
    }

    public void testAcronymLimitIncludesTheConfiguredBoundary() throws Exception {
        Query query =
                getParser(
                                req(
                                        "defType",
                                        "aqp",
                                        "q",
                                        "HST VLA",
                                        "df",
                                        "title",
                                        "aqp.unfielded.tokens.strategy",
                                        "join",
                                        "aqp.unfielded.tokens.new.type",
                                        "simple",
                                        "aqp.unfielded.max.uppercase.tokens",
                                        "2"))
                        .parse();
        String rendered = query.toString("field");
        assertTrue(rendered, rendered.contains("acr::hst"));
        assertTrue(rendered, rendered.contains("acr::vla"));
    }

    public void testIgnoredExplicitFieldStopsJoiningFollowingUnfieldedTerms() throws Exception {
        Query joined =
                getParser(
                                req(
                                        "defType",
                                        "aqp",
                                        "q",
                                        "title:weak lensing",
                                        "qf",
                                        "title keyword",
                                        "aqp.unfielded.tokens.strategy",
                                        "join",
                                        "aqp.unfielded.tokens.new.type",
                                        "simple"))
                        .parse();
        Query withIgnoredField =
                getParser(
                                req(
                                        "defType",
                                        "aqp",
                                        "q",
                                        "title:weak lensing",
                                        "qf",
                                        "title keyword",
                                        "aqp.unfielded.tokens.strategy",
                                        "join",
                                        "aqp.unfielded.tokens.new.type",
                                        "simple",
                                        "aqp.unfielded.ignore.fields",
                                        "title"))
                        .parse();
        assertNotEquals(joined, withIgnoredField);
    }

    public void testAddStrategyAcceptsSeparatedWordsWithoutDroppingTheOtherRequiredClause() {
        assertU(
                adoc(
                        "id",
                        "96211",
                        "bibcode",
                        "add-adjacent",
                        "title",
                        "zzlumen zzprism",
                        "keyword",
                        "survey"));
        assertU(
                adoc(
                        "id",
                        "96212",
                        "bibcode",
                        "add-separated",
                        "title",
                        "zzlumen vacant zzprism",
                        "keyword",
                        "survey"));
        assertU(
                adoc(
                        "id",
                        "96213",
                        "bibcode",
                        "add-missing-word",
                        "title",
                        "zzlumen",
                        "keyword",
                        "survey"));
        assertU(
                adoc(
                        "id",
                        "96214",
                        "bibcode",
                        "add-missing-keyword",
                        "title",
                        "zzlumen zzprism",
                        "keyword",
                        "other"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "(zzlumen zzprism) AND keyword:survey",
                        "df",
                        "title",
                        "q.op",
                        "AND",
                        "aqp.unfielded.tokens.strategy",
                        "add",
                        "aqp.unfielded.tokens.new.type",
                        "phrase",
                        "fl",
                        "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='96211']",
                "//doc/str[@name='id'][.='96212']");
    }

    public void testPhraseReplacementRemainsAnExactPhrase() throws Exception {
        assertU(adoc("id", "96201", "bibcode", "phrase-positive", "title", "weak lensing"));
        assertU(adoc("id", "96202", "bibcode", "phrase-gap", "title", "weak distant lensing"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "weak lensing",
                        "df",
                        "title",
                        "aqp.unfielded.tokens.strategy",
                        "join",
                        "aqp.unfielded.tokens.new.type",
                        "phrase"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='96201']",
                "not(//doc/str[@name='id'][.='96202'])");
    }

    public void testTwoWordSynonymGraphMatchesEquivalentIndexedPhraseContiguously()
            throws Exception {
        assertU(
                adoc(
                        "id",
                        "96301",
                        "bibcode",
                        "dark-energy-literal",
                        "title",
                        "dark energy proposal"));
        assertU(
                adoc(
                        "id",
                        "96302",
                        "bibcode",
                        "dark-energy-gap",
                        "title",
                        "dark quartz energy proposal"));
        assertU(
                adoc(
                        "id",
                        "96303",
                        "bibcode",
                        "dark-energy-order",
                        "title",
                        "energy dark proposal"));
        assertU(adoc("id", "96304", "bibcode", "dark-energy-acronym", "title", "DE proposal"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "title:\"DE proposal\"", "fl", "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='96301']",
                "//doc/str[@name='id'][.='96304']",
                "not(//doc/str[@name='id'][.='96302'])",
                "not(//doc/str[@name='id'][.='96303'])");
        assertQ(
                req("defType", "aqp", "q", "title:\"dark energy proposal\"", "fl", "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='96301']",
                "//doc/str[@name='id'][.='96304']",
                "not(//doc/str[@name='id'][.='96302'])",
                "not(//doc/str[@name='id'][.='96303'])");
    }

    public void testSourceIndexBoundsFollowTheIndexAnalyzerWhenQueryPositionsDiffer()
            throws Exception {
        String text = "zzalpha zzbeta";
        try (SolrQueryRequest request = req("defType", "aqp", "q", "title:\"" + text + "\"");
                Analyzer queryAnalyzer = queryAnalyzerWithPositionGap()) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(queryAnalyzer, request)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, 0, text.length()));

            FieldQueryNode beta = findFieldNode(phrase, "zzbeta");
            assertEquals(2, beta.getPositionIncrement());
            assertEquals(1, beta.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(2, beta.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
        }
    }

    public void testStackedAlternativesDoNotClaimTheNextRawIndexPosition() throws Exception {
        String text = "zzalpha zzbeta";
        int start = 21;
        try (SolrQueryRequest request = req("defType", "aqp", "q", "title:\"" + text + "\"");
                Analyzer queryAnalyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                var alias = new Token("syn::zzalternate", 0, 7);
                                alias.setPositionIncrement(0);
                                alias.setType("SYNONYM");
                                return new TokenStreamComponents(
                                        reader -> {},
                                        new CannedTokenStream(new Token("zzalpha", 0, 7), alias));
                            }
                        }) {
            var alternatives =
                    (GroupQueryNode)
                            processor(queryAnalyzer, request)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));

            for (String term : List.of("zzalpha", "syn::zzalternate")) {
                FieldQueryNode alternative = findFieldNode(alternatives.getChild(), term);
                assertEquals(start, alternative.getBegin());
                assertEquals(start + 7, alternative.getEnd());
                assertEquals(
                        0, alternative.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
                assertEquals(1, alternative.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            }
        }
    }

    public void testSourceIndexBoundsExcludeTokensTouchingEitherEdge() throws Exception {
        String text = "zzalpha zzbeta zzgamma";
        try (SolrQueryRequest request = req("defType", "aqp", "q", "title:\"" + text + "\"");
                Analyzer queryAnalyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                // The query analyzer includes delimiters in beta's offsets.
                                // Alpha ends at its start; gamma starts at its end.
                                return new TokenStreamComponents(
                                        reader -> {},
                                        new CannedTokenStream(
                                                new Token("zzalpha", 0, 7),
                                                new Token("zzbeta", 7, 15),
                                                new Token("zzgamma", 15, text.length())));
                            }
                        }) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(queryAnalyzer, request)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, 0, text.length()));

            var beta = findFieldNode(phrase, "zzbeta");
            assertEquals(1, beta.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(2, beta.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
        }
    }

    public void testQuotedAnalysisWithoutOffsetsKeepsTheRawTermsAtTheirSourceOffsets()
            throws Exception {
        String text = "zzalpha zzbeta";
        int start = 23;
        List<String> analyzedTerms = List.of("expandedalpha", "expandedbeta");
        try (SolrQueryRequest request = req("defType", "aqp", "q", "title:\"" + text + "\"");
                Analyzer queryAnalyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                return new TokenStreamComponents(
                                        reader -> {},
                                        new TokenStream(
                                                AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY) {
                                            private final CharTermAttribute term =
                                                    addAttribute(CharTermAttribute.class);
                                            private int index;

                                            @Override
                                            public void reset() throws IOException {
                                                super.reset();
                                                index = 0;
                                            }

                                            @Override
                                            public boolean incrementToken() {
                                                if (index == analyzedTerms.size()) {
                                                    return false;
                                                }
                                                term.setEmpty().append(analyzedTerms.get(index++));
                                                return true;
                                            }
                                        });
                            }
                        }) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(queryAnalyzer, request)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));

            FieldQueryNode analyzed = findFieldNode(phrase, "expandedbeta");
            assertEquals(-1, analyzed.getBegin());
            assertEquals(-1, analyzed.getEnd());
            assertNull(analyzed.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            FieldQueryNode source = findFieldNode(phrase, "zzbeta");
            assertEquals(start + 8, source.getBegin());
            assertEquals(start + text.length(), source.getEnd());
            assertEquals(
                    Boolean.TRUE,
                    source.getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN));
        }
    }

    private static AqpAnalyzerQueryNodeProcessor processor(
            Analyzer analyzer, SolrQueryRequest request) {
        var config = new StandardQueryConfigHandler();
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ENABLE_POSITION_INCREMENTS, true);
        var requestParams = new AqpRequestParamsImpl();
        requestParams.setRequest(request);
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST, requestParams);

        var processor = new AqpAnalyzerQueryNodeProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static Analyzer queryAnalyzerWithPositionGap() {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                StandardTokenizer tokenizer = new StandardTokenizer();
                TokenFilter gapFilter =
                        new TokenFilter(tokenizer) {
                            private final CharTermAttribute term =
                                    addAttribute(CharTermAttribute.class);
                            private final PositionIncrementAttribute increment =
                                    addAttribute(PositionIncrementAttribute.class);

                            @Override
                            public boolean incrementToken() throws IOException {
                                if (!input.incrementToken()) {
                                    return false;
                                }
                                if ("zzbeta".contentEquals(term)) {
                                    increment.setPositionIncrement(2);
                                }
                                return true;
                            }
                        };
                return new TokenStreamComponents(tokenizer, gapFilter);
            }
        };
    }

    public void testSyntheticTokenGraphPreservesAliasSpanAndOmittedSourceWord() throws Exception {
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        return new TokenStreamComponents(new OmittedWordGraphTokenizer());
                    }
                }) {
            StandardQueryConfigHandler config = new StandardQueryConfigHandler();
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            config.set(
                    StandardQueryConfigHandler.ConfigurationKeys.ENABLE_POSITION_INCREMENTS, true);
            AqpAnalyzerQueryNodeProcessor processor = new AqpAnalyzerQueryNodeProcessor();
            processor.setQueryConfigHandler(config);

            String source = "missing ZX tail";
            QueryNode result =
                    processor.process(
                            new QuotedFieldQueryNode("title", source, 0, source.length()));

            assertTrue(result instanceof MultiPhraseQueryNode);
            assertEquals(4, result.getChildren().size());

            FieldQueryNode alias = findFieldNode(result, "syn::alpha beta");
            assertEquals(1, alias.getPositionIncrement());
            assertEquals(2, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(
                    Boolean.TRUE,
                    alias.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
            assertNull(
                    findFieldNode(result, "acr::zx")
                            .getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));

            FieldQueryNode omitted = findFieldNode(result, "missing");
            assertEquals(0, omitted.getPositionIncrement());
            assertEquals(0, omitted.getBegin());
            assertEquals(7, omitted.getEnd());
            assertEquals(
                    Boolean.TRUE,
                    omitted.getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN));
            assertEquals("missing", omitted.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));

            assertEquals(3, findFieldNode(result, "tail").getPositionIncrement());

            String simpleSource = "plain missing tail";
            QueryNode simplePhrase =
                    processor.process(
                            new QuotedFieldQueryNode(
                                    "title", simpleSource, 0, simpleSource.length()));
            assertTrue(simplePhrase instanceof TokenizedPhraseQueryNode);
            assertEquals(3, simplePhrase.getChildren().size());
            assertEquals(1, findFieldNode(simplePhrase, "missing").getPositionIncrement());
            assertEquals(
                    Boolean.TRUE,
                    findFieldNode(simplePhrase, "missing")
                            .getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN));
        }
    }

    public void testRepeatedSynonymSuppressionKeepsAnAlreadyProtectedTermOnItsIndexedField()
            throws Exception {
        String literal = "exactfieldprobe";
        assertU(adoc("id", "89111", "bibcode", "protected-field-title", "title", literal));
        assertU(adoc("id", "89112", "bibcode", "protected-field-abstract", "abstract", literal));
        assertU(commit("waitSearcher", "true"));

        try (var request = req()) {
            assertTrue(request.getSchema().hasExplicitField("title_nosyn"));
            var requestParams = new AqpRequestParamsImpl();
            requestParams.setRequest(request);
            var config = new AqpAdsabsQueryConfigHandler();
            config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST, requestParams);
            var processor = new AqpAdsabsSynonymNodeProcessor();
            processor.setQueryConfigHandler(config);

            var protectedTerm = new AqpNonAnalyzedQueryNode("title", literal, 0, literal.length());
            protectedTerm.setTag("aqp.exact", true);
            var processed = processor.process(new AqpAdsabsSynonymQueryNode(protectedTerm, false));
            var searcher = request.getSearcher();
            var hits =
                    searcher.search(new AqpAdsabsQueryTreeBuilder().build(processed), 2).scoreDocs;
            assertEquals(1, hits.length);
            assertEquals("89111", searcher.storedFields().document(hits[0].doc).get("id"));
        }
    }

    public void testRawAliasOffsetsPointToBothTermsWithinThePhrase() throws Exception {
        String raw = "quartzprobe navbeacon";
        int origin = 19;
        assertU(adoc("id", "89101", "bibcode", "contiguous-alias", "title", raw));
        assertU(
                adoc(
                        "id",
                        "89102",
                        "bibcode",
                        "separated-alias",
                        "title",
                        "quartzprobe distant navbeacon"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req()) {
            var requestParams = new AqpRequestParamsImpl();
            requestParams.setRequest(request);
            var config = new AqpAdsabsQueryConfigHandler();
            config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST, requestParams);
            var processor = new AqpPostAnalysisProcessor();
            processor.setQueryConfigHandler(config);

            var alias = new FieldQueryNode("title", "syn::" + raw, origin, origin + raw.length());
            alias.setTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS, true);
            var analyzed = new MultiPhraseQueryNode();
            analyzed.add(alias);
            analyzed.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

            var processed = processor.process(analyzed);
            var quartzprobe = findFieldNode(processed, "quartzprobe");
            var navbeacon = findFieldNode(processed, "navbeacon");
            assertEquals(origin, quartzprobe.getBegin());
            assertEquals(origin + raw.indexOf(' '), quartzprobe.getEnd());
            assertEquals(origin + raw.indexOf("navbeacon"), navbeacon.getBegin());
            assertEquals(origin + raw.length(), navbeacon.getEnd());

            var searcher = request.getSearcher();
            var hits =
                    searcher.search(new AqpAdsabsQueryTreeBuilder().build(processed), 2).scoreDocs;
            assertEquals(1, hits.length);
            assertEquals("89101", searcher.storedFields().document(hits[0].doc).get("id"));
        }
    }

    private static FieldQueryNode findFieldNode(QueryNode parent, String term) {
        var pending = new ArrayDeque<QueryNode>();
        pending.add(parent);
        while (!pending.isEmpty()) {
            var node = pending.removeFirst();
            if (node instanceof FieldQueryNode field && term.equals(field.getTextAsString())) {
                return field;
            }
            if (node.getChildren() != null) {
                pending.addAll(node.getChildren());
            }
        }
        throw new AssertionError("No field query node for " + term);
    }

    private static final class OmittedWordGraphTokenizer extends Tokenizer {
        private final CharTermAttribute termAttribute = addAttribute(CharTermAttribute.class);
        private final OffsetAttribute offsetAttribute = addAttribute(OffsetAttribute.class);
        private final PositionIncrementAttribute positionIncrementAttribute =
                addAttribute(PositionIncrementAttribute.class);
        private final PositionLengthAttribute positionLengthAttribute =
                addAttribute(PositionLengthAttribute.class);
        private final TypeAttribute typeAttribute = addAttribute(TypeAttribute.class);

        private String inputText;
        private List<SyntheticToken> tokens = Collections.emptyList();
        private int tokenIndex;

        @Override
        public void reset() throws IOException {
            super.reset();
            inputText = null;
            tokens = Collections.emptyList();
            tokenIndex = 0;
        }

        @Override
        public boolean incrementToken() throws IOException {
            if (inputText == null) {
                StringBuilder text = new StringBuilder();
                char[] buffer = new char[64];
                int length;
                while ((length = input.read(buffer)) != -1) {
                    text.append(buffer, 0, length);
                }
                inputText = text.toString();
                if ("missing ZX tail".equals(inputText)) {
                    tokens =
                            Arrays.asList(
                                    new SyntheticToken("acr::zx", 8, 10, 2, 1, "ACRONYM"),
                                    new SyntheticToken("syn::alpha beta", 8, 10, 0, 2, "SYNONYM"),
                                    new SyntheticToken("tail", 11, 15, 2, 1, "ALPHANUM"));
                } else if ("plain missing tail".equals(inputText)) {
                    tokens =
                            Arrays.asList(
                                    new SyntheticToken("plain", 0, 5, 1, 1, "ALPHANUM"),
                                    new SyntheticToken("tail", 14, 18, 2, 1, "ALPHANUM"));
                } else if ("missing".equals(inputText)) {
                    tokens =
                            Collections.singletonList(
                                    new SyntheticToken("missing", 0, 7, 1, 1, "ALPHANUM"));
                }
            }

            if (tokenIndex >= tokens.size()) {
                return false;
            }

            SyntheticToken token = tokens.get(tokenIndex++);
            clearAttributes();
            termAttribute.append(token.term);
            offsetAttribute.setOffset(correctOffset(token.start), correctOffset(token.end));
            positionIncrementAttribute.setPositionIncrement(token.positionIncrement);
            positionLengthAttribute.setPositionLength(token.positionLength);
            typeAttribute.setType(token.type);
            return true;
        }

        @Override
        public void end() throws IOException {
            super.end();
            int finalOffset = inputText == null ? 0 : inputText.length();
            offsetAttribute.setOffset(correctOffset(finalOffset), correctOffset(finalOffset));
        }
    }

    private static final class SyntheticToken {
        private final String term;
        private final int start;
        private final int end;
        private final int positionIncrement;
        private final int positionLength;
        private final String type;

        private SyntheticToken(
                String term,
                int start,
                int end,
                int positionIncrement,
                int positionLength,
                String type) {
            this.term = term;
            this.start = start;
            this.end = end;
            this.positionIncrement = positionIncrement;
            this.positionLength = positionLength;
            this.type = type;
        }
    }
}
