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
package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.AnalyzerWrapper;
import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.StopFilter;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.charfilter.MappingCharFilter;
import org.apache.lucene.analysis.charfilter.NormalizeCharMap;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.pattern.PatternTokenizer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.analysis.standard.StandardTokenizer;
import org.apache.lucene.analysis.synonym.SynonymGraphFilter;
import org.apache.lucene.analysis.synonym.SynonymMap;
import org.apache.lucene.analysis.tokenattributes.BytesTermAttribute;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.AndQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.NoTokenFoundQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.TokenizedPhraseQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.tests.analysis.CannedTokenStream;
import org.apache.lucene.tests.analysis.Token;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.AttributeFactory;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.CharsRef;
import org.apache.lucene.util.CharsRefBuilder;

import java.io.IOException;
import java.io.Reader;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

public class TestAnalyzerPositionPolicies extends LuceneTestCase {

    public void testLegacyAnalyzedNodeKeepsQuerySyntaxWhenACloneChangesField() throws Exception {
        var original = new AqpAnalyzedQueryNode(new FieldQueryNode("title", "orbit", 0, 5));
        var scoped = original.cloneTree();
        ((FieldQueryNode) scoped.getChild()).setField("abstract");
        var syntax = new ADSEscapeQuerySyntaxImpl();

        assertEquals("title:orbit", original.toQueryString(syntax).toString());
        assertEquals("abstract:orbit", scoped.toQueryString(syntax).toString());
    }

    public void testLegacyAnalyzedDiagnosticRetainsTheAnalyzedTerm() {
        var literal = new FieldQueryNode("title", "orbit", 0, 5);
        var analyzed = new AqpAnalyzedQueryNode(literal);

        assertTrue(analyzed.toString(), analyzed.toString().contains("orbit"));
    }

    public void testExactNoSynonymFieldKeepsStopwordPositionsWhenOrdinaryFieldCollapsesThem()
            throws Exception {
        String text = "alpha void beta";
        try (Analyzer analyzer = new StandardAnalyzer(new CharArraySet(List.of("void"), true))) {
            AqpAnalyzerQueryNodeProcessor processor = processor(analyzer);
            var ordinary =
                    (TokenizedPhraseQueryNode)
                            processor.process(
                                    new QuotedFieldQueryNode("title", text, 0, text.length()));
            var exact =
                    (TokenizedPhraseQueryNode)
                            processor.process(
                                    new QuotedFieldQueryNode(
                                            "title_nosyn", text, 0, text.length()));

            assertEquals(List.of("alpha", "beta"), terms(ordinary));
            assertEquals(List.of("alpha", "beta"), terms(exact));
            assertEquals(List.of(0, 1), positions(ordinary));
            assertEquals(List.of(0, 2), positions(exact));
        }
    }

    public void testAQuotedStopwordDoesNotBecomeAnEmptyPhrase() throws Exception {
        try (Analyzer analyzer = new StandardAnalyzer(new CharArraySet(List.of("void"), true))) {
            QueryNode result =
                    processor(analyzer).process(new QuotedFieldQueryNode("title", "VOID", 0, 4));
            assertTrue(result.toString(), result instanceof NoTokenFoundQueryNode);
        }
    }

