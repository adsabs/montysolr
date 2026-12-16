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

import static org.apache.lucene.queryparser.flexible.aqp.PostAnalysisTestSupport.*;

import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpRequestParamsImpl;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.builders.QueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FuzzyQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class TestPostAnalysisAlternativePaths extends LuceneTestCase {
    public void testFuzzyParentExtensionBuildsAndRunsSpanPhrase() throws Exception {
        String source = "red star";
        var phrase = phrase(token(source, "red"), token(source, "star"));
        phrase.setTag(AqpAdsabsAnalyzerProcessor.ANALYZED, true);

        Query query = buildProcessed(new FuzzySpanNode(phrase));

        assertTrue(query.toString(), query instanceof SpanNearQuery);
        assertTrue(matches(query, "red star"));
        assertFalse(matches(query, "red distant star"));
    }

    public void testSameSpanTermsStayAlternativesInOnePhrasePosition() throws Exception {
        String source = "red star";
        var red = token(source, "red");
        var synonym = new FieldQueryNode("title", "scarlet", red.getBegin(), red.getEnd());
        var star = token(source, "star");

        Query query = phraseAlternatives(paths(source, List.of(), red, synonym, star));
        assertTrue(matches(query, "red star"));
        assertTrue(matches(query, "scarlet star"));
        assertFalse(matches(query, "red distant star"));
    }

    public void testOverlappingTermsWithSharedStartOrEndRemainAlternatives() throws Exception {
        String sameStartSource = "omega";
        var prefix = token(sameStartSource, "om");
        var whole = token(sameStartSource, "omega");
        List<List<List<QueryNode>>> sameStartPaths =
                paths(sameStartSource, List.of(), prefix, whole);

        assertEquals(Set.of("omega"), pathTerms(sameStartPaths));
        Query sameStartQuery = phraseAlternatives(sameStartPaths);
        assertTrue(matches(sameStartQuery, "omega"));
        assertFalse(matches(sameStartQuery, "om"));

        String sameEndSource = "alpha";
        var spanning = new FieldQueryNode("title", "whole", ORIGIN, ORIGIN + 5);
        var ending = new FieldQueryNode("title", "tail", ORIGIN + 2, ORIGIN + 5);
        List<List<List<QueryNode>>> sameEndPaths =
                paths(sameEndSource, List.of(), spanning, ending);

        assertEquals(Set.of("whole"), pathTerms(sameEndPaths));
        assertTrue(matches(phraseAlternatives(sameEndPaths), "whole"));
    }

    public void testLeadingWhitespaceDoesNotFavorTheAliasWithTheWiderOffset() throws Exception {
        String source = "   red blue";
        var red = token(source, "red");
        var scarlet = new FieldQueryNode("title", "scarlet", ORIGIN, red.getEnd());
        Query alternatives =
                phraseAlternatives(paths(source, List.of(), scarlet, red, token(source, "blue")));

        assertTrue(matches(alternatives, "red blue"));
        assertTrue(matches(alternatives, "scarlet blue"));
        assertFalse(matches(alternatives, "scarlet distant blue"));
    }

    public void testTrailingWhitespaceDoesNotFavorTheAliasWithTheWiderOffset() throws Exception {
        String source = "red blue   ";
        var blue = token(source, "blue");
        var azure = new FieldQueryNode("title", "azure", blue.getBegin(), ORIGIN + source.length());
        Query alternatives =
                phraseAlternatives(paths(source, List.of(), token(source, "red"), blue, azure));

        assertTrue(matches(alternatives, "red blue"));
        assertTrue(matches(alternatives, "red azure"));
        assertFalse(matches(alternatives, "red distant azure"));
    }

    public void testRestoredInteriorWordCanBeIncludedOrSkippedWithoutBorrowingAnotherWord()
            throws Exception {
        String source = "red amber blue";
        var amber = omitted(source, "amber");
        var paths =
                paths(
                        source,
                        List.of(range(amber)),
                        token(source, "red"),
                        token(source, "blue"),
                        amber);

        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red blue"));
        assertTrue(matches(query, "red amber blue"));
        assertFalse(matches(query, "red unknown blue"));
    }

    public void testRecoveredStopwordCannotReplaceAWholeSpanAliasByItself() throws Exception {
        String source = "red amber";
        var red = omitted(source, "red");
        var amber = omitted(source, "amber");
        var whole = new FieldQueryNode("title", "whole", ORIGIN, ORIGIN + source.length());

        Query query =
                phraseAlternatives(paths(source, List.of(range(red), range(amber)), whole, red));
        assertTrue(matches(query, "whole"));
        assertFalse(matches(query, "red"));
    }

    public void testRecoveredWordsBranchAcrossAnOverlappingPathWithoutCrossSplicing()
            throws Exception {
        String source = "red amber blue gold violet";
        var red = token(source, "red");
        var amber = omitted(source, "amber");
        var blue = token(source, "blue");
        var gold = omitted(source, "gold");
        var violet = omitted(source, "violet");
        var redAmber = new FieldQueryNode("title", "redamber", red.getBegin(), amber.getEnd());

        List<List<List<QueryNode>>> paths =
                paths(
                        source,
                        List.of(range(amber), range(gold), range(violet)),
                        red,
                        redAmber,
                        blue,
                        amber,
                        gold,
                        violet);

        assertEquals(
                Set.of(
                        "red blue",
                        "red blue gold",
                        "red blue violet",
                        "red blue gold violet",
                        "red amber blue",
                        "red amber blue gold",
                        "red amber blue violet",
                        "red amber blue gold violet",
                        "redamber blue",
                        "redamber blue gold",
                        "redamber blue violet",
                        "redamber blue gold violet"),
                pathTerms(paths));
        assertEquals(12, paths.size());

        Query query = phraseAlternatives(paths);
        for (String matchingText :
                List.of(
                        "red blue",
                        "red blue violet",
                        "red blue gold violet",
                        "red amber blue",
                        "red amber blue gold",
                        "red amber blue gold violet",
                        "redamber blue",
                        "redamber blue violet",
                        "redamber blue gold violet")) {
            assertTrue(matchingText, matches(query, matchingText));
        }
        assertFalse(matches(query, "redamber amber blue"));
        assertFalse(matches(query, "red redamber amber blue"));
    }

    public void testAdjacentRecoveredWordKeepsBothPathsAndCountsTowardDepthLimit()
            throws Exception {
        String source = "redamberblue";
        var amber = omitted(source, "amber");
        var paths =
                paths(
                        source,
                        List.of(range(amber)),
                        token(source, "red"),
                        token(source, "blue"),
                        amber);

        assertEquals(Set.of("red blue", "red amber blue"), pathTerms(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red blue"));
        assertTrue(matches(query, "red amber blue"));
        assertFalse(matches(query, "red other blue"));

        var limited = extractor(Map.of("aqp.maxPathLength", "1"));
        var tooDeep = phrase(token(source, "red"), token(source, "blue"), omitted(source, "amber"));
        var error = expectThrows(QueryNodeException.class, () -> limited.extract(tooDeep));
        assertTrue(error.getMessage(), error.getMessage().contains("maxAllowedDepth"));
    }

    public void testRestoredBoundaryWordsKeepAllIncludeAndSkipPaths() throws Exception {
        String source = "amber red blue gold";
        var amber = omitted(source, "amber");
        var gold = omitted(source, "gold");
        var paths =
                paths(
                        source,
                        List.of(range(amber), range(gold)),
                        token(source, "red"),
                        token(source, "blue"),
                        amber,
                        gold);

        assertEquals(
                Set.of("red blue", "amber red blue", "red blue gold", "amber red blue gold"),
                pathTerms(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red blue"));
        assertTrue(matches(query, "amber red blue"));
        assertTrue(matches(query, "red blue gold"));
        assertTrue(matches(query, "amber red blue gold"));
        assertFalse(matches(query, "red amber blue gold"));
        assertFalse(matches(query, "amber red gold blue"));
    }

    public void testGapMustBeCoveredThroughItsExclusiveEndBeforeSkippingRestoredWord()
            throws Exception {
        String source = "red amberx blue";
        var amber = omitted(source, "amber");
        var amberRange = new int[] {amber.getBegin(), amber.getEnd()};
        var paths =
                paths(
                        source,
                        List.of(amberRange),
                        token(source, "red"),
                        token(source, "blue"),
                        amber);

        assertEquals(Set.of("red amber blue"), pathTerms(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red amber blue"));
        assertFalse(matches(query, "red blue"));
    }

    public void testOmittedWordAndWhitespaceCanFillALongPositionalGap() throws Exception {
        String source = "red     amber     blue";
        var amber = omitted(source, "amber");
        var paths =
                paths(
                        source,
                        List.of(range(amber)),
                        token(source, "red"),
                        token(source, "blue"),
                        amber);

        assertEquals(Set.of("red blue", "red amber blue"), pathTerms(paths));
        Query query = phraseAlternatives(paths);
        assertTrue(matches(query, "red blue"));
        assertTrue(matches(query, "red amber blue"));
        assertFalse(matches(query, "red other blue"));
    }

    private static Set<String> pathTerms(List<List<List<QueryNode>>> paths) {
        return paths.stream()
                .map(
                        path ->
                                path.stream()
                                        .map(
                                                slot ->
                                                        slot.stream()
                                                                .map(
                                                                        node ->
                                                                                ((FieldQueryNode)
                                                                                                node)
                                                                                        .getTextAsString())
                                                                .sorted()
                                                                .collect(Collectors.joining("|")))
                                        .collect(Collectors.joining(" ")))
                .collect(Collectors.toSet());
    }

    private static Query buildProcessed(QueryNode query) throws QueryNodeException {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST,
                new AqpRequestParamsImpl());
        var processor = new AqpPostAnalysisProcessor();
        processor.setQueryConfigHandler(config);
        return new FuzzySpanTreeBuilder().build(processor.process(query));
    }

    private static final class FuzzySpanNode extends FuzzyQueryNode {
        FuzzySpanNode(QueryNode body) {
            super("title", "span", 1f, ORIGIN, ORIGIN + 8);
            setPositionIncrement(0);
            allocate();
            setLeaf(false);
            add(List.of(body));
        }
    }

    private static final class FuzzySpanTreeBuilder extends AqpAdsabsQueryTreeBuilder {
        @Override
        public void init() {
            super.init();
            setBuilder(
                    FuzzySpanNode.class,
                    node ->
                            (Query)
                                    node.getChildren()
                                            .get(0)
                                            .getTag(QueryTreeBuilder.QUERY_TREE_BUILDER_TAGID));
        }
    }
}
