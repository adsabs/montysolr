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

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.LowerCaseFilter;
import org.apache.lucene.analysis.StopFilter;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class TestDismaxCanonicalAnalysis extends SolrTestCaseJ4 {
    @BeforeClass
    public static void beforeClass() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        Path source = Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "schema.xml")).toURI());
        Path fixture = createTempDir().resolve("schema.xml");
        Files.writeString(
                fixture,
                Files.readString(source)
                        .replace(
                                "<field name=\"unfielded_search\" type=\"ads_text\"",
                                "<field name=\"unfielded_search\" type=\"canonical_fixture\"")
                        .replace(
                                "</types>",
                                """
                        <fieldType name="canonical_fixture" class="solr.TextField">
                            <analyzer class="%s"/>
                        </fieldType>
                        <fieldType name="canonical_phrase" class="solr.TextField">
                            <analyzer>
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                            </analyzer>
                        </fieldType>
                        <fieldType name="canonical_qf" class="solr.TextField">
                            <analyzer type="index">
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                            </analyzer>
                            <analyzer type="query">
                                <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                                <filter class="solr.StopFilterFactory" words="ads_text.kill" ignoreCase="true"/>
                            </analyzer>
                        </fieldType>
                </types>
                """
                                        .formatted(CanonicalAnalyzer.class.getName()))
                        .replace(
                                "</fields>",
                                """
                        <field name="canonical_phrase" type="canonical_phrase" indexed="true" stored="true"/>
                        <field name="canonical_qf" type="canonical_qf" indexed="true" stored="true"/>
                        </fields>
                        """));
        SolrTestSetup.initCore(conf + "solrconfig.xml", fixture.toString());
    }

    public void testUnsignedUnfieldedClauseUsesCanonicalStopwordPolicy() throws Exception {
        try (SolrQueryRequest request = req("q", "series:galaxy", "qf", "series", "tie", "0.1")) {
            var parser = new TestDismaxAnalyzerFallback.UnfieldedClauseParser(request);
            assertNull(parser.unfieldedClause("the"));
            assertEquals(
                    new DisjunctionMaxQuery(
                            List.of(new TermQuery(new Term("series", "galaxy"))), 0.1f),
                    parser.unfieldedClause("galaxy"));
        }
    }

    public void testNamedFieldAliasUsesItsFieldAnalyzerInsteadOfTheCanonicalAnalyzer()
            throws Exception {
        try (SolrQueryRequest request = req("q", "topic:the")) {
            var outer =
                    (AqpExtendedDismaxQParser) QParser.getParser("topic:the", "adismax", request);
            var parser = outer.new ExtendedSolrQueryParser(outer, "series");
            parser.addAlias("topic", 0.1f, Map.of("series", 1f));

            assertEquals(
                    new DisjunctionMaxQuery(
                            List.of(new TermQuery(new Term("series", "the"))), 0.1f),
                    parser.getFieldQuery("topic", "the", false, false));
        }
    }

    public void testLocalExactSearchOverridesTheCanonicalStopwordPolicy() throws Exception {
        try (SolrQueryRequest request = req("q", "series:galaxy", "qf", "series", "tie", "0.1")) {
            var ordinary =
                    new TestDismaxAnalyzerFallback.UnfieldedClauseParser(
                            request, new ModifiableSolrParams().set("aqp.exact.search", false));
            assertNull(ordinary.unfieldedClause("the"));

            var exact = new ModifiableSolrParams().set("aqp.exact.search", true);
            var parser = new TestDismaxAnalyzerFallback.UnfieldedClauseParser(request, exact);
            assertEquals(
                    new DisjunctionMaxQuery(
                            List.of(new TermQuery(new Term("series", "the"))), 0.1f),
                    parser.unfieldedClause("the"));
        }
    }

    public void testMissingOrEmptyQueryIsEligibleForAStopwordRetryButExplicitNoMatchIsNot() {
        assertTrue(
                "an analyzer may produce no query at all", AqpExtendedDismaxQParser.isEmpty(null));
        var empty = new BooleanQuery.Builder();
        assertTrue(AqpExtendedDismaxQParser.isEmpty(empty.build()));
        assertFalse(AqpExtendedDismaxQParser.isEmpty(new MatchNoDocsQuery("explicit rejection")));

        empty.add(new TermQuery(new Term("series", "galaxy")), BooleanClause.Occur.SHOULD);
        assertFalse(AqpExtendedDismaxQParser.isEmpty(empty.build()));
    }

    public void testOptionalDismaxRanksAnExactShingleAboveOneMissingAWord() {
        try {
            assertU(
                    adoc(
                            "id",
                            "9930",
                            "bibcode",
                            "phrase-stopword-exact",
                            "canonical_qf",
                            "rankalpha rankomega",
                            "canonical_phrase",
                            "rankalpha the rankomega"));
            assertU(
                    adoc(
                            "id",
                            "9931",
                            "bibcode",
                            "phrase-stopword-omitted",
                            "canonical_qf",
                            "rankalpha rankomega",
                            "canonical_phrase",
                            "rankalpha rankomega"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "rankalpha the rankomega",
                            "qf",
                            "canonical_qf",
                            "pf3",
                            "canonical_phrase^100",
                            "q.op",
                            "OR",
                            "mm",
                            "100%",
                            "sow",
                            "true",
                            "fl",
                            "id",
                            "sort",
                            "score desc,id desc"),
                    "//*[@numFound='2']",
                    "//result/doc[1]/str[@name='id'][.='9930']",
                    "//result/doc[2]/str[@name='id'][.='9931']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testOptionalDismaxCanRetainQfStopwordsWhenConfigured() {
        try {
            assertU(
                    adoc(
                            "id",
                            "9932",
                            "bibcode",
                            "configured-stopword-present",
                            "canonical_phrase",
                            "rankanchor the"));
            assertU(
                    adoc(
                            "id",
                            "9933",
                            "bibcode",
                            "configured-stopword-absent",
                            "canonical_phrase",
                            "rankanchor"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "rankanchor the",
                            "qf",
                            "canonical_phrase",
                            "stopwords",
                            "false",
                            "q.op",
                            "AND",
                            "mm",
                            "100%",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9932']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testCanonicalAnalysisEndsTheTokenStreamBeforeClosingIt() {
        try {
            assertU(adoc("id", "9891", "bibcode", "canonical-match", "series", "spectrometer"));
            assertU(adoc("id", "9892", "bibcode", "canonical-other", "series", "galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "spectrometer",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9891']");
            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "(spectrometer )",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9891']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testPhraseFieldDoesNotTreatAnExplicitOrAsAPhraseTerm() throws Exception {
        try {
            // The first document must stay ahead when the operator is omitted from shingles.
            assertU(
                    adoc(
                            "id",
                            "9920",
                            "bibcode",
                            "canonical-phrase-operator-decoy",
                            "canonical_phrase",
                            "phrasealpha betweenword phraseomega"));
            assertU(
                    adoc(
                            "id",
                            "9921",
                            "bibcode",
                            "canonical-phrase-operator-literal",
                            "canonical_phrase",
                            "phrasealpha OR phraseomega"));
            assertU(commit("waitSearcher", "true"));

            try (var request =
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "phrasealpha OR phraseomega",
                            "qf",
                            "canonical_phrase",
                            "pf",
                            "canonical_phrase^20",
                            "mm",
                            "0%",
                            "sow",
                            "true",
                            "fl",
                            "id")) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                request.getParams().get("q"), null, request.getParams(), request);
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 2).scoreDocs;
                assertEquals(2, hits.length);
                assertEquals("9920", searcher.storedFields().document(hits[0].doc).get("id"));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testQuotedUppercaseOrDoesNotDisableInheritedMinimumMatch() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9940",
                            "bibcode",
                            "quoted-or-with-all-terms",
                            "canonical_phrase",
                            "rankalpha or rankomega"));
            assertU(
                    adoc(
                            "id",
                            "9941",
                            "bibcode",
                            "quoted-or-without-operator-term",
                            "canonical_phrase",
                            "rankalpha rankomega"));
            assertU(commit("waitSearcher", "true"));

            var localParams = new ModifiableSolrParams().set("mm", "100%");
            try (var request =
                    req(
                            "qf",
                            "canonical_phrase",
                            "q.op",
                            "OR",
                            "lowercaseOperators",
                            "true",
                            "sow",
                            "true")) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                "rankalpha \"OR\" the rankomega",
                                localParams,
                                request.getParams(),
                                request);
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 10).scoreDocs;

                assertEquals(1, hits.length);
                assertEquals("9940", searcher.storedFields().document(hits[0].doc).get("id"));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testRangeSeparatorIsNotAddedToThePhraseBoost() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9922",
                            "bibcode",
                            "literal-range-separator",
                            "canonical_phrase",
                            "probealpha to probeomega"));
            assertU(
                    adoc(
                            "id",
                            "9923",
                            "bibcode",
                            "adjacent-range-operands",
                            "canonical_phrase",
                            "probealpha probeomega"));
            assertU(commit("waitSearcher", "true"));

            String text = "probealpha TO probeomega";
            try (var request =
                    req("q", text, "qf", "canonical_phrase", "pf", "canonical_phrase^10")) {
                var params = request.getParams();
                var parser = new AqpExtendedDismaxQParser(text, null, params, request);
                var query =
                        new BooleanQuery.Builder()
                                .add(new MatchAllDocsQuery(), BooleanClause.Occur.FILTER);
                parser.addPhraseFieldQueries(
                        query,
                        parser.splitIntoClauses(text, false),
                        new AqpExtendedDismaxQParser.ExtendedDismaxConfiguration(
                                null, params, request));

                var searcher = request.getSearcher();
                var hits = searcher.search(query.build(), 2).scoreDocs;
                assertEquals(2, hits.length);
                assertEquals("9923", searcher.storedFields().document(hits[0].doc).get("id"));
                assertTrue(hits[0].score > hits[1].score);
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSignedAndQuotedUnfieldedValuesRemainSearchableWithUtf16Text() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9893",
                            "bibcode",
                            "canonical-signed",
                            "series",
                            "🛰 the spectrometer"));
            assertU(
                    adoc(
                            "id",
                            "9894",
                            "bibcode",
                            "canonical-without-stopword",
                            "series",
                            "🛰 spectrometer"));
            assertU(
                    adoc(
                            "id",
                            "9895",
                            "bibcode",
                            "canonical-with-galaxy",
                            "series",
                            "🛰 the galaxy"));
            assertU(
                    adoc(
                            "id",
                            "9896",
                            "bibcode",
                            "canonical-boolean-operator",
                            "series",
                            "spectrometer galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "spectrometer +THE",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9893']");
            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "🛰 +THE -galaxy +the",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9893']");
            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "🛰 +(spectrometer +THE)",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9893']");
            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "+🛰 +\"the\"",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='9893']",
                    "//doc/str[@name='id'][.='9895']");
            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "spectrometer AND galaxy",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9896']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testEscapedFallbackReusesSignedStopwordAfterDiscardingTheOriginalParse()
            throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9903",
                            "bibcode",
                            "canonical-escaped-fallback-with-stopword",
                            "series",
                            "spectrometer the"));
            assertU(
                    adoc(
                            "id",
                            "9904",
                            "bibcode",
                            "canonical-escaped-fallback-without-stopword",
                            "series",
                            "spectrometer"));
            assertU(commit("waitSearcher", "true"));

            try (var request = req("qf", "series", "q.op", "OR", "mm", "0%", "sow", "true")) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                "spectrometer +THE", null, request.getParams(), request) {
                            @Override
                            protected Query parseOriginalQuery(
                                    ExtendedSolrQueryParser nested,
                                    String input,
                                    List<Clause> clauses,
                                    ExtendedDismaxConfiguration config) {
                                // Exercise recovery after the original parse has consumed the
                                // signed clause.
                                assertNotNull(
                                        super.parseOriginalQuery(nested, input, clauses, config));
                                return null;
                            }
                        };
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 2).scoreDocs;
                assertEquals(1, hits.length);
                assertEquals("9903", searcher.storedFields().document(hits[0].doc).get("id"));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSignedStopwordSurvivesAGroupedUnfieldedClause() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9901",
                            "bibcode",
                            "canonical-group-with-stopword",
                            "series",
                            "the spectrometer galaxy"));
            assertU(
                    adoc(
                            "id",
                            "9902",
                            "bibcode",
                            "canonical-group-without-stopword",
                            "series",
                            "spectrometer galaxy"));
            assertU(commit("waitSearcher", "true"));

            // A grouped, non-simple clause is not a signed-term candidate and
            // must not displace the following required stopword.
            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "spectrometer (+galaxy) +THE",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9901']");
            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "(+galaxy) +THE",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9901']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testEscapedClosingPunctuationDoesNotDisplaceARequiredStopword() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9910",
                            "bibcode",
                            "canonical-closing-punctuation-with-stopword",
                            "series",
                            ") the"));
            assertU(
                    adoc(
                            "id",
                            "9911",
                            "bibcode",
                            "canonical-closing-punctuation-without-stopword",
                            "series",
                            ")"));
            assertU(commit("waitSearcher", "true"));

            try (var request =
                    req("q", "\\) +THE", "qf", "series", "q.op", "OR", "mm", "0%", "sow", "true")) {
                var parser = parserWithWhitespaceTrimmedStructuralClause(request, "\\)");
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 10).scoreDocs;

                assertEquals(1, hits.length);
                assertEquals("9910", searcher.storedFields().document(hits[0].doc).get("id"));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testStructuralGroupClauseWithoutAScalarDoesNotDisplaceARequiredStopword()
            throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9961",
                            "bibcode",
                            "canonical-group-token-with-stopword",
                            "series",
                            "spectrometer the"));
            assertU(
                    adoc(
                            "id",
                            "9962",
                            "bibcode",
                            "canonical-group-token-without-stopword",
                            "series",
                            "spectrometer"));
            assertU(commit("waitSearcher", "true"));

            String input = "+(spectrometer) +THE";
            try (var request =
                    req("q", input, "qf", "series", "q.op", "OR", "mm", "0%", "sow", "true")) {
                var parser =
                        new AqpExtendedDismaxQParser(input, null, request.getParams(), request) {
                            @Override
                            public List<Clause> splitIntoClauses(String text, boolean ignoreQuote) {
                                if (!text.startsWith("+(")) {
                                    return super.splitIntoClauses(text, ignoreQuote);
                                }
                                var clauses =
                                        super.splitIntoClauses(text.substring(2), ignoreQuote);
                                // The required group delimiter contributes syntax, not a scalar
                                // value.
                                var opening = new Clause();
                                opening.raw = "+(";
                                opening.must = '+';
                                opening.hasSpecialSyntax = true;
                                clauses.addFirst(opening);
                                return clauses;
                            }
                        };

                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 10).scoreDocs;
                assertEquals(1, hits.length);
                assertEquals("9961", searcher.storedFields().document(hits[0].doc).get("id"));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testRepeatedEscapedClosingPunctuationDoesNotDisplaceARequiredStopword()
            throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9912",
                            "bibcode",
                            "canonical-repeated-closing-punctuation-with-stopword",
                            "series",
                            ")) the"));
            assertU(
                    adoc(
                            "id",
                            "9913",
                            "bibcode",
                            "canonical-repeated-closing-punctuation-without-stopword",
                            "series",
                            "))"));
            assertU(commit("waitSearcher", "true"));

            try (var request =
                    req(
                            "q",
                            "\\)\\) +THE",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "mm",
                            "0%",
                            "sow",
                            "true")) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                request.getParams().get("q"), null, request.getParams(), request);
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 10).scoreDocs;
                assertEquals(1, hits.length);
                assertEquals("9912", searcher.storedFields().document(hits[0].doc).get("id"));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testBooleanOperatorDoesNotDisplaceARequiredStopword() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9914",
                            "bibcode",
                            "canonical-boolean-operator-with-stopword",
                            "series",
                            "spectrometer the"));
            assertU(
                    adoc(
                            "id",
                            "9915",
                            "bibcode",
                            "canonical-boolean-operator-without-stopword",
                            "series",
                            "spectrometer"));
            assertU(commit("waitSearcher", "true"));

            try (var request =
                    req(
                            "q",
                            "spectrometer AND +THE",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "mm",
                            "0%",
                            "sow",
                            "true")) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                request.getParams().get("q"), null, request.getParams(), request);
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 10).scoreDocs;
                assertEquals(1, hits.length);
                assertEquals("9914", searcher.storedFields().document(hits[0].doc).get("id"));
            }

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "spectrometer or +THE",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "lowercaseOperators",
                            "true",
                            "mm",
                            "0%",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9914']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testEscapedClosingPunctuationDoesNotDisplaceARequiredStopwordAfterAnOrdinaryClause()
            throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9954",
                            "bibcode",
                            "canonical-closing-punctuation-after-term-with-stopword",
                            "series",
                            "rangeword ) the"));
            assertU(
                    adoc(
                            "id",
                            "9955",
                            "bibcode",
                            "canonical-closing-punctuation-after-term-without-stopword",
                            "series",
                            "rangeword )"));
            assertU(commit("waitSearcher", "true"));

            try (var request =
                    req(
                            "q",
                            "rangeword \\) +THE",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "mm",
                            "0%",
                            "sow",
                            "true")) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                request.getParams().get("q"), null, request.getParams(), request);
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 10).scoreDocs;

                assertEquals(1, hits.length);
                assertEquals(
                        "canonical-closing-punctuation-after-term-with-stopword",
                        searcher.storedFields().document(hits[0].doc).get("bibcode"));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testRangeOperatorDoesNotDisplaceARequiredUnfieldedStopword() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9918",
                            "bibcode",
                            "canonical-range-with-stopword",
                            "series",
                            "alpha the"));
            assertU(
                    adoc(
                            "id",
                            "9919",
                            "bibcode",
                            "canonical-range-without-stopword",
                            "series",
                            "beta"));
            assertU(commit("waitSearcher", "true"));

            try (var request =
                    req(
                            "q",
                            "series:[alpha TO omega] +THE",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "mm",
                            "0%",
                            "sow",
                            "true")) {
                var parser = parserWithWhitespaceTrimmedStructuralClause(request, "TO");
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 10).scoreDocs;

                assertEquals(1, hits.length);
                assertEquals(
                        "canonical-range-with-stopword",
                        searcher.storedFields().document(hits[0].doc).get("bibcode"));
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    private AqpExtendedDismaxQParser parserWithWhitespaceTrimmedStructuralClause(
            SolrQueryRequest request, String structuralToken) {
        String query = request.getParams().get("q");
        return new AqpExtendedDismaxQParser(query, null, request.getParams(), request) {
            @Override
            public List<Clause> splitIntoClauses(String text, boolean ignoreQuote) {
                List<Clause> clauses = super.splitIntoClauses(text, ignoreQuote);
                for (Clause clause : clauses) {
                    if (clause.field == null
                            && !clause.isPhrase
                            && structuralToken.equalsIgnoreCase(clause.val)) {
                        // Model a splitter that trims outside whitespace from a standalone
                        // structural token.
                        clause.hasWhitespace = false;
                    }
                }
                return clauses;
            }
        };
    }

    public void testWildcardClauseDoesNotDisplaceARequiredStopword() {
        try {
            assertU(
                    adoc(
                            "id",
                            "9916",
                            "bibcode",
                            "canonical-wildcard-with-stopword",
                            "series",
                            "spectrometer the"));
            assertU(
                    adoc(
                            "id",
                            "9917",
                            "bibcode",
                            "canonical-wildcard-without-stopword",
                            "series",
                            "spectrometer"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "spectrometer* +THE",
                            "qf",
                            "series",
                            "q.op",
                            "OR",
                            "mm",
                            "0%",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9916']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testAqpEndsCanonicalAnalysisOfBothSearchableAndStoppedFragments() {
        try {
            assertU(
                    adoc(
                            "id",
                            "9884",
                            "bibcode",
                            "aqp-canonical-with-stopword",
                            "series",
                            "quasar the"));
            assertU(
                    adoc(
                            "id",
                            "9885",
                            "bibcode",
                            "aqp-canonical-without-stopword",
                            "series",
                            "quasar"));
            assertU(commit("waitSearcher", "true"));

            // The schema's canonical analyzer requires end() before close(),
            // even for a fragment whose stop filter emits no tokens.
            assertQ(
                    req(
                            "defType",
                            "aqp",
                            "q",
                            "quasar AND +the",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9884']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testAllStopwordQueryRetriesWithTheUnfilteredFieldAnalyzer() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9897",
                            "bibcode",
                            "canonical-stopword-only",
                            "keyword_facet",
                            "the"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "the",
                            "qf",
                            "keyword_facet",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9897']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testClassicEdismaxCanDisableTheCustomQueryFieldStopFilter() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9898",
                            "bibcode",
                            "classic-stopword-target",
                            "canonical_qf",
                            "the"));
            assertU(
                    adoc(
                            "id",
                            "9899",
                            "bibcode",
                            "classic-stopword-decoy",
                            "canonical_qf",
                            "quasar"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "edismax",
                            "q",
                            "the",
                            "qf",
                            "canonical_qf",
                            "stopwords",
                            "false",
                            "sow",
                            "true",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9898']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public static final class CanonicalAnalyzer extends Analyzer {

        private static final CharArraySet STOP_WORDS = new CharArraySet(List.of("the"), false);

        @Override
        protected TokenStreamComponents createComponents(String fieldName) {
            var tokenizer = new WhitespaceTokenizer();
            var filtered = new StopFilter(new LowerCaseFilter(tokenizer), STOP_WORDS);
            return new TokenStreamComponents(
                    tokenizer,
                    new TokenFilter(filtered) {
                        private boolean active;
                        private boolean ended;

                        @Override
                        public void reset() throws IOException {
                            super.reset();
                            active = true;
                            ended = false;
                        }

                        @Override
                        public boolean incrementToken() throws IOException {
                            return input.incrementToken();
                        }

                        @Override
                        public void end() throws IOException {
                            super.end();
                            ended = true;
                        }

                        @Override
                        public void close() throws IOException {
                            try {
                                assertTrue(
                                        "canonical analysis must call end before closing",
                                        !active || ended);
                            } finally {
                                active = false;
                                super.close();
                            }
                        }
                    });
        }
    }
}
