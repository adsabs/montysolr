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
package org.apache.lucene.queryparser.flexible.aqp.builders;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.DoubleValuesSource;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.RegexpQuery;
import org.apache.lucene.search.SynonymQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.WildcardQuery;
import org.apache.lucene.store.Directory;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.junit.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class TestSpanConversionSemantics extends LuceneTestCase {

    @Test
    public void testBooleanAndDisjunctionConversionUsesExpectedPositionsAndAlternatives()
            throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addTextDocument(writer, "forward", "alpha beta");
            addTextDocument(writer, "reverse", "beta alpha");
            addTextDocument(writer, "alpha-only", "alpha");
            addTextDocument(writer, "beta-only", "beta");
            addTextDocument(writer, "gap", "alpha middle beta");
            addTextDocument(writer, "unrelated", "gamma");
            writer.commit();

            TermQuery alpha = new TermQuery(new Term("body", "alpha"));
            TermQuery beta = new TermQuery(new Term("body", "beta"));
            BooleanQuery.Builder shouldBuilder = new BooleanQuery.Builder();
            shouldBuilder.add(alpha, BooleanClause.Occur.SHOULD);
            shouldBuilder.add(beta, BooleanClause.Occur.SHOULD);

            BooleanQuery.Builder mustBuilder = new BooleanQuery.Builder();
            mustBuilder.add(alpha, BooleanClause.Occur.MUST);
            mustBuilder.add(beta, BooleanClause.Occur.MUST);

            DisjunctionMaxQuery disjunction =
                    new DisjunctionMaxQuery(java.util.List.of(alpha, beta), 0.0f);
            SpanConverter converter = new SpanConverter();
            SpanQuery shouldSpan =
                    converter.getSpanQuery(
                            new SpanConverterContainer(shouldBuilder.build(), 0, true));
            SpanQuery mustSpanInOrder =
                    converter.getSpanQuery(
                            new SpanConverterContainer(mustBuilder.build(), 0, true));
            SpanQuery mustSpanUnordered =
                    converter.getSpanQuery(
                            new SpanConverterContainer(mustBuilder.build(), 0, false));
            SpanQuery disjunctionSpan =
                    converter.getSpanQuery(new SpanConverterContainer(disjunction, 0, true));

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                Set<String> eitherTerm =
                        Set.of("forward", "reverse", "alpha-only", "beta-only", "gap");
                assertDocIds(searcher, shouldSpan, eitherTerm);
                assertDocIds(searcher, disjunctionSpan, eitherTerm);
                assertDocIds(searcher, mustSpanInOrder, Set.of("forward"));
                assertDocIds(searcher, mustSpanUnordered, Set.of("forward", "reverse"));
            }
        }
    }

    @Test
    public void testBooleanMustSpansHonorSlopAndOrder() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addTextDocument(writer, "adjacent", "alpha beta");
            addTextDocument(writer, "one-gap", "alpha spacer beta");
            addTextDocument(writer, "too-far", "alpha one two beta");
            addTextDocument(writer, "reversed", "beta alpha");
            writer.commit();

            BooleanQuery.Builder mustBuilder = new BooleanQuery.Builder();
            mustBuilder.add(new TermQuery(new Term("body", "alpha")), BooleanClause.Occur.MUST);
            mustBuilder.add(new TermQuery(new Term("body", "beta")), BooleanClause.Occur.MUST);
            BooleanQuery must = mustBuilder.build();
            SpanConverter converter = new SpanConverter();
            SpanQuery ordered = converter.getSpanQuery(new SpanConverterContainer(must, 1, true));
            SpanQuery unordered =
                    converter.getSpanQuery(new SpanConverterContainer(must, 1, false));

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                Set<String> orderedMatches = Set.of("adjacent", "one-gap");
                assertDocIds(searcher, ordered, orderedMatches);
                assertDocIds(searcher, unordered, Set.of("adjacent", "one-gap", "reversed"));
            }
        }
    }

    @Test
    public void testMixedRequiredAndProhibitedBooleanIsRejected() {
        BooleanQuery.Builder mixed = new BooleanQuery.Builder();
        mixed.add(new TermQuery(new Term("body", "alpha")), BooleanClause.Occur.MUST);
        mixed.add(new TermQuery(new Term("body", "beta")), BooleanClause.Occur.MUST_NOT);

        assertThrowsQueryConversionError(mixed.build());
    }

    @Test
    public void testFilterAndRequiredBooleanClausesAreRejectedAsMixed() {
        BooleanQuery mixed =
                new BooleanQuery.Builder()
                        .add(new TermQuery(new Term("body", "alpha")), BooleanClause.Occur.FILTER)
                        .add(new TermQuery(new Term("body", "beta")), BooleanClause.Occur.MUST)
                        .build();

        assertThrowsQueryConversionError(mixed);
    }

    @Test
    public void testNestedRequiredBooleansAllowInnerSlopButRequireOuterAdjacency()
            throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addTextDocument(writer, "nested-match", "alpha beta gamma");
            addTextDocument(writer, "outer-gap", "alpha beta spacer gamma");
            addTextDocument(writer, "inner-gap", "alpha spacer beta gamma");
            addTextDocument(writer, "inner-too-far", "alpha spacer spacer beta gamma");
            addTextDocument(writer, "wrong-inner-order", "beta alpha gamma");
            writer.commit();

            BooleanQuery inner =
                    new BooleanQuery.Builder()
                            .add(new TermQuery(new Term("body", "alpha")), BooleanClause.Occur.MUST)
                            .add(new TermQuery(new Term("body", "beta")), BooleanClause.Occur.MUST)
                            .build();
            BooleanQuery nested =
                    new BooleanQuery.Builder()
                            .add(inner, BooleanClause.Occur.MUST)
                            .add(new TermQuery(new Term("body", "gamma")), BooleanClause.Occur.MUST)
                            .build();
            SpanQuery converted = convert(nested);

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                assertDocIds(newSearcher(reader), converted, Set.of("nested-match", "inner-gap"));
            }
        }
    }

    @Test
    public void testNestedWrappersPreserveOffsetMultiPhraseSlopAlternatives() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addPositionedDocument(
                    writer,
                    "offset-left",
                    new String[] {"left", "middle", "end"},
                    new int[] {1, 2, 2});
            addPositionedDocument(
                    writer,
                    "offset-alternate",
                    new String[] {"alternate", "middle", "end"},
                    new int[] {1, 2, 2});
            addPositionedDocument(
                    writer,
                    "contracted",
                    new String[] {"left", "middle", "end"},
                    new int[] {1, 1, 3});
            addPositionedDocument(
                    writer,
                    "expanded",
                    new String[] {"alternate", "middle", "end"},
                    new int[] {1, 3, 2});
            addPositionedDocument(
                    writer,
                    "two-adjustments",
                    new String[] {"left", "middle", "end"},
                    new int[] {1, 1, 4});
            addPositionedDocument(
                    writer,
                    "wrong-alternative",
                    new String[] {"other", "middle", "end"},
                    new int[] {1, 2, 2});
            writer.commit();

            MultiPhraseQuery.Builder phraseBuilder = new MultiPhraseQuery.Builder();
            phraseBuilder.add(
                    new Term[] {new Term("body", "left"), new Term("body", "alternate")}, 7);
            phraseBuilder.add(new Term[] {new Term("body", "middle")}, 9);
            phraseBuilder.add(new Term[] {new Term("body", "end")}, 11);
            phraseBuilder.setSlop(1);
            MultiPhraseQuery phrase = phraseBuilder.build();
            Query wrapped =
                    new BoostQuery(
                            FunctionScoreQuery.boostByValue(
                                    new ConstantScoreQuery(phrase), DoubleValuesSource.constant(2)),
                            3.0f);
            SpanQuery converted = convert(phrase);
            SpanQuery wrappedConverted = convert(wrapped);

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                Set<String> expected =
                        Set.of("offset-left", "offset-alternate", "contracted", "expanded");
                assertDocIds(searcher, phrase, expected);
                assertDocIds(searcher, converted, expected);
                assertDocIds(searcher, new ConstantScoreQuery(wrappedConverted), expected);
            }
        }
    }

    @Test
    public void testUnsupportedQueryIsRejected() {
        assertThrowsQueryConversionError(new MatchAllDocsQuery());
    }

    @Test
    public void testBoostedTermConversionScalesScoresAndPreservesMatches() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addTextDocument(writer, "match", "alpha");
            addTextDocument(writer, "other", "beta");
            writer.commit();

            TermQuery term = new TermQuery(new Term("body", "alpha"));
            SpanConverter converter = new SpanConverter();
            SpanQuery plain = converter.getSpanQuery(new SpanConverterContainer(term, 0, true));
            SpanQuery containerBoost =
                    converter.getSpanQuery(new SpanConverterContainer(term, 0, true, 2.0f));
            SpanQuery queryBoost =
                    converter.getSpanQuery(
                            new SpanConverterContainer(new BoostQuery(term, 3.0f), 0, true));

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                assertDocIds(searcher, plain, Set.of("match"));
                assertDocIds(searcher, containerBoost, Set.of("match"));
                assertDocIds(searcher, queryBoost, Set.of("match"));

                float plainScore = scoreFor(searcher, plain, "match");
                assertTrue(plainScore > 0.0f);
                assertEquals(
                        plainScore * 2.0f, scoreFor(searcher, containerBoost, "match"), 0.0001f);
                assertEquals(plainScore * 3.0f, scoreFor(searcher, queryBoost, "match"), 0.0001f);
            }
        }
    }

    @Test
    public void testPrefixWildcardAndRegexpConversionsMatchTheirTerms() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addTextDocument(writer, "cat", "cat");
            addTextDocument(writer, "car", "car");
            addTextDocument(writer, "carpet", "carpet");
            addTextDocument(writer, "cot", "cot");
            addTextDocument(writer, "dog", "dog");
            writer.commit();

            SpanConverter converter = new SpanConverter();
            SpanQuery prefix =
                    converter.getSpanQuery(
                            new SpanConverterContainer(
                                    new PrefixQuery(new Term("body", "ca")), 0, true));
            SpanQuery wildcard =
                    converter.getSpanQuery(
                            new SpanConverterContainer(
                                    new WildcardQuery(new Term("body", "c?t")), 0, true));
            SpanQuery regexp =
                    converter.getSpanQuery(
                            new SpanConverterContainer(
                                    new RegexpQuery(new Term("body", "ca[rt]")), 0, true));

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                assertDocIds(searcher, prefix, Set.of("cat", "car", "carpet"));
                assertDocIds(searcher, wildcard, Set.of("cat", "cot"));
                assertDocIds(searcher, regexp, Set.of("cat", "car"));
            }
        }
    }

    @Test
    public void testAdjacentExactAlternativeDoesNotUseTheNestedClauseBudgetForAnEmptyGap()
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addTextDocument(writer, "adjacent", "pulse echo");
            addTextDocument(writer, "one-gap", "pulse noise echo");
            addTextDocument(writer, "two-gaps", "pulse noise noise echo");
            addTextDocument(writer, "out-of-range", "pulse noise noise noise echo");
            try (var reader = DirectoryReader.open(writer)) {
                var phrase =
                        new PhraseQuery.Builder()
                                .setSlop(1)
                                .add(new Term("body", "pulse"), 0)
                                .add(new Term("body", "echo"), 2)
                                .build();
                int previousLimit = IndexSearcher.getMaxClauseCount();
                try {
                    // Three alternatives use six term leaves and two nonempty gap leaves.
                    IndexSearcher.setMaxClauseCount(7);
                    assertDocIds(
                            newSearcher(reader),
                            convert(phrase),
                            Set.of("adjacent", "one-gap", "two-gaps"));
                } finally {
                    IndexSearcher.setMaxClauseCount(previousLimit);
                }
            }
        }
    }

    @Test
    public void testHighCardinalityPrefixesRetainDistributedPositionalCacheKeys() throws Exception {
        var hashes = new HashSet<Integer>();
        for (int i = 0; i < 512; i++) {
            var prefix = new PrefixQuery(new Term("title", "object" + i));
            hashes.add(convert(prefix).hashCode());
        }

        assertTrue(
                "512 distinct prefixes collapsed into " + hashes.size() + " hashes",
                hashes.size() >= 480);
    }

    @Test
    public void testConvertedTopTermsPrefixKeepsItsRewriteLimit() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addTextDocument(writer, "cab", "cab");
            addTextDocument(writer, "car", "car");
            addTextDocument(writer, "cart", "cart");
            addTextDocument(writer, "cat", "cat");
            addTextDocument(writer, "dog", "dog");
            writer.commit();

            PrefixQuery prefix = new PrefixQuery(new Term("body", "ca"));
            prefix.setRewriteMethod(new MultiTermQuery.TopTermsBlendedFreqScoringRewrite(2));
            SpanQuery converted = convert(prefix);

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                Set<String> expected = new HashSet<>();
                for (var hit : searcher.search(prefix, 10).scoreDocs) {
                    expected.add(searcher.doc(hit.doc).get("id"));
                }

                assertEquals(
                        "the source prefix keeps its two-term rewrite limit", 2, expected.size());
                assertDocIds(searcher, converted, expected);
            }
        }
    }

    @Test
    public void testMultiPhraseAlternativesWithSlopMatchExactDocuments() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addPositionedDocument(
                    writer, "exact-alpha", new String[] {"alpha", "tail"}, new int[] {1, 2});
            addPositionedDocument(
                    writer, "exact-beta", new String[] {"beta", "tail"}, new int[] {1, 2});
            addPositionedDocument(
                    writer, "contracted-alpha", new String[] {"alpha", "tail"}, new int[] {1, 1});
            addPositionedDocument(
                    writer, "expanded-beta", new String[] {"beta", "tail"}, new int[] {1, 3});
            addPositionedDocument(
                    writer, "too-far-alpha", new String[] {"alpha", "tail"}, new int[] {1, 4});
            addPositionedDocument(
                    writer, "wrong-alternative", new String[] {"other", "tail"}, new int[] {1, 2});
            addPositionedDocument(
                    writer, "reversed", new String[] {"tail", "beta"}, new int[] {1, 1});
            writer.commit();

            MultiPhraseQuery.Builder phraseBuilder = new MultiPhraseQuery.Builder();
            phraseBuilder.add(new Term[] {new Term("body", "alpha"), new Term("body", "beta")}, 0);
            phraseBuilder.add(new Term[] {new Term("body", "tail")}, 2);
            phraseBuilder.setSlop(1);
            MultiPhraseQuery phrase = phraseBuilder.build();
            SpanQuery converted =
                    new SpanConverter().getSpanQuery(new SpanConverterContainer(phrase, 0, true));

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                Set<String> expected =
                        Set.of("exact-alpha", "exact-beta", "contracted-alpha", "expanded-beta");
                assertDocIds(searcher, phrase, expected);
                assertDocIds(searcher, converted, expected);
            }
        }
    }

    @Test
    public void testConstantScoreWrappedMultiPhrasePreservesPositionedMatches() throws Exception {
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addPositionedDocument(
                    writer,
                    "exact-middle",
                    new String[] {"first", "middle", "last"},
                    new int[] {1, 2, 2});
            addPositionedDocument(
                    writer,
                    "exact-alternative",
                    new String[] {"first", "alternate", "last"},
                    new int[] {1, 2, 2});
            addPositionedDocument(
                    writer,
                    "contracted-hole",
                    new String[] {"first", "middle", "last"},
                    new int[] {1, 1, 3});
            addPositionedDocument(
                    writer,
                    "expanded-hole",
                    new String[] {"first", "alternate", "last"},
                    new int[] {1, 3, 1});
            addPositionedDocument(
                    writer,
                    "expanded-last",
                    new String[] {"first", "middle", "last"},
                    new int[] {1, 2, 3});
            addPositionedDocument(
                    writer,
                    "two-adjustments",
                    new String[] {"first", "middle", "last"},
                    new int[] {1, 1, 4});
            addPositionedDocument(
                    writer,
                    "wrong-alternative",
                    new String[] {"first", "other", "last"},
                    new int[] {1, 2, 2});
            writer.commit();

            MultiPhraseQuery.Builder phraseBuilder = new MultiPhraseQuery.Builder();
            phraseBuilder.add(new Term[] {new Term("body", "first")}, 0);
            phraseBuilder.add(
                    new Term[] {new Term("body", "middle"), new Term("body", "alternate")}, 2);
            phraseBuilder.add(new Term[] {new Term("body", "last")}, 4);
            phraseBuilder.setSlop(1);
            MultiPhraseQuery phrase = phraseBuilder.build();
            SpanConverter converter = new SpanConverter();
            SpanQuery converted =
                    converter.getSpanQuery(new SpanConverterContainer(phrase, 0, true));
            SpanQuery wrapped =
                    converter.getSpanQuery(
                            new SpanConverterContainer(new ConstantScoreQuery(phrase), 0, true));

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                Set<String> expected =
                        Set.of(
                                "exact-middle",
                                "exact-alternative",
                                "contracted-hole",
                                "expanded-hole",
                                "expanded-last");
                assertDocIds(searcher, phrase, expected);
                assertDocIds(searcher, converted, expected);
                assertDocIds(searcher, wrapped, expected);
            }
        }
    }

    @Test
    public void testEmptyLaterMultiPhrasePositionConvertsToNoMatches() throws Exception {
        MultiPhraseQuery.Builder phraseBuilder = new MultiPhraseQuery.Builder();
        phraseBuilder.add(new Term[] {new Term("body", "alpha")}, 0);
        phraseBuilder.add(new Term[0], 1);

        SpanQuery converted = convert(phraseBuilder.build());

        assertNotNull(converted);
        assertEquals(0, count(converted, "alpha beta"));
    }

    @Test
    public void testFunctionScoredSynonymsStillContributeBothAlternativesToProximity()
            throws Exception {
        var synonym =
                new SynonymQuery.Builder("body")
                        .addTerm(new Term("body", "alpha"))
                        .addTerm(new Term("body", "beta"))
                        .build();
        var decorated = FunctionScoreQuery.boostByValue(synonym, DoubleValuesSource.constant(2));
        var left = convert(decorated);
        var ordered =
                new SpanNearQuery(
                        new SpanQuery[] {left, new SpanTermQuery(new Term("body", "tail"))},
                        0,
                        true);

        assertEquals(1, count(ordered, "alpha tail"));
        assertEquals(1, count(ordered, "beta tail"));
        assertEquals(0, count(ordered, "beta spacer tail"));
        assertEquals(0, count(ordered, "tail alpha"));
    }

    @Test
    public void testConstantScoreAndSingletonConversionsKeepMatchingTerms() throws Exception {
        var alpha = new Term("body", "alpha");
        var rawSpan = new SpanTermQuery(alpha);
        Query synonymSlot =
                new MultiPhraseQuery.Builder()
                        .add(new Term[] {alpha, new Term("body", "beta")}, 0)
                        .build();
        assertEquals(1, count(convert(new ConstantScoreQuery(rawSpan)), "alpha"));
        assertEquals(0, count(convert(new ConstantScoreQuery(rawSpan)), "other"));
        assertEquals(1, count(convert(new PhraseQuery.Builder().add(alpha).build()), "alpha"));
        assertEquals(1, count(convert(synonymSlot), "beta"));
        assertEquals(
                1,
                count(convert(new DisjunctionMaxQuery(List.of(new TermQuery(alpha)), 0)), "alpha"));
        var must =
                new BooleanQuery.Builder()
                        .add(new TermQuery(alpha), BooleanClause.Occur.MUST)
                        .build();
        assertEquals(1, count(convert(must), "alpha"));
    }

    @Test
    public void testMultiPhraseWithoutPositionsConvertsToNoMatches() throws Exception {
        var empty = new MultiPhraseQuery.Builder().build();
        assertEquals(0, count(convert(empty), "alpha beta"));
    }

    @Test
    public void testEmptyInputsAndOptedInUnsupportedQueriesNeverMatch() throws Exception {
        for (Query input :
                List.of(
                        new MatchNoDocsQuery(),
                        new PhraseQuery.Builder().build(),
                        new DisjunctionMaxQuery(List.of(), 0))) {
            assertEquals(input.toString(), 0, count(convert(input), "alpha beta"));
        }

        var converter = new SpanConverter();
        converter.setWrapNonConvertible(true);
        var wrapped =
                converter.getSpanQuery(
                        new SpanConverterContainer(new MatchAllDocsQuery(), 0, true));
        assertEquals(0, count(wrapped, "alpha beta"));
    }

    @Test
    public void testEmptySpanReportsIgnoredInputInTheSearchExplanation() throws Exception {
        var ignored = convert(new MatchNoDocsQuery("no phrase candidates"));
        assertNull(ignored.getField());
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("body", "alpha beta", analyzer);
            var searcher = index.createSearcher();

            var explanation = searcher.explain(ignored, 0);
            assertFalse(explanation.isMatch());
            assertTrue(
                    explanation.toString(),
                    explanation.getDescription().contains("no phrase candidates"));
            assertNotEquals(ignored, new SpanTermQuery(new Term("body", "alpha")));
        }
    }

    @Test
    public void testExplicitlyIgnoredRegexRemembersTheFieldButCannotMatch() throws Exception {
        var converter = new SpanConverter();
        converter.setWrapNonConvertible(true);
        var regex = new RegexpQuery(new Term("body", "alph.*"));
        var ignored = converter.wrapNonConvertible(new SpanConverterContainer(regex, 0, true));

        assertEquals("body", ignored.getField());
        assertEquals(1, count(regex, "alpha"));
        assertEquals(0, count(ignored, "alpha"));
    }

    @Test
    public void testProhibitedSingletonCannotBecomeAPositiveSpan() {
        var prohibited =
                new BooleanQuery.Builder()
                        .add(new TermQuery(new Term("body", "alpha")), BooleanClause.Occur.MUST_NOT)
                        .build();
        assertThrowsQueryConversionError(prohibited);
    }

    @Test
    public void testProhibitedSpanAlternativesExcludeOnlyOverlappingPositions() throws Exception {
        var alternatives =
                new BooleanQuery.Builder()
                        .add(new TermQuery(new Term("body", "alpha")), BooleanClause.Occur.MUST_NOT)
                        .add(new TermQuery(new Term("body", "beta")), BooleanClause.Occur.MUST_NOT)
                        .add(new TermQuery(new Term("body", "gamma")), BooleanClause.Occur.MUST_NOT)
                        .build();
        assertEquals(1, count(convert(alternatives), "beta alpha gamma"));
        assertEquals(0, count(convert(alternatives), "beta gamma"));

        var overlapping =
                new BooleanQuery.Builder()
                        .add(new PhraseQuery("body", "alpha", "beta"), BooleanClause.Occur.MUST_NOT)
                        .add(new TermQuery(new Term("body", "beta")), BooleanClause.Occur.MUST_NOT)
                        .build();
        assertEquals(0, count(convert(overlapping), "alpha beta"));
    }

    @Test
    public void testSingleDisjunctionClauseKeepsTheCallersExactProximity() throws Exception {
        var pair =
                new BooleanQuery.Builder()
                        .add(new TermQuery(new Term("body", "alpha")), BooleanClause.Occur.MUST)
                        .add(new TermQuery(new Term("body", "beta")), BooleanClause.Occur.MUST)
                        .build();
        var converted = convert(new DisjunctionMaxQuery(List.of(pair), 0f));

        assertEquals(1, count(converted, "alpha beta"));
        assertEquals(0, count(converted, "alpha spacer beta"));
    }

    @Test
    public void testConstantScoreConversionKeepsTheMatchWithoutAddingATermScore() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("body", "alpha beta", analyzer);
            var searcher = index.createSearcher();
            var alpha = new TermQuery(new Term("body", "alpha"));
            assertTrue(searcher.search(convert(alpha), 1).scoreDocs[0].score > 0f);

            var hits = searcher.search(convert(new ConstantScoreQuery(alpha)), 1).scoreDocs;
            assertEquals(1, hits.length);
            assertEquals(0f, hits[0].score, 0f);
        }
    }

    @Test
    public void testBoostOutsideFunctionScoreKeepsTheExplicitSpanBoost() throws Exception {
        var term = new TermQuery(new Term("body", "alpha"));
        var scored = FunctionScoreQuery.boostByValue(term, DoubleValuesSource.constant(9));
        var converted = convert(new BoostQuery(scored, 2f));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("body", "alpha beta", analyzer);
            var searcher = index.createSearcher();
            var plain = searcher.search(convert(term), 1).scoreDocs;
            var boosted = searcher.search(converted, 1).scoreDocs;
            assertEquals(1, plain.length);
            assertEquals(1, boosted.length);
            assertTrue(plain[0].score > 0f);
            assertEquals(2f * plain[0].score, boosted[0].score, 0.000001f);
        }
        assertEquals(0, count(converted, "beta gamma"));
    }

    @Test
    public void testBoostedConstantScorePhraseKeepsPositionsForFilterSearches() throws Exception {
        var term = new Term("body", "alpha");
        var phrase =
                new PhraseQuery.Builder().add(term, 0).add(new Term("body", "beta"), 2).build();
        var converted = convert(new BoostQuery(new ConstantScoreQuery(phrase), 3f));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("body", "alpha spacer beta", analyzer);
            assertEquals(1, index.createSearcher().count(converted));

            index.reset();
            index.addField("body", "alpha beta", analyzer);
            assertEquals(0, index.createSearcher().count(converted));
        }
    }

    @Test
    public void testPositionedPhraseRejectsAStackedClauseThatUnderchargesLaterOffsets()
            throws Exception {
        String[] terms = {"alpha", "beta", "gamma", "delta"};
        var phrase =
                new PhraseQuery.Builder()
                        .add(new Term("body", "alpha"), 0)
                        .add(new Term("body", "beta"), 2)
                        .add(new Term("body", "gamma"), 2)
                        .add(new Term("body", "delta"), 4)
                        .setSlop(2)
                        .build();
        var converted = convert(phrase);

        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addPositionedDocument(writer, "within-slop", terms, new int[] {1, 2, 1, 2});
            addPositionedDocument(writer, "over-budget-tail", terms, new int[] {1, 2, 1, 4});

            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                IndexSearcher searcher = newSearcher(reader);
                Set<String> expected = Set.of("within-slop");
                assertDocIds(searcher, phrase, expected);
                assertDocIds(searcher, converted, expected);
            }
        }
    }

    @Test
    public void testSloppyPhraseCanHaveExactlyOneFeasibleOrderedPositioning() throws Exception {
        var phrase =
                new PhraseQuery.Builder()
                        .add(new Term("body", "alpha"), 0)
                        .add(new Term("body", "beta"), 0)
                        .add(new Term("body", "gamma"), 1)
                        .add(new Term("body", "omega"), 3)
                        .setSlop(1)
                        .build();
        var converted = convert(phrase);

        assertEquals(1, count(converted, "alpha beta gamma spacer omega"));
        assertEquals(0, count(converted, "alpha beta gamma omega"));
    }

    @Test
    public void testSloppyPhraseWithNoFeasibleOrderingNeverMatches() throws Exception {
        var phrase =
                new PhraseQuery.Builder()
                        .add(new Term("body", "alpha"), 0)
                        .add(new Term("body", "beta"), 0)
                        .add(new Term("body", "gamma"), 0)
                        .add(new Term("body", "omega"), 4)
                        .setSlop(1)
                        .build();

        assertEquals(0, count(convert(phrase), "alpha beta gamma spacer omega"));
    }

    @Test
    public void testConstantPayloadIgnoresDecodedValuesAndEarlierMatches() {
        var payload = new SpanConverter.ConstantPayloadFunction(2.5f);
        float first = payload.currentScore(7, "body", 0, 1, 0, 0f, 8f);
        float next = payload.currentScore(7, "body", 3, 4, 1, first, 0.25f);

        assertEquals(2.5f, first, 0f);
        assertEquals(2.5f, next, 0f);
        assertEquals(2.5f, payload.docScore(7, "body", 2, next), 0f);
    }

    @Test
    public void testConvertedBoostsWithDifferentFactorsHaveDifferentQueryIdentities()
            throws Exception {
        var term = new TermQuery(new Term("body", "alpha"));
        var query = convert(new BoostQuery(term, 2.5f));

        assertEquals(query, convert(new BoostQuery(term, 2.5f)));
        assertNotEquals(query, convert(new BoostQuery(term, 4f)));
    }

    @Test
    public void testConstantPayloadDiagnosticIncludesItsFactor() {
        var payload = new SpanConverter.ConstantPayloadFunction(2.5f);
        assertFalse(payload.equals(new MatchAllDocsQuery()));
        assertTrue(payload.toString(), payload.toString().contains("2.5"));
    }

    private static SpanQuery convert(Query query) throws Exception {
        return new SpanConverter().getSpanQuery(new SpanConverterContainer(query, 0, true));
    }

    private static int count(Query query, String text) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("body", text, analyzer);
            return index.createSearcher().count(query);
        }
    }

    private static void assertThrowsQueryConversionError(Query query) {
        expectThrows(
                org.apache.lucene.queryparser.flexible.core.QueryNodeException.class,
                () -> new SpanConverter().getSpanQuery(new SpanConverterContainer(query, 0, true)));
    }

    private static float scoreFor(IndexSearcher searcher, Query query, String id)
            throws IOException {
        TopDocs hits = searcher.search(query, 10);
        for (var hit : hits.scoreDocs) {
            if (id.equals(searcher.doc(hit.doc).get("id"))) {
                return hit.score;
            }
        }
        fail("Expected query to match document " + id);
        return Float.NaN;
    }

    private static void assertDocIds(IndexSearcher searcher, Query query, Set<String> expected)
            throws IOException {
        TopDocs hits = searcher.search(query, 20);
        Set<String> actual = new HashSet<>();
        for (var hit : hits.scoreDocs) {
            actual.add(searcher.doc(hit.doc).get("id"));
        }
        assertEquals(expected, actual);
        assertEquals(expected.size(), hits.totalHits.value);
    }

    private static void addTextDocument(IndexWriter writer, String id, String body)
            throws IOException {
        Document document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(new TextField("body", body, Field.Store.NO));
        writer.addDocument(document);
    }

    private static void addPositionedDocument(
            IndexWriter writer, String id, String[] terms, int[] positionIncrements)
            throws IOException {
        Document document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(
                new Field(
                        "body",
                        new PositionedTokenStream(terms, positionIncrements),
                        TextField.TYPE_NOT_STORED));
        writer.addDocument(document);
    }

    private static final class PositionedTokenStream extends TokenStream {
        private final String[] terms;
        private final int[] positionIncrements;
        private int index;
        private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
        private final PositionIncrementAttribute positionIncrement =
                addAttribute(PositionIncrementAttribute.class);

        private PositionedTokenStream(String[] terms, int[] positionIncrements) {
            if (terms.length != positionIncrements.length) {
                throw new IllegalArgumentException("Each term must have a position increment");
            }
            this.terms = terms;
            this.positionIncrements = positionIncrements;
        }

        @Override
        public boolean incrementToken() {
            if (index == terms.length) {
                return false;
            }
            clearAttributes();
            term.append(terms[index]);
            positionIncrement.setPositionIncrement(positionIncrements[index]);
            index++;
            return true;
        }

        @Override
        public void reset() throws IOException {
            super.reset();
            index = 0;
        }
    }
}
