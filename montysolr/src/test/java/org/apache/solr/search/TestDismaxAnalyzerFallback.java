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
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.synonym.SynonymGraphFilter;
import org.apache.lucene.analysis.synonym.SynonymMap;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.classic.ParseException;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.util.CharsRefBuilder;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.parser.SolrQueryParserBase.SynonymQueryStyle;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestDismaxAnalyzerFallback extends SolrTestCaseJ4 {
    private static final String KEEP = "fallback_index_keeps_words";
    private static final int VALUE_GAP = 17;
    // Give the otherwise unbound dismax placeholder an analyzer in this test schema.
    private static final String FALLBACK_FIELD = "\uFFFC\uFFFC\uFFFC";
    private static final String FALLBACK_TYPE = "fallback_placeholder";
    private static final String DROP = "fallback_index_drops_words";
    private static final String SHARED = "fallback_shared_stop_analyzer";
    private static final String EXTERNAL = "fallback_external_index_analyzer";
    private static final String STOP =
            """
            <filter class="solr.StopFilterFactory" words="ads_text.kill"/>
            """;

    @BeforeClass
    public static void beforeClass() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        Path original = Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "schema.xml")).toURI());
        Path fixture = createTempDir().resolve("schema.xml");
        Files.writeString(
                fixture,
                Files.readString(original)
                        .replaceAll("<field name=\"unfielded_search\"\\s+[^>]*/>", "")
                        .replace(
                                "</types>",
                                type(
                                                KEEP,
                                                " positionIncrementGap=\"" + VALUE_GAP + "\"",
                                                analyzer(" type=\"index\"", "")
                                                        + analyzer(" type=\"query\"", STOP))
                                        + type(
                                                DROP,
                                                analyzer(" type=\"index\"", STOP)
                                                        + analyzer(" type=\"query\"", STOP))
                                        + type(SHARED, analyzer("", STOP))
                                        + type(
                                                EXTERNAL,
                                                """
                                <analyzer type="index" class="org.apache.lucene.analysis.core.WhitespaceAnalyzer"/>
                                """
                                                        + analyzer(" type=\"query\"", STOP))
                                        + type(
                                                FALLBACK_TYPE,
                                                """
                                <analyzer>
                                    <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                                    <filter class="solr.ASCIIFoldingFilterFactory" preserveOriginal="true"/>
                                </analyzer>
                                """)
                                        + "</types>")
                        .replace(
                                "</fields>",
                                field(KEEP)
                                        + field(DROP)
                                        + field(SHARED)
                                        + field(EXTERNAL)
                                        + "<field name=\""
                                        + FALLBACK_FIELD
                                        + "\" type=\""
                                        + FALLBACK_TYPE
                                        + "\" indexed=\"true\"/>"
                                        + "</fields>"));
        SolrTestSetup.initCore(conf + "solrconfig.xml", fixture.toString());
    }

    public void testStandardFallbackEnforcesMinimumSizeForAnUnaliasedPhrase() throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe galaxyprobe")) {
            var parser = fieldParser(request, FALLBACK_FIELD);
            parser.minClauseSize = 2;
            var phrase =
                    (PhraseQuery)
                            parser.getFieldQuery(FALLBACK_FIELD, "quartzprobe galaxyprobe", 3);
            assertEquals(3, phrase.getSlop());
            assertArrayEquals(
                    new Term[] {
                        new Term(FALLBACK_FIELD, "quartzprobe"),
                        new Term(FALLBACK_FIELD, "galaxyprobe")
                    },
                    phrase.getTerms());

            parser.minClauseSize = 3;
            assertNull(parser.getFieldQuery(FALLBACK_FIELD, "quartzprobe galaxyprobe", 3));
        }
    }

    public void testStopwordRetainingAnalyzerPreservesTheGapBetweenFieldValues() throws Exception {
        try (SolrQueryRequest request = req("q", "the galaxyprobe");
                Analyzer analyzer = fieldParser(request, KEEP).noStopwordFilterAnalyzer(KEEP)) {
            var index = new MemoryIndex();
            index.addField(KEEP, "the", analyzer);
            index.addField(KEEP, "galaxyprobe", analyzer);

            assertEquals(0f, index.search(new PhraseQuery(KEEP, "the", "galaxyprobe")), 0f);
            assertEquals(
                    0f,
                    index.search(new PhraseQuery(VALUE_GAP - 1, KEEP, "the", "galaxyprobe")),
                    0f);
            assertTrue(index.search(new PhraseQuery(VALUE_GAP, KEEP, "the", "galaxyprobe")) > 0f);
        }
    }

    public void testStandardFallbackEnforcesMinimumPositionsForAnUnaliasedSynonymPhrase()
            throws Exception {
        try (SolrQueryRequest request = req("q", "café quartzprobe")) {
            var parser = fieldParser(request, FALLBACK_FIELD);
            parser.minClauseSize = 2;
            var phrase =
                    (MultiPhraseQuery) parser.getFieldQuery(FALLBACK_FIELD, "café quartzprobe", 3);
            assertEquals(3, phrase.getSlop());
            assertArrayEquals(new int[] {0, 1}, phrase.getPositions());
            assertEquals(
                    Set.of(new Term(FALLBACK_FIELD, "café"), new Term(FALLBACK_FIELD, "cafe")),
                    Set.of(phrase.getTermArrays()[0]));

            parser.minClauseSize = 3;
            assertNull(parser.getFieldQuery(FALLBACK_FIELD, "café quartzprobe", 3));
        }
    }

    public void testStandardFallbackAllowsOneTermOnlyAtTheSingleClauseMinimum() throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var parser = fieldParser(request, FALLBACK_FIELD);
            parser.minClauseSize = 1;
            assertEquals(
                    new TermQuery(new Term(FALLBACK_FIELD, "quartzprobe")),
                    parser.getFieldQuery(FALLBACK_FIELD, "quartzprobe", true, false));

            parser.minClauseSize = 2;
            assertNull(parser.getFieldQuery(FALLBACK_FIELD, "quartzprobe", true, false));
        }
    }

    public void testStandardFallbackKeepsSpanQueriesFromAFieldParserExtension() throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe")) {
            var outer =
                    (AqpExtendedDismaxQParser) QParser.getParser("quartzprobe", "adismax", request);
            var span = new SpanTermQuery(new Term("title", "quartzprobe"));
            var parser =
                    outer.new ExtendedSolrQueryParser(outer, FALLBACK_FIELD) {
                        @Override
                        protected Query newFieldQuery(
                                Analyzer analyzer,
                                String field,
                                String text,
                                boolean quoted,
                                boolean autoPhrase,
                                boolean graph,
                                SynonymQueryStyle style) {
                            return span;
                        }
                    };
            parser.minClauseSize = 2;
            assertEquals(span, parser.getFieldQuery(FALLBACK_FIELD, "quartzprobe", true, false));
        }
    }

    public void testStandardFallbackKeepsTheTermsAndMinimumMatchOfAnUnaliasedList()
            throws Exception {
        try (SolrQueryRequest request = req("q", "quartzprobe galaxyprobe")) {
            var parser = fieldParser(request, FALLBACK_FIELD);
            parser.minShouldMatch = "100%";
            var terms =
                    (BooleanQuery)
                            parser.getFieldQuery(
                                    FALLBACK_FIELD, List.of("quartzprobe", "galaxyprobe"), false);

            assertEquals(2, terms.getMinimumNumberShouldMatch());
            assertEquals(
                    List.of(
                            new TermQuery(new Term(FALLBACK_FIELD, "quartzprobe")),
                            new TermQuery(new Term(FALLBACK_FIELD, "galaxyprobe"))),
                    terms.clauses().stream().map(BooleanClause::getQuery).toList());
        }
    }

    public void testFallbackKeepsAStopwordOnlyWhenTheIndexCanContainIt() throws Exception {
        assertNull(analyze(KEEP, "THE", false));
        assertEquals(new TermQuery(new Term(KEEP, "the")), analyze(KEEP, "THE", true));
        assertNull(analyze(DROP, "THE", true));
        assertNull(analyze(SHARED, "THE", true));
    }

    public void testFallbackKeepsQueryFilteringWhenItCannotInspectTheIndexAnalyzer()
            throws Exception {
        assertNull(analyze(EXTERNAL, "THE", true));
    }

    public void testFallbackLeavesAnExactFieldWithoutATokenizerChainAlone() throws Exception {
        assertEquals(new TermQuery(new Term("id", "MiXeD-Id")), analyze("id", "MiXeD-Id", true));
    }

    public void testRemovingTheStopFilterPreservesNormalizationOnBothSides() throws Exception {
        assertEquals(new TermQuery(new Term(KEEP, "cafe")), analyze(KEEP, "CAFÉ", true));
    }

    public void testFallbackStillNormalizesTextWhenThereIsNoStopFilterToRemove() throws Exception {
        assertEquals(
                new TermQuery(new Term("series", "galaxy")), analyze("series", "GALAXY", true));
    }

    public void testUnfieldedQueriesUseFieldAnalysisWhenThereIsNoCanonicalAnalyzer() {
        try {
            assertU(adoc("id", "9791", "bibcode", "fallback-both-words", "series", "the galaxy"));
            assertU(adoc("id", "9792", "bibcode", "fallback-one-word", "series", "galaxy"));
            assertU(adoc("id", "9793", "bibcode", "fallback-wrong-field", "title", "the galaxy"));
            assertU(commit("waitSearcher", "true"));

            assertQ(
                    req(
                            "defType",
                            "adismax",
                            "q",
                            "the galaxy",
                            "qf",
                            "series",
                            "sow",
                            "true",
                            "mm",
                            "100%",
                            "q.op",
                            "AND",
                            "fl",
                            "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9791']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testPhraseShinglesRetainStopwordsForTheirIndexableFieldAnalyzer() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9794",
                            "bibcode",
                            "phrase-stopword-decoy",
                            "series",
                            "ruby the giant",
                            KEEP,
                            "ruby filler giant"));
            assertU(
                    adoc(
                            "id",
                            "9795",
                            "bibcode",
                            "phrase-stopword-target",
                            "series",
                            "ruby the giant",
                            KEEP,
                            "ruby the giant"));
            assertU(commit("waitSearcher", "true"));

            try (SolrQueryRequest request =
                    req(
                            "q",
                            "ruby the giant",
                            "qf",
                            "series",
                            "pf",
                            KEEP,
                            "q.op",
                            "AND",
                            "mm",
                            "100%",
                            "sow",
                            "true")) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                request.getParams().get("q"), null, request.getParams(), request) {
                            @Override
                            protected ExtendedSolrQueryParser createEdismaxQueryParser(
                                    QParser owner, String field) {
                                return new ExtendedSolrQueryParser(owner, field) {
                                    @Override
                                    protected Query getFieldQuery(
                                            String alias, String text, int slop)
                                            throws SyntaxError {
                                        var mapped = getAlias(alias);
                                        if (mapped != null && mapped.fields.containsKey(KEEP)) {
                                            // This extension uses the configured native analyzer
                                            // for its phrase field.
                                            return newFieldQuery(
                                                    request.getSchema()
                                                            .getFieldType(KEEP)
                                                            .getQueryAnalyzer(),
                                                    KEEP,
                                                    text,
                                                    true,
                                                    false,
                                                    true,
                                                    SynonymQueryStyle.AS_SAME_TERM);
                                        }
                                        return super.getFieldQuery(alias, text, slop);
                                    }
                                };
                            }
                        };
                var searcher = request.getSearcher();
                var hits = searcher.search(parser.getQuery(), 10).scoreDocs;

                assertEquals(2, hits.length);
                assertEquals(
                        "phrase-stopword-target",
                        searcher.storedFields().document(hits[0].doc).get("bibcode"));
                assertTrue(hits[0].score > hits[1].score);
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testPhraseShinglesPassTheConfiguredWhitespaceModeToNativeAnalysis()
            throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9796",
                            "bibcode",
                            "phrase-synonym-target",
                            "series",
                            "new york",
                            KEEP,
                            "metropolis"));
            assertU(
                    adoc(
                            "id",
                            "9797",
                            "bibcode",
                            "phrase-synonym-decoy",
                            "series",
                            "new york",
                            KEEP,
                            "new york"));
            assertU(commit("waitSearcher", "true"));

            // The native extension analyzes the unwrapped shingle with its own parser.
            // The multiword synonym can only match when that parser analyzes the terms together.
            String input = "new york";
            try (SolrQueryRequest request =
                            req("q", input, "qf", "series", "pf", KEEP, "sow", "false");
                    Analyzer nativeAnalysis = multiwordPhraseSynonymAnalyzer()) {
                var parser =
                        new AqpExtendedDismaxQParser(
                                request.getParams().get("q"), null, request.getParams(), request) {
                            @Override
                            protected ExtendedSolrQueryParser createEdismaxQueryParser(
                                    QParser owner, String field) {
                                var nativeExtension =
                                        new ExtendedSolrQueryParser(owner, field) {
                                            @Override
                                            public Query parse(String text) throws SyntaxError {
                                                var mapped = getAlias(field);
                                                String shingle = text.strip();
                                                if (mapped == null
                                                        || !mapped.fields.containsKey(KEEP)
                                                        || !shingle.startsWith("\"")
                                                        || shingle.indexOf('"', 1)
                                                                != shingle.length() - 1) {
                                                    return super.parse(text);
                                                }
                                                var nativeParser =
                                                        new QueryParser(KEEP, nativeAnalysis);
                                                nativeParser.setSplitOnWhitespace(
                                                        getSplitOnWhitespace());
                                                nativeParser.setDefaultOperator(
                                                        QueryParser.Operator.AND);
                                                String body =
                                                        shingle.substring(1, shingle.length() - 1);
                                                try {
                                                    return nativeParser.parse(body);
                                                } catch (ParseException e) {
                                                    throw new SyntaxError(e.getMessage());
                                                }
                                            }
                                        };
                                nativeExtension.setSplitOnWhitespace(true);
                                return nativeExtension;
                            }
                        };

                var query =
                        new BooleanQuery.Builder()
                                .add(new MatchAllDocsQuery(), BooleanClause.Occur.FILTER);
                parser.addPhraseFieldQueries(
                        query,
                        parser.splitIntoClauses(input, false),
                        new AqpExtendedDismaxQParser.ExtendedDismaxConfiguration(
                                null, request.getParams(), request));
                Query boosted = query.build();
                var searcher = request.getSearcher();
                var hits = searcher.search(boosted, 10).scoreDocs;
                assertEquals(2, hits.length);
                assertEquals(
                        boosted.toString(),
                        "phrase-synonym-target",
                        searcher.storedFields().document(hits[0].doc).get("bibcode"));
                assertTrue(boosted.toString(), hits[0].score > hits[1].score);
            }
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testMissingCanonicalFieldDoesNotFilterAnIndividualUnfieldedClause()
            throws Exception {
        try (SolrQueryRequest request = req("q", "series:galaxy", "qf", "series", "tie", "0.1")) {
            var parser = new UnfieldedClauseParser(request);
            var expected =
                    new DisjunctionMaxQuery(
                            List.of(new TermQuery(new Term("series", "the"))), 0.1f);
            assertEquals(expected, parser.unfieldedClause("the"));
        }
    }

    public void testAliasRetainsAStopwordOnlyInFieldsThatAnalyzeIt() throws Exception {
        try (SolrQueryRequest request = req("q", "topic:the")) {
            var parser = fieldParser(request, "series");
            parser.addAlias("topic", 0.1f, Map.of(DROP, 1f, "series", 1f));

            assertEquals(
                    new DisjunctionMaxQuery(
                            List.of(new TermQuery(new Term("series", "the"))), 0.1f),
                    parser.getFieldQuery("topic", "the", false, false));
        }
    }

    public void testEscapedFallbackKeepsFieldAliasRoutingWhenABoostCannotBeParsed()
            throws Exception {
        // The caret is literal: a boost would require a number.
        String text = "galaxyprobe^suffix";
        try (SolrQueryRequest request =
                req(
                        "q",
                        "topic:" + text,
                        "qf",
                        KEEP,
                        "f.topic.qf",
                        KEEP + "^2 " + DROP + "^3",
                        "sow",
                        "true")) {
            Query parsed = parser(request).getHighlightQuery();

            assertEquals(Set.of(new Term(KEEP, text), new Term(DROP, text)), queryTerms(parsed));
            assertTrue(
                    parsed.toString(),
                    parsed.toString().contains("(" + DROP + ":" + text + ")^3.0"));
            assertTrue(
                    parsed.toString(),
                    parsed.toString().contains("(" + KEEP + ":" + text + ")^2.0"));
        }
    }

    private static Analyzer multiwordPhraseSynonymAnalyzer() throws Exception {
        var synonyms = new SynonymMap.Builder(true);
        synonyms.add(
                SynonymMap.Builder.join(new String[] {"new", "york"}, new CharsRefBuilder()),
                SynonymMap.Builder.join(new String[] {"metropolis"}, new CharsRefBuilder()),
                false);
        SynonymMap map = synonyms.build();
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                Tokenizer tokenizer = new WhitespaceTokenizer();
                return new TokenStreamComponents(
                        tokenizer, new SynonymGraphFilter(tokenizer, map, false));
            }
        };
    }

    private static AqpExtendedDismaxQParser parser(SolrQueryRequest request) {
        return new AqpExtendedDismaxQParser(
                request.getParams().get("q"), null, request.getParams(), request);
    }

    private static Set<Term> queryTerms(Query query) {
        Set<Term> terms = new HashSet<>();
        query.visit(
                new QueryVisitor() {
                    @Override
                    public void consumeTerms(Query source, Term... consumedTerms) {
                        for (Term term : consumedTerms) {
                            terms.add(term);
                        }
                    }
                });
        return terms;
    }

    static final class UnfieldedClauseParser extends AqpExtendedDismaxQParser {
        private ExtendedSolrQueryParser primaryParser;
        private String unfieldedAlias;

        UnfieldedClauseParser(SolrQueryRequest request) {
            this(request, null);
        }

        UnfieldedClauseParser(SolrQueryRequest request, SolrParams localParams) {
            super(request.getParams().get("q"), localParams, request.getParams(), request);
        }

        @Override
        protected ExtendedSolrQueryParser createEdismaxQueryParser(QParser parser, String field) {
            ExtendedSolrQueryParser created = super.createEdismaxQueryParser(parser, field);
            if (primaryParser == null) {
                primaryParser = created;
                unfieldedAlias = field;
            }
            return created;
        }

        Query unfieldedClause(String text) throws SyntaxError {
            getQuery();
            primaryParser.setRemoveStopFilter(false);
            return primaryParser.getFieldQuery(unfieldedAlias, text, false, false);
        }
    }

    private static Query analyze(String field, String text, boolean retainStopwords)
            throws Exception {
        try (SolrQueryRequest request = req("q", text, "qf", field)) {
            var parser = fieldParser(request, field);
            var type = request.getSchema().getFieldType(field);
            parser.setRemoveStopFilter(retainStopwords);
            return parser.newFieldQuery(
                    type.getQueryAnalyzer(),
                    field,
                    text,
                    false,
                    false,
                    true,
                    SynonymQueryStyle.AS_SAME_TERM);
        }
    }

    private static AqpExtendedDismaxQParser.ExtendedSolrQueryParser fieldParser(
            SolrQueryRequest request, String defaultField) throws SyntaxError {
        var outer =
                (AqpExtendedDismaxQParser)
                        QParser.getParser(request.getParams().get("q"), "adismax", request);
        return outer.new ExtendedSolrQueryParser(outer, defaultField);
    }

    private static String type(String name, String analyzers) {
        return type(name, "", analyzers);
    }

    private static String type(String name, String attributes, String analyzers) {
        return "<fieldType name=\""
                + name
                + "\" class=\"solr.TextField\""
                + attributes
                + ">"
                + analyzers
                + "</fieldType>";
    }

    private static String analyzer(String attribute, String filter) {
        return """
                <analyzer%s>
                    <tokenizer class="solr.WhitespaceTokenizerFactory"/>
                    <filter class="solr.LowerCaseFilterFactory"/>
                    %s
                    <filter class="solr.ASCIIFoldingFilterFactory"/>
                </analyzer>
                """
                .formatted(attribute, filter);
    }

    private static String field(String name) {
        return "<field name=\""
                + name
                + "\" type=\""
                + name
                + "\" indexed=\"true\" stored=\"true\"/>";
    }
}