    public void testBinaryOnlyAnalysisDoesNotProduceANullTextTerm() throws Exception {
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        return new TokenStreamComponents(
                                reader -> {},
                                new TokenStream() {
                                    private final BytesTermAttribute term =
                                            addAttribute(BytesTermAttribute.class);
                                    private boolean emitted;

                                    @Override
                                    public void reset() throws IOException {
                                        super.reset();
                                        emitted = false;
                                    }

                                    @Override
                                    public boolean incrementToken() {
                                        if (emitted) {
                                            return false;
                                        }
                                        clearAttributes();
                                        term.setBytesRef(new BytesRef(new byte[] {(byte) 0xff}));
                                        emitted = true;
                                        return true;
                                    }
                                });
                    }
                }) {
            QueryNode result =
                    processor(analyzer).process(new FieldQueryNode("title", "symbol", 0, 6));
            assertTrue(result.toString(), result instanceof NoTokenFoundQueryNode);
        }
    }

    public void testSingleQuotedTokenSkipsRedundantSourceAnalysis() throws Exception {
        AtomicInteger analyzeCalls = new AtomicInteger();
        try (Analyzer delegate = termOnlyAnalyzer("quasar");
                Analyzer analyzer =
                        new AnalyzerWrapper(delegate.getReuseStrategy()) {
                            @Override
                            protected Analyzer getWrappedAnalyzer(String fieldName) {
                                return delegate;
                            }

                            @Override
                            protected Reader wrapReader(String fieldName, Reader reader) {
                                analyzeCalls.incrementAndGet();
                                return reader;
                            }
                        }) {
            FieldQueryNode result =
                    (FieldQueryNode)
                            processor(analyzer)
                                    .process(new QuotedFieldQueryNode("title", "quasar", 0, 6));

            assertEquals("quasar", result.getTextAsString());
            assertEquals(1, analyzeCalls.get());
        }
    }

    public void testStreamCreationFailureDoesNotCloseANullSource() throws Exception {
        IllegalStateException setupFailure = new IllegalStateException("analysis setup failed");
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        throw setupFailure;
                    }
                }) {
            IllegalStateException failure =
                    expectThrows(
                            IllegalStateException.class,
                            () ->
                                    processor(analyzer)
                                            .process(new FieldQueryNode("title", "query", 0, 5)));
            assertSame(setupFailure, failure);
        }
    }

    public void testResetFailureClosesTheSourceWithoutClosingAnUncreatedBuffer() throws Exception {
        AtomicInteger closeCalls = new AtomicInteger();
        var cleanupFailure = new ReportedIOException();
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        return new TokenStreamComponents(
                                reader -> {},
                                new TokenStream() {
                                    @Override
                                    public void reset() throws IOException {
                                        super.reset();
                                        throw new IOException("reset failed");
                                    }

                                    @Override
                                    public boolean incrementToken() {
                                        return false;
                                    }

                                    @Override
                                    public void close() throws IOException {
                                        closeCalls.incrementAndGet();
                                        super.close();
                                        throw cleanupFailure;
                                    }
                                });
                    }
                }) {
            RuntimeException failure =
                    expectThrows(
                            RuntimeException.class,
                            () ->
                                    processor(analyzer)
                                            .process(new FieldQueryNode("title", "query", 0, 5)));
            assertEquals("reset failed", failure.getCause().getMessage());
            assertEquals(1, closeCalls.get());
            assertTrue("source close failure was not reported", cleanupFailure.reported);
        }
    }

    public void testBufferedCleanupErrorIsReportedWithoutLosingTheAnalyzedTerm() throws Exception {
        var cleanupFailure = new ReportedIOException();
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        var tokenizer = new StandardTokenizer();
                        return new TokenStreamComponents(
                                tokenizer,
                                new TokenFilter(tokenizer) {
                                    private boolean closed;

                                    @Override
                                    public boolean incrementToken() throws IOException {
                                        return input.incrementToken();
                                    }

                                    @Override
                                    public void close() throws IOException {
                                        super.close();
                                        if (closed) {
                                            throw cleanupFailure;
                                        }
                                        closed = true;
                                    }
                                });
                    }
                }) {
            var parsed =
                    (FieldQueryNode)
                            processor(analyzer)
                                    .process(new FieldQueryNode("title", "galaxy", 3, 9));
            assertEquals("galaxy", parsed.getTextAsString());
            assertEquals(3, parsed.getBegin());
            assertEquals(9, parsed.getEnd());
            assertTrue("buffer close failure was not reported", cleanupFailure.reported);
        }
    }

    public void testTokenWithoutOffsetsDoesNotGetRawAliasSourceMetadata() throws Exception {
        String text = "alpha beta tail";
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        return new TokenStreamComponents(
                                reader -> {},
                                new TokenStream(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY) {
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
                                        if (index == 2) {
                                            return false;
                                        }
                                        clearAttributes();
                                        term.append(index++ == 0 ? "syn::alpha beta" : "tail");
                                        return true;
                                    }
                                });
                    }
                }) {
            var analyzed =
                    (GroupQueryNode)
                            processor(analyzer)
                                    .process(new FieldQueryNode("title", text, 0, text.length()));
            QueryNode terms = analyzed.getChildren().getFirst();
            assertEquals(List.of("syn::alpha beta", "tail"), terms(terms));
            var synonym = termNode(terms, "syn::alpha beta");
            assertNull(synonym.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertNull(synonym.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    private static final class ReportedIOException extends IOException {
        boolean reported;

        @Override
        public void printStackTrace() {
            reported = true;
        }
    }

    public void testQuotedPhraseWorksWithoutPositionLengthAttribute() throws Exception {
        String text = "alpha|beta";
        int start = 17;
        try (Analyzer analyzer = phraseTokenAnalyzer(null, null)) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));

            assertEquals(List.of("alpha", "beta"), terms(phrase));
            assertEquals(List.of(0, 1), positions(phrase));
            assertEquals(start, termNode(phrase, "alpha").getBegin());
            assertEquals(start + text.length(), termNode(phrase, "beta").getEnd());
        }
    }

    public void testOneRemainingTermUsesItsOwnOffsetInsideTheSourcePhrase() throws Exception {
        try (Analyzer analyzer = new StandardAnalyzer(new CharArraySet(List.of("the"), true))) {
            String text = " the QuAsAr ";
            int start = 45;
            var term =
                    (FieldQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));

            assertEquals("quasar", term.getTextAsString());
            assertEquals(start + 5, term.getBegin());
            assertEquals(start + 11, term.getEnd());
            assertEquals(text, term.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT));
            assertEquals(start, term.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START));
        }
    }

    public void testSingleTermRetainsItsOriginalBoundsWhenTheAnalyzerProvidesNoOffsets()
            throws Exception {
        String text = "Alpha";
        int start = 31;
        try (Analyzer analyzer = termOnlyAnalyzer("alpha")) {
            var result =
                    (FieldQueryNode)
                            processor(analyzer)
                                    .process(
                                            new FieldQueryNode(
                                                    "title", text, start, start + text.length()));
            assertEquals("alpha", result.getTextAsString());
            assertEquals(start, result.getBegin());
            assertEquals(start + text.length(), result.getEnd());
            assertEquals(text, result.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT));
            assertNull(result.getTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE));
        }
    }

    public void testSingleAnalyzedAcronymRetainsItsTypeAndSourceBounds() throws Exception {
        String text = "HST";
        int start = 41;
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        var token = new Token("acr::HST", 0, 3);
                        token.setType("ACRONYM");
                        return new TokenStreamComponents(
                                reader -> {}, new CannedTokenStream(token));
                    }
                }) {
            var result =
                    (FieldQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));
            assertEquals("acr::HST", result.getTextAsString());
            assertEquals(start, result.getBegin());
            assertEquals(start + 3, result.getEnd());
            assertEquals("ACRONYM", result.getTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE));
        }
    }

    public void testSequentialPhraseKeepsTheRawTokensAndTheIndexGap() throws Exception {
        String text = "Earth the Moon";
        int start = 9;
        try (Analyzer analyzer = new StandardAnalyzer(new CharArraySet(List.of("the"), true))) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title_nosyn",
                                                    text,
                                                    start,
                                                    start + text.length()));

            assertEquals(List.of("earth", "moon"), terms(phrase));
            assertEquals(List.of(0, 2), positions(phrase));
            FieldQueryNode earth = termNode(phrase, "earth");
            assertEquals(0, earth.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(1, earth.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            FieldQueryNode moon = termNode(phrase, "moon");
            assertEquals(start + 10, moon.getBegin());
            assertEquals("Moon", moon.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals(text, moon.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT));
            assertEquals(start, moon.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START));
            assertEquals(2, moon.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(3, moon.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
        }
    }

    public void testAcronymsAreNotTreatedAsRawSynonymAliases() throws Exception {
        String text = "hubble space telescope";
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        return new TokenStreamComponents(
                                reader -> {},
                                new CannedTokenStream(
                                        new Token("hubble", 0, 6),
                                        contractedToken("HS", "ACRONYM"),
                                        contractedToken("acr::hs", "SYNONYM"),
                                        contractedToken("syn::hst", "SYNONYM"),
                                        new Token("space", 7, 12),
                                        new Token("telescope", 13, 22)));
                    }
                }) {
            var phrase =
                    (MultiPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, 0, text.length()));

            assertNull(
                    termNode(phrase, "HS")
                            .getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
            assertNull(
                    termNode(phrase, "acr::hs")
                            .getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
            assertEquals(
                    Boolean.TRUE,
                    termNode(phrase, "syn::hst")
                            .getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    private static Token contractedToken(String text, String type) {
        var token = new Token(text, 0, 12);
        token.setType(type);
        token.setPositionIncrement(0);
        token.setPositionLength(2);
        return token;
    }

    public void testQuotedMultiwordSynonymUsesPhraseRawAliasTag() throws Exception {
        String text = "alpha beta tail";
        Token alias = new Token("syn::alpha beta", 0, "alpha beta".length());
        alias.setType("SYNONYM");
        try (Analyzer analyzer =
                cannedAnalyzer(
                        text.length(),
                        alias,
                        new Token("tail", "alpha beta ".length(), text.length()))) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, 0, text.length()));

            assertEquals(List.of("syn::alpha beta", "tail"), terms(phrase));
            assertEquals(
                    Boolean.TRUE,
                    termNode(phrase, "syn::alpha beta")
                            .getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
            assertNull(
                    termNode(phrase, "tail")
                            .getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    public void testDottedNumericIdentifierKeepsItsPartsTogether() throws Exception {
        Pattern separator = Pattern.compile("[^a-zA-Z0-9]+");
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        return new TokenStreamComponents(new PatternTokenizer(separator, -1));
                    }
                }) {
            AqpAnalyzerQueryNodeProcessor processor = processor(analyzer);
            var id =
                    (TokenizedPhraseQueryNode)
                            processor.process(new FieldQueryNode("title", "10.17909", 0, 8));
            assertEquals(List.of("10", "17909"), terms(id));
            assertEquals(List.of(0, 1), positions(id));

            QueryNode separate = processor.process(new FieldQueryNode("title", "10. 17909", 0, 9));
            assertEquals(List.of("10", "17909"), terms(((GroupQueryNode) separate).getChild()));
            QueryNode letters = processor.process(new FieldQueryNode("title", "catalog.id", 0, 10));
            assertEquals(List.of("catalog", "id"), terms(((GroupQueryNode) letters).getChild()));
        }
    }

    public void testStandaloneSamePositionSynonymRemainsAnAlternative() throws Exception {
        try (Analyzer analyzer = contractedSynonymAnalyzer()) {
            String text = "hubble space";
            QueryNode alternatives =
                    ((GroupQueryNode)
                                    processor(analyzer)
                                            .process(
                                                    new FieldQueryNode(
                                                            "title", text, 0, text.length())))
                            .getChild();

            assertTrue(alternatives instanceof BooleanQueryNode);
            assertEquals(
                    List.of("hst", "hubble", "space"),
                    terms(alternatives).stream().sorted().toList());
            FieldQueryNode original = termNode(alternatives, "hubble");
            FieldQueryNode alias = termNode(alternatives, "hst");
            assertEquals(0, original.getBegin());
            assertEquals(6, original.getEnd());
            assertEquals(0, alias.getBegin());
            assertEquals(text.length(), alias.getEnd());
        }
    }

    public void testQuotedStackedSynonymUsesNoPhraseBranchWithOffsetsAndRawWidth()
            throws Exception {
        String text = "quasar";
        int start = 23;
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        return new TokenStreamComponents(
                                reader -> {},
                                new CannedTokenStream(
                                        new Token(text, 0, text.length()),
                                        stackedToken(
                                                "syn::blue giant", "SYNONYM", 0, text.length())));
                    }
                }) {
            QueryNode result =
                    processor(analyzer)
                            .process(
                                    new QuotedFieldQueryNode(
                                            "title", text, start, start + text.length()));
            assertTrue(result instanceof GroupQueryNode);
            QueryNode alternatives = ((GroupQueryNode) result).getChild();
            assertTrue(alternatives instanceof BooleanQueryNode);
            assertEquals(
                    List.of("quasar", "syn::blue giant"),
                    terms(alternatives).stream().sorted().toList());

            FieldQueryNode original = termNode(alternatives, "quasar");
            FieldQueryNode alias = termNode(alternatives, "syn::blue giant");
            for (FieldQueryNode term : List.of(original, alias)) {
                assertEquals(start, term.getBegin());
                assertEquals(start + text.length(), term.getEnd());
                assertEquals(text, term.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
                assertEquals(text, term.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT));
                assertEquals(start, term.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START));
                assertEquals(0, term.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
                assertEquals(1, term.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            }
            assertNull(original.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals("SYNONYM", alias.getTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE));
            assertEquals(2, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(
                    Boolean.TRUE,
                    alias.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    public void testStackedNamespacedAliasKeepsItsLongerGraphWidthAtNonzeroQueryStart()
            throws Exception {
        String text = "quasar earth";
        int start = 29;
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        Token alias =
                                stackedToken("syn::red giant", "SYNONYM", 0, "quasar".length());
                        alias.setPositionLength(3);
                        Token earth = new Token("earth", 7, text.length());
                        earth.setPositionIncrement(3);
                        return new TokenStreamComponents(
                                reader -> {},
                                new CannedTokenStream(
                                        new Token("quasar", 0, "quasar".length()), alias, earth));
                    }
                }) {
            var graph =
                    (MultiPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title_nosyn",
                                                    text,
                                                    start,
                                                    start + text.length()));

            assertEquals(List.of("quasar", "syn::red giant", "earth"), terms(graph));
            FieldQueryNode alias = termNode(graph, "syn::red giant");
            assertEquals(start, alias.getBegin());
            assertEquals(start + "quasar".length(), alias.getEnd());
            assertEquals("quasar", alias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals("SYNONYM", alias.getTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE));
            assertEquals(3, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(
                    Boolean.TRUE,
                    alias.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
            assertEquals(0, alias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(1, alias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            assertEquals(0, alias.getPositionIncrement());
            assertEquals(3, termNode(graph, "earth").getPositionIncrement());
        }
    }

    public void testNonstackedQuotedAliasSpansBothGraphPositions() throws Exception {
        String text = "ultraviolet source";
        Token replacement = new Token("syn::uv", 0, 11);
        replacement.setType("SYNONYM");
        replacement.setPositionLength(2);
        Token next = new Token("source", 12, text.length());
        next.setPositionIncrement(2);

        try (Analyzer analyzer = cannedAnalyzer(text.length(), replacement, next)) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer, true)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, 0, text.length()));

            assertEquals(List.of("syn::uv", "source"), terms(phrase));
            assertEquals(List.of(0, 2), positions(phrase));
            var alias = termNode(phrase, "syn::uv");
            assertEquals(2, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(
                    Boolean.TRUE,
                    alias.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    public void testUnquotedAliasRetainsTheAnalyzersPositionLength() throws Exception {
        String text = "ultraviolet source";
        Token literal = new Token("ultraviolet", 0, 11);
        literal.setPositionLength(2);
        Token alternative = stackedToken("syn::uv", "SYNONYM", 0, 11);
        alternative.setPositionLength(2);
        Token next = new Token("source", 12, text.length());
        next.setPositionIncrement(2);
        try (Analyzer analyzer = cannedAnalyzer(text.length(), literal, alternative, next)) {
            var grouped =
                    (GroupQueryNode)
                            processor(analyzer)
                                    .process(new FieldQueryNode("title", text, 0, text.length()));
            FieldQueryNode alias = termNode(grouped.getChild(), "syn::uv");

            assertEquals(2, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(
                    Boolean.TRUE,
                    alias.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
            assertNull(
                    termNode(grouped.getChild(), "ultraviolet")
                            .getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    public void testOrdinaryBranchWorksWithoutOptionalTokenAttributes() throws Exception {
        String text = "alpha beta";
        int start = 31;
        try (Analyzer analyzer = termOnlyAnalyzer("alpha", "beta")) {
            QueryNode result =
                    processor(analyzer)
                            .process(
                                    new FieldQueryNode(
                                            "title", text, start, start + text.length()));
            QueryNode alternatives = ((GroupQueryNode) result).getChild();

            assertEquals(List.of("alpha", "beta"), terms(alternatives));
            FieldQueryNode alpha = termNode(alternatives, "alpha");
            assertEquals(-1, alpha.getBegin());
            assertEquals(-1, alpha.getEnd());
            assertNull(alpha.getTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE));
            assertNull(alpha.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals(text, alpha.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT));
            assertEquals(start, alpha.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START));
        }
    }

    private static Token stackedToken(String text, String type, int startOffset, int endOffset) {
        Token token = new Token(text, startOffset, endOffset);
        token.setType(type);
        token.setPositionIncrement(0);
        token.setPositionLength(1);
        return token;
    }

    private static Analyzer termOnlyAnalyzer(String... terms) {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                return new TokenStreamComponents(reader -> {}, new TermOnlyTokenStream(terms));
            }
        };
    }

    private static final class TermOnlyTokenStream extends TokenStream {
        private final String[] terms;
        private final CharTermAttribute termAttribute = addAttribute(CharTermAttribute.class);
        private int index;

        private TermOnlyTokenStream(String[] terms) {
            super(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY);
            this.terms = terms;
        }

        @Override
        public boolean incrementToken() {
            if (index == terms.length) {
                return false;
            }
            clearAttributes();
            termAttribute.append(terms[index++]);
            return true;
        }

        @Override
        public void reset() throws IOException {
            super.reset();
            index = 0;
        }
    }

    public void testMultiwordTermSizingUsesItsSourceOffsetWordCount() throws Exception {
        int queryStart = 37;
        String equalWidthText = "alpha beta|tail";
        String narrowText = "alpha beta gamma|tail";
        String wideText = "x|tail";
        try (Analyzer equalWidth = phraseTokenAnalyzer(null, null);
                Analyzer narrow = phraseTokenAnalyzer("alpha beta gamma", "alpha beta");
                Analyzer wide = phraseTokenAnalyzer("x", "alpha beta")) {
            var equalPhrase =
                    (TokenizedPhraseQueryNode)
                            processor(equalWidth)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title",
                                                    equalWidthText,
                                                    queryStart,
                                                    queryStart + equalWidthText.length()));
            FieldQueryNode equalTerm = termNode(equalPhrase, "alpha beta");
            assertEquals(queryStart, equalTerm.getBegin());
            assertEquals(queryStart + "alpha beta".length(), equalTerm.getEnd());
            assertNull(equalTerm.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));

            var narrowPhrase =
                    (TokenizedPhraseQueryNode)
                            processor(narrow)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title",
                                                    narrowText,
                                                    queryStart,
                                                    queryStart + narrowText.length()));
            FieldQueryNode narrowTerm = termNode(narrowPhrase, "alpha beta");
            assertEquals(queryStart, narrowTerm.getBegin());
            assertEquals(queryStart + "alpha beta gamma".length(), narrowTerm.getEnd());
            assertNull(narrowTerm.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));

            var widePhrase =
                    (TokenizedPhraseQueryNode)
                            processor(wide)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title",
                                                    wideText,
                                                    queryStart,
                                                    queryStart + wideText.length()));
            FieldQueryNode wideTerm = termNode(widePhrase, "alpha beta");
            assertEquals(queryStart, wideTerm.getBegin());
            assertEquals(queryStart + 1, wideTerm.getEnd());
            assertEquals(2, wideTerm.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
        }
    }

    public void testZeroWidthAnalyzerInsertionDoesNotClaimAnyRawSourceWords() throws Exception {
        String text = "alpha beta";
        int start = 17;
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        var inserted = new Token("syn::alpha expansion", 5, 5);
                        inserted.setType("SYNONYM");
                        return new TokenStreamComponents(
                                reader -> {},
                                new CannedTokenStream(
                                        new Token("alpha", 0, 5),
                                        inserted,
                                        new Token("beta", 6, 10)));
                    }
                }) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));
            assertEquals(List.of("alpha", "syn::alpha expansion", "beta"), terms(phrase));

            FieldQueryNode inserted = termNode(phrase, "syn::alpha expansion");
            assertEquals(start + 5, inserted.getBegin());
            assertEquals(start + 5, inserted.getEnd());
            assertEquals("", inserted.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals("SYNONYM", inserted.getTag(AqpAnalyzerQueryNodeProcessor.TYPE_ATTRIBUTE));
            assertEquals(2, inserted.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertNull(inserted.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    public void testZeroWidthSingleWordAliasStillSpansItsTwoGraphPositions() throws Exception {
        String text = "alpha beta";
        int start = 29;
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        Token alias = stackedToken("syn::joined", "SYNONYM", 0, 0);
                        alias.setPositionLength(2);
                        return new TokenStreamComponents(
                                reader -> {},
                                new CannedTokenStream(
                                        new Token("alpha", 0, 5), alias, new Token("beta", 6, 10)));
                    }
                }) {
            var phrase =
                    (MultiPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));

            FieldQueryNode alias = termNode(phrase, "syn::joined");
            assertEquals(start, alias.getBegin());
            assertEquals(start, alias.getEnd());
            assertEquals("", alias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals(2, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(
                    Boolean.TRUE,
                    alias.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    public void testExpandedAliasWidthUsesOnlyTheCoveredWordAtANonzeroQueryOffset()
            throws Exception {
        String text = "HST proposal";
        int start = 26;
        Token alias = stackedToken("syn::hubble telescope", "SYNONYM", 0, 3);
        try (Analyzer analyzer =
                cannedAnalyzer(
                        text.length(),
                        new Token("hst", 0, 3),
                        alias,
                        new Token("proposal", 4, text.length()))) {
            var phrase =
                    (MultiPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));

            FieldQueryNode expansion = termNode(phrase, "syn::hubble telescope");
            assertEquals("HST", expansion.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals(2, expansion.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
        }
    }

    public void testContractedMultiwordAliasRetainsItsWiderGraphSpan() throws Exception {
        String text = "hubble space telescope proposal";
        Token alias = stackedToken("syn::hst telescope", "SYNONYM", 0, 22);
        alias.setPositionLength(3);
        try (Analyzer analyzer =
                cannedAnalyzer(
                        text.length(),
                        new Token("hubble", 0, 6),
                        alias,
                        new Token("space", 7, 12),
                        new Token("telescope", 13, 22),
                        new Token("proposal", 23, text.length()))) {
            var phrase =
                    (MultiPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, 0, text.length()));

            FieldQueryNode contraction = termNode(phrase, "syn::hst telescope");
            assertEquals(
                    "hubble space telescope",
                    contraction.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals(3, contraction.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(3, contraction.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
        }
    }

    public void testMultiwordAliasWidthIgnoresItsNamespaceAndLeadingWhitespace() throws Exception {
        String text = "HH atlas";
        int start = 17;
        String qualified = "syn:: Herbig Haro";
        String unqualified = ":: Herbig Haro";
        Token withNamespace = stackedToken(qualified, "SYNONYM", 0, 2);
        Token withEmptyNamespace = stackedToken(unqualified, "SYNONYM", 0, 2);
        try (Analyzer analyzer =
                cannedAnalyzer(
                        text.length(),
                        new Token("hh", 0, 2),
                        withNamespace,
                        withEmptyNamespace,
                        new Token("atlas", 3, text.length()))) {
            QueryNode phrase =
                    processor(analyzer)
                            .process(
                                    new QuotedFieldQueryNode(
                                            "title", text, start, start + text.length()));

            for (String textToFind : List.of(qualified, unqualified)) {
                FieldQueryNode alias = termNode(phrase, textToFind);
                assertEquals("HH", alias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
                assertEquals(2, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            }
        }
    }

    public void testNamespaceDoesNotMakeAContractedPhraseAnEqualWidthRawAlias() throws Exception {
        String text = "Herbig Haro group atlas";
        Token contraction = stackedToken(":: Herbig Haro", "SYNONYM", 0, 17);
        contraction.setPositionLength(3);
        try (Analyzer analyzer =
                cannedAnalyzer(
                        text.length(),
                        new Token("herbig", 0, 6),
                        contraction,
                        new Token("haro", 7, 11),
                        new Token("group", 12, 17),
                        new Token("atlas", 18, text.length()))) {
            QueryNode phrase =
                    processor(analyzer)
                            .process(new QuotedFieldQueryNode("title", text, 0, text.length()));

            FieldQueryNode alias = termNode(phrase, ":: Herbig Haro");
            assertEquals(
                    "Herbig Haro group", alias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals(3, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertNull(alias.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
        }
    }

    private static Analyzer cannedAnalyzer(int sourceLength, Token... tokens) {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                return new TokenStreamComponents(
                        reader -> {}, new CannedTokenStream(0, sourceLength, tokens));
            }
        };
    }

    public void testContractedSynonymKeepsItsSourceSpanAndOriginalPhraseTerms() throws Exception {
        try (Analyzer analyzer = contractedSynonymAnalyzer()) {
            String text = "hubble space telescope";
            int start = 13;
            var graph =
                    (MultiPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));
            FieldQueryNode alias = termNode(graph, "hst");
            assertEquals(start, alias.getBegin());
            assertEquals(start + "hubble space".length(), alias.getEnd());
            assertEquals(2, alias.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(
                    Boolean.TRUE,
                    alias.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
            assertEquals(0, alias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(2, alias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            FieldQueryNode hubble = termNode(graph, "hubble");
            FieldQueryNode space = termNode(graph, "space");
            FieldQueryNode telescope = termNode(graph, "telescope");
            assertEquals(0, hubble.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(1, hubble.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            assertEquals(1, space.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(2, space.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            assertEquals(2, telescope.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(3, telescope.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            assertNull(hubble.getTag(AqpAnalyzerQueryNodeProcessor.RAW_MULTI_TOKEN_ALIAS));
            assertNull(hubble.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertNull(space.getTag(AqpAnalyzerQueryNodeProcessor.MAX_MULTI_TOKEN_SIZE));
            assertEquals(1, space.getPositionIncrement());
            assertEquals(2, telescope.getPositionIncrement());
        }
    }

    public void testRepeatedQuotedPhrasesRetainIndexBoundsAndIndependentSourceOffsets()
            throws Exception {
        String text = "hubble space telescope";
        int firstStart = 7;
        int secondStart = 38;
        var analyzeCalls = new AtomicInteger();
        try (Analyzer delegate = contractedSynonymAnalyzer();
                Analyzer analyzer =
                        new AnalyzerWrapper(delegate.getReuseStrategy()) {
                            @Override
                            protected Analyzer getWrappedAnalyzer(String fieldName) {
                                return delegate;
                            }

                            @Override
                            protected Reader wrapReader(String fieldName, Reader reader) {
                                analyzeCalls.incrementAndGet();
                                return reader;
                            }
                        }) {
            var query =
                    new AndQueryNode(
                            List.of(
                                    new QuotedFieldQueryNode(
                                            "title", text, firstStart, firstStart + text.length()),
                                    new QuotedFieldQueryNode(
                                            "title",
                                            text,
                                            secondStart,
                                            secondStart + text.length())));
            var phrases = processor(analyzer).process(query).getChildren();

            FieldQueryNode firstAlias = termNode(phrases.get(0), "hst");
            FieldQueryNode secondAlias = termNode(phrases.get(1), "hst");
            int span = "hubble space".length();
            assertEquals(firstStart, firstAlias.getBegin());
            assertEquals(firstStart + span, firstAlias.getEnd());
            assertEquals(secondStart, secondAlias.getBegin());
            assertEquals(secondStart + span, secondAlias.getEnd());
            assertEquals(0, firstAlias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(2, firstAlias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            assertEquals(0, secondAlias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(2, secondAlias.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
            assertTrue(
                    "two phrases should share one index analysis, got "
                            + analyzeCalls.get()
                            + " analyses",
                    analyzeCalls.get() <= 3);
        }
    }

    public void testReusedProcessorDoesNotReportSourcePositionsFromThePreviousAnalyzer()
            throws Exception {
        String text = "ion-jet tail";
        try (var unsplit = new WhitespaceAnalyzer();
                var split = new StandardAnalyzer()) {
            var processor = processor(unsplit);
            var first =
                    processor.process(new QuotedFieldQueryNode("title", text, 0, text.length()));
            assertEquals(List.of("ion-jet", "tail"), terms(first));
            assertEquals(
                    1,
                    termNode(first, "tail")
                            .getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));

            processor
                    .getQueryConfigHandler()
                    .set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, split);
            var second =
                    processor.process(new QuotedFieldQueryNode("title", text, 0, text.length()));
            assertEquals(List.of("ion", "jet", "tail"), terms(second));
            assertEquals(
                    2,
                    termNode(second, "tail")
                            .getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_START));
            assertEquals(
                    3,
                    termNode(second, "tail")
                            .getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_INDEX_END));
        }
    }

    public void testExpandedSynonymKeepsBothGraphPathsAtTheirSourcePositions() throws Exception {
        try (Analyzer analyzer = expandedSynonymAnalyzer()) {
            String text = "mars probe";
            int start = 17;
            var graph =
                    (MultiPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title_nosyn",
                                                    text,
                                                    start,
                                                    start + text.length()));

            assertEquals(
                    List.of("mars", "planet", "probe", "red"),
                    terms(graph).stream().sorted().toList());
            assertEquals(0, termNode(graph, "mars").getPositionIncrement());
            assertEquals(0, termNode(graph, "red").getPositionIncrement());
            assertEquals(1, termNode(graph, "planet").getPositionIncrement());
            assertEquals(2, termNode(graph, "probe").getPositionIncrement());
            assertEquals(start, termNode(graph, "mars").getBegin());
            assertEquals(start + "mars".length(), termNode(graph, "mars").getEnd());
            assertEquals(start, termNode(graph, "red").getBegin());
            assertEquals(start + "mars".length(), termNode(graph, "red").getEnd());
            assertEquals(Boolean.TRUE, graph.getTag(AqpPostAnalysisProcessor.EXACT_GRAPH_PATH));
        }
    }

    public void testMarkedRawPhraseReconstructsContextuallyOmittedSourceWord() throws Exception {
        try (Analyzer analyzer = contextualOmissionAnalyzer()) {
            String text = "alpha void beta";
            int start = 41;
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title_nosyn",
                                                    text,
                                                    start,
                                                    start + text.length()));

            FieldQueryNode omitted = termNode(phrase, "void");
            assertEquals(List.of("alpha", "beta", "void"), terms(phrase));
            assertEquals(start + "alpha ".length(), omitted.getBegin());
            assertEquals(start + "alpha void".length(), omitted.getEnd());
            assertEquals(1, omitted.getPositionIncrement());
            assertEquals(
                    Boolean.TRUE,
                    omitted.getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN));
            assertEquals(
                    Boolean.TRUE, omitted.getTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH));
            assertEquals(text, omitted.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT));
            assertEquals(start, omitted.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START));
            assertEquals(Boolean.TRUE, phrase.getTag(AqpPostAnalysisProcessor.EXACT_GRAPH_PATH));
            List<?> omittedRanges =
                    (List<?>) omitted.getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_RANGES);
            assertEquals(1, omittedRanges.size());
            int[] omittedRange = (int[]) omittedRanges.get(0);
            assertArrayEquals(new int[] {start + 6, start + 10}, omittedRange);
            assertEquals(start + "alpha void ".length(), termNode(phrase, "beta").getBegin());
            assertEquals(start + text.length(), termNode(phrase, "beta").getEnd());
        }
    }

    public void testUnquotedIdentifierDoesNotAcquireAnOmittedPhraseRange() throws Exception {
        String text = "1.2.3";
        int start = 23;
        Pattern dot = Pattern.compile("\\.");
        CharArraySet removed = new CharArraySet(List.of("2"), false);
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        var tokenizer = new PatternTokenizer(dot, -1);
                        return new TokenStreamComponents(
                                tokenizer, new StopFilter(tokenizer, removed));
                    }
                }) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new FieldQueryNode(
                                                    "title", text, start, start + text.length()));

            assertEquals(List.of("1", "3"), terms(phrase));
            assertNull(
                    termNode(phrase, "3")
                            .getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_RANGES));
        }
    }

    public void testTrailingPunctuationDoesNotProduceAnOmittedWordOrRange() throws Exception {
        String text = "alpha beta...";
        int start = 13;
        try (Analyzer analyzer = new StandardAnalyzer()) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, start, start + text.length()));

            assertEquals(List.of("alpha", "beta"), terms(phrase));
            FieldQueryNode beta = termNode(phrase, "beta");
            assertEquals(start + "alpha beta".length(), beta.getEnd());
            assertNull(beta.getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_RANGES));
        }
    }

    public void testOmittedSourceFallbackUsesUppercaseAndAnnotatesTheRawRange() throws Exception {
        String text = "alpha void beta";
        int start = 41;
        try (Analyzer analyzer = sourceWordAnalyzer(false)) {
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title_nosyn",
                                                    text,
                                                    start,
                                                    start + text.length()));

            assertEquals(List.of("alpha", "beta", "VOID"), terms(phrase));
            FieldQueryNode omitted = termNode(phrase, "VOID");
            assertEquals(start + 6, omitted.getBegin());
            assertEquals(start + 10, omitted.getEnd());
            assertEquals("void", omitted.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_TEXT));
            assertEquals(text, omitted.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT));
            assertEquals(start, omitted.getTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START));
            assertEquals(
                    Boolean.TRUE,
                    omitted.getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN));
            assertEquals(
                    Boolean.TRUE, omitted.getTag(AqpPostAnalysisProcessor.RAW_POSITIONAL_PATH));
            List<?> ranges =
                    (List<?>) omitted.getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_RANGES);
            assertEquals(1, ranges.size());
            assertArrayEquals(new int[] {start + 6, start + 10}, (int[]) ranges.get(0));
            assertSame(
                    ranges,
                    termNode(phrase, "alpha")
                            .getTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_RANGES));
        }
    }

    public void testAnalysisFailureForAnOmittedSourceWordIsPropagated() throws Exception {
        String text = "alpha void beta";
        try (Analyzer analyzer = sourceWordAnalyzer(true)) {
            QueryNodeException failure =
                    expectThrows(
                            QueryNodeException.class,
                            () ->
                                    processor(analyzer)
                                            .process(
                                                    new QuotedFieldQueryNode(
                                                            "title_nosyn",
                                                            text,
                                                            0,
                                                            text.length())));
            assertEquals("Cannot analyze omitted source word", failure.getCause().getMessage());
        }
    }

    private static Analyzer sourceWordAnalyzer(boolean failForStandaloneVoid) {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                PatternTokenizer tokenizer = new PatternTokenizer(Pattern.compile("\\s+"), -1);
                TokenFilter filter =
                        new TokenFilter(tokenizer) {
                            private final CharTermAttribute term =
                                    addAttribute(CharTermAttribute.class);
                            private final OffsetAttribute offset =
                                    addAttribute(OffsetAttribute.class);

                            @Override
                            public boolean incrementToken() throws IOException {
                                while (input.incrementToken()) {
                                    if ("void".contentEquals(term)) {
                                        if (failForStandaloneVoid
                                                && offset.startOffset() == 0
                                                && offset.endOffset() == 4) {
                                            throw new IOException(
                                                    "Cannot analyze omitted source word");
                                        }
                                        continue;
                                    }
                                    return true;
                                }
                                return false;
                            }
                        };
                return new TokenStreamComponents(tokenizer, filter);
            }
        };
    }

    public void testExplicitPositionIncrementConfigPreservesLargeStopwordGap() throws Exception {
        try (Analyzer analyzer =
                new StandardAnalyzer(
                        new CharArraySet(List.of("void", "bridge", "missing"), true))) {
            String text = "alpha void bridge missing beta";
            var phrase =
                    (TokenizedPhraseQueryNode)
                            processor(analyzer, true)
                                    .process(
                                            new QuotedFieldQueryNode(
                                                    "title", text, 0, text.length()));

            assertEquals(List.of("alpha", "beta"), terms(phrase));
            assertEquals(List.of(0, 4), positions(phrase));
        }
    }

    private static Analyzer expandedSynonymAnalyzer() throws Exception {
        var synonyms = new SynonymMap.Builder(true);
        synonyms.add(
                new CharsRef("mars"),
                SynonymMap.Builder.join(new String[] {"red", "planet"}, new CharsRefBuilder()),
                true);
        SynonymMap map = synonyms.build();
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                StandardTokenizer tokenizer = new StandardTokenizer();
                return new TokenStreamComponents(
                        tokenizer, new SynonymGraphFilter(tokenizer, map, false));
            }
        };
    }

    private static Analyzer contextualOmissionAnalyzer() {
        NormalizeCharMap.Builder builder = new NormalizeCharMap.Builder();
        builder.add("alpha void ", "alpha ");
        NormalizeCharMap charMap = builder.build();
        return new Analyzer() {
            @Override
            protected Reader initReader(String fieldName, Reader reader) {
                return new MappingCharFilter(charMap, reader);
            }

            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                var tokenizer = new StandardTokenizer();
                return new TokenStreamComponents(tokenizer, new EndCheckedFilter(tokenizer));
            }
        };
    }

    private static final class EndCheckedFilter extends TokenFilter {
        private boolean active;
        private boolean ended;

        private EndCheckedFilter(StandardTokenizer tokenizer) {
            super(tokenizer);
        }

        @Override
        public boolean incrementToken() throws IOException {
            return input.incrementToken();
        }

        @Override
        public void reset() throws IOException {
            super.reset();
            active = true;
            ended = false;
        }

        @Override
        public void end() throws IOException {
            super.end();
            ended = true;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                assertTrue("analyzer stream must be ended before it is closed", !active || ended);
                active = false;
            }
        }
    }

    private static Analyzer contractedSynonymAnalyzer() throws Exception {
        var synonyms = new SynonymMap.Builder(true);
        synonyms.add(
                SynonymMap.Builder.join(new String[] {"hubble", "space"}, new CharsRefBuilder()),
                new CharsRef("hst"),
                true);
        SynonymMap map = synonyms.build();
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                StandardTokenizer tokenizer = new StandardTokenizer();
                return new TokenStreamComponents(
                        tokenizer, new SynonymGraphFilter(tokenizer, map, false));
            }
        };
    }

    private static Analyzer phraseTokenAnalyzer(String mappedSource, String mappedOutput) {
        NormalizeCharMap charMap = null;
        if (mappedSource != null) {
            NormalizeCharMap.Builder builder = new NormalizeCharMap.Builder();
            builder.add(mappedSource, mappedOutput);
            charMap = builder.build();
        }
        NormalizeCharMap normalized = charMap;
        Pattern separator = Pattern.compile("\\|");
        return new Analyzer() {
            @Override
            protected Reader initReader(String fieldName, Reader reader) {
                return normalized == null ? reader : new MappingCharFilter(normalized, reader);
            }

            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                return new TokenStreamComponents(new PatternTokenizer(separator, -1));
            }
        };
    }

    private static AqpAnalyzerQueryNodeProcessor processor(Analyzer analyzer) {
        return processor(analyzer, false);
    }

    private static AqpAnalyzerQueryNodeProcessor processor(
            Analyzer analyzer, boolean enablePositionIncrements) {
        StandardQueryConfigHandler config = new StandardQueryConfigHandler();
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        config.set(
                StandardQueryConfigHandler.ConfigurationKeys.ENABLE_POSITION_INCREMENTS,
                enablePositionIncrements);
        AqpAnalyzerQueryNodeProcessor processor = new AqpAnalyzerQueryNodeProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static List<String> terms(QueryNode parent) {
        return parent.getChildren().stream()
                .map(FieldQueryNode.class::cast)
                .map(FieldQueryNode::getTextAsString)
                .toList();
    }

    private static List<Integer> positions(QueryNode parent) {
        return parent.getChildren().stream()
                .map(FieldQueryNode.class::cast)
                .map(FieldQueryNode::getPositionIncrement)
                .toList();
    }

    private static FieldQueryNode termNode(QueryNode parent, String text) {
        return parent.getChildren().stream()
                .map(FieldQueryNode.class::cast)
                .filter(node -> text.equals(node.getTextAsString()))
                .findFirst()
                .orElseThrow();
    }
}
