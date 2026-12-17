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
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.queries.spans.SpanQuery;
import org.apache.lucene.queries.spans.SpanNearQuery;
import org.apache.lucene.queries.spans.SpanOrQuery;
import org.apache.lucene.queries.spans.SpanTermQuery;
import org.apache.lucene.store.Directory;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.junit.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

public class TestSpanSlopAlternatives extends LuceneTestCase {

    @Test
    public void testAlternativeLimitFallsBackWithoutWideningTheForwardSlopWindow()
            throws Exception {
        int slop = 32;
        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "exact", new String[] {"alpha", "beta"}, new int[] {0, 100});
            addDocument(
                    writer,
                    "expanded-boundary",
                    new String[] {"alpha", "beta"},
                    new int[] {0, 100 + slop});
            addDocument(
                    writer,
                    "too-expanded",
                    new String[] {"alpha", "beta"},
                    new int[] {0, 101 + slop});

            MultiPhraseQuery.Builder builder = new MultiPhraseQuery.Builder();
            builder.add(new Term[] {new Term("body", "alpha")}, 0);
            builder.add(new Term[] {new Term("body", "beta")}, 100);
            builder.setSlop(slop);
            MultiPhraseQuery phrase = builder.build();
            SpanQuery converted =
                    new SpanConverter().getSpanQuery(new SpanConverterContainer(phrase, 0, true));

