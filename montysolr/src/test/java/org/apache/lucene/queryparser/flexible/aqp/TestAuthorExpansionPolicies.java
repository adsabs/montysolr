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
import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.StopFilter;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsExpandAuthorSearchProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.PrefixWildcardQueryNode;
import org.apache.lucene.tests.analysis.CannedTokenStream;
import org.apache.lucene.tests.analysis.Token;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class TestAuthorExpansionPolicies extends LuceneTestCase {

    public void testSingleAuthorSynonymIsRetainedBesideItsSourceExpansion() throws Exception {
        try (Analyzer analyzer = synonymAnalyzer("smith, j", "smith, jane")) {
            BooleanQueryNode query = query("author", "smith, j", "Smith, J");

            QueryNode result = process(query, analyzer);

            assertSame(query, result);
            assertEquals(List.of("smith, j", "smith, jane"), fieldTerms(result));
            assertEquals(List.of("smith, j*"), prefixTerms(result));
            assertTrue(result.getChildren().get(1) instanceof FieldQueryNode);
            assertTrue(result.getChildren().get(2) instanceof PrefixWildcardQueryNode);
        }
    }

    public void testFullySpelledAuthorCanMatchItsConfiguredAlternateSurname() throws Exception {
        try (var aliases = synonymAnalyzer("curie, marie", "sklodowska, marie");
                var exactNames = identityAnalyzer()) {
            var source = query("author", "curie, marie", "Curie, Marie");
            var expanded = new AqpAdsabsQueryTreeBuilder().build(process(source, aliases));
            var index = new MemoryIndex();

            index.addField("author", "sklodowska, marie", exactNames);
            assertEquals(1, index.createSearcher().count(expanded));

            index.reset();
            index.addField("author", "sklodowska, pierre", exactNames);
            assertEquals(0, index.createSearcher().count(expanded));
        }
    }

    public void testEmptyShortNameAnalysisKeepsTheAnalyzedAuthorAndItsPrefix() throws Exception {
        try (Analyzer analyzer =
                new Analyzer() {
                    @Override
                    protected TokenStreamComponents createComponents(String fieldName) {
                        var tokenizer = new KeywordTokenizer();
                        return new TokenStreamComponents(
                                tokenizer,
                                new StopFilter(
                                        tokenizer, new CharArraySet(List.of("smith, j"), true)));
                    }
                }) {
            QueryNode result = process(query("author", "smith, j", "Smith, J"), analyzer);

            assertEquals(List.of("smith, j"), fieldTerms(result));
            assertEquals(List.of("smith, j*"), prefixTerms(result));
        }
    }

    public void testEveryAuthorSynonymIsRetainedWhenThereAreSeveral() throws Exception {
        try (Analyzer analyzer = synonymAnalyzer("smith, j", "smith, jane", "smith, janet")) {
            QueryNode result = process(query("author", "smith, j", "Smith, J"), analyzer);

            assertEquals(List.of("smith, j", "smith, jane", "smith, janet"), fieldTerms(result));
            assertEquals(List.of("smith, j*"), prefixTerms(result));
        }
    }

    public void testLoneSurnameGetsAPrefixWithoutAnInventedSynonym() throws Exception {
        try (Analyzer analyzer = identityAnalyzer()) {
            QueryNode result = process(query("author", "smith", "Smith"), analyzer);

            assertEquals(List.of("smith"), fieldTerms(result));
            assertEquals(List.of("smith*"), prefixTerms(result));
        }
    }

    public void testExpandedFullNameFromLoneSurnameUsesPhraseWildcard() throws Exception {
        try (Analyzer analyzer = identityAnalyzer()) {
            QueryNode result = process(query("author", "smith, jane", "Smith"), analyzer);

            assertEquals(List.of("smith, jane"), fieldTerms(result));
            assertEquals(List.of("smith, jane *"), prefixTerms(result));
        }
    }

    public void testTrailingSurnameDelimitersDoNotBroadenTheAnalyzedInitial() throws Exception {
        try (Analyzer analyzer = identityAnalyzer()) {
            QueryNode result = process(query("author", "smith, j", "Smith,,"), analyzer);

            assertEquals(List.of("smith, j"), fieldTerms(result));
            assertFalse(prefixTerms(result).isEmpty());
            for (String prefix : prefixTerms(result)) {
                assertEquals("smith, j *", prefix);
            }
        }
    }

    public void testLongAuthorNamesStopExpandingPastTheVariationPartLimit() throws Exception {
        String sixPartName = "smith, jane anne mary louise elizabeth";
        String sixPartSynonym = "smith, jane ann mary louise elizabeth";
        try (Analyzer analyzer = synonymAnalyzer(sixPartName, sixPartSynonym)) {
            BooleanQueryNode query =
                    query("author", sixPartName, "Smith, Jane Anne Mary Louise Elizabeth");

            QueryNode result = process(query, analyzer);

            assertEquals(List.of(sixPartName, sixPartSynonym), fieldTerms(result));
            assertEquals(List.of(sixPartName + " *"), prefixTerms(result));
        }

        String sevenPartName = sixPartName + " clare";
        try (Analyzer analyzer = synonymAnalyzer(sevenPartName, sevenPartName + " alternate")) {
            BooleanQueryNode query =
                    query("author", sevenPartName, "Smith, Jane Anne Mary Louise Elizabeth Clare");

            QueryNode result = process(query, analyzer);

            assertSame(query, result);
            assertEquals(List.of(sevenPartName), fieldTerms(result));
            assertTrue(prefixTerms(result).isEmpty());
        }
    }

    public void testShortAnalyzedNameDoesNotGetAPrefixForTheFullOriginalName() throws Exception {
        String originalName = "smith, jane alice";
        try (Analyzer analyzer = synonymAnalyzer(originalName, "smith, jane alicia")) {
            BooleanQueryNode query = query("author", "smith, jane", "Smith, Jane Alice");

            QueryNode result = process(query, analyzer);

            assertEquals(List.of("smith, jane", "smith, jane alicia"), fieldTerms(result));
            assertTrue(prefixTerms(result).isEmpty());
        }
    }

    public void testSinglePartAnalysisDoesNotExpandACommaEndedFullName() throws Exception {
        try (Analyzer analyzer = identityAnalyzer()) {
            QueryNode result = process(query("author", "smith", "Smith, Jane,"), analyzer);

            assertEquals(List.of("smith"), fieldTerms(result));
            assertTrue(prefixTerms(result).isEmpty());
        }
    }

    public void testSharedMiddleInitialCanExpandWhenAnalysisAddsAFinalInitial() throws Exception {
        try (Analyzer analyzer = identityAnalyzer()) {
            var source = query("author", "smith, j alice k", "Smith, J Alice");
            var expanded = new AqpAdsabsQueryTreeBuilder().build(process(source, analyzer));
            var index = new MemoryIndex();
            index.addField("author", "smith, jane alice k", analyzer);

            assertEquals(1, index.createSearcher().count(expanded));
        }
    }

    public void testLastOriginalInitialIsNotExpandedAsAMiddleInitial() throws Exception {
        try (Analyzer analyzer = identityAnalyzer()) {
            var source = query("author", "smith, jane k lee", "Smith, Jane K");
            var expanded = new AqpAdsabsQueryTreeBuilder().build(process(source, analyzer));
            var exact = new MemoryIndex();
            exact.addField("author", "smith, jane k lee", analyzer);
            var decoy = new MemoryIndex();
            decoy.addField("author", "smith, jane kate lee", analyzer);

            assertEquals(1, exact.createSearcher().count(expanded));
            assertEquals(0, decoy.createSearcher().count(expanded));
        }
    }

    public void testStandaloneConfigurationWithoutAuthorFieldsKeepsTheSearchLiteral()
            throws Exception {
        var processor = new AqpAdsabsExpandAuthorSearchProcessor();
        processor.setQueryConfigHandler(new AqpStandardQueryConfigHandler());
        var analyzed = query("author", "smith", "Smith");
        var literal = new AqpAdsabsQueryTreeBuilder().build(processor.process(analyzed));

        try (var analyzer = identityAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("author", "smith", analyzer);
            assertEquals(1, index.createSearcher().count(literal));

            index.reset();
            index.addField("author", "smith, jane", analyzer);
            assertEquals(0, index.createSearcher().count(literal));
        }
    }

    public void testAuthorExpansionDoesNotTouchOtherFields() throws Exception {
        try (Analyzer analyzer = identityAnalyzer()) {
            BooleanQueryNode query = query("title", "smith", "Smith");

            QueryNode result = process(query, analyzer);

            assertSame(query, result);
            assertSame(query.getChildren().get(0), result.getChildren().get(0));
            assertEquals(List.of("smith"), fieldTerms(result));
            assertTrue(prefixTerms(result).isEmpty());
        }
    }

    private static BooleanQueryNode query(String field, String term, String originalValue) {
        FieldQueryNode source = new FieldQueryNode(field, term, 0, term.length());
        BooleanQueryNode query = new BooleanQueryNode(new ArrayList<>(List.of(source)));
        query.setTag(AqpAdsabsAnalyzerProcessor.ORIGINAL_VALUE, originalValue);
        return query;
    }

    private static QueryNode process(QueryNode query, Analyzer analyzer) throws QueryNodeException {
        AqpAdsabsQueryConfigHandler config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.AUTHOR_FIELDS,
                Map.of("author", new int[0]));
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);

        AqpAdsabsExpandAuthorSearchProcessor processor = new AqpAdsabsExpandAuthorSearchProcessor();
        processor.setQueryConfigHandler(config);
        return processor.process(query);
    }

    private static Analyzer identityAnalyzer() {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                return new TokenStreamComponents(new KeywordTokenizer());
            }
        };
    }

    private static Analyzer synonymAnalyzer(String input, String... outputs) {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                Token[] tokens = new Token[outputs.length + 1];
                tokens[0] = new Token(input, 0, input.length());
                for (int i = 0; i < outputs.length; i++) {
                    tokens[i + 1] = new Token(outputs[i], 0, input.length());
                    tokens[i + 1].setPositionIncrement(0);
                }
                return new TokenStreamComponents(reader -> {}, new CannedTokenStream(tokens));
            }
        };
    }

    private static List<String> fieldTerms(QueryNode root) {
        List<String> terms = new ArrayList<>();
        for (QueryNode node : nodes(root)) {
            if (node.getClass() == FieldQueryNode.class) {
                terms.add(((FieldQueryNode) node).getTextAsString());
            }
        }
        return terms;
    }

    private static List<String> prefixTerms(QueryNode root) {
        List<String> terms = new ArrayList<>();
        for (QueryNode node : nodes(root)) {
            if (node instanceof PrefixWildcardQueryNode) {
                terms.add(((PrefixWildcardQueryNode) node).getTextAsString());
            }
        }
        return terms;
    }

    private static List<QueryNode> nodes(QueryNode root) {
        List<QueryNode> nodes = new ArrayList<>();
        collect(root, nodes);
        return nodes;
    }

    private static void collect(QueryNode node, List<QueryNode> nodes) {
        nodes.add(node);
        if (!node.isLeaf()) {
            for (QueryNode child : node.getChildren()) {
                collect(child, nodes);
            }
        }
    }
}
