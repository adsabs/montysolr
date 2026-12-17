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
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.function.FunctionQuery;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.queries.function.ValueSource;
import org.apache.lucene.queries.function.valuesource.ConstValueSource;
import org.apache.lucene.queries.function.valuesource.QueryValueSource;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryParser;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsFunctionProvider;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.FieldExistsQuery;
import org.apache.lucene.search.FuzzyQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.SecondOrderCollectorTopN;
import org.apache.lucene.search.SecondOrderQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.WildcardQuery;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.params.CommonParams;
import org.apache.solr.common.params.DisMaxParams;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.parser.SolrQueryParserBase.SynonymQueryStyle;
import org.apache.solr.query.SolrRangeQuery;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestAqpQueryParserSurvivors extends MontySolrQueryTestCase {

    private static final String PREANALYZED_FIELD = "survivor_preanalyzed";
    private static final ThreadLocal<List<SolrQueryRequest>> DELEGATED_REQUESTS =
            new ThreadLocal<>();
    private static final ThreadLocal<DelegatedQueryMode> DELEGATED_MODE = new ThreadLocal<>();
    private static final ThreadLocal<List<String>> DECLINED_FIELD_QUERIES = new ThreadLocal<>();
    private static final ThreadLocal<Map<String, String>> DELEGATED_QUERY_FIXTURE =
            new ThreadLocal<>();
    private static final ThreadLocal<Query> DELEGATED_QUERY_RESULT = new ThreadLocal<>();

    private enum DelegatedQueryMode {
        REPLAY,
        OPTIONAL,
        DECLINE
    }

    @BeforeClass
    public static void beforeClass() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        Path originalSchema =
                Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "schema.xml")).toURI());
        Path originalConfig =
                Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "solrconfig.xml")).toURI());
        Path fixture = createTempDir("aqp-query-survivors");
        Path testSchema = fixture.resolve("schema.xml");
        Path testConfig = fixture.resolve("solrconfig.xml");
        Files.writeString(
                testConfig,
                Files.readString(originalConfig)
                        .replace(
                                "name=\"aqp\" class=\"solr.AdsQParserPlugin\"",
                                "name=\"aqp\" class=\""
                                        + SearcherUsingAqpPlugin.class.getName()
                                        + "\"")
                        .replace(
                                "</config>",
                                """
                        <valueSourceParser name="survivorrequestscale" class="%s"/>
                        </config>
                        """
                                        .formatted(RequestScaleFunction.class.getName())));
        Files.writeString(
                testSchema,
                Files.readString(originalSchema)
                        .replace(
                                "</types>",
                                """
                        <fieldType name="survivor_preanalyzed_type" class="solr.PreAnalyzedField"/>
                        <fieldType name="survivor_divergent_type" class="solr.TextField">
                            <analyzer type="index">
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                                <filter class="org.apache.lucene.analysis.core.AqpStopFilterFactory"
                                    ignoreCase="true" words="ads_text.kill"/>
                            </analyzer>
                            <analyzer type="query">
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                            </analyzer>
                        </fieldType>
                        <fieldType name="survivor_folded_type" class="solr.TextField">
                            <analyzer>
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                                <filter class="solr.ASCIIFoldingFilterFactory" preserveOriginal="true"/>
                            </analyzer>
                        </fieldType>
                        <fieldType name="survivor_postmap_source_type" class="solr.TextField">
                            <analyzer type="index">
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                            </analyzer>
                            <analyzer type="query">
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                            </analyzer>
                        </fieldType>
                        </types>
                        """)
                        .replace(
                                "</fields>",
                                """
                        <field name="survivor_preanalyzed" type="survivor_preanalyzed_type"
                            indexed="true" stored="true" multiValued="true"/>
                        <field name="survivor_divergent" type="survivor_divergent_type"
                            indexed="true" stored="true"/>
                        <field name="survivor_folded" type="survivor_folded_type"
                            indexed="true" stored="true"/>
                        <field name="survivor_postmap_source" type="survivor_postmap_source_type"
                            indexed="true" stored="true"/>
                        <field name="survivor_numeric" type="int" indexed="true" stored="true"
                            docValues="true"/>
                        <field name="survivor_date" type="date" indexed="true" stored="true"/>
                        <field name="survivor_timestamp" type="date" indexed="true" stored="true"/>
                        <dynamicField name="survivor_dynamic_int_*" type="int" indexed="true" stored="true"/>
                        <dynamicField name="survivor_dynamic_float_*" type="float" indexed="true" stored="true"/>
                        </fields>
                        """));
        SolrTestSetup.initCore(testConfig.toString(), testSchema.toString());
    }

    public void testConfiguredMultiFieldsReplaceAnAbsentDefaultField() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9491", "bibcode", "multi-field-title", "title", "quartzfacet"));
            assertU(
                    adoc(
                            "id",
                            "9492",
                            "bibcode",
                            "multi-field-abstract",
                            "abstract",
                            "quartzfacet"));
            assertU(
                    adoc(
                            "id",
                            "9493",
                            "bibcode",
                            "multi-field-excluded",
                            "keyword",
                            "quartzfacet"));
            assertU(commit("waitSearcher", "true"));

            var plugin = new AdsQParserPlugin();
            plugin.init(new NamedList<>());
            try (SolrQueryRequest request = req("q.op", "OR", "aqp.df.fields", "title,abstract")) {
                Query query =
                        plugin.createParser("quartzfacet", null, request.getParams(), request)
                                .getQuery();
                var searcher = request.getSearcher();
                TopDocs hits = searcher.search(query, 3);
                Set<String> ids = new java.util.HashSet<>();
                for (var hit : hits.scoreDocs) {
                    ids.add(searcher.doc(hit.doc).get("id"));
                }
                assertEquals(Set.of("9491", "9492"), ids);
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testRequestDefaultOperatorChangesWhichTermsAreRequired() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9501", "bibcode", "survivor-9501", "title", "alpha"));
            assertU(adoc("id", "9502", "bibcode", "survivor-9502", "title", "beta"));
            assertU(adoc("id", "9503", "bibcode", "survivor-9503", "title", "alpha beta"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "alpha beta",
                            "qf",
                            "title",
                            "q.op",
                            "OR",
                            "sort",
                            "id asc",
                            "fl",
                            "id"),
                    "//*[@numFound='3']",
                    "//doc[1]/str[@name='id'][.='9501']",
                    "//doc[2]/str[@name='id'][.='9502']",
                    "//doc[3]/str[@name='id'][.='9503']");
            assertQ(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "+title:alpha title:beta",
                            "qf",
                            "title",
                            "q.op",
                            "OR",
                            "sort",
                            "id asc",
                            "fl",
                            "id"),
                    "//*[@numFound='2']",
                    "//doc[1]/str[@name='id'][.='9501']",
                    "//doc[2]/str[@name='id'][.='9503']");
            assertQ(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "alpha beta",
                            "qf",
                            "title",
                            "q.op",
                            "AND",
                            "sort",
                            "id asc",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9503']");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testUnfieldedStopwordsUseSharedPolicyAcrossDivergentFieldAnalyzers() {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9551",
                            "bibcode",
                            "survivor-9551",
                            "title",
                            "galaxy",
                            "survivor_divergent",
                            "the galaxy"));
            assertU(
                    adoc(
                            "id",
                            "9552",
                            "bibcode",
                            "survivor-9552",
                            "title",
                            "galaxy",
                            "survivor_divergent",
                            "galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "the galaxy",
                            "qf",
                            "title survivor_divergent",
                            "q.op",
                            "OR",
                            "sow",
                            "false",
                            "mm",
                            "100%",
                            "sort",
                            "id asc",
                            "fl",
                            "id"),
                    "//*[@numFound='2']",
                    "//doc[1]/str[@name='id'][.='9551']",
                    "//doc[2]/str[@name='id'][.='9552']");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testBigramPhraseFieldBoostFavorsAdjacentTerms() throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9561",
                            "bibcode",
                            "survivor-9561",
                            "survivor_divergent",
                            "galaxy cluster within space"));
            assertU(
                    adoc(
                            "id",
                            "9562",
                            "bibcode",
                            "survivor-9562",
                            "survivor_divergent",
                            "galaxy within space cluster"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request =
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "galaxy cluster",
                            "qf",
                            "survivor_divergent",
                            "q.op",
                            "AND",
                            "sow",
                            "true",
                            "pf2",
                            "survivor_divergent^20",
                            "ps2",
                            "0")) {
                Query query = getParser(request).getQuery();
                TopDocs hits = request.getSearcher().search(query, 2);
                assertEquals(2L, hits.totalHits.value);
                assertTrue(query.toString(), hits.scoreDocs[0].score > hits.scoreDocs[1].score);
                assertEquals("9561", request.getSearcher().doc(hits.scoreDocs[0].doc).get("id"));
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testPhraseFieldBoostRequiresTwoAnalyzedTerms() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9563", "bibcode", "survivor-9563", "title", "galaxy"));
            assertU(commit("waitSearcher", "true"));

            float withoutPhraseField =
                    scoreForOnlyDismaxHit("galaxy the", "qf", "title", "q.op", "OR");
            float withOneAnalyzedPhraseTerm =
                    scoreForOnlyDismaxHit(
                            "galaxy the", "qf", "title", "q.op", "OR", "pf2", "title^100");
            assertEquals(
                    "a one-term phrase must not be added as a phrase boost",
                    withoutPhraseField,
                    withOneAnalyzedPhraseTerm,
                    0.0001f);
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxLocalDefaultOperatorStillAppliesWithOptionalMinimumMatch()
            throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9571",
                            "bibcode",
                            "survivor-9571",
                            "survivor_divergent",
                            "galaxy cluster"));
            assertU(adoc("id", "9572", "bibcode", "survivor-9572", "survivor_divergent", "galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertParserHits(
                    req(
                            "q",
                            "{!adismax q.op=AND}galaxy cluster",
                            "q.op",
                            "OR",
                            "mm",
                            "0%",
                            "qf",
                            "survivor_divergent",
                            "sow",
                            "true"),
                    "9571");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxCanPreserveUnfieldedStopwordsWithLocalParameters() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9581", "bibcode", "survivor-9581", "series", "the galaxy"));
            assertU(adoc("id", "9582", "bibcode", "survivor-9582", "series", "galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertParserHits(
                    req("q", "{!adismax}the galaxy", "qf", "series", "sow", "false", "mm", "100%"),
                    "9581",
                    "9582");
            assertParserHits(
                    req(
                            "q",
                            "{!adismax aqp.preserve.unfielded.stopwords=true}the galaxy",
                            "qf",
                            "series",
                            "sow",
                            "false",
                            "mm",
                            "100%"),
                    "9581");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxLocalExactSearchKeepsAnIndexedStopword() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9621", "bibcode", "survivor-9621", "series", "the galaxy"));
            assertU(adoc("id", "9622", "bibcode", "survivor-9622", "series", "galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertParserHits(
                    req(
                            "q",
                            "{!adismax}the galaxy",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "sow",
                            "false",
                            "mm",
                            "100%"),
                    "9621",
                    "9622");
            assertParserHits(
                    req(
                            "q",
                            "{!adismax aqp.exact.search=true}the galaxy",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "sow",
                            "false",
                            "mm",
                            "100%"),
                    "9621");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxRequiresASignedStopwordWhenPreservationIsEnabled() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9641", "bibcode", "survivor-9641", "series", "the"));
            assertU(adoc("id", "9642", "bibcode", "survivor-9642", "series", "galaxy"));
            assertU(adoc("id", "9643", "bibcode", "survivor-9643", "series", "the galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertParserHits(
                    req(
                            "q",
                            "{!adismax aqp.preserve.unfielded.stopwords=true}+the galaxy",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "sow",
                            "true",
                            "mm",
                            "0%"),
                    "9641",
                    "9643");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxReleasesASearcherAcquiredByItsFieldParser() throws Exception {
        assertDelegatedSearcherReleased(
                parser -> {
                    Query query = parser.getFieldQuery("title", "quartzprobe", false, false);
                    assertEquals(new TermQuery(new Term("title", "quartzprobe")), query);
                });
    }

    public void testDismaxReleasesADelegatedSearcherWhenFieldParsingFails() throws Exception {
        assertDelegatedSearcherReleased(
                parser -> {
                    RuntimeException error =
                            expectThrows(
                                    RuntimeException.class,
                                    () ->
                                            parser.getFieldQuery(
                                                    "lifecycle_undefined",
                                                    "quartzprobe",
                                                    false,
                                                    false));
                    String messages = exceptionMessages(error);
                    assertTrue(messages, messages.contains("undefined field lifecycle_undefined"));
                });
    }

    public void testAqpFunctionCanReadRequestParameters() throws Exception {
        assertEquals(
                new FunctionQuery(new ConstValueSource(21)),
                parse("survivorrequestscale(7)", "survivorScale", "3"));
    }

    public void testAqpFunctionPrefersLocalParametersOverRequestParameters() throws Exception {
        try (SolrQueryRequest request = req("survivorScale", "3")) {
            var plugin = request.getCore().getQueryPlugin("aqp");
            var parser =
                    plugin.createParser(
                            "survivorrequestscale(7)",
                            params("survivorScale", "2"),
                            request.getParams(),
                            request);
            assertEquals(new FunctionQuery(new ConstValueSource(14)), parser.getQuery());
        }
    }

    public void testAqpRecognizesARegisteredAdsValueSourceFunction() throws Exception {
        String name = "survivorconstanttimes";
        var extension =
                new ValueSourceParser() {
                    @Override
                    public ValueSource parse(FunctionQParser parser) throws SyntaxError {
                        return new ConstValueSource(2 * parser.parseInt());
                    }
                };
        assertNull(AqpAdsabsFunctionProvider.parsers.putIfAbsent(name, extension));
        try {
            assertEquals(new FunctionQuery(new ConstValueSource(14)), parse(name + "(7)"));
        } finally {
            AqpAdsabsFunctionProvider.parsers.remove(name, extension);
        }
    }

    public void testDismaxEmitsAFieldParserTraceOnlyWhenDebugIsRequested() throws Exception {
        assertFalse(dismaxFieldTrace(false).contains("final result:"));
        String trace = dismaxFieldTrace(true);
        assertTrue(trace, trace.contains("final result:"));
        assertTrue(trace, trace.contains("quartztraceprobe"));
    }

    public void testDismaxPreservesTheUnquotedFieldBoostWithNonzeroPhraseSlop() throws Exception {
        try (SolrQueryRequest request = req("q", "title:quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            Query term = new TermQuery(new Term("title", "quartzprobe"));
            assertEquals(term, parser.getFieldQuery("title", "quartzprobe", false, false));

            parser.setPhraseSlop(2);
            assertEquals(
                    new BoostQuery(term, 2f),
                    parser.getFieldQuery("title", "quartzprobe", false, false));
        }
    }

    public void testDismaxForwardsLocalPhraseLengthLimitToFieldQueries() throws Exception {
        try (SolrQueryRequest request =
                req(
                        "q",
                        "{!adismax aqp.maxPhraseLength=12}\"quartzprobe galaxyprobe\"",
                        "qf",
                        "title")) {
            Query query = getParser(request).getQuery();
            assertTrue(query.toString(), query.toString().contains("like:quartzprobe galaxyprobe"));
        }
    }

    public void testUnfieldedAqpForwardsTheLengthLimitWhenDelegatingItsPhrase() throws Exception {
        String input = "\"quartzprobe galaxyprobe\"";
        Query ordinary = parse(input, "qf", "title", "aqp.maxPhraseLength", "30");
        Query oversized = parse(input, "qf", "title", "aqp.maxPhraseLength", "12");

        assertFalse(ordinary.toString(), ordinary.toString().contains("like:"));
        assertTrue(
                oversized.toString(),
                oversized.toString().contains("like:quartzprobe galaxyprobe"));
    }

    public void testExtendedDismaxAndFullReparsePreserveFieldBoosts() throws Exception {
        Map<String, Float> expected = Map.of("abstract", 1.0f, "title", 2.0f);
        assertEquals(
                expected, fieldBoosts(parse("edismax(quartzprobe)", "qf", "title^2 abstract")));
        assertEquals(
                expected,
                fieldBoosts(parse("edismax_always_aqp(quartzprobe)", "qf", "title^2 abstract")));
    }

    public void testChainedDismaxFieldAliasesApplyToTermsAndPrefixes() {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9511", "bibcode", "alias-title", "title", "quartzprobe"));
            assertU(adoc("id", "9512", "bibcode", "alias-abstract", "abstract", "quartzprobe"));
            assertU(adoc("id", "9513", "bibcode", "alias-keyword", "keyword", "quartzprobe"));
            assertU(commit("waitSearcher", "true"));

            for (String query : new String[] {"topic:quartzprobe", "topic:quartz*"}) {
                assertQ(
                        req(
                                "defType",
                                "adismax",
                                "q",
                                query,
                                "uf",
                                "*",
                                "qf",
                                "keyword",
                                "f.topic.qf",
                                "source^2",
                                "f.source.qf",
                                "title^3 abstract",
                                "sort",
                                "id asc",
                                "fl",
                                "id"),
                        "//*[@numFound='2']",
                        "//doc[1]/str[@name='id'][.='9511']",
                        "//doc[2]/str[@name='id'][.='9512']");
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxAliasAppliesTieBreakerAndReturnsFieldsInNameOrder() throws Exception {
        try (SolrQueryRequest request = req("q", "topic:quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            Map<String, Float> fields = new LinkedHashMap<>();
            fields.put("title", 2f);
            fields.put("abstract", 1f);
            parser.addAlias("topic", 0.25f, fields);

            List<Query> expected =
                    List.of(
                            new TermQuery(new Term("abstract", "quartzprobe")),
                            new BoostQuery(new TermQuery(new Term("title", "quartzprobe")), 2f));
            assertEquals(
                    new DisjunctionMaxQuery(expected, 0.25f),
                    parser.getFieldQuery("topic", "quartzprobe", false, false));
            assertEquals(expected, parser.getQueries(parser.getAlias("topic")));
        }
    }

    public void testDismaxRejectsInconsistentAliasMetadataBeforeParsingThePhysicalField()
            throws Exception {
        try (SolrQueryRequest request = req("q", "title:quartzprobe")) {
            var outer =
                    (AqpExtendedDismaxQParser)
                            QParser.getParser("title:quartzprobe", "adismax", request);
            var parser =
                    outer.new ExtendedSolrQueryParser(outer, "title") {
                        @Override
                        protected Alias getAlias(String field) {
                            // Provide test metadata only; do not install these definitions into the
                            // routing table.
                            String referenced =
                                    switch (field) {
                                        case "title" -> "fixture_metadata";
                                        case "fixture_metadata" -> "title";
                                        default -> null;
                                    };
                            if (referenced == null) {
                                return super.getAlias(field);
                            }
                            var definition = new Alias();
                            definition.fields = Map.of(referenced, 1f);
                            return definition;
                        }
                    };

            assertEquals(
                    new TermQuery(new Term("abstract", "quartzprobe")),
                    parser.getFieldQuery("abstract", "quartzprobe", false, false));
            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () -> parser.getFieldQuery("title", "quartzprobe", false, false));
            assertEquals("Field aliases lead to a cycle", error.getMessage());
            SyntaxError multiTermError =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    parser.getFieldQuery(
                                            "title", List.of("quartzprobe", "galaxyprobe"), false));
            assertEquals("Field aliases lead to a cycle", multiTermError.getMessage());
        }
    }

    public void testDelegatedFieldQueryCanBeReparsedUsingOnlyItsRequestDefaults() throws Exception {
        try (SolrQueryRequest request =
                req("q", "title:outsideprobe", "aqp.constant_scoring", "bibcode^6")) {
            var parser = newDismaxFieldParser(request);
            DELEGATED_MODE.set(DelegatedQueryMode.REPLAY);
            try {
                Query term = new TermQuery(new Term("bibcode", "quartzprobe"));
                assertEquals(
                        new BoostQuery(new ConstantScoreQuery(term), 6f),
                        parser.getFieldQuery("bibcode", "quartzprobe", false, false));
            } finally {
                DELEGATED_MODE.remove();
            }
        }
    }

    public void testDismaxForwardsConstantScoringToTheConcreteFieldParser() throws Exception {
        try (SolrQueryRequest request =
                req("q", "bibcode:quartzprobe", "aqp.constant_scoring", "bibcode^6")) {
            var parser = newDismaxFieldParser(request);
            Query term = new TermQuery(new Term("bibcode", "quartzprobe"));
            assertEquals(
                    new BoostQuery(new ConstantScoreQuery(term), 6f),
                    parser.getFieldQuery("bibcode", "quartzprobe", false, false));
        }
    }

    public void testDismaxPhraseBoostAcceptsExactlyTheRequiredNumberOfPositions() throws Exception {
        String field = "survivor_divergent";
        try (SolrQueryRequest request = req("q", "quartzprobe galaxyprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.minClauseSize = 2;
            assertEquals(
                    new PhraseQuery(field, "quartzprobe", "galaxyprobe"),
                    parser.getFieldQuery(field, "quartzprobe galaxyprobe", true, false));
            assertNull(parser.getFieldQuery(field, "quartzprobe", true, false));

            parser.minClauseSize = 3;
            assertNull(parser.getFieldQuery(field, "quartzprobe galaxyprobe", true, false));
        }
    }

    public void testDismaxSingleTermIsUsableWhenNoPhraseMinimumIsEnforced() throws Exception {
        String field = "survivor_divergent";
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.minClauseSize = 1;
            assertEquals(
                    new TermQuery(new Term(field, "quartzprobe")),
                    parser.getFieldQuery(field, "quartzprobe", true, false));
        }
    }

    public void testDismaxPhraseBoostCountsPositionsRatherThanFoldedAlternatives()
            throws Exception {
        String field = "survivor_folded";
        String text = "café spectrometer";
        try (SolrQueryRequest request = req("q", text)) {
            var parser = newDismaxFieldParser(request);
            parser.minClauseSize = 2;
            var phrase = (MultiPhraseQuery) parser.getFieldQuery(field, text, true, false);
            assertEquals(2, phrase.getTermArrays().length);
            assertArrayEquals(new int[] {0, 1}, phrase.getPositions());
            assertEquals(
                    Set.of(new Term(field, "cafe"), new Term(field, "café")),
                    Set.of(phrase.getTermArrays()[0]));
            assertArrayEquals(
                    new Term[] {new Term(field, "spectrometer")}, phrase.getTermArrays()[1]);

            parser.minClauseSize = 3;
            assertNull(parser.getFieldQuery(field, text, true, false));
        }
    }

    public void testDismaxKeepsMultiTermFieldResultAsOneOptionalClause() throws Exception {
        String field = "all";
        try (SolrQueryRequest request = req("q", "quartzprobe galaxyprobe")) {
            var parser = newDismaxFieldParser(request);
            var wrapped =
                    (BooleanQuery)
                            parser.getFieldQuery(
                                    field, List.of("quartzprobe", "galaxyprobe"), false);
            assertEquals(1, wrapped.clauses().size());
            assertEquals(BooleanClause.Occur.SHOULD, wrapped.clauses().getFirst().getOccur());
            var terms = (BooleanQuery) wrapped.clauses().getFirst().getQuery();
            assertEquals(
                    List.of(
                            new TermQuery(new Term(field, "quartzprobe")),
                            new TermQuery(new Term(field, "galaxyprobe"))),
                    terms.clauses().stream().map(BooleanClause::getQuery).toList());
        }
    }

    public void testDismaxDropsAnEmptyBooleanResultFromAFieldParser() throws Exception {
        assertNull(parseOptionalDismaxTerm("the"));
    }

    public void testDismaxGroupsMatchingMultiTermAliasBooleanClauses() throws Exception {
        try (SolrQueryRequest request = req("q", "topic:quartzprobe galaxyprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.addAlias("topic", 0.25f, Map.of("title", 2f, "abstract", 1f));

            var grouped =
                    (BooleanQuery)
                            parser.getFieldQuery(
                                    "topic", List.of("quartzprobe", "galaxyprobe"), false);
            assertEquals(1, grouped.clauses().size());
            BooleanClause clause = grouped.clauses().getFirst();
            assertEquals(BooleanClause.Occur.SHOULD, clause.getOccur());
            var disjunction = (DisjunctionMaxQuery) clause.getQuery();
            assertEquals(0.25f, disjunction.getTieBreakerMultiplier(), 0f);

            Map<Set<Term>, Float> branches = new HashMap<>();
            for (Query query : disjunction.getDisjuncts()) {
                float boost = query instanceof BoostQuery boosted ? boosted.getBoost() : 1f;
                assertNull(branches.put(termsIn(query), boost));
            }
            assertEquals(
                    Map.of(
                            Set.of(
                                            new Term("title", "quartzprobe"),
                                            new Term("all", "galaxyprobe")),
                                    2f,
                            Set.of(
                                            new Term("abstract", "quartzprobe"),
                                            new Term("all", "galaxyprobe")),
                                    1f),
                    branches);
        }
    }

    public void testDismaxGroupsDelegatedMultiTermQueriesIntoDisjointSlotsInBoostOrder()
            throws Exception {
        Map<String, String> delegatedQueries = new LinkedHashMap<>();
        delegatedQueries.put("title", "(title:quartzprobe OR title:galaxyprobe)^2");
        delegatedQueries.put("abstract", "(abstract:nebulaprobe OR abstract:clusterprobe)^3");
        Map<String, Float> fields = new LinkedHashMap<>();
        fields.put("title", 1f);
        fields.put("abstract", 1f);

        Query firstSlot =
                new DisjunctionMaxQuery(
                        List.of(
                                new BoostQuery(new TermQuery(new Term("title", "quartzprobe")), 2f),
                                new BoostQuery(
                                        new TermQuery(new Term("abstract", "nebulaprobe")), 3f)),
                        0.25f);
        Query secondSlot =
                new DisjunctionMaxQuery(
                        List.of(
                                new BoostQuery(new TermQuery(new Term("title", "galaxyprobe")), 2f),
                                new BoostQuery(
                                        new TermQuery(new Term("abstract", "clusterprobe")), 3f)),
                        0.25f);
        Query expected =
                new BooleanQuery.Builder()
                        .add(firstSlot, BooleanClause.Occur.SHOULD)
                        .add(secondSlot, BooleanClause.Occur.SHOULD)
                        .build();

        assertEquals(
                expected,
                parseDismaxAliasWithDelegatedFixture(
                        delegatedQueries, fields, List.of("quartzprobe", "galaxyprobe")));
    }

    public void testDismaxKeepsDelegatedMultiTermQueriesWithDifferentOccurrencesSeparate()
            throws Exception {
        Map<String, String> delegatedQueries = new LinkedHashMap<>();
        delegatedQueries.put("title", "(title:quartzprobe OR title:galaxyprobe)^2");
        delegatedQueries.put("abstract", "(abstract:nebulaprobe AND abstract:clusterprobe)^3");
        Map<String, Float> fields = new LinkedHashMap<>();
        fields.put("title", 1f);
        fields.put("abstract", 1f);

        Query title =
                new BoostQuery(
                        new BooleanQuery.Builder()
                                .add(
                                        new TermQuery(new Term("title", "quartzprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .add(
                                        new TermQuery(new Term("title", "galaxyprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .build(),
                        2f);
        Query abstractField =
                new BoostQuery(
                        new BooleanQuery.Builder()
                                .add(
                                        new TermQuery(new Term("abstract", "nebulaprobe")),
                                        BooleanClause.Occur.MUST)
                                .add(
                                        new TermQuery(new Term("abstract", "clusterprobe")),
                                        BooleanClause.Occur.MUST)
                                .build(),
                        3f);

        assertEquals(
                new DisjunctionMaxQuery(List.of(title, abstractField), 0.25f),
                parseDismaxAliasWithDelegatedFixture(
                        delegatedQueries, fields, List.of("quartzprobe", "galaxyprobe")));
    }

    public void testDismaxKeepsDelegatedMultiTermQueriesWithDifferentSiblingCountsSeparate()
            throws Exception {
        Map<String, String> delegatedQueries = new LinkedHashMap<>();
        delegatedQueries.put("title", "(title:quartzprobe OR title:galaxyprobe)^2");
        delegatedQueries.put(
                "abstract",
                "(abstract:nebulaprobe OR abstract:clusterprobe OR abstract:quasarprobe)^3");
        Map<String, Float> fields = new LinkedHashMap<>();
        fields.put("title", 1f);
        fields.put("abstract", 1f);

        Query title =
                new BoostQuery(
                        new BooleanQuery.Builder()
                                .add(
                                        new TermQuery(new Term("title", "quartzprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .add(
                                        new TermQuery(new Term("title", "galaxyprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .build(),
                        2f);
        Query abstractField =
                new BoostQuery(
                        new BooleanQuery.Builder()
                                .add(
                                        new TermQuery(new Term("abstract", "nebulaprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .add(
                                        new TermQuery(new Term("abstract", "clusterprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .add(
                                        new TermQuery(new Term("abstract", "quasarprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .build(),
                        3f);

        assertEquals(
                new DisjunctionMaxQuery(List.of(title, abstractField), 0.25f),
                parseDismaxAliasWithDelegatedFixture(
                        delegatedQueries, fields, List.of("quartzprobe", "galaxyprobe")));
    }

    public void testDismaxKeepsDelegatedBooleanAndTermResultsInDifferentBranches()
            throws Exception {
        Map<String, Float> fields = new LinkedHashMap<>();
        fields.put("title", 1f);
        fields.put("abstract", 1f);
        var title =
                new BoostQuery(
                        new BooleanQuery.Builder()
                                .add(
                                        new TermQuery(new Term("title", "quartzprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .add(
                                        new TermQuery(new Term("title", "galaxyprobe")),
                                        BooleanClause.Occur.SHOULD)
                                .build(),
                        2f);
        var abstractTerm = new TermQuery(new Term("abstract", "quartzprobe"));

        assertEquals(
                new DisjunctionMaxQuery(List.of(title, abstractTerm), 0.25f),
                parseDismaxAliasWithDelegatedFixture(
                        Map.of(
                                "title",
                                "(title:quartzprobe OR title:galaxyprobe)^2",
                                "abstract",
                                "abstract:quartzprobe"),
                        fields,
                        List.of("quartzprobe", "galaxyprobe")));
    }

    public void testDismaxKeepsDifferentMultiTermAliasStructuresSeparate() throws Exception {
        List<String> values = List.of("café", "quartzprobe");
        try (SolrQueryRequest request = req("q", "topic:café quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.addAlias(
                    "topic", 0.25f, Map.of("survivor_postmap_source", 1f, "survivor_folded", 1f));

            Query sourceQuery = parser.getFieldQuery("survivor_postmap_source", values, false);
            Query foldedQuery = parser.getFieldQuery("survivor_folded", values, false);
            assertEquals(
                    Set.of(
                            new Term("all", "quartzprobe"),
                            new Term("survivor_postmap_source", "café")),
                    termsIn(sourceQuery));
            assertEquals(
                    Set.of(
                            new Term("all", "quartzprobe"),
                            new Term("survivor_folded", "café"),
                            new Term("survivor_folded", "cafe")),
                    termsIn(foldedQuery));

            var aliasQuery = (DisjunctionMaxQuery) parser.getFieldQuery("topic", values, false);
            assertEquals(
                    Set.of(sourceQuery, foldedQuery), new HashSet<>(aliasQuery.getDisjuncts()));
        }
    }

    public void testDismaxRequiredMultiTermClausesUnwrapOnlyOptionalDisjunctions()
            throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe galaxyprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.setDefaultOperator(org.apache.solr.parser.QueryParser.Operator.AND);
            var title = new TermQuery(new Term("title", "quartzprobe"));
            var abstractTerm = new TermQuery(new Term("abstract", "quartzprobe"));
            var quartz = new DisjunctionMaxQuery(List.of(title, abstractTerm), 0f);
            var galaxy =
                    new DisjunctionMaxQuery(
                            List.of(
                                    new TermQuery(new Term("title", "galaxyprobe")),
                                    new TermQuery(new Term("abstract", "galaxyprobe"))),
                            0f);
            var grouped =
                    new BooleanQuery.Builder()
                            .add(quartz, BooleanClause.Occur.SHOULD)
                            .add(galaxy, BooleanClause.Occur.SHOULD)
                            .build();
            var requiredInGroup =
                    new BooleanQuery.Builder()
                            .add(quartz, BooleanClause.Occur.MUST)
                            .add(galaxy, BooleanClause.Occur.SHOULD)
                            .build();
            var nonDismaxInGroup =
                    new BooleanQuery.Builder()
                            .add(title, BooleanClause.Occur.SHOULD)
                            .add(galaxy, BooleanClause.Occur.SHOULD)
                            .build();

            List<BooleanClause> clauses = new ArrayList<>();
            parser.addMultiTermClause(clauses, null);
            parser.addMultiTermClause(clauses, grouped);
            parser.addMultiTermClause(clauses, requiredInGroup);
            parser.addMultiTermClause(clauses, nonDismaxInGroup);
            parser.addMultiTermClause(clauses, abstractTerm);
            assertEquals(
                    List.of(
                            new BooleanClause(quartz, BooleanClause.Occur.MUST),
                            new BooleanClause(galaxy, BooleanClause.Occur.MUST),
                            new BooleanClause(requiredInGroup, BooleanClause.Occur.MUST),
                            new BooleanClause(nonDismaxInGroup, BooleanClause.Occur.MUST),
                            new BooleanClause(abstractTerm, BooleanClause.Occur.MUST)),
                    clauses);
        }
    }

    public void testDismaxKeepsTheSingleOptionalClauseWithoutWrappingItsBooleanQuery()
            throws Exception {
        var expected =
                new BooleanQuery.Builder()
                        .add(
                                new TermQuery(new Term("title", "quartzprobe")),
                                BooleanClause.Occur.SHOULD)
                        .build();
        assertEquals(expected, parseOptionalDismaxTerm("quartzprobe"));
    }

    private Query parseDismaxAliasWithDelegatedFixture(
            Map<String, String> delegatedQueries, Map<String, Float> fields, List<String> values)
            throws Exception {
        try (SolrQueryRequest request = req("q", "topic:" + String.join(" ", values))) {
            var parser = newDismaxFieldParser(request);
            parser.addAlias("topic", 0.25f, fields);
            DELEGATED_QUERY_FIXTURE.set(delegatedQueries);
            try {
                // The fixture changes only delegated query text; the configured AQP parser builds
                // each result.
                return parser.getFieldQuery("topic", values, false);
            } finally {
                DELEGATED_QUERY_FIXTURE.remove();
            }
        }
    }

    private Query parseOptionalDismaxTerm(String term) throws Exception {
        try (SolrQueryRequest request = req("q", "title:" + term)) {
            var parser = newDismaxFieldParser(request);
            DELEGATED_MODE.set(DelegatedQueryMode.OPTIONAL);
            try {
                return parser.getFieldQuery("title", term, false, false);
            } finally {
                DELEGATED_MODE.remove();
            }
        }
    }

    public void testDismaxAliasExpansionDistinguishesMissingAliasesFromUsableExpansions()
            throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.addAlias("empty", 0f, Map.of());
            parser.addAlias("topic", 0f, Map.of("title", 1f));
            var titleTerm = new TermQuery(new Term("title", "quartzprobe"));

            parser.getFieldQuery("title", "quartzprobe", false, false);
            assertEquals(List.of(titleTerm), parser.getQueries(parser.getAlias("topic")));
            assertNull(parser.getQueries(parser.getAlias("undefined")));
            assertNull(parser.getQueries(parser.getAlias("empty")));

            parser.getFieldQuery("title", List.of("quartzprobe"), false);
            assertEquals(List.of(titleTerm), parser.getMultiTermQueries(parser.getAlias("topic")));
            assertNull(parser.getMultiTermQueries(parser.getAlias("undefined")));
            assertNull(parser.getMultiTermQueries(parser.getAlias("empty")));
        }
    }

    public void testMultiTermAliasUsesOptionalFieldClausesWhenDismaxIsDisabled() throws Exception {
        List<String> values = List.of("quartzprobe", "galaxyprobe");
        try (SolrQueryRequest request = req("q", "quartzprobe galaxyprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.makeDismax = false;
            parser.addAlias("topic", 0.25f, Map.of("title", 2f, "abstract", 1f));
            var singleTerm =
                    (BooleanQuery) parser.getFieldQuery("topic", "quartzprobe", false, false);
            assertEquals(
                    Set.of(
                            new BooleanClause(
                                    new BoostQuery(
                                            new TermQuery(new Term("title", "quartzprobe")), 2f),
                                    BooleanClause.Occur.SHOULD),
                            new BooleanClause(
                                    new TermQuery(new Term("abstract", "quartzprobe")),
                                    BooleanClause.Occur.SHOULD)),
                    new HashSet<>(singleTerm.clauses()));

            Query title = parser.getFieldQuery("title", values, false);
            Query abstractQuery = parser.getFieldQuery("abstract", values, false);
            var grouped = (BooleanQuery) parser.getFieldQuery("topic", values, false);
            assertEquals(
                    Set.of(
                            new BooleanClause(
                                    new BoostQuery(title, 2f), BooleanClause.Occur.SHOULD),
                            new BooleanClause(abstractQuery, BooleanClause.Occur.SHOULD)),
                    new HashSet<>(grouped.clauses()));
            assertEquals(2, grouped.clauses().size());
        }
    }

    public void testMultiTermDismaxDoesNotDropAllValuesWhenAFieldCanRetainAStopword()
            throws Exception {
        String unfielded = "\uFFFC\uFFFC\uFFFC";
        String field = "survivor_postmap_source";
        try (SolrQueryRequest request = req("q", "the")) {
            var parser = newDismaxFieldParser(request);
            parser.addAlias(unfielded, 0.25f, Map.of(field, 1f));

            assertEquals(
                    new DisjunctionMaxQuery(List.of(new TermQuery(new Term(field, "the"))), 0.25f),
                    parser.getFieldQuery(unfielded, List.of("the"), false));
        }
    }

    public void testEmptyUnfieldedValuesCannotBecomeATermFromAnAliasExtension() throws Exception {
        String unfielded = "\uFFFC\uFFFC\uFFFC";
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var outer =
                    (AqpExtendedDismaxQParser) QParser.getParser("quartzprobe", "adismax", request);
            var parser =
                    outer.new ExtendedSolrQueryParser(outer, "title") {
                        @Override
                        protected List<Query> getMultiTermQueries(Alias alias) {
                            return List.of(new TermQuery(new Term("title", "quartzprobe")));
                        }
                    };
            parser.addAlias(unfielded, 0f, Map.of("title", 1f));

            assertNull(parser.getFieldQuery(unfielded, List.of(), false));
        }
    }

    public void testMultiTermAliasUsesItsPhysicalFieldWhenAnExtensionReturnsNoAlternatives()
            throws Exception {
        String field = "survivor_postmap_source";
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9721", "bibcode", "physical-only-match", field, "quartzprobe"));
            assertU(adoc("id", "9722", "bibcode", "alias-only-match", "title", "quartzprobe"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q", "quartzprobe")) {
                var outer =
                        (AqpExtendedDismaxQParser)
                                QParser.getParser("quartzprobe", "adismax", request);
                var parser =
                        outer.new ExtendedSolrQueryParser(outer, field) {
                            @Override
                            protected List<Query> getMultiTermQueries(Alias alias) {
                                // An empty extension result must fall back to the requested
                                // physical field,
                                // not broaden the query to the alias's title field.
                                return List.of();
                            }
                        };
                parser.addAlias(field, 0f, Map.of("title", 1f));

                Query query = parser.getFieldQuery(field, List.of("quartzprobe"), false);
                assertEquals(new TermQuery(new Term(field, "quartzprobe")), query);
                TopDocs hits = request.getSearcher().search(query, 3);
                assertEquals(1L, hits.totalHits.value);
                assertEquals("9721", request.getSearcher().doc(hits.scoreDocs[0].doc).get("id"));
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testStrictMultiTermDismaxRejectsAnUnknownPhysicalField() throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.exceptions = true;

            var error =
                    expectThrows(
                            RuntimeException.class,
                            () ->
                                    parser.getFieldQuery(
                                            "no_such_physical_field",
                                            List.of("quartzprobe"),
                                            false));
            assertEquals("UnknownField", error.getMessage());
            assertEquals(
                    new TermQuery(new Term("title", "quartzprobe")),
                    parser.getFieldQuery("title", List.of("quartzprobe"), false));
        }
    }

    public void testDismaxEmptyFieldAliasUsesTheConcreteField() throws Exception {
        String field = "survivor_divergent";
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.addAlias(field, 0f, Map.of());

            Query quartz = new TermQuery(new Term(field, "quartzprobe"));
            assertEquals(quartz, parser.getFieldQuery(field, "quartzprobe", false, false));
            assertEquals(quartz, parser.getFieldQuery(field, List.of("quartzprobe"), false));
        }
    }

    public void testDismaxAliasWithNoQualifyingPhraseDoesNotEmitAnEmptyDisjunction()
            throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.addAlias("topic", 0f, Map.of("survivor_divergent", 1f));
            parser.minClauseSize = 2;
            assertNull(parser.getFieldQuery("topic", "quartzprobe", true, false));
        }
    }

    public void testDismaxStrictFieldResolutionRejectsUnknownFields() throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            parser.exceptions = true;

            RuntimeException error =
                    expectThrows(
                            RuntimeException.class,
                            () ->
                                    parser.getFieldQuery(
                                            "no_such_physical_field", "quartzprobe", false, false));
            assertEquals("UnknownField", error.getMessage());
            assertEquals(
                    new TermQuery(new Term("title", "quartzprobe")),
                    parser.getFieldQuery("title", "quartzprobe", false, false));
        }
    }

    public void testDismaxLocalExactSearchPreservesTheCompoundInAFieldedPhrase() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9681", "bibcode", "compound-title", "title", "dust-dust plasma"));
            assertU(adoc("id", "9682", "bibcode", "separate-title", "title", "dust dust plasma"));
            assertU(
                    adoc(
                            "id",
                            "9683",
                            "bibcode",
                            "wrong-field-compound",
                            "abstract",
                            "dust-dust plasma"));
            assertU(commit("waitSearcher", "true"));

            assertParserHits(
                    req(
                            "q",
                            "{!adismax aqp.exact.search=true}title:\"dust-dust plasma\"",
                            "qf",
                            "abstract",
                            "uf",
                            "title"),
                    "9681");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxUnqualifiedStarAndWildcardFieldPrefixMatchAll() throws Exception {
        try (SolrQueryRequest request = req("q", "*")) {
            var parser = newDismaxFieldParser(request);
            assertEquals(new MatchAllDocsQuery(), parser.getWildcardQuery("title", "*"));
            assertEquals(new MatchAllDocsQuery(), parser.getPrefixQuery("*", ""));
        }
    }

    public void testDismaxPureNegativeBooleanQueryMatchesOutsideItsExclusion() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9691", "bibcode", "negative-excluded", "title", "quartzprobe"));
            assertU(adoc("id", "9692", "bibcode", "negative-included", "title", "galaxyprobe"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q", "quartzprobe")) {
                var parser = newDismaxFieldParser(request);
                Query query =
                        parser.getBooleanQuery(
                                List.of(
                                        new BooleanClause(
                                                new TermQuery(new Term("title", "quartzprobe")),
                                                BooleanClause.Occur.MUST_NOT)));

                TopDocs hits = request.getSearcher().search(query, 2);
                assertEquals(1L, hits.totalHits.value);
                assertEquals("9692", request.getSearcher().doc(hits.scoreDocs[0].doc).get("id"));
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxWildcardDispatchMatchesAnIndexedQuestionMarkControl() throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9693",
                            "bibcode",
                            "wildcard-literal-control",
                            "title",
                            "quart?probe"));
            assertU(
                    adoc(
                            "id",
                            "9694",
                            "bibcode",
                            "wildcard-question-match",
                            "title",
                            "quartzprobe"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q", "quart?probe")) {
                var parser = newDismaxFieldParser(request);
                Query query = parser.getWildcardQuery("title", "quart?probe");
                TopDocs hits = request.getSearcher().search(query, 3);

                boolean foundLiteralControl = false;
                for (var hit : hits.scoreDocs) {
                    if ("9693".equals(request.getSearcher().doc(hit.doc).get("id"))) {
                        foundLiteralControl = true;
                        break;
                    }
                }
                assertTrue(query.toString(), foundLiteralControl);
            }

            assertParserHits(
                    req("defType", "adismax", "q", "title:quart?probe -title:quartzprobe"), "9693");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxStandardFallbackKeepsAnExplicitWildcardOnItsField() throws Exception {
        String field = "survivor_postmap_source";
        var exists =
                (FieldExistsQuery)
                        parseDismaxFallback(
                                parser -> {
                                    parser.getField(field);
                                    return parser.getWildcardQuery(field, "*");
                                });
        assertEquals(field, exists.getField());

        assertEquals(
                new MatchAllDocsQuery(),
                parseDismaxFallback(
                        parser -> {
                            parser.getField("*");
                            return parser.getWildcardQuery("*", "*");
                        }));
    }

    public void testDismaxFuzzyDispatchKeepsTheFieldOnAnExactMatch() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9701", "bibcode", "fuzzy-title-match", "title", "quartzprobe"));
            assertU(adoc("id", "9702", "bibcode", "fuzzy-other-field", "abstract", "quartzprobe"));
            assertU(adoc("id", "9703", "bibcode", "fuzzy-nonmatch", "title", "galaxyprobe"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q", "quartzprobe~1")) {
                var parser = newDismaxFieldParser(request);
                Query query = parser.getFuzzyQuery("title", "quartzprobe", 1f);
                TopDocs hits = request.getSearcher().search(query, 2);
                assertEquals(query.toString(), 1, hits.totalHits.value);
                assertEquals("9701", request.getSearcher().doc(hits.scoreDocs[0].doc).get("id"));
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxFallsBackToTheOriginalRangeWhenAqpDeclines() throws Exception {
        String field = "survivor_postmap_source";
        var range =
                (SolrRangeQuery)
                        parseDismaxFallback(
                                parser ->
                                        parser.getRangeQuery(field, "alpha", "omega", true, false));
        assertEquals(field, range.getField());
        assertEquals("alpha", range.getLower().utf8ToString());
        assertEquals("omega", range.getUpper().utf8ToString());
        assertTrue(range.includeLower());
        assertFalse(range.includeUpper());
    }

    public void testDelegatedInclusiveRangeKeepsTheUpperEndpointAndExcludesBelowTheLowerBound()
            throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9731",
                            "bibcode",
                            "range-below",
                            "title",
                            "aardvark",
                            "all",
                            "aardvark"));
            assertU(adoc("id", "9732", "bibcode", "range-upper", "title", "omega", "all", "omega"));
            assertU(
                    adoc(
                            "id",
                            "9733",
                            "bibcode",
                            "range-interior",
                            "title",
                            "beta",
                            "all",
                            "beta"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q", "title:[alpha TO omega]")) {
                var parser = newDismaxFieldParser(request);
                Query query = parser.getRangeQuery("title", "alpha", "omega", true, true);
                assertNotNull("inclusive range did not produce a query", query);
                var searcher = request.getSearcher();
                var hits = searcher.search(query, 3);
                Set<String> ids = new HashSet<>();
                for (var hit : hits.scoreDocs) {
                    ids.add(searcher.doc(hit.doc).get("id"));
                }

                assertTrue("the inclusive upper endpoint was lost: " + query, ids.contains("9732"));
                assertFalse(
                        "a value below the lower bound matched: " + query, ids.contains("9731"));
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testSingleCharacterRangeBoundIsNotDelegatedAsABareTermAndRetainsInclusivity()
            throws Exception {
        String field = "survivor_postmap_source";
        var delegated = new ArrayList<String>();
        DECLINED_FIELD_QUERIES.set(delegated);
        try {
            var inclusive =
                    (SolrRangeQuery)
                            parseDismaxFallback(
                                    parser ->
                                            parser.getRangeQuery(field, "alpha", "z", true, true));
            var exclusive =
                    (SolrRangeQuery)
                            parseDismaxFallback(
                                    parser ->
                                            parser.getRangeQuery(field, "alpha", "z", true, false));

            assertEquals("z", inclusive.getUpper().utf8ToString());
            assertEquals(inclusive.getUpper(), exclusive.getUpper());
            assertTrue(inclusive.includeUpper());
            assertFalse(exclusive.includeUpper());
        } finally {
            DECLINED_FIELD_QUERIES.remove();
        }

        assertEquals(2, delegated.size());
        for (String generatedQuery : delegated) {
            assertNotEquals(
                    "the upper endpoint must not become a standalone unfielded term",
                    "z",
                    generatedQuery.strip());
        }
        assertNotEquals(
                "inclusive and exclusive requests must remain distinguishable at delegation",
                delegated.getFirst(),
                delegated.getLast());
    }

    public void testDismaxFallbackKeepsZeroTermPhraseQueriesAtMinimumSizeOne() throws Exception {
        assertZeroTermFallbackIsNoHit(new PhraseQuery.Builder().build());
        assertZeroTermFallbackIsNoHit(new MultiPhraseQuery.Builder().build());
    }

    public void testDismaxDelegateKeepsZeroTermPhraseQueriesAtMinimumSizeOne() throws Exception {
        assertZeroTermDelegateIsNoHit(new PhraseQuery.Builder().build());
        assertZeroTermDelegateIsNoHit(new MultiPhraseQuery.Builder().build());
    }

    private void assertZeroTermDelegateIsNoHit(Query zeroTermQuery) throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9742",
                            "bibcode",
                            "zero-term-delegate-control",
                            "title",
                            "quartzprobe"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q", "quartzprobe")) {
                var parser = newDismaxFieldParser(request);
                parser.minClauseSize = 1;
                DELEGATED_QUERY_RESULT.set(zeroTermQuery);
                Query result;
                try {
                    result = parser.getFieldQuery("title", "quartzprobe", true, false);
                } finally {
                    DELEGATED_QUERY_RESULT.remove();
                }

                assertEquals(zeroTermQuery, result);
                assertEquals(0L, request.getSearcher().search(result, 1).totalHits.value);
            }
        } finally {
            clearFixtureIndex();
        }
    }

    private void assertZeroTermFallbackIsNoHit(Query zeroTermQuery) throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9741", "bibcode", "zero-term-control", "title", "quartzprobe"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request = req("q", "quartzprobe")) {
                var outer =
                        (AqpExtendedDismaxQParser)
                                QParser.getParser("quartzprobe", "adismax", request);
                var parser =
                        outer.new ExtendedSolrQueryParser(outer, "title") {
                            @Override
                            protected Query newFieldQuery(
                                    Analyzer analyzer,
                                    String field,
                                    String text,
                                    boolean quoted,
                                    boolean autoPhrase,
                                    boolean graph,
                                    SynonymQueryStyle style) {
                                return zeroTermQuery;
                            }
                        };
                parser.minClauseSize = 1;
                DELEGATED_MODE.set(DelegatedQueryMode.DECLINE);
                Query result;
                try {
                    result = parser.getFieldQuery("title", "quartzprobe", true, false);
                } finally {
                    DELEGATED_MODE.remove();
                }

                // At the single-clause minimum, originalGetQuery preserves an empty phrase as a
                // non-null query that matches nothing; rejecting it as null changes that contract.
                assertEquals(zeroTermQuery, result);
                assertEquals(0L, request.getSearcher().search(result, 1).totalHits.value);
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testDismaxFallsBackToTheRequestedPhraseSlop() throws Exception {
        String field = "survivor_folded";
        var phrase =
                (PhraseQuery)
                        parseDismaxFallback(
                                parser ->
                                        parser.getFieldQuery(field, "quartzprobe galaxyprobe", 3));
        assertEquals(field, phrase.getField());
        assertEquals(3, phrase.getSlop());
        assertArrayEquals(
                new Term[] {new Term(field, "quartzprobe"), new Term(field, "galaxyprobe")},
                phrase.getTerms());
    }

    public void testDismaxFallbackPreservesFoldedPhraseAlternativesAndSlop() throws Exception {
        String field = "survivor_folded";
        var phrase =
                (MultiPhraseQuery)
                        parseDismaxFallback(
                                parser -> parser.getFieldQuery(field, "café quartzprobe", 4));

        assertEquals(4, phrase.getSlop());
        assertArrayEquals(new int[] {0, 1}, phrase.getPositions());
        assertEquals(
                Set.of(new Term(field, "cafe"), new Term(field, "café")),
                Set.of(phrase.getTermArrays()[0]));
        assertArrayEquals(new Term[] {new Term(field, "quartzprobe")}, phrase.getTermArrays()[1]);
        assertNull(
                parseDismaxFallback(
                        parser -> {
                            parser.minClauseSize = 3;
                            return parser.getFieldQuery(field, "café quartzprobe", 4);
                        }));
    }

    public void testDismaxFallbackRetainsMultiTermOperators() throws Exception {
        String field = "survivor_postmap_source";
        var fuzzy =
                (FuzzyQuery)
                        parseDismaxFallback(
                                parser -> parser.getFuzzyQuery(field, "quartzprobe", 1f));
        assertEquals(new Term(field, "quartzprobe"), fuzzy.getTerm());
        assertEquals(1, fuzzy.getMaxEdits());

        var prefix =
                (PrefixQuery) parseDismaxFallback(parser -> parser.getPrefixQuery(field, "quartz"));
        assertEquals(new Term(field, "quartz"), prefix.getPrefix());

        var wildcard =
                (WildcardQuery)
                        parseDismaxFallback(parser -> parser.getWildcardQuery(field, "qu?rtz"));
        assertEquals(new Term(field, "qu?rtz"), wildcard.getTerm());
    }

    @FunctionalInterface
    private interface FallbackFieldParse {
        Query parse(AqpExtendedDismaxQParser.ExtendedSolrQueryParser parser) throws SyntaxError;
    }

    private static Query parseDismaxFallback(FallbackFieldParse fieldParse) throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var parser = newDismaxFieldParser(request);
            DELEGATED_MODE.set(DelegatedQueryMode.DECLINE);
            try {
                return fieldParse.parse(parser);
            } finally {
                DELEGATED_MODE.remove();
            }
        }
    }

    public void testMultiTermDismaxAliasCanSatisfyRequiredWordsAcrossFields() {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9521",
                            "bibcode",
                            "alias-words-one-field",
                            "title",
                            "quartzprobe galaxyprobe"));
            assertU(
                    adoc(
                            "id",
                            "9522",
                            "bibcode",
                            "alias-words-split",
                            "title",
                            "quartzprobe",
                            "abstract",
                            "galaxyprobe"));
            assertU(
                    adoc(
                            "id",
                            "9523",
                            "bibcode",
                            "alias-words-incomplete",
                            "title",
                            "quartzprobe"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "quartzprobe galaxyprobe",
                            "sow",
                            "false",
                            "q.op",
                            "OR",
                            "mm",
                            "100%",
                            "qf",
                            "title^2 abstract",
                            "sort",
                            "id asc",
                            "fl",
                            "id"),
                    "//*[@numFound='2']",
                    "//doc[1]/str[@name='id'][.='9521']",
                    "//doc[2]/str[@name='id'][.='9522']");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testMultiplicativeBoostsUseTheProductAndIgnoreBlankEntries() throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9531", "bibcode", "boost-target", "title", "rankprobe"));
            assertU(commit("waitSearcher", "true"));

            float baseline = scoreOfOnlyHit();
            assertTrue(baseline > 0);
            assertEquals(2 * baseline, scoreOfOnlyHit("boost", "2"), 0.0001f);
            assertEquals(
                    6 * baseline,
                    scoreOfOnlyHit("boost", "2", "boost", "  ", "boost", "3"),
                    0.0001f);
            // Intermediate values are multipliers, not stand-alone Lucene scores.
            assertEquals(
                    6 * baseline,
                    scoreOfOnlyHit("boost", "sub(0,2)", "boost", "sub(0,3)"),
                    0.0001f);
        } finally {
            clearFixtureIndex();
        }
    }

    public void testMultiplicativeBoostUsesPerDocumentNumericValues() throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9651",
                            "bibcode",
                            "boost-low",
                            "title",
                            "rankprobe",
                            "survivor_numeric",
                            "2"));
            assertU(
                    adoc(
                            "id",
                            "9652",
                            "bibcode",
                            "boost-high",
                            "title",
                            "rankprobe",
                            "survivor_numeric",
                            "10"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request =
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "title:rankprobe",
                            "aqp.classic_scoring.modifier",
                            "",
                            "boost",
                            "field(survivor_numeric)")) {
                Query query = getParser(request).getQuery();
                TopDocs hits = request.getSearcher().search(query, 2);
                assertEquals(2L, hits.totalHits.value);
                assertEquals("9652", request.getSearcher().doc(hits.scoreDocs[0].doc).get("id"));
                assertTrue(hits.scoreDocs[0].score > hits.scoreDocs[1].score);
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testMultiplicativeBoostAcceptsANativeQueryAsItsValueSource() throws Exception {
        String userQuery = "title:rankprobe";
        TermQuery boostTerm = new TermQuery(new Term("keyword", "preferred"));
        Query expected =
                FunctionScoreQuery.boostByValue(
                        parse(userQuery),
                        new QueryValueSource(boostTerm, 1.0f).asDoubleValuesSource());

        assertEquals(expected, parse(userQuery, "boost", "{!term f=keyword}preferred"));
    }

    public void testAFieldMapDestinationDoesNotOverrideAnAliasDeclaredEarlier() throws Exception {
        assertEquals(
                parse("title:quartzprobe"),
                parse(
                        "abstract:quartzprobe",
                        "aqp.fieldMap",
                        "abstract title;opticsalias abstract"));
    }

    public void testSingleAliasIsSufficientForARequestFieldMapRule() throws Exception {
        assertEquals(
                parse("title:quartzprobe"),
                parse("opticsalias:quartzprobe", "aqp.fieldMap", "opticsalias title"));
    }

    public void testAqpRejectsAnAbsentQueryAtParserConstruction() {
        try (SolrQueryRequest request = req("defType", "aqp")) {
            var plugin = request.getCore().getQueryPlugin("aqp");
            SolrException error =
                    expectThrows(
                            SolrException.class,
                            () -> plugin.createParser(null, null, request.getParams(), request));
            assertEquals(400, error.code());
            String messages = exceptionMessages(error);
            assertTrue(messages, messages.contains("The query is empty"));
        }
    }

    public void testAdditiveFunctionWithoutBoostQueryUsesTheParsersFunctionBoost()
            throws Exception {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9533", "bibcode", "function-boost-match", "title", "rankprobe"));
            assertU(adoc("id", "9534", "bibcode", "function-boost-other", "title", "otherprobe"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request =
                    req("q", "title:rankprobe", "q.op", "AND", DisMaxParams.BF, "sum(2,2)")) {
                var parser =
                        new AqpAdsabsQParser(
                                AqpAdsabsQueryParser.init(),
                                request.getParams().get(CommonParams.Q),
                                null,
                                request.getParams(),
                                request,
                                new SolrParserConfigParams()) {
                            @Override
                            protected List<Query> getBoostQueries() throws SyntaxError {
                                return List.of(
                                        subQuery(
                                                        getParam(DisMaxParams.BF),
                                                        FunctionQParserPlugin.NAME)
                                                .getQuery());
                            }
                        };
                var searcher = request.getSearcher();
                TopDocs boosted = searcher.search(parser.getQuery(), 2);
                assertEquals(1L, boosted.totalHits.value);
                assertEquals("9533", searcher.doc(boosted.scoreDocs[0].doc).get("id"));
                TopDocs unboosted =
                        searcher.search(new TermQuery(new Term("title", "rankprobe")), 1);
                assertTrue(boosted.scoreDocs[0].score > unboosted.scoreDocs[0].score);
            }
        } finally {
            clearFixtureIndex();
        }
    }

    public void testAdditiveBoostQueryCannotMakeAnOtherwiseUnmatchedDocumentAppear()
            throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9531",
                            "bibcode",
                            "boost-target",
                            "title",
                            "rankprobe",
                            "keyword",
                            "preferred"));
            assertU(
                    adoc(
                            "id",
                            "9532",
                            "bibcode",
                            "boost-not-a-hit",
                            "title",
                            "other",
                            "keyword",
                            "preferred"));
            assertU(commit("waitSearcher", "true"));

            float baseline = scoreOfOnlyHit();
            float withBoost = scoreOfOnlyHit("bq", " ", "bq", "{!term f=keyword}preferred");
            assertTrue("matching optional query should increase the score", withBoost > baseline);
        } finally {
            clearFixtureIndex();
        }
    }

    public void testRequestFieldMappingAppliesToEveryAliasInTheRule() throws Exception {
        String aliases = "firstalias secondalias title";
        Query physical = parse("title:quartzprobe");
        assertEquals(physical, parse("firstalias:quartzprobe", "aqp.fieldMap", aliases));
        assertEquals(physical, parse("secondalias:quartzprobe", "aqp.fieldMap", aliases));
    }

    public void testPostAnalysisFieldMappingPreservesSourceAnalyzerResults() {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9661",
                            "bibcode",
                            "postmap-9661",
                            "title",
                            "galaxy",
                            "survivor_postmap_source",
                            "galaxy"));
            assertU(
                    adoc(
                            "id",
                            "9662",
                            "bibcode",
                            "postmap-9662",
                            "title",
                            "the galaxy",
                            "survivor_postmap_source",
                            "the galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "survivor_postmap_source:the AND survivor_postmap_source:galaxy",
                            "aqp.fieldMapPostAnalysis",
                            "survivor_postmap_source title",
                            "q.op",
                            "AND",
                            "fl",
                            "id"),
                    "//*[@numFound='0']");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testAqpDiscoversAnUnconfiguredNumericFieldFromTheSchema() {
        clearFixtureIndex();
        try {
            assertU(adoc("id", "9601", "bibcode", "survivor-9601", "survivor_numeric", "2"));
            assertU(adoc("id", "9602", "bibcode", "survivor-9602", "survivor_numeric", "10"));
            assertU(adoc("id", "9603", "bibcode", "survivor-9603", "survivor_numeric", "100"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req("defType", "aqp", "q", "survivor_numeric:[9 TO 11]", "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9602']");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testConfiguredNumericRangesSupportDynamicFields() throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9691",
                            "bibcode",
                            "survivor-9691",
                            "survivor_dynamic_int_count",
                            "2",
                            "survivor_dynamic_float_measure",
                            "2.5"));
            assertU(
                    adoc(
                            "id",
                            "9692",
                            "bibcode",
                            "survivor-9692",
                            "survivor_dynamic_int_count",
                            "10",
                            "survivor_dynamic_float_measure",
                            "100.5"));
            assertU(
                    adoc(
                            "id",
                            "9693",
                            "bibcode",
                            "survivor-9693",
                            "survivor_dynamic_int_count",
                            "100",
                            "survivor_dynamic_float_measure",
                            "10.5"));
            assertU(
                    adoc(
                            "id",
                            "9694",
                            "bibcode",
                            "survivor-9694",
                            "survivor_dynamic_int_count",
                            "20",
                            "survivor_dynamic_float_measure",
                            "20.5"));
            assertU(commit("waitSearcher", "true"));

            assertParserHits(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "survivor_dynamic_int_count:[9 TO 11] OR survivor_dynamic_float_measure:[9 TO 11]",
                            "aqp.intFields",
                            "survivor_dynamic_int_count",
                            "aqp.floatFields",
                            "survivor_dynamic_float_measure"),
                    "9692",
                    "9693");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testAqpTimestampRangeDistinguishesValuesWithinTheSameSecond() {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9611",
                            "bibcode",
                            "survivor-9611",
                            "survivor_timestamp",
                            "2020-01-02T10:20:30.100Z"));
            assertU(
                    adoc(
                            "id",
                            "9612",
                            "bibcode",
                            "survivor-9612",
                            "survivor_timestamp",
                            "2020-01-02T10:20:30.500Z"));
            assertU(
                    adoc(
                            "id",
                            "9613",
                            "bibcode",
                            "survivor-9613",
                            "survivor_timestamp",
                            "2020-01-02T10:20:30.900Z"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "aqp",
                            "aqp.timestampFields",
                            "survivor_timestamp",
                            "fl",
                            "id",
                            "q",
                            "survivor_timestamp:[\"2020-01-02T10:20:30.250\" TO \"2020-01-02T10:20:30.750\"]"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9612']");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testLocalDateAndTimestampFormatsOverrideRequestDefaults() throws Exception {
        clearFixtureIndex();
        try {
            assertU(
                    adoc(
                            "id",
                            "9671",
                            "bibcode",
                            "formatted-9671",
                            "survivor_date",
                            "2020-01-02T00:00:00Z",
                            "survivor_timestamp",
                            "2020-01-02T10:20:30.100Z"));
            assertU(
                    adoc(
                            "id",
                            "9672",
                            "bibcode",
                            "formatted-9672",
                            "survivor_date",
                            "2020-01-02T00:00:00Z",
                            "survivor_timestamp",
                            "2020-01-02T10:20:30.500Z"));
            assertU(
                    adoc(
                            "id",
                            "9673",
                            "bibcode",
                            "formatted-9673",
                            "survivor_date",
                            "2020-01-02T00:00:00Z",
                            "survivor_timestamp",
                            "2020-01-02T10:20:30.900Z"));
            assertU(
                    adoc(
                            "id",
                            "9674",
                            "bibcode",
                            "formatted-9674",
                            "survivor_date",
                            "2020-01-03T00:00:00Z",
                            "survivor_timestamp",
                            "2020-01-02T10:20:30.500Z"));
            assertU(commit("waitSearcher", "true"));

            String query =
                    "{!aqp aqp.dateFields=survivor_date aqp.dateFormat=yyyyMMdd "
                            + "aqp.timestampFields=survivor_timestamp "
                            + "aqp.timestampFormat=yyyyMMddHHmmssSSS}"
                            + "survivor_date:[\"20200102\" TO \"20200102\"] AND "
                            + "survivor_timestamp:[\"20200102102030250\" TO \"20200102102030750\"]";
            assertParserHits(
                    req(
                            "q",
                            query,
                            "aqp.dateFields",
                            "survivor_date",
                            "aqp.dateFormat",
                            "yyyy",
                            "aqp.timestampFields",
                            "survivor_timestamp",
                            "aqp.timestampFormat",
                            "yyyy",
                            "q.op",
                            "AND"),
                    "9672");
        } finally {
            clearFixtureIndex();
        }
    }

    public void testFieldMapRejectsARuleWithoutADestination() {
        SolrException error =
                expectThrows(
                        SolrException.class,
                        () ->
                                parse(
                                        "missingdestination:quartzprobe",
                                        "aqp.fieldMap",
                                        "missingdestination"));
        assertEquals(400, error.code());
        String errors = exceptionMessages(error);
        assertTrue(errors, errors.contains("Configuration error in the section: aqp.fieldMap"));
    }

    public void testHighlightingUnwrapsASecondOrderSeedInsideDismax() {
        TermQuery title = new TermQuery(new Term("title", "quartzprobe"));
        TermQuery other = new TermQuery(new Term("abstract", "galaxyprobe"));
        Query top = new SecondOrderQuery(title, new SecondOrderCollectorTopN(2));
        Query disjunction = new DisjunctionMaxQuery(List.of(new BoostQuery(top, 3f), other), 0.4f);
        Query expected = new DisjunctionMaxQuery(List.of(new BoostQuery(title, 3f), other), 0.4f);

        assertEquals(expected, AqpAdsabsQParser.unwrapHighlightQuery(disjunction));
    }

    public void testClassicScoringModifierIsPushedIntoSecondOrderSeed() throws Exception {
        Query query =
                parse(
                        "classic_relevance(title:quartzprobe)",
                        "aqp.classic_scoring.modifier",
                        "0.25");
        assertTrue(query.toString(), query instanceof SecondOrderQuery);
        Query seed = ((SecondOrderQuery) query).getQuery();
        assertTrue(seed.toString(), seed instanceof FunctionScoreQuery);
        assertTrue(((FunctionScoreQuery) seed).getWrappedQuery() instanceof TermQuery);
    }

    public void testSameRequiresStoredMultiValuedFieldsAndReportsPreAnalyzedField()
            throws Exception {
        Query valid = parse("same(author:Alice, aff:NASA)");
        assertTrue(valid.toString(), valid instanceof AlignedFieldQuery);

        SolrQueryRequest request =
                req("defType", "aqp", "q", "same(" + PREANALYZED_FIELD + ":alpha, author:Alice)");
        try {
            getParser(request).getQuery();
            fail("same() must reject pre-analyzed fields");
        } catch (Exception expected) {
            String messages = exceptionMessages(expected);
            assertTrue(
                    messages,
                    messages.contains(
                            "same() cannot reconstruct pre-analyzed field values: "
                                    + PREANALYZED_FIELD));
        } finally {
            request.close();
        }
    }

    private String dismaxFieldTrace(boolean debug) throws Exception {
        PrintStream original = System.out;
        var output = new ByteArrayOutputStream();
        try (var trace = new PrintStream(output, true, StandardCharsets.UTF_8);
                SolrQueryRequest request =
                        req("q", "title:quartztraceprobe", "debugQuery", Boolean.toString(debug))) {
            System.setOut(trace);
            try {
                assertEquals(
                        new TermQuery(new Term("title", "quartztraceprobe")),
                        newDismaxFieldParser(request)
                                .getFieldQuery("title", "quartztraceprobe", false, false));
            } finally {
                System.setOut(original);
            }
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    private void assertDelegatedSearcherReleased(FieldParse check) throws Exception {
        var searcher = h.getCore().getRegisteredSearcher();
        var requests = new ArrayList<SolrQueryRequest>();
        DELEGATED_REQUESTS.set(requests);
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            int initialReferences = searcher.getRefcount();
            check.run(newDismaxFieldParser(request));
            assertEquals(
                    "a generated field request kept the searcher open",
                    initialReferences,
                    searcher.getRefcount());
        } finally {
            DELEGATED_REQUESTS.remove();
            // Clean up even when the mutation leaves a delegated request open.
            requests.forEach(SolrQueryRequest::close);
            searcher.decref();
        }
    }

    @FunctionalInterface
    private interface FieldParse {
        void run(AqpExtendedDismaxQParser.ExtendedSolrQueryParser parser) throws Exception;
    }

    public static final class RequestScaleFunction extends ValueSourceParser {
        @Override
        public ValueSource parse(FunctionQParser parser) throws SyntaxError {
            String scale = parser.getParam("survivorScale");
            if (scale == null) {
                throw new SyntaxError("survivorScale is required");
            }
            return new ConstValueSource(Integer.parseInt(scale) * parser.parseInt());
        }
    }

    public static final class SearcherUsingAqpPlugin extends AdsQParserPlugin {
        @Override
        public QParser createParser(
                String query, SolrParams localParams, SolrParams params, SolrQueryRequest request) {
            Query directResult = DELEGATED_QUERY_RESULT.get();
            if (directResult != null) {
                return new QParser(query, localParams, params, request) {
                    @Override
                    public Query parse() {
                        return directResult;
                    }
                };
            }

            DelegatedQueryMode mode = DELEGATED_MODE.get();
            if (mode != null) {
                DELEGATED_MODE.remove();
            }
            if (mode == DelegatedQueryMode.REPLAY) {
                // Reparse the delegated request itself instead of using the positional query.
                String requestQuery = request.getParams().get(CommonParams.Q);
                String defaultType = request.getParams().get(QueryParsing.DEFTYPE);
                // The extension's fallback is stock Lucene, independent of the core's parser
                // aliases.
                if (defaultType == null) {
                    return new LuceneQParserPlugin()
                            .createParser(requestQuery, null, params, request);
                }
                try {
                    return QParser.getParser(requestQuery, defaultType, request);
                } catch (SyntaxError e) {
                    throw new SolrException(SolrException.ErrorCode.BAD_REQUEST, e);
                }
            }
            if (mode == DelegatedQueryMode.DECLINE) {
                List<String> declined = DECLINED_FIELD_QUERIES.get();
                if (declined != null) {
                    declined.add(query);
                }
                return new QParser(query, localParams, params, request) {
                    @Override
                    public Query parse() {
                        assertNotNull("a delegated field query must have input", getString());
                        assertFalse(
                                "a delegated field query must not be blank", getString().isBlank());
                        return null;
                    }
                };
            }
            Map<String, String> fixture = DELEGATED_QUERY_FIXTURE.get();
            if (fixture != null) {
                int separator = query == null ? -1 : query.indexOf(':');
                String field = separator < 0 ? null : query.substring(0, separator);
                String fixtureQuery = field == null ? null : fixture.get(field);
                if (fixtureQuery != null) {
                    return super.createParser(fixtureQuery, localParams, params, request);
                }
            }
            List<SolrQueryRequest> observed = DELEGATED_REQUESTS.get();
            if (observed != null) {
                observed.add(request);
                request.getSearcher();
            }
            QParser delegate = super.createParser(query, localParams, params, request);
            if (mode != DelegatedQueryMode.OPTIONAL) {
                return delegate;
            }

            AqpAdsabsQParser.markGeneratedFieldQuery(delegate);
            return new QParser(query, localParams, params, request) {
                @Override
                public Query parse() throws SyntaxError {
                    Query candidate = delegate.getQuery();
                    var result = new BooleanQuery.Builder();
                    if (candidate != null
                            && !(candidate instanceof MatchNoDocsQuery)
                            && !(candidate instanceof BooleanQuery bool
                                    && bool.clauses().isEmpty())) {
                        result.add(candidate, BooleanClause.Occur.SHOULD);
                    }
                    return result.build();
                }
            };
        }
    }

    private static AqpExtendedDismaxQParser.ExtendedSolrQueryParser newDismaxFieldParser(
            SolrQueryRequest request) throws SyntaxError {
        var outer =
                (AqpExtendedDismaxQParser)
                        QParser.getParser(request.getParams().get("q"), "adismax", request);
        return outer.new ExtendedSolrQueryParser(outer, "title");
    }

    private void assertParserHits(SolrQueryRequest request, String... expectedIds)
            throws Exception {
        try (request) {
            Query query = getParser(request).getQuery();
            TopDocs hits = request.getSearcher().search(query, expectedIds.length + 1);
            assertEquals(query.toString(), expectedIds.length, hits.totalHits.value);
            var ids = new ArrayList<String>(hits.scoreDocs.length);
            for (var hit : hits.scoreDocs) {
                ids.add(request.getSearcher().doc(hit.doc).get("id"));
            }
            ids.sort(String::compareTo);
            assertEquals(List.of(expectedIds), ids);
        }
    }

    private float scoreForOnlyDismaxHit(String query, String... options) throws Exception {
        String[] params = new String[4 + options.length];
        params[0] = "defType";
        params[1] = "adismax";
        params[2] = "q";
        params[3] = query;
        System.arraycopy(options, 0, params, 4, options.length);
        try (SolrQueryRequest request = req(params)) {
            Query parsed = getParser(request).getQuery();
            TopDocs hits = request.getSearcher().search(parsed, 2);
            assertEquals(1L, hits.totalHits.value);
            return hits.scoreDocs[0].score;
        }
    }

    private float scoreOfOnlyHit(String... options) throws Exception {
        String[] params = new String[6 + options.length];
        params[0] = "defType";
        params[1] = "aqp";
        params[2] = "q";
        params[3] = "title:rankprobe";
        params[4] = "aqp.classic_scoring.modifier";
        params[5] = "";
        System.arraycopy(options, 0, params, 6, options.length);
        try (SolrQueryRequest request = req(params)) {
            Query query = getParser(request).getQuery();
            TopDocs hits = request.getSearcher().search(query, 2);
            assertEquals(1L, hits.totalHits.value);
            return hits.scoreDocs[0].score;
        }
    }

    private Query parse(String query, String... extraParams) throws Exception {
        String[] params = new String[4 + extraParams.length];
        params[0] = "defType";
        params[1] = "aqp";
        params[2] = "q";
        params[3] = query;
        System.arraycopy(extraParams, 0, params, 4, extraParams.length);
        SolrQueryRequest request = req(params);
        try {
            return getParser(request).getQuery();
        } finally {
            request.close();
        }
    }

    private Map<String, Float> fieldBoosts(Query query) {
        assertTrue(query.toString(), query instanceof DisjunctionMaxQuery);
        Map<String, Float> fields = new HashMap<>();
        for (Query disjunct : ((DisjunctionMaxQuery) query).getDisjuncts()) {
            float boost = 1.0f;
            Query clause = disjunct;
            if (clause instanceof BoostQuery boosted) {
                boost = boosted.getBoost();
                clause = boosted.getQuery();
            }
            assertTrue(clause.toString(), clause instanceof TermQuery);
            Term term = ((TermQuery) clause).getTerm();
            assertEquals("quartzprobe", term.text());
            assertNull("duplicate field disjunct", fields.put(term.field(), boost));
        }
        return fields;
    }

    private static Set<Term> termsIn(Query query) {
        Set<Term> terms = new HashSet<>();
        query.visit(QueryVisitor.termCollector(terms));
        return terms;
    }

    private static String exceptionMessages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current.getMessage() != null) {
                messages.append(current.getMessage()).append('\n');
            }
        }
        return messages.toString();
    }

    private void clearFixtureIndex() {
        assertU(delQ("*:*"));
        assertU(commit("waitSearcher", "true"));
    }
}