            Set<String> expected = Set.of("exact", "expanded-boundary");
            try (DirectoryReader reader = DirectoryReader.open(writer)) {
                IndexSearcher searcher = newSearcher(reader);
                assertEquals(expected, matchingIds(searcher, phrase));
                assertTrue(
                        "the 65th valid alternative must trigger the bounded fallback",
                        converted instanceof SpanNearQuery);
                assertEquals(expected, matchingIds(searcher, converted));
            }
        }
    }

    @Test
    public void testExactlySixtyFourPositionAlternativesStillAllowTheHoleToContract()
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            String[] terms = {"alpha", "beta"};
            addDocument(writer, "contracted", terms, new int[] {0, 1});
            addDocument(writer, "exact", terms, new int[] {0, 3});
            addDocument(writer, "expanded-boundary", terms, new int[] {0, 64});
            addDocument(writer, "past-boundary", terms, new int[] {0, 65});

            var source =
                    new MultiPhraseQuery.Builder()
                            .add(new Term[] {new Term("body", "alpha")}, 0)
                            .add(new Term[] {new Term("body", "beta")}, 3)
                            .setSlop(61)
                            .build();
            var converted =
                    new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));
            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var expected = Set.of("contracted", "exact", "expanded-boundary");
                assertEquals(expected, matchingIds(searcher, source));
                assertEquals(expected, matchingIds(searcher, converted));
            }
        }
    }

    @Test
    public void testSearchBudgetExhaustionDoesNotReturnOnlyTheEarlyContractedPaths()
            throws Exception {
        int slop = 48;
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "exact", "alpha", new int[] {0, 2, 3});
            addDocument(writer, "forward-boundary", "alpha", new int[] {0, 2, 3 + slop});
            addDocument(writer, "outside-slop", "alpha", new int[] {0, 2, 4 + slop});
            var phrase =
                    new MultiPhraseQuery.Builder()
                            .add(new Term[] {new Term("body", "alpha")}, 0)
                            .add(new Term[] {new Term("body", "beta")}, 2)
                            .add(new Term[] {new Term("body", "gamma")}, 3)
                            .setSlop(slop)
                            .build();
            var query =
                    new SpanConverter().getSpanQuery(new SpanConverterContainer(phrase, 0, true));

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(
                        Set.of("exact", "forward-boundary"),
                        matchingIds(newSearcher(reader), query));
            }
        }
    }

    @Test
    public void testSearchBudgetFallsBackEvenWhenFewOrderedAlternativesAreFeasible()
            throws Exception {
        String[] terms = {"alpha", "beta", "gamma", "delta", "epsilon", "zeta", "eta", "theta"};
        // Trying to separate five coincident positions visits many partial paths, even
        // though the slop budget rules out most completed placements.
        var source = positionedPhrase(terms, new int[] {0, 2, 4, 6, 6, 6, 6, 6}, 9);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "forward", terms, new int[] {0, 2, 4, 6, 7, 8, 9, 10});
            addDocument(writer, "at-boundary", terms, new int[] {0, 2, 4, 6, 7, 8, 9, 19});
            addDocument(writer, "outside-boundary", terms, new int[] {0, 2, 4, 6, 7, 8, 9, 20});

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(
                        Set.of("forward", "at-boundary"),
                        matchingIds(newSearcher(reader), converted));
            }
        }
    }

    @Test
    public void testStackedPositionsWithOneFeasibleOrderedPlacementDoNotWidenTheSpan()
            throws Exception {
        String[] terms = {"alpha", "beta", "gamma", "delta"};
        var source = positionedPhrase(terms, new int[] {7, 7, 7, 10}, 2);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "exact-fit", terms, new int[] {0, 1, 2, 4});
            addDocument(writer, "contracted", terms, new int[] {0, 1, 2, 3});
            addDocument(writer, "expanded", terms, new int[] {0, 1, 2, 5});

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(Set.of("exact-fit"), matchingIds(newSearcher(reader), converted));
            }
        }
    }

    @Test
    public void testUnplaceableStackedPositionsExplainWhichPhraseWasIgnored() throws Exception {
        String[] terms = {"alpha", "beta", "gamma", "delta"};
        var source = positionedPhrase(terms, new int[] {0, 0, 0, 3}, 1);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "too-expensive", terms, new int[] {0, 1, 2, 4});
            try (var reader = DirectoryReader.open(writer)) {
                // EmptySpanQuery does not implement the equality contract checked by
                // AssertingIndexSearcher.
                var searcher = new IndexSearcher(reader);
                assertEquals(Set.of(), matchingIds(searcher, converted));
                var explanation = searcher.explain(converted, 0);
                assertFalse(explanation.isMatch());
                assertTrue(
                        explanation.toString(),
                        explanation.getDescription().contains(source.toString()));
            }
        }
    }

    @Test
    public void testZeroSlopPreservesStackedPositionsWithExternallyOffsetQueryPositions()
            throws Exception {
        String[] terms = {"alpha", "beta", "gamma"};
        var source = positionedPhrase(terms, new int[] {7, 7, 9}, 0);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "stacked-zero-slop-match", terms, new int[] {0, 1, 3});
            addDocument(writer, "outside-gap", terms, new int[] {0, 1, 4});
            addDocument(
                    writer,
                    "wrong-order",
                    new String[] {"alpha", "gamma", "beta"},
                    new int[] {0, 1, 3});

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(
                        Set.of("stacked-zero-slop-match"),
                        matchingIds(newSearcher(reader), converted));
            }
        }
    }

    @Test
    public void testContiguousSlopCountsTheDocumentWindowAtItsBoundaryWithExternalOffsets()
            throws Exception {
        String[] terms = {"alpha", "beta", "gamma", "delta", "epsilon"};
        var source = positionedPhrase(terms, new int[] {7, 8, 9, 10, 11}, 4);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "exact", terms, new int[] {0, 1, 2, 3, 4});
            addDocument(writer, "at-slop-boundary", terms, new int[] {0, 1, 2, 7, 8});
            addDocument(writer, "outside-slop", terms, new int[] {0, 1, 2, 7, 9});
            addDocument(
                    writer,
                    "wrong-order",
                    new String[] {"alpha", "gamma", "beta", "delta", "epsilon"},
                    new int[] {0, 1, 2, 7, 8});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var expected = Set.of("exact", "at-slop-boundary");
                assertEquals(expected, matchingIds(searcher, source));
                assertEquals(expected, matchingIds(searcher, converted));
            }
        }
    }

    @Test
    public void testSlopBudgetCannotAccumulateAcrossLaterPositionAdjustments() throws Exception {
        String[] terms = {"alpha", "beta", "gamma", "delta"};
        var source = positionedPhrase(terms, new int[] {7, 9, 11, 13}, 1);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "exact", terms, new int[] {0, 2, 4, 6});
            addDocument(writer, "one-adjustment", terms, new int[] {0, 2, 4, 7});
            addDocument(writer, "cumulative-over-budget", terms, new int[] {0, 2, 5, 8});
            addDocument(writer, "outside-slop", terms, new int[] {0, 2, 4, 8});

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(
                        Set.of("exact", "one-adjustment"),
                        matchingIds(newSearcher(reader), converted));
            }
        }
    }

    @Test
    public void testSlopTwoIncludesPositiveAndNegativeMedianBoundaryPlacements() throws Exception {
        String[] terms = {"alpha", "beta", "gamma", "delta"};
        var phrase = positionedPhrase(terms, new int[] {7, 10, 13, 16}, 2);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(phrase, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "positive-median-boundary", terms, new int[] {0, 4, 7, 11});
            addDocument(writer, "negative-median-boundary", terms, new int[] {0, 1, 5, 8});
            addDocument(writer, "exact", terms, new int[] {0, 3, 6, 9});
            addDocument(writer, "outside-slop", terms, new int[] {0, 4, 9, 12});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var expected =
                        Set.of("positive-median-boundary", "negative-median-boundary", "exact");
                assertEquals(expected, matchingIds(searcher, phrase));
                assertEquals(expected, matchingIds(searcher, converted));
            }
        }
    }

    @Test
    public void testNegativeMedianBoundaryRetainsContractedPosition() throws Exception {
        String[] terms = {"alpha", "beta"};
        var source = positionedPhrase(terms, new int[] {7, 9}, 1);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "contracted", terms, new int[] {0, 1});
            addDocument(writer, "exact", terms, new int[] {0, 2});
            addDocument(writer, "expanded", terms, new int[] {0, 3});
            addDocument(writer, "outside-slop", terms, new int[] {0, 4});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var expected = Set.of("contracted", "exact", "expanded");
                assertEquals(expected, matchingIds(searcher, source));
                assertEquals(expected, matchingIds(searcher, converted));
            }
        }
    }

    @Test
    public void testEqualQueryCandidateCannotReuseTheFirstClausePosition() throws Exception {
        String[] terms = {"alpha", "beta", "gamma"};
        var source = positionedPhrase(terms, new int[] {7, 7, 9}, 1);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "one-shift", terms, new int[] {0, 1, 2});
            addDocument(writer, "one-shift-at-end", terms, new int[] {0, 1, 3});
            addDocument(writer, "same-position-leak", terms, new int[] {0, 1, 4});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var expected = Set.of("one-shift", "one-shift-at-end");
                assertEquals(expected, matchingIds(searcher, source));
                assertEquals(expected, matchingIds(searcher, converted));
            }
        }
    }

    @Test
    public void testEqualCandidatePositionCannotCreateAnOrderedAlternative() throws Exception {
        String[] terms = {"alpha", "beta", "gamma"};
        var source = positionedPhrase(terms, new int[] {7, 7, 9}, 1);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "contracted", terms, new int[] {0, 1, 2});
            addDocument(writer, "exact", terms, new int[] {0, 1, 3});
            addDocument(writer, "equal-placement-leak", terms, new int[] {0, 1, 4});
            addDocument(
                    writer,
                    "wrong-order",
                    new String[] {"alpha", "gamma", "beta"},
                    new int[] {0, 1, 3});

            try (var reader = DirectoryReader.open(writer)) {
                assertEquals(
                        Set.of("contracted", "exact"), matchingIds(newSearcher(reader), converted));
            }
        }
    }

    @Test
    public void testCollapsedStackedPositionCannotUnderchargeTheRemainingPhraseTail()
            throws Exception {
        String[] terms = {"alpha", "beta", "gamma", "delta"};
        var source = positionedPhrase(terms, new int[] {0, 2, 2, 4}, 2);
        var converted =
                new SpanConverter().getSpanQuery(new SpanConverterContainer(source, 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "within-slop", terms, new int[] {0, 2, 3, 5});
            // Collapsing beta and gamma's candidate positions makes the generated span
            // adjacent there, then shifts delta two more places. The phrase's actual
            // offsets cost four after the median is removed, so slop two must reject it.
            addDocument(writer, "over-budget-tail", terms, new int[] {0, 2, 3, 7});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                var expected = Set.of("within-slop");
                assertEquals(expected, matchingIds(searcher, source));
                assertEquals(expected, matchingIds(searcher, converted));
            }
        }
    }

    @Test
    public void testExactSearchKeepsThePlacementFoundAtTheSearchBudgetBoundary() throws Exception {
        String[] terms = {
            "alpha", "beta", "gamma", "delta", "epsilon", "zeta", "eta", "theta", "iota"
        };
        int[] requested = {0, 0, 2, 2, 2, 2, 3, 3, 3};
        var converter = new SpanConverter();
        // Slop 13 admits only the contiguous placement; completing the search
        // takes exactly 4,096 steps. One more unit of slop needs the fallback.
        var exact =
                converter.getSpanQuery(
                        new SpanConverterContainer(
                                positionedPhrase(terms, requested, 13), 0, true));
        var fallback =
                converter.getSpanQuery(
                        new SpanConverterContainer(
                                positionedPhrase(terms, requested, 14), 0, true));
        var contiguous =
                converter.getSpanQuery(
                        new SpanConverterContainer(
                                positionedPhrase(terms, new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8}, 0),
                                0,
                                true));
        assertEquals(
                "a single exact placement should share the contiguous span's filter cache key",
                contiguous,
                exact);
        assertEquals(contiguous.hashCode(), exact.hashCode());

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(
                    writer, "only-exact-placement", terms, new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8});
            addDocument(
                    writer, "only-linear-placement", terms, new int[] {0, 1, 3, 4, 5, 6, 7, 8, 9});
            addDocument(
                    writer, "beyond-both-windows", terms, new int[] {0, 1, 3, 4, 5, 6, 7, 8, 24});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                assertEquals(Set.of("only-exact-placement"), matchingIds(searcher, exact));
                assertEquals(Set.of("only-linear-placement"), matchingIds(searcher, fallback));
            }
        }
    }

    @Test
    public void testSmallPhraseSlopSharesTheCacheKeyOfItsExplicitOrderedPlacements()
            throws Exception {
        String[] terms = {"alpha", "beta"};
        var explicit = new BooleanQuery.Builder();
        for (int position = 3; position <= 7; position++) {
            explicit.add(
                    positionedPhrase(terms, new int[] {0, position}, 0),
                    BooleanClause.Occur.SHOULD);
        }
        var converter = new SpanConverter();
        var enumerated =
                converter.getSpanQuery(
                        new SpanConverterContainer(
                                positionedPhrase(terms, new int[] {0, 5}, 2), 0, true));
        var authored =
                converter.getSpanQuery(new SpanConverterContainer(explicit.build(), 0, true));

        assertEquals(authored, enumerated);
        assertEquals(authored.hashCode(), enumerated.hashCode());
    }

    @Test
    public void testUnsortedExtensionPhraseUsesOnlyTheLinearFallbackAboveTheExactSlopLimit()
            throws Exception {
        String[] terms = {"alpha", "beta", "gamma"};
        int[] requested = {100, 0, 102};
        var converter = new SpanConverter();
        var exact =
                converter.getSpanQuery(
                        new SpanConverterContainer(
                                positionedPhrase(terms, requested, 64), 0, true));
        var fallback =
                converter.getSpanQuery(
                        new SpanConverterContainer(
                                positionedPhrase(terms, requested, 65), 0, true));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            addDocument(writer, "linear-placement", terms, new int[] {0, 1, 103});
            addDocument(
                    writer,
                    "wrong-order",
                    new String[] {"beta", "alpha", "gamma"},
                    new int[] {0, 1, 103});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                assertEquals(Set.of(), matchingIds(searcher, exact));
                assertEquals(Set.of("linear-placement"), matchingIds(searcher, fallback));
            }
        }
    }

    private static MultiPhraseQuery positionedPhrase(String[] terms, int[] positions, int slop) {
        var builder = new MultiPhraseQuery.Builder().setSlop(slop);
        for (int i = 0; i < terms.length; i++) {
            builder.add(new Term[] {new Term("body", terms[i])}, positions[i]);
        }
        return builder.build();
    }

    @Test
    public void testLargePositionClampsExpansionWithoutLosingTheExactAndContractedAlternatives()
            throws Exception {
        var first = new Term("body", "alpha");
        var last = new Term("body", "beta");
        var phrase =
                new MultiPhraseQuery.Builder()
                        .add(new Term[] {first}, 0)
                        .add(new Term[] {last}, Integer.MAX_VALUE)
                        .setSlop(1)
                        .build();

        var span = new SpanConverter().getSpanQuery(new SpanConverterContainer(phrase, 0, true));
        assertTrue(span.toString(), span instanceof SpanOrQuery);
        var exact =
                SpanNearQuery.newOrderedNearQuery("body")
                        .addClause(new SpanTermQuery(first))
                        .addGap(Integer.MAX_VALUE - 1)
                        .addClause(new SpanTermQuery(last))
                        .build();
        var contracted =
                SpanNearQuery.newOrderedNearQuery("body")
                        .addClause(new SpanTermQuery(first))
                        .addGap(Integer.MAX_VALUE - 2)
                        .addClause(new SpanTermQuery(last))
                        .build();
        assertEquals(Set.of(exact, contracted), Set.of(((SpanOrQuery) span).getClauses()));
    }

    @Test
    public void testShiftedContiguousPhraseKeepsTheSameSpanSlopAsAZeroBasedPhrase()
            throws Exception {
        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            String[] terms = {"alpha", "beta", "gamma", "delta"};
            addDocument(writer, "contiguous", terms, new int[] {0, 1, 2, 3});
            addDocument(writer, "one-missing-position", terms, new int[] {0, 1, 3, 4});
            addDocument(writer, "two-missing-positions", terms, new int[] {0, 1, 4, 5});
            addDocument(
                    writer,
                    "out-of-order",
                    new String[] {"alpha", "gamma", "beta", "delta"},
                    new int[] {0, 1, 2, 3});

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = newSearcher(reader);
                for (int start : new int[] {0, 10}) {
                    var phrase = new MultiPhraseQuery.Builder().setSlop(1);
                    for (int i = 0; i < terms.length; i++) {
                        phrase.add(new Term[] {new Term("body", terms[i])}, start + i);
                    }
                    var span =
                            new SpanConverter()
                                    .getSpanQuery(
                                            new SpanConverterContainer(phrase.build(), 0, true));
                    assertEquals(
                            "phrase starting at " + start,
                            Set.of("contiguous", "one-missing-position"),
                            matchingIds(searcher, span));
                }
            }
        }
    }

    @Test
    public void testMultiPhraseSlopAcrossIndependentPositionAdjustments() throws Exception {
        int[][] documentPositions = {
            {0, 2, 5}, // exact
            {0, 1, 5}, // contract the first hole
            {0, 3, 5}, // expand the first hole
            {0, 2, 4}, // contract the second hole
            {0, 2, 6}, // expand the second hole
            {0, 1, 4}, // shift two clauses together
            {0, 3, 6}, // shift two clauses the other way
            {0, 1, 3}, // two different contractions
            {0, 4, 7}, // two different expansions
            {0, 3, 7}, // adjustments on both sides of the median
            {0, 1, 7}, // a mixed adjustment at the slop boundary
            {0, 4, 8} // larger mixed adjustment at the slop boundary
        };

        try (Directory directory = newDirectory();
                Analyzer analyzer = new WhitespaceAnalyzer();
                IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            for (int i = 0; i < documentPositions.length; i++) {
                addDocument(writer, "alpha-" + i, "alpha", documentPositions[i]);
                addDocument(writer, "omega-" + i, "omega", documentPositions[i]);
            }
            addDocument(writer, "unrelated", "other", new int[] {0, 2, 5});
            writer.commit();

            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                for (int slop = 1; slop <= 3; slop++) {
                    MultiPhraseQuery.Builder builder = new MultiPhraseQuery.Builder();
                    builder.add(
                            new Term[] {new Term("body", "alpha"), new Term("body", "omega")}, 0);
                    builder.add(new Term[] {new Term("body", "beta")}, 2);
                    builder.add(new Term[] {new Term("body", "gamma")}, 5);
                    builder.setSlop(slop);
                    MultiPhraseQuery phrase = builder.build();
                    SpanQuery converted =
                            new SpanConverter()
                                    .getSpanQuery(new SpanConverterContainer(phrase, 0, true));

                    Set<String> expected = new HashSet<>();
                    int lastMatchingPosition = slop == 1 ? 6 : slop == 2 ? 9 : 11;
                    for (String firstTerm : new String[] {"alpha", "omega"}) {
                        for (int i = 0; i <= lastMatchingPosition; i++) {
                            expected.add(firstTerm + "-" + i);
                        }
                    }
                    assertEquals(
                            "phrase matches at slop " + slop,
                            expected,
                            matchingIds(searcher, phrase));
                    assertEquals(
                            "converted positioned spans at slop " + slop,
                            expected,
                            matchingIds(searcher, converted));
                }
            }
        }
    }

    private static Set<String> matchingIds(IndexSearcher searcher, Query query) throws IOException {
        TopDocs hits = searcher.search(query, 100);
        Set<String> ids = new HashSet<>();
        for (var hit : hits.scoreDocs) {
            ids.add(searcher.doc(hit.doc).get("id"));
        }
        assertEquals(ids.size(), hits.totalHits.value);
        return ids;
    }

    private static void addDocument(
            IndexWriter writer, String id, String firstTerm, int[] positions) throws IOException {
        addDocument(writer, id, new String[] {firstTerm, "beta", "gamma"}, positions);
    }

    private static void addDocument(IndexWriter writer, String id, String[] terms, int[] positions)
            throws IOException {
        int[] increments = new int[positions.length];
        increments[0] = positions[0] + 1;
        for (int i = 1; i < positions.length; i++) {
            increments[i] = positions[i] - positions[i - 1];
        }

        Document document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(
                new Field(
                        "body",
                        new PositionedTokenStream(terms, increments),
                        TextField.TYPE_NOT_STORED));
        writer.addDocument(document);
    }

    private static final class PositionedTokenStream extends TokenStream {
        private final String[] terms;
        private final int[] increments;
        private int index;
        private final CharTermAttribute term = addAttribute(CharTermAttribute.class);
        private final PositionIncrementAttribute positionIncrement =
                addAttribute(PositionIncrementAttribute.class);

        private PositionedTokenStream(String[] terms, int[] increments) {
            this.terms = terms;
            this.increments = increments;
        }

        @Override
        public boolean incrementToken() {
            if (index == terms.length) {
                return false;
            }
            clearAttributes();
            term.append(terms[index]);
            positionIncrement.setPositionIncrement(increments[index]);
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
