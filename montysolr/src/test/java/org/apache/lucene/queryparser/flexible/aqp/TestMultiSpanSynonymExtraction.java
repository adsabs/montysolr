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
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpRequestParamsImpl;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNonAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsExtractMultisynonymsProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor.OriginalInput;
import org.apache.lucene.queryparser.flexible.core.nodes.BoostQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.tests.analysis.CannedTokenStream;
import org.apache.lucene.tests.analysis.Token;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.common.params.DisMaxParams;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.request.LocalSolrQueryRequest;
import org.apache.solr.request.SolrQueryRequest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TestMultiSpanSynonymExtraction extends LuceneTestCase {

    public void testPhraseSpansBecomeBoostedAlternativesAndKeepTheOriginalFunction()
            throws Exception {
        String phrase = "\"weak lensing dark matter\"";
        try (Analyzer analyzer = phraseSynonymAnalyzer();
                SolrQueryRequest request = request("title^2 _internal^9")) {
            AqpFunctionQueryNode original = edismax(phrase);
            QueryNode processed = processor(analyzer, request, "0.5").process(original);

            assertTrue(processed instanceof AqpOrQueryNode);
            List<QueryNode> branches = processed.getChildren();
            assertEquals(4, branches.size());
            assertBoostedTerm(branches.get(0), "title", "wl", 1.0f);
            assertBoostedTerm(branches.get(1), "title", "weaklens", 1.0f);
            assertBoostedTerm(branches.get(2), "title", "dm", 1.0f);
            assertSame(original, branches.get(3));
            assertEquals(phrase, original.getOriginalInput().value);
        }
    }

    public void testQuotedPhraseWithoutMultiSpanSynonymsIsPreserved() throws Exception {
        String phrase = "\"weak lensing\"";
        try (Analyzer analyzer = new StandardAnalyzer();
                SolrQueryRequest request = request("title^2")) {
            AqpFunctionQueryNode original = edismax(phrase);
            QueryNode processed = processor(analyzer, request, "0.5").process(original);

            assertSame(original, processed);
            assertEquals(phrase, original.getOriginalInput().value);
        }
    }

    public void testAStackedSingleWordSynonymCannotReplaceTheFunction() throws Exception {
        try (Analyzer analyzer =
                        cannedAnalyzer(
                                new Token("weak", 1, 5),
                                stacked("frail", 1, 5, 1),
                                new Token("lensing", 6, 13));
                SolrQueryRequest request = request("title")) {
            var original = edismax("\"weak lensing\"");
            assertSame(original, processor(analyzer, request, "0.5").process(original));
        }
    }

    public void testUnquotedInputDoesNotGetPhraseSynonymAlternatives() throws Exception {
        try (Analyzer analyzer = phraseSynonymAnalyzer();
                SolrQueryRequest request = request("title")) {
            var original = edismax("weak lensing dark matter");
            assertSame(original, processor(analyzer, request, "0.5").process(original));
        }
    }

    public void testConsecutiveTokenOffsetsCanFormAMultiSpanAlternative() throws Exception {
        try (Analyzer analyzer = cannedAnalyzer(new Token("a", 1, 2), new Token("b", 2, 3));
                SolrQueryRequest request = request("title^2")) {
            var original = edismax("\"ab\"");
            List<QueryNode> branches =
                    processor(analyzer, request, "0.5").process(original).getChildren();

            assertEquals(2, branches.size());
            assertBoostedTerm(branches.get(0), "title", "b", 1.0f);
            assertSame(original, branches.get(1));
        }
    }

    public void testDisabledWorkaroundLeavesExtractablePhraseUntouched() throws Exception {
        try (Analyzer analyzer = phraseSynonymAnalyzer();
                SolrQueryRequest request = request("title^2")) {
            var original = edismax("\"weak lensing dark matter\"");
            assertSame(original, processor(analyzer, request, "0.5", false).process(original));
        }
    }

    public void testMissingQueryFieldsLeaveThePhraseUntouched() throws Exception {
        try (Analyzer analyzer = phraseSynonymAnalyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var original = edismax("\"weak lensing dark matter\"");
            assertSame(original, processor(analyzer, request, "0.5").process(original));
        }
    }

    public void testUnweightedPhraseSynonymsGetANeutralBoost() throws Exception {
        try (Analyzer analyzer = phraseSynonymAnalyzer();
                SolrQueryRequest request = request("title")) {
            var original = edismax("\"weak lensing dark matter\"");
            QueryNode alternatives = processor(analyzer, request, "0.5").process(original);
            List<QueryNode> branches = alternatives.getChildren();
            assertEquals(4, branches.size());
            assertBoostedTerm(branches.get(0), "title", "wl", 1.0f);
            assertSame(original, branches.get(3));
        }
    }

    public void testAnalyzerResetFailureClosesTheStreamAndKeepsThePhrase() throws Exception {
        var broken = new ResetFailingTokenStream();
        try (Analyzer analyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                return new TokenStreamComponents(reader -> {}, broken);
                            }
                        };
                SolrQueryRequest request = request("title")) {
            var original = edismax("\"weak lensing\"");
            assertSame(original, processor(analyzer, request, "0.5").process(original));
            assertTrue("the failed token stream must be closed", broken.closed);
        }
    }

    public void testSingleWordSynonymFollowingAMultiSpanTokenIsNotExtracted() throws Exception {
        try (Analyzer analyzer =
                        cannedAnalyzer(
                                new Token("weak", 1, 5),
                                stacked("wl", 1, 13, 2),
                                stacked("frail", 1, 5, 1),
                                new Token("lensing", 6, 13));
                SolrQueryRequest request = request("title^2")) {
            var original = edismax("\"weak lensing\"");
            List<QueryNode> branches =
                    processor(analyzer, request, "0.5").process(original).getChildren();

            assertEquals(2, branches.size());
            assertBoostedTerm(branches.get(0), "title", "wl", 1.0f);
            assertSame(original, branches.get(1));
        }
    }

    public void testTokensWithoutOffsetsCannotSupplyPhraseAlternatives() throws Exception {
        try (Analyzer analyzer =
                        new Analyzer() {
                            @Override
                            protected TokenStreamComponents createComponents(String fieldName) {
                                return new TokenStreamComponents(
                                        reader -> {},
                                        new TokenStream() {
                                            private final CharTermAttribute term =
                                                    addAttribute(CharTermAttribute.class);
                                            private boolean emitted;

                                            @Override
                                            public boolean incrementToken() {
                                                if (emitted) {
                                                    return false;
                                                }
                                                term.setEmpty().append("wl");
                                                emitted = true;
                                                return true;
                                            }
                                        });
                            }
                        };
                SolrQueryRequest request = request("title")) {
            var original = edismax("\"weak lensing\"");
            assertSame(original, processor(analyzer, request, "0.5").process(original));
        }
    }

    public void testFunctionWithoutSourceTextCannotSupplyPhraseAlternatives() throws Exception {
        try (Analyzer analyzer = phraseSynonymAnalyzer();
                SolrQueryRequest request = request("title")) {
            var original = new AqpFunctionQueryNode("edismax", null, null, new ArrayList<>());
            assertSame(original, processor(analyzer, request, "0.5").process(original));
        }
    }

    public void testNoSolrRequestLeavesThePhraseUntouched() throws Exception {
        try (Analyzer analyzer = phraseSynonymAnalyzer()) {
            var original = edismax("\"weak lensing dark matter\"");
            assertSame(original, processor(analyzer, null, "0.5").process(original));
        }
    }

    public void testDefaultBoostCorrectionDiscountsTheSynonymBranch() throws Exception {
        try (Analyzer analyzer = phraseSynonymAnalyzer();
                SolrQueryRequest request = request("title^2")) {
            List<QueryNode> branches =
                    processor(analyzer, request, null)
                            .process(edismax("\"weak lensing dark matter\""))
                            .getChildren();
            assertBoostedTerm(branches.getFirst(), "title", "wl", 1.8f);
        }
    }

    private static Analyzer phraseSynonymAnalyzer() {
        return cannedAnalyzer(
                new Token("weak", 1, 5),
                stacked("wl", 1, 13, 2),
                stacked("weaklens", 1, 13, 2),
                new Token("lensing", 6, 13),
                new Token("dark", 14, 18),
                stacked("dm", 14, 25, 2),
                new Token("matter", 19, 25));
    }

    private static Analyzer cannedAnalyzer(Token... tokens) {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                return new TokenStreamComponents(reader -> {}, new CannedTokenStream(tokens));
            }
        };
    }

    private static Token stacked(String term, int startOffset, int endOffset, int positionLength) {
        Token token = new Token(term, startOffset, endOffset);
        token.setPositionIncrement(0);
        token.setPositionLength(positionLength);
        return token;
    }

    private static final class ResetFailingTokenStream extends TokenStream {
        private boolean closed;

        @Override
        public boolean incrementToken() {
            throw new AssertionError("cannot read a stream that failed to reset");
        }

        @Override
        public void reset() throws IOException {
            throw new IOException("cannot start analyzer");
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static AqpFunctionQueryNode edismax(String originalInput) {
        OriginalInput input = new OriginalInput(originalInput, 0, originalInput.length());
        return new AqpFunctionQueryNode("edismax", null, input, new ArrayList<>());
    }

    private static AqpAdsabsExtractMultisynonymsProcessor processor(
            Analyzer analyzer, SolrQueryRequest request, String boostCorrection) {
        return processor(analyzer, request, boostCorrection, true);
    }

    private static AqpAdsabsExtractMultisynonymsProcessor processor(
            Analyzer analyzer,
            SolrQueryRequest request,
            String boostCorrection,
            boolean workaroundEnabled) {
        AqpAdsabsQueryConfigHandler config = new AqpAdsabsQueryConfigHandler();
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        Map<String, String> namedParameters = new HashMap<>();
        namedParameters.put(
                "aqp.unfielded.phrase.edismax.synonym.workaround",
                Boolean.toString(workaroundEnabled));
        if (boostCorrection != null) {
            namedParameters.put(
                    "aqp.unfielded.phrase.edismax.synonym.workaround.boost.correction",
                    boostCorrection);
        }
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, namedParameters);

        AqpRequestParamsImpl aqpRequest = new AqpRequestParamsImpl();
        aqpRequest.setRequest(request);
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST, aqpRequest);

        AqpAdsabsExtractMultisynonymsProcessor processor =
                new AqpAdsabsExtractMultisynonymsProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static SolrQueryRequest request(String qf) {
        return new LocalSolrQueryRequest(null, new ModifiableSolrParams().set(DisMaxParams.QF, qf));
    }

    private static void assertBoostedTerm(QueryNode node, String field, String term, float boost) {
        assertTrue(node instanceof BoostQueryNode);
        BoostQueryNode boosted = (BoostQueryNode) node;
        assertEquals(boost, boosted.getValue(), 0.0f);
        assertTrue(boosted.getChild() instanceof AqpNonAnalyzedQueryNode);
        FieldQueryNode alternative = (FieldQueryNode) boosted.getChild();
        assertEquals(field, alternative.getFieldAsString());
        assertEquals(term, alternative.getTextAsString());
        assertEquals(-1, alternative.getBegin());
        assertEquals(-1, alternative.getEnd());
    }
}
