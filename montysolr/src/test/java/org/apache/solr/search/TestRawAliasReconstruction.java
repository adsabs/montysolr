package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.AnalyzerWrapper;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.queries.spans.SpanOrQuery;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.SlopQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.standard.processors.DefaultPhraseSlopQueryNodeProcessor;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.util.Version;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.request.LocalSolrQueryRequest;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.schema.IndexSchema;
import org.junit.BeforeClass;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public class TestRawAliasReconstruction extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initAliasFixture() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/solrconfig-batch-provider.xml",
                "solr/collection1/conf/schema-batch-provider.xml");
        assertU(adoc("id", "8101", "bibcode", "original-gap", "text_sw", "alpha the beta tail"));
        assertU(adoc("id", "8102", "bibcode", "no-gap", "text_sw", "alpha beta tail"));
        assertU(
                adoc(
                        "id",
                        "8103",
                        "bibcode",
                        "two-gaps",
                        "text_sw",
                        "alpha extra extra beta tail"));
        assertU(adoc("id", "8104", "bibcode", "no-tail", "text_sw", "alpha the beta"));
        assertU(adoc("id", "8105", "bibcode", "raw-output", "text", "red planet tail"));
        assertU(adoc("id", "8106", "bibcode", "raw-source", "text", "mars signal tail"));
        assertU(adoc("id", "8107", "bibcode", "mixed", "text", "red signal tail"));
        assertU(adoc("id", "8108", "bibcode", "inverted", "text", "planet red tail"));
        assertU(
                adoc(
                        "id",
                        "8109",
                        "bibcode",
                        "one-extra-position",
                        "text",
                        "red faint planet tail"));
        assertU(adoc("id", "8110", "bibcode", "native-alias", "text_sw", "firefly tail"));
        assertU(adoc("id", "8111", "bibcode", "bare-tail", "text_sw", "tail"));
        assertU(
                adoc(
                        "id",
                        "8112",
                        "bibcode",
                        "wrong-width-source",
                        "text",
                        "mars signal extra tail"));
        assertU(adoc("id", "8113", "bibcode", "single-word-alias", "text", "mars tail"));
        assertU(adoc("id", "8114", "bibcode", "leading-separator", "text_sw", "::planet tail"));
        assertU(adoc("id", "8115", "bibcode", "stripped-separator", "text_sw", "planet tail"));
        assertU(adoc("id", "8116", "bibcode", "positional-gap", "text_sw", "alpha x tail"));
        assertU(adoc("id", "8117", "bibcode", "no-positional-gap", "text_sw", "alpha tail"));
        assertU(
                adoc(
                        "id",
                        "8118",
                        "bibcode",
                        "explicit-alias-gap",
                        "text",
                        "nebular x x vesper transit zenith"));
        assertU(
                adoc(
                        "id",
                        "8119",
                        "bibcode",
                        "explicit-alias-no-gap",
                        "text",
                        "nebular vesper transit zenith"));
        assertU(
                adoc(
                        "id",
                        "8120",
                        "bibcode",
                        "composed-index-gap",
                        "text",
                        "orbiting faint distant twilight chorus horizon"));
        assertU(
                adoc(
                        "id",
                        "8121",
                        "bibcode",
                        "composed-no-index-gap",
                        "text",
                        "orbiting twilight chorus horizon"));
        assertU(
                adoc(
                        "id",
                        "8122",
                        "bibcode",
                        "raw-alias-source-gap",
                        "text_sw",
                        "cavernhead the the opalflare nebulafoil tailneedle"));
        assertU(
                adoc(
                        "id",
                        "8123",
                        "bibcode",
                        "raw-alias-one-position-short",
                        "text_sw",
                        "cavernhead the opalflare nebulafoil tailneedle"));
        assertU(
                adoc(
                        "id",
                        "8124",
                        "bibcode",
                        "raw-alias-no-source-gap",
                        "text_sw",
                        "cavernhead opalflare nebulafoil tailneedle"));
        assertU(
                adoc(
                        "id",
                        "8125",
                        "bibcode",
                        "short-alias-gap",
                        "text_sw",
                        "cobaltmark the indigoform tailstamp"));
        assertU(
                adoc(
                        "id",
                        "8126",
                        "bibcode",
                        "long-alias-gap",
                        "text_sw",
                        "cobaltmark the the the the indigoform tailstamp"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testIndexAnalyzerGapInsideRawAliasIsNotFlattened() throws Exception {
        try (var request = req("test")) {
            Query query =
                    rebuild(request, "text_sw", alias("text_sw", "syn::alpha the beta", null));
            assertEquals(Set.of("original-gap"), hits(request, query).keySet());
        }
    }

    public void testSingleWordRawAliasDoesNotConsumeTheNextPhrasePosition() throws Exception {
        try (var request = req("test")) {
            Query query = rebuild(request, "text", alias("text", "syn::mars", null));
            assertEquals(Set.of("single-word-alias"), hits(request, query).keySet());
        }
    }

    public void testSingleWordRawAliasIsAFieldAlternativeInTheProcessedAst() throws Exception {
        try (var request = req("test")) {
            var rawAlias = alias("text", "syn::mars", null);
            var tail = new FieldQueryNode("text", "tail", 26, 30);
            tail.setPositionIncrement(1);
            var phrase = new MultiPhraseQueryNode();
            phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
            phrase.add(rawAlias);
            phrase.add(tail);

            var config = new AqpAdsabsQueryConfigHandler();
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST)
                    .setRequest(request);
            var processor = new AqpPostAnalysisProcessor();
            processor.setQueryConfigHandler(config);
            QueryNode processed = processor.process(phrase);

            assertTrue(processed.toString(), hasDirectMultiPhraseTerm(processed, "mars"));
            Query query = new AqpAdsabsQueryTreeBuilder().build(processed);
            assertEquals(Set.of("single-word-alias"), hits(request, query).keySet());
        }
    }

    public void testSeparatorAtStartOfAliasUsesTheIndexAnalyzerRawWord() throws Exception {
        try (var analyzer = new KeywordAnalyzer();
                var request = requestWithIndexAnalyzer(analyzer)) {
            // The separator is metadata; normalize the raw word without it, while
            // retaining the encoded token as an alternative.
            Query query = rebuild(request, "text_sw", alias("text_sw", "::planet", null));
            assertEquals(
                    Set.of("leading-separator", "stripped-separator"),
                    hits(request, query).keySet());
        }
    }

    public void testRawAliasKeepsTheIndexPositionGapBeforeTheFollowingWord() throws Exception {
        try (var request = req("test")) {
            var rawAlias = alias("text_sw", "syn::alpha", null);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 1);
            var tail = new FieldQueryNode("text_sw", "tail", 26, 30);
            tail.setPositionIncrement(1);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 2);

            Query query = rebuildFromNodes(request, rawAlias, tail);
            assertEquals(Set.of("positional-gap", "no-gap"), hits(request, query).keySet());
        }
    }

    public void testRawAliasExpansionPreservesUnequalPositionDeltasInTheProcessedAst()
            throws Exception {
        try (var request = req("test")) {
            var prefix = new FieldQueryNode("text", "lead", 0, 4);
            prefix.setPositionIncrement(0);
            prefix.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 0);
            prefix.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 1);

            var rawAlias = alias("text", "syn::red planet", null);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 4);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 6);

            var tail = new FieldQueryNode("text", "tail", 26, 30);
            tail.setPositionIncrement(1);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 8);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 9);

            var phrase = new MultiPhraseQueryNode();
            phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
            phrase.add(prefix);
            phrase.add(rawAlias);
            phrase.add(tail);

            var config = new AqpAdsabsQueryConfigHandler();
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST)
                    .setRequest(request);
            var processor = new AqpPostAnalysisProcessor();
            processor.setQueryConfigHandler(config);
            QueryNode processed = processor.process(phrase);

            assertEquals(Set.of(0), positionIncrements(processed, "lead"));
            assertEquals(Set.of(4), positionIncrements(processed, "syn::red planet"));
            assertEquals(Set.of(7), positionIncrements(processed, "tail"));

            Query query = new AqpAdsabsQueryTreeBuilder().build(processed);
            assertTrue(matches(query, "lead x x x red planet x x tail"));
            assertFalse(matches(query, "lead x x red planet x x tail"));
            assertFalse(matches(query, "lead x x x red planet x tail"));
        }
    }

    public void testLocalAliasCompositionReusesSourceIndexGapMetadata() throws Exception {
        try (var request = req("test")) {
            var prefix = new FieldQueryNode("text", "orbiting", 0, 8);
            prefix.setPositionIncrement(0);
            prefix.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 0);
            prefix.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 1);

            var rawAlias = alias("text", "syn::twilight chorus", null);
            rawAlias.setPositionIncrement(1);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 3);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 5);

            var tail = new FieldQueryNode("text", "horizon", 30, 37);
            tail.setPositionIncrement(1);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 5);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 6);

            Query query = rebuildFromNodes(request, prefix, rawAlias, tail);
            assertEquals(Set.of("composed-index-gap"), hits(request, query).keySet());
        }
    }

    public void testSourceIndexGapBeforeAReconstructedAliasKeepsTheExactRawPhrase()
            throws Exception {
        try (var request = req("test")) {
            var prefix = new FieldQueryNode("text_sw", "cavernhead", 0, 10);
            prefix.setPositionIncrement(0);
            prefix.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 0);
            prefix.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 1);

            var rawAlias = alias("text_sw", "syn::opalflare nebulafoil", null);
            rawAlias.setPositionIncrement(1);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 3);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 5);

            var tail = new FieldQueryNode("text_sw", "tailneedle", 36, 46);
            tail.setPositionIncrement(1);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 5);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 6);

            Query query = rebuildFromNodes(request, prefix, rawAlias, tail);
            assertEquals(Set.of("raw-alias-source-gap"), hits(request, query).keySet());
        }
    }

    public void testSlopKeepsRawAliasAlternativesWithDifferentIndexGaps() throws Exception {
        try (var request = req("test")) {
            var shortGap = alias("text_sw", "syn::cobaltmark the indigoform", null);
            var longGap = alias("text_sw", "syn::cobaltmark the the the the indigoform", null);
            var tail = new FieldQueryNode("text_sw", "tailstamp", 45, 54);
            tail.setPositionIncrement(1);

            Query query = rebuildFromNodes(request, 1, shortGap, longGap, tail);
            assertEquals(
                    Set.of("short-alias-gap", "long-alias-gap"), hits(request, query).keySet());
        }
    }

    public void testExplicitSlopPreservesTheIndexGapBeforeAReconstructedAlias() throws Exception {
        try (var request = req("test")) {
            var prefix = new FieldQueryNode("text", "nebular", 0, 7);
            prefix.setPositionIncrement(0);
            prefix.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 0);
            prefix.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 1);

            var rawAlias = alias("text", "syn::vesper transit", null);
            rawAlias.setPositionIncrement(1);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 3);
            rawAlias.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 5);

            var tail = new FieldQueryNode("text", "zenith", 30, 36);
            tail.setPositionIncrement(1);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START, 5);
            tail.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END, 6);

            Query query = rebuildFromNodes(request, 1, prefix, rawAlias, tail);
            assertEquals(
                    query.toString(), Set.of("explicit-alias-gap"), hits(request, query).keySet());
        }
    }

    public void testReanalyzedAliasEndsItsAnalysisStreamAndKeepsTheRecoveredPhrase()
            throws Exception {
        try (var request = req("test");
                var analyzer = strictSynonymAnalyzer()) {
            var source = new FieldQueryNode("text", "red", 13, 16);
            source.setPositionIncrement(0);
            source.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "red");

            Query query = rebuildWithAnalyzer(request, "text", analyzer, source);
            // The recovered alias adds a phrase without losing the original "red tail" path.
            assertEquals(Set.of("raw-source", "inverted"), hits(request, query).keySet());
        }
    }

    public void testReanalysisAddsTheWiderSynonymPathForAnOrdinaryToken() throws Exception {
        try (var indexAnalyzer = new WhitespaceAnalyzer();
                var request = requestWithIndexAnalyzer(indexAnalyzer);
                var analyzer = strictSynonymAnalyzer("red planet extra")) {
            var source = new FieldQueryNode("text", "red", 13, 16);
            source.setPositionIncrement(0);
            source.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "mars signal");

            Query query = rebuildWithAnalyzer(request, "text", analyzer, source);
            assertTrue(matches(query, "red planet extra tail"));
            assertFalse(matches(query, "red planet tail"));
        }
    }

    public void testReanalyzedRawLeavesStayMarkedInsideAnExactLocalSlop() throws Exception {
        try (var request = req("test");
                var analyzer = strictSynonymAnalyzer()) {
            var source = new FieldQueryNode("text", "red", 13, 16);
            source.setPositionIncrement(0);
            source.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "red");
            var tail = new FieldQueryNode("text", "tail", 26, 30);
            tail.setPositionIncrement(1);

            var phrase = new MultiPhraseQueryNode();
            phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
            phrase.add(source);
            phrase.add(tail);

            var config = new AqpAdsabsQueryConfigHandler();
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST)
                    .setRequest(request);
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
            var processor = new AqpPostAnalysisProcessor();
            processor.setQueryConfigHandler(config);
            QueryNode processed = processor.process(new SlopQueryNode(phrase, 0));

            assertTrue(processed.toString(), hasRawPositionedTerm(processed, "mars"));
            assertTrue(processed.toString(), hasRawPositionedTerm(processed, "signal"));

            Query query = new AqpAdsabsQueryTreeBuilder().build(processed);
            assertTrue(matches(query, "mars signal tail"));
            assertFalse(matches(query, "mars x signal tail"));
        }
    }

    public void testAlreadySynonymTypedSourceIsNotReanalyzedAsAnAlias() throws Exception {
        try (var indexAnalyzer = new WhitespaceAnalyzer();
                var request = requestWithIndexAnalyzer(indexAnalyzer);
                var analyzer = strictSynonymAnalyzer("red planet extra")) {
            var source = new FieldQueryNode("text", "red", 13, 16);
            source.setPositionIncrement(0);
            source.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "SYNONYM");
            source.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "mars signal");

            Query query = rebuildWithAnalyzer(request, "text", analyzer, source);
            assertTrue(matches(query, "red tail"));
            assertFalse(matches(query, "red planet extra tail"));
        }
    }

    public void testBlankSourceDoesNotIntroduceAnAlias() throws Exception {
        try (var request = req("test");
                var analyzer = strictSynonymAnalyzer()) {
            var source = new FieldQueryNode("text", "red", 13, 16);
            source.setPositionIncrement(0);
            source.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, " ");

            Query query = rebuildWithAnalyzer(request, "text", analyzer, source);
            assertEquals(Set.of("inverted"), hits(request, query).keySet());
        }
    }

    public void testIndexAnalysisFinishesBeforeTheRecoveredPhraseIsBuilt() throws Exception {
        var realAnalyzer = h.getCore().getLatestSchema().getIndexAnalyzer();
        try (var analyzer =
                        new AnalyzerWrapper(Analyzer.PER_FIELD_REUSE_STRATEGY) {
                            @Override
                            protected Analyzer getWrappedAnalyzer(String fieldName) {
                                return realAnalyzer;
                            }

                            @Override
                            protected TokenStreamComponents wrapComponents(
                                    String fieldName, TokenStreamComponents components) {
                                return new TokenStreamComponents(
                                        components.getSource(),
                                        requireEnd(components.getTokenStream()));
                            }
                        };
                var request = requestWithIndexAnalyzer(analyzer)) {
            Query query = rebuild(request, "text", alias("text", "syn::mars signal", null));
            assertEquals(Set.of("raw-source"), hits(request, query).keySet());
        }
    }

    public void testMissingIndexAnalyzerReportsWhyAnAliasCannotBeNormalized() throws Exception {
        try (var request = requestWithIndexAnalyzer(null)) {
            var error =
                    expectThrows(
                            QueryNodeException.class,
                            () ->
                                    rebuild(
                                            request,
                                            "text",
                                            alias("text", "syn::mars signal", null)));
            assertTrue(error.toString(), error.getCause() instanceof IOException);
            assertEquals(
                    "Index analyzer is required for raw alias normalization",
                    error.getCause().getMessage());
        }
    }

    public void testMissingSchemaReportsWhyAnAliasCannotBeNormalized() throws Exception {
        try (var request = requestWithSchema(null)) {
            var error =
                    expectThrows(
                            QueryNodeException.class,
                            () ->
                                    rebuild(
                                            request,
                                            "text",
                                            alias("text", "syn::mars signal", null)));
            assertTrue(error.toString(), error.getCause() instanceof IOException);
            assertEquals(
                    "Solr schema is required for raw alias normalization",
                    error.getCause().getMessage());
        }
    }

    private static LocalSolrQueryRequest requestWithIndexAnalyzer(Analyzer analyzer) {
        return requestWithSchema(
                new IndexSchema(Version.LATEST, h.getCore().getResourceLoader(), new Properties()) {
                    @Override
                    public Analyzer getIndexAnalyzer() {
                        return analyzer;
                    }
                });
    }

    private static LocalSolrQueryRequest requestWithSchema(IndexSchema requestSchema) {
        return new LocalSolrQueryRequest(h.getCore(), params()) {
            @Override
            public IndexSchema getSchema() {
                return requestSchema;
            }
        };
    }

    public void testFactoringKeepsRawPhrasesWithTheSameNormalizedAliasDistinct() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer();
                var request = requestWithIndexAnalyzer(analyzer)) {
            var shortSource = alias("text", "syn::red planet", "mars signal");
            var longSource = alias("text", "syn::red planet", "blue comet");
            longSource.setEnd(shortSource.getEnd() + 1);
            var tail = new FieldQueryNode("text", "tail", 27, 31);

            Query query = rebuildFromNodes(request, shortSource, longSource, tail);

            assertTrue(matches(query, "mars signal tail"));
            assertTrue(matches(query, "blue comet tail"));
            assertFalse(matches(query, "blue signal tail"));
        }
    }

    public void testEqualWidthSourceAndOutputAreSeparatePhraseAlternatives() throws Exception {
        try (var request = req("test")) {
            Query query = rebuild(request, "text", alias("text", "syn::red planet", "mars signal"));
            assertEquals(Set.of("raw-output", "raw-source"), hits(request, query).keySet());
        }
    }

    public void testUnequalWidthSourceIsNotReconstructedAsAnAlias() throws Exception {
        try (var request = req("test")) {
            Query query =
                    rebuild(request, "text", alias("text", "syn::red planet", "mars signal extra"));
            assertEquals(Set.of("raw-output"), hits(request, query).keySet());
        }
    }

    public void testMixedLiteralAndRawPhraseUseDirectPositionalAlternatives() throws Exception {
        try (var request = req("test");
                var analyzer = strictSynonymAnalyzer()) {
            var source = new FieldQueryNode("text", "red", 13, 16);
            source.setPositionIncrement(0);
            source.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, "red");

            Query recovered = rebuildWithAnalyzer(request, "text", analyzer, source);

            var nativeTerm = new SpanTermQuery(new Term("text", "red"));
            var rawPhrase =
                    new SpanNearQuery(
                            new SpanQuery[] {
                                new SpanTermQuery(new Term("text", "mars")),
                                new SpanTermQuery(new Term("text", "signal"))
                            },
                            0,
                            true);
            var positional = (SpanNearQuery) recovered;
            var alternatives = (SpanOrQuery) positional.getClauses()[0];
            assertEquals(Set.of(nativeTerm, rawPhrase), Set.of(alternatives.getClauses()));
            assertTrue(matches(recovered, "red tail"));
            assertTrue(matches(recovered, "mars signal tail"));
            assertFalse(matches(recovered, "mars extra signal tail"));
        }
    }

    public void testExplicitSlopDeduplicatesEquivalentRawAliasPathsAcrossSlots() throws Exception {
        try (var analyzer = stackedAliasIndexAnalyzer();
                var request = requestWithIndexAnalyzer(analyzer)) {
            var scarlet = new FieldQueryNode("text", "scarlet", 13, 25);
            scarlet.setPositionIncrement(0);
            var red = alias("text", "red", null);
            var moon = alias("text", "moon", null);
            moon.setBegin(26);
            moon.setEnd(30);
            moon.setPositionIncrement(1);

            Query query = rebuildFromNodes(request, 1, scarlet, red, moon);

            assertTrue(query.toString(), query instanceof DisjunctionMaxQuery);
            assertEquals(query.toString(), 3, ((DisjunctionMaxQuery) query).getDisjuncts().size());
            assertTrue(matches(query, "red star moon"));
            assertTrue(matches(query, "scarlet star moon"));
            assertFalse("Every path requires moon", matches(query, "scarlet star"));
        }
    }

    public void testExplicitPhraseSlopWidensAnAliasWithoutPermittingATransposition()
            throws Exception {
        try (var request = req("test")) {
            Query query = rebuild(request, "text", 1, alias("text", "syn::red planet", null));
            assertEquals(Set.of("raw-output", "one-extra-position"), hits(request, query).keySet());
        }
    }

    public void testExplicitPhraseSlopKeepsEqualWidthAliasPathsIndependent() throws Exception {
        try (var request = req("test")) {
            Query query =
                    rebuild(request, "text", 1, alias("text", "syn::red planet", "mars signal"));

            assertEquals(
                    Set.of("raw-output", "raw-source", "one-extra-position", "wrong-width-source"),
                    hits(request, query).keySet());
        }
    }

    public void testExplicitSlopAllowsAOnePositionChangeAroundAnIndexAnalyzerGap()
            throws Exception {
        try (var request = req("test")) {
            Query query =
                    rebuild(request, "text_sw", 1, alias("text_sw", "syn::alpha the beta", null));
            assertEquals(
                    Set.of("no-gap", "original-gap", "two-gaps"), hits(request, query).keySet());
        }
    }

    public void testConfiguredPhraseSlopWidensRawAliasWithoutSlopNode() throws Exception {
        try (var request = req("test")) {
            Query query =
                    rebuildWithConfiguredPhraseSlop(
                            request, "text", 1, alias("text", "syn::red planet", null));
            assertEquals(Set.of("raw-output", "one-extra-position"), hits(request, query).keySet());
        }
    }

    public void testIdenticalReconstructedAliasesDoNotAmplifyPhraseScores() throws Exception {
        try (var request = req("test")) {
            Query single = rebuild(request, "text", alias("text", "syn::red planet", null));
            Query duplicate =
                    rebuild(
                            request,
                            "text",
                            alias("text", "syn::red planet", null),
                            alias("text", "red planet", null));
            var baseline = hits(request, single);
            assertEquals(Set.of("raw-output"), baseline.keySet());
            var repeated = hits(request, duplicate);
            assertEquals(baseline.keySet(), repeated.keySet());
            assertEquals(baseline.get("raw-output"), repeated.get("raw-output"), 0.00001f);
        }
    }

    public void testStopwordOnlyRawAliasDoesNotEraseTheIndexedNativeAlternative() throws Exception {
        try (var request = req("test")) {
            var nativeTerm = new FieldQueryNode("text_sw", "firefly", 13, 25);
            var stoppedAlias = alias("text_sw", "syn::the", null);
            Query query = rebuild(request, "text_sw", nativeTerm, stoppedAlias);

            assertEquals(Set.of("native-alias"), hits(request, query).keySet());
        }
    }

    public void testRawIndexAnalyzerRetainsStackedAliasAlternatives() throws Exception {
        try (var analyzer = rawAliasIndexAnalyzer(true);
                var request = requestWithIndexAnalyzer(analyzer)) {
            Query query = rebuild(request, "text", alias("text", "syn::alpha beta", null));

            assertTrue(matches(query, "rawleft tail"));
            assertTrue(matches(query, "rawright tail"));
            assertFalse(matches(query, "rawleft rawright x tail"));
        }
    }

    public void testRawIndexAnalyzerPreservesAnInternalPositionHole() throws Exception {
        try (var analyzer = rawAliasIndexAnalyzer(false);
                var request = requestWithIndexAnalyzer(analyzer)) {
            Query query = rebuild(request, "text", alias("text", "syn::alpha beta", null));

            assertTrue(matches(query, "gapleft x gapright tail"));
            assertFalse(matches(query, "gapleft gapright tail"));
            assertFalse(matches(query, "gapleft x gapright x tail"));
        }
    }

    public void testClonedRawAliasKeepsItsLongInternalGapExact() throws Exception {
        try (var analyzer = rawAliasIndexAnalyzer(false, 4);
                var request = requestWithIndexAnalyzer(analyzer)) {
            Query query = rebuild(request, "text", alias("text", "syn::alpha beta", null));

            assertTrue(matches(query, "gapleft x x x gapright tail"));
            assertFalse(matches(query, "gapleft x x gapright tail"));
        }
    }

    private static Analyzer stackedAliasIndexAnalyzer() {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                Tokenizer tokenizer =
                        new Tokenizer() {
                            private final CharTermAttribute term =
                                    addAttribute(CharTermAttribute.class);
                            private final PositionIncrementAttribute positionIncrement =
                                    addAttribute(PositionIncrementAttribute.class);
                            private final OffsetAttribute offset =
                                    addAttribute(OffsetAttribute.class);
                            private String[] terms;
                            private int[] increments;
                            private int sourceLength;
                            private int tokenIndex;

                            @Override
                            public boolean incrementToken() {
                                if (tokenIndex == terms.length) {
                                    return false;
                                }
                                clearAttributes();
                                term.append(terms[tokenIndex]);
                                positionIncrement.setPositionIncrement(increments[tokenIndex]);
                                offset.setOffset(correctOffset(0), correctOffset(sourceLength));
                                tokenIndex++;
                                return true;
                            }

                            @Override
                            public void reset() throws IOException {
                                super.reset();
                                StringBuilder source = new StringBuilder();
                                char[] buffer = new char[32];
                                int read;
                                while ((read = input.read(buffer)) != -1) {
                                    source.append(buffer, 0, read);
                                }
                                sourceLength = source.length();
                                if ("red".contentEquals(source)) {
                                    terms = new String[] {"red", "scarlet", "star"};
                                    increments = new int[] {1, 0, 1};
                                } else if ("moon".contentEquals(source)) {
                                    terms = new String[] {"star", "moon"};
                                    increments = new int[] {1, 1};
                                } else {
                                    throw new IOException("Unexpected raw alias input: " + source);
                                }
                                tokenIndex = 0;
                            }

                            @Override
                            public void end() throws IOException {
                                super.end();
                                offset.setOffset(
                                        correctOffset(sourceLength), correctOffset(sourceLength));
                            }
                        };
                return new TokenStreamComponents(tokenizer);
            }
        };
    }

    private static Analyzer rawAliasIndexAnalyzer(boolean stackedAlternatives) {
        return rawAliasIndexAnalyzer(stackedAlternatives, 2);
    }

    private static Analyzer rawAliasIndexAnalyzer(
            boolean stackedAlternatives, int secondPositionIncrement) {
        String[] terms =
                stackedAlternatives
                        ? new String[] {"rawleft", "rawright"}
                        : new String[] {"gapleft", "gapright"};
        int[] starts = stackedAlternatives ? new int[] {0, 0} : new int[] {0, 6};
        int[] ends = stackedAlternatives ? new int[] {10, 10} : new int[] {5, 10};
        int[] increments =
                stackedAlternatives ? new int[] {1, 0} : new int[] {1, secondPositionIncrement};
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                Tokenizer tokenizer =
                        new Tokenizer() {
                            private final CharTermAttribute term =
                                    addAttribute(CharTermAttribute.class);
                            private final TypeAttribute type = addAttribute(TypeAttribute.class);
                            private final PositionIncrementAttribute positionIncrement =
                                    addAttribute(PositionIncrementAttribute.class);
                            private final OffsetAttribute offset =
                                    addAttribute(OffsetAttribute.class);
                            private int tokenIndex;

                            @Override
                            public boolean incrementToken() {
                                if (tokenIndex == terms.length) {
                                    return false;
                                }
                                clearAttributes();
                                term.append(terms[tokenIndex]);
                                type.setType("word");
                                positionIncrement.setPositionIncrement(increments[tokenIndex]);
                                offset.setOffset(
                                        correctOffset(starts[tokenIndex]),
                                        correctOffset(ends[tokenIndex]));
                                tokenIndex++;
                                return true;
                            }

                            @Override
                            public void reset() throws IOException {
                                super.reset();
                                tokenIndex = 0;
                            }

                            @Override
                            public void end() throws IOException {
                                super.end();
                                offset.setOffset(correctOffset(10), correctOffset(10));
                            }
                        };
                return new TokenStreamComponents(tokenizer);
            }
        };
    }

    private static boolean matches(Query query, String text) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("text", text, analyzer);
            return index.search(query) > 0f;
        }
    }

    private static boolean hasRawPositionedTerm(QueryNode node, String text) {
        if (node instanceof FieldQueryNode field
                && text.equals(field.getTextAsString())
                && Boolean.TRUE.equals(node.getTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH))) {
            return true;
        }
        List<QueryNode> children = node.getChildren();
        if (children != null) {
            for (QueryNode child : children) {
                if (hasRawPositionedTerm(child, text)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasDirectMultiPhraseTerm(QueryNode node, String text) {
        List<QueryNode> children = node.getChildren();
        if (node instanceof MultiPhraseQueryNode && children != null) {
            for (QueryNode child : children) {
                if (child instanceof FieldQueryNode field && text.equals(field.getTextAsString())) {
                    return true;
                }
            }
        }
        if (children != null) {
            for (QueryNode child : children) {
                if (hasDirectMultiPhraseTerm(child, text)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static FieldQueryNode alias(String field, String normalized, String source) {
        var node = new FieldQueryNode(field, normalized, 13, 25);
        node.setPositionIncrement(0);
        node.setTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS, true);
        node.setTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE, "SYNONYM");
        if (source != null) {
            node.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT, source);
        }
        return node;
    }

    private static Query rebuild(SolrQueryRequest request, String field, FieldQueryNode... aliases)
            throws Exception {
        return rebuild(request, field, 0, aliases);
    }

    private static Query rebuildFromNodes(SolrQueryRequest request, FieldQueryNode... nodes)
            throws Exception {
        return rebuildFromNodes(request, 0, nodes);
    }

    private static Query rebuildFromNodes(
            SolrQueryRequest request, int slop, FieldQueryNode... nodes) throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST).setRequest(request);
        var processor = new AqpPostAnalysisProcessor();
        processor.setQueryConfigHandler(config);

        var query = new MultiPhraseQueryNode();
        query.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        for (var node : nodes) {
            query.add(node);
        }
        return new AqpAdsabsQueryTreeBuilder()
                .build(processor.process(slop == 0 ? query : new SlopQueryNode(query, slop)));
    }

    private static Query rebuild(
            SolrQueryRequest request, String field, int slop, FieldQueryNode... aliases)
            throws Exception {
        return rebuild(request, field, slop, null, aliases);
    }

    private static Query rebuildWithConfiguredPhraseSlop(
            SolrQueryRequest request, String field, int phraseSlop, FieldQueryNode... aliases)
            throws Exception {
        return rebuild(request, field, 0, phraseSlop, aliases);
    }

    private static Query rebuildWithAnalyzer(
            SolrQueryRequest request, String field, Analyzer analyzer, FieldQueryNode... aliases)
            throws Exception {
        return rebuild(request, field, 0, null, analyzer, aliases);
    }

    private static Query rebuild(
            SolrQueryRequest request,
            String field,
            int slop,
            Integer configuredPhraseSlop,
            FieldQueryNode... aliases)
            throws Exception {
        return rebuild(request, field, slop, configuredPhraseSlop, null, aliases);
    }

    private static Query rebuild(
            SolrQueryRequest request,
            String field,
            int slop,
            Integer configuredPhraseSlop,
            Analyzer analyzer,
            FieldQueryNode... aliases)
            throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST).setRequest(request);
        if (analyzer != null) {
            config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        }
        if (configuredPhraseSlop != null) {
            config.set(
                    StandardQueryConfigHandler.ConfigurationKeys.PHRASE_SLOP, configuredPhraseSlop);
        }
        var processor = new AqpPostAnalysisProcessor();
        processor.setQueryConfigHandler(config);

        var query = new MultiPhraseQueryNode();
        query.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);
        for (var alias : aliases) {
            query.add(alias);
        }
        var tail = new FieldQueryNode(field, "tail", 26, 30);
        tail.setPositionIncrement(1);
        query.add(tail);
        var input = slop == 0 ? query : new SlopQueryNode(query, slop);
        var processed = processor.process(input);
        if (configuredPhraseSlop != null) {
            var defaultSlopProcessor = new DefaultPhraseSlopQueryNodeProcessor();
            defaultSlopProcessor.setQueryConfigHandler(config);
            processed = defaultSlopProcessor.process(processed);
        }
        return new AqpAdsabsQueryTreeBuilder().build(processed);
    }

    private static Analyzer strictSynonymAnalyzer() {
        return strictSynonymAnalyzer("mars signal");
    }

    private static Analyzer strictSynonymAnalyzer(String output) {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                Tokenizer tokenizer =
                        new Tokenizer() {
                            private final CharTermAttribute term =
                                    addAttribute(CharTermAttribute.class);
                            private final TypeAttribute type = addAttribute(TypeAttribute.class);
                            private boolean emitted;

                            @Override
                            public boolean incrementToken() {
                                if (emitted) {
                                    return false;
                                }
                                clearAttributes();
                                term.append(output);
                                type.setType("SYNONYM");
                                emitted = true;
                                return true;
                            }

                            @Override
                            public void reset() throws IOException {
                                super.reset();
                                emitted = false;
                            }
                        };
                return new TokenStreamComponents(tokenizer, requireEnd(tokenizer));
            }
        };
    }

    private static TokenStream requireEnd(TokenStream input) {
        return new TokenFilter(input) {
            private boolean exhausted;
            private boolean ended;

            @Override
            public void reset() throws IOException {
                super.reset();
                exhausted = false;
                ended = false;
            }

            @Override
            public boolean incrementToken() throws IOException {
                exhausted = !input.incrementToken();
                return !exhausted;
            }

            @Override
            public void end() throws IOException {
                if (!exhausted) {
                    throw new IOException("analysis stream was not exhausted");
                }
                super.end();
                ended = true;
            }

            @Override
            public void close() throws IOException {
                super.close();
                if (!ended) {
                    throw new IOException("analysis stream was not ended");
                }
            }
        };
    }

    private static Set<Integer> positionIncrements(QueryNode node, String term) {
        Set<Integer> increments = new HashSet<>();
        collectPositionIncrements(node, term, increments);
        return increments;
    }

    private static void collectPositionIncrements(
            QueryNode node, String term, Set<Integer> increments) {
        if (node instanceof FieldQueryNode field && term.equals(field.getTextAsString())) {
            increments.add(field.getPositionIncrement());
        }
        List<QueryNode> children = node.getChildren();
        if (children != null) {
            for (QueryNode child : children) {
                collectPositionIncrements(child, term, increments);
            }
        }
    }

    private static Map<String, Float> hits(SolrQueryRequest request, Query query) throws Exception {
        var searcher = request.getSearcher();
        Map<String, Float> hits = new HashMap<>();
        for (var hit : searcher.search(query, 10).scoreDocs) {
            hits.put(searcher.storedFields().document(hit.doc).get("bibcode"), hit.score);
        }
        return hits;
    }
}
