package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.StopFilter;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.synonym.SynonymFilter;
import org.apache.lucene.analysis.synonym.SynonymMap;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpDefopQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNonAnalyzedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpDEFOPMarkPlainNodes;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpMultiWordProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.lucene.util.AttributeFactory;
import org.apache.lucene.util.CharsRef;
import org.apache.lucene.util.CharsRefBuilder;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.legacy.LegacyNumericTokenStream.LegacyNumericTermAttributeImpl;
import org.apache.solr.request.LocalSolrQueryRequest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class TestLegacyMultiWordSynonyms extends LuceneTestCase {
    public void testMultiwordSynonymsAtEndReplaceOnlyTheirSourceClauses() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var source = query("observe", "hubble", "space");
            var children = processor(analyzer, request).process(source).getChildren();

            assertEquals(2, children.size());
            assertTerm("observe", children.getFirst());
            assertRequiredAlternatives(children.getLast());
        }
    }

    public void testFollowedSynonymDoesNotConsumeUnrelatedFollowingClauses() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var source = query("hubble", "space", "mission");
            var children = processor(analyzer, request).process(source).getChildren();

            assertEquals(2, children.size());
            assertRequiredAlternatives(children.getFirst());
            assertTerm("mission", children.getLast());
        }
    }

    public void testSingleWordSynonymsDoNotReplaceTheGroup() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var children =
                    processor(analyzer, request).process(query("space", "mission")).getChildren();

            assertEquals(2, children.size());
            assertTerm("space", children.getFirst());
            assertTerm("mission", children.getLast());
        }
    }

    public void testReusingProcessorClearsPreviousMultiwordSpansBeforeSingleWordAnalysis()
            throws Exception {
        try (var analyzer =
                        analyzer(
                                new String[][] {
                                    {"hubble space", "hst"},
                                    {"universality", "universal"}
                                });
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var processor = processor(analyzer, request);
            assertRequiredAlternatives(
                    List.of("hst"),
                    processor.process(query("hubble", "space")).getChildren().getFirst());

            var children = processor.process(query("universality")).getChildren();

            assertEquals(1, children.size());
            assertTerm("universality", children.getFirst());
        }
    }

    public void testALaterSingleWordSynonymDoesNotWidenItsClause() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var clauses =
                    processor(analyzer, request)
                            .process(query("distant", "space", "mission"))
                            .getChildren();

            assertEquals(3, clauses.size());
            assertTerm("distant", clauses.get(0));
            assertTerm("space", clauses.get(1));
            assertTerm("mission", clauses.get(2));
        }
    }

    public void testSingleWordSynonymRemainsUnexpandedBeforeAMultiwordSynonymInTheSameBuffer()
            throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var clauses =
                    processor(analyzer, request)
                            .process(query("space", "hubble", "space", "mission"))
                            .getChildren();

            assertEquals(3, clauses.size());
            assertTerm("space", clauses.get(0));
            assertRequiredAlternatives(clauses.get(1));
            assertTerm("mission", clauses.get(2));
        }
    }

    public void testZeroSynonymsInOnePlainGroupDoNotConsumeTheNextExplicitClause()
            throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var source = query("distant", "orbital", "required", "hubble", "space");
            var clauses = source.getChildren();
            ((ModifierQueryNode) clauses.getFirst())
                    .getChild()
                    .setTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN_CONCATENATED, "distant orbital");
            var secondGroup = ((ModifierQueryNode) clauses.get(3)).getChild();
            secondGroup.setTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN, true);
            secondGroup.setTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN_CONCATENATED, "hubble space");

            var processed = processor(analyzer, request).process(source).getChildren();

            assertEquals(4, processed.size());
            assertTerm("distant", processed.get(0));
            assertTerm("orbital", processed.get(1));
            assertTerm("required", processed.get(2));
            assertRequiredAlternatives(processed.get(3));
        }
    }

    public void testParserOffsetsPreserveClausesAroundAMultiwordExpansion() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var children =
                    processor(analyzer, request)
                            .process(query(37, "observe", "hubble", "space", "mission"))
                            .getChildren();

            assertEquals(3, children.size());
            assertTerm("observe", children.getFirst());
            assertRequiredAlternatives(children.get(1));
            assertTerm("mission", children.getLast());
        }
    }

    public void testLongestOverlappingSynonymMatchConsumesOnlyItsSourceWords() throws Exception {
        try (var analyzer =
                        analyzer(
                                new String[][] {
                                    {"hubble space", "short-match"},
                                    {"hubble space telescope", "long-match"}
                                });
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var children =
                    processor(analyzer, request)
                            .process(query("hubble", "space", "telescope", "mission"))
                            .getChildren();

            assertEquals(2, children.size());
            assertAlternatives(
                    List.of("long-match"), ((ModifierQueryNode) children.getFirst()).getChild());
            assertTerm("mission", children.getLast());
        }
    }

    public void testSynonymKeepsTheSourceStartWhenItsTrailingWordIsFilteredOut() throws Exception {
        try (var analyzer = analyzer(new String[][] {{"galaxy the", "galaxies"}}, "the");
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var clauses =
                    processor(analyzer, request).process(query("galaxy", "the")).getChildren();

            assertEquals(1, clauses.size());
            assertAlternatives(
                    List.of("galaxies"), ((GroupQueryNode) clauses.getFirst()).getChild());
        }
    }

    public void testSynonymKeepsTheSourceEndWhenItsLeadingWordIsFilteredOut() throws Exception {
        try (var analyzer = analyzer(new String[][] {{"the galaxy", "galaxies"}}, "the");
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var clauses =
                    processor(analyzer, request).process(query("the", "galaxy")).getChildren();

            assertEquals(1, clauses.size());
            assertRequiredAlternatives(List.of("galaxies"), clauses.getFirst());
        }
    }

    public void testSynonymReplacesAClauseWithExactlyTheSameExtent() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var clauses =
                    processor(analyzer, request)
                            .process(query("hubble space", "mission"))
                            .getChildren();

            assertEquals(2, clauses.size());
            assertRequiredAlternatives(clauses.getFirst());
            assertTerm("mission", clauses.getLast());
        }
    }

    public void testPartialSynonymDoesNotRemoveTheOnlyPreGroupedClause() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            String clause = "prefix hubble space";
            // A plugin may deliver a single pre-grouped field node. The analyzer still
            // sees an alias for the two trailing words, not for the entire field node.
            var processed = processor(analyzer, request).process(query(clause)).getChildren();

            assertTerm(clause, processed.getFirst());
        }
    }

    public void testNumericOnlySynonymRetainsTheLongIdentifierInBothExpansionModes()
            throws Exception {
        try (var analyzer = numericIdentifiers();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var processor = processor(analyzer, request);
            var clauses = processor.process(query("1857", "20")).getChildren();

            assertEquals(1, clauses.size());
            assertRequiredAlternatives(List.of("2147483658", "2147483659"), clauses.getFirst());
            var explicit =
                    (GroupQueryNode)
                            processor.expand(new FieldQueryNode("title", "1857 20", 7, 14));
            assertAlternatives(List.of("2147483658"), explicit.getChild());
        }
    }

    private static Analyzer numericIdentifiers() {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                var tokenizer =
                        new Tokenizer(AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY) {
                            private final OffsetAttribute offset =
                                    addAttribute(OffsetAttribute.class);
                            private final TypeAttribute type = addAttribute(TypeAttribute.class);
                            private final PositionIncrementAttribute positions =
                                    addAttribute(PositionIncrementAttribute.class);
                            private final LegacyNumericTermAttributeImpl number =
                                    new LegacyNumericTermAttributeImpl();
                            private int index;

                            {
                                addAttributeImpl(number);
                            }

                            @Override
                            public void reset() throws IOException {
                                super.reset();
                                index = 0;
                            }

                            @Override
                            public boolean incrementToken() {
                                if (index == 5) {
                                    return false;
                                }
                                clearAttributes();
                                // An ordinary stacked ID before the synonym is not an expansion on
                                // its own.
                                if (index == 0) {
                                    number.init(1857L, 64, 8, 0);
                                    offset.setOffset(0, 4);
                                } else if (index == 1) {
                                    number.init(2147483660L, 64, 8, 0);
                                    offset.setOffset(0, 4);
                                    positions.setPositionIncrement(0);
                                } else if (index == 2) {
                                    number.init(2147483658L, 64, 8, 0);
                                    offset.setOffset(0, 7);
                                    type.setType(SynonymFilter.TYPE_SYNONYM);
                                    positions.setPositionIncrement(0);
                                } else if (index == 3) {
                                    number.init(2147483659L, 64, 8, 0);
                                    offset.setOffset(0, 7);
                                    positions.setPositionIncrement(0);
                                } else {
                                    number.init(20L, 64, 8, 0);
                                    offset.setOffset(5, 7);
                                }
                                index++;
                                return true;
                            }
                        };
                return new TokenStreamComponents(tokenizer);
            }
        };
    }

    public void testExpansionPreservesACompoundSynonymAsOneAlternative() throws Exception {
        try (var analyzer = analyzer(new String[][] {{"hubble space", "deep space telescope"}});
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var children =
                    processor(analyzer, request).process(query("hubble", "space")).getChildren();

            assertEquals(1, children.size());
            var required = (ModifierQueryNode) children.getFirst();
            assertEquals(ModifierQueryNode.Modifier.MOD_REQ, required.getModifier());
            assertAlternatives(List.of("deep space telescope"), required.getChild());
        }
    }

    public void testAdjacentMultiwordSynonymsProduceIndependentRequiredAlternatives()
            throws Exception {
        try (var analyzer =
                        analyzer(
                                new String[][] {
                                    {"hubble space", "hst"},
                                    {"telescope mission", "orbit"}
                                });
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var children =
                    processor(analyzer, request)
                            .process(query("hubble", "space", "telescope", "mission"))
                            .getChildren();

            assertEquals(2, children.size());
            assertRequiredAlternatives(List.of("hst"), children.getFirst());
            assertRequiredAlternatives(List.of("orbit"), children.getLast());
        }
    }

    public void testProhibitedMultiwordSynonymKeepsItsModifierAndFollowingClause()
            throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var clauses = new ArrayList<>(query("hubble", "space", "mission").getChildren());
            var originalPhrase = (ModifierQueryNode) clauses.getFirst();
            clauses.set(
                    0,
                    new ModifierQueryNode(
                            originalPhrase.getChild(), ModifierQueryNode.Modifier.MOD_NOT));
            var source = new AqpDefopQueryNode(clauses, StandardQueryConfigHandler.Operator.AND);
            var children = processor(analyzer, request).process(source).getChildren();

            assertEquals(2, children.size());
            var prohibited = (ModifierQueryNode) children.getFirst();
            assertEquals(ModifierQueryNode.Modifier.MOD_NOT, prohibited.getModifier());
            assertAlternatives(List.of("hst", "telescope"), prohibited.getChild());
            assertTerm("mission", children.getLast());
        }
    }

    public void testNoRequestLeavesMultiwordClausesUnexpanded() throws Exception {
        try (var analyzer = analyzer()) {
            var children =
                    processor(analyzer, null).process(query("hubble", "space")).getChildren();

            assertEquals(2, children.size());
            assertTerm("hubble", children.getFirst());
            assertTerm("space", children.getLast());
        }
    }

    public void testExtensionCanUseAnalyzedSynonymsWithoutIncludingLiteralTerms() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var processor = processor(analyzer, request);
            processor.process(query("hubble", "space"));
            var selected = new FieldQueryNode("title", "hubble space", 7, 19);
            var grouped = (GroupQueryNode) processor.expand(selected);
            assertAlternatives(List.of("hst", "telescope"), grouped.getChild());
            assertEquals("hubble space", selected.getTextAsString());
        }
    }

    public void testExtensionCanUseAnAnalyzedSingleWordSynonymOnRequest() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var processor = processor(analyzer, request);
            processor.process(query("space", "mission"));
            var grouped =
                    (GroupQueryNode) processor.expand(new FieldQueryNode("title", "space", 7, 12));
            assertAlternatives(List.of("cosmos"), grouped.getChild());
        }
    }

    public void testExtensionPreservesSelfTokenAndDeduplicatesAnalyzedOutputs() throws Exception {
        try (var analyzer =
                        analyzer(
                                new String[][] {
                                    {"hubble space", "hubble space"},
                                    {"hubble space", "hst"},
                                    {"hubble space", "hst"}
                                });
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var processor = processor(analyzer, request);
            processor.process(query("hubble", "space"));
            var grouped =
                    (GroupQueryNode)
                            processor.expand(new FieldQueryNode("title", "hubble space", 7, 19));

            assertAlternatives(List.of("hst", "hubble space"), grouped.getChild());
        }
    }

    public void testExtensionRejectsAnExpansionWithoutAnAnalyzedSynonym() throws Exception {
        try (var analyzer = analyzer();
                var request = new LocalSolrQueryRequest(null, new ModifiableSolrParams())) {
            var processor = processor(analyzer, request);
            processor.process(query("distant", "orbit"));
            var source = new FieldQueryNode("title", "distant orbit", 7, 20);
            expectThrows(QueryNodeException.class, () -> processor.expand(source));
        }
    }

    private static ExpansionProcessor processor(Analyzer analyzer, LocalSolrQueryRequest request) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST).setRequest(request);
        var processor = new ExpansionProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private static AqpDefopQueryNode query(String... words) {
        return query(7, words);
    }

    private static AqpDefopQueryNode query(int initialOffset, String... words) {
        var clauses = new ArrayList<QueryNode>();
        int offset = initialOffset;
        for (String word : words) {
            var term = new FieldQueryNode("title", word, offset, offset + word.length());
            if (clauses.isEmpty()) {
                term.setTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN, true);
                term.setTag(
                        AqpDEFOPMarkPlainNodes.PLAIN_TOKEN_CONCATENATED, String.join(" ", words));
            }
            clauses.add(term);
            offset += word.length() + 1;
        }
        return new AqpDefopQueryNode(clauses, StandardQueryConfigHandler.Operator.AND);
    }

    private static void assertTerm(String expected, QueryNode clause) {
        var modifier = (ModifierQueryNode) clause;
        assertEquals(ModifierQueryNode.Modifier.MOD_REQ, modifier.getModifier());
        var term = (FieldQueryNode) modifier.getChild();
        assertEquals("title", term.getFieldAsString());
        assertEquals(expected, term.getTextAsString());
    }

    private static void assertRequiredAlternatives(QueryNode node) {
        assertRequiredAlternatives(List.of("hst", "telescope"), node);
    }

    private static void assertRequiredAlternatives(List<String> expected, QueryNode node) {
        var modifier = (ModifierQueryNode) node;
        assertEquals(ModifierQueryNode.Modifier.MOD_REQ, modifier.getModifier());
        assertAlternatives(expected, modifier.getChild());
    }

    private static void assertAlternatives(List<String> expected, QueryNode node) {
        var alternatives = ((AqpOrQueryNode) node).getChildren();
        assertEquals(
                expected,
                alternatives.stream()
                        .map(
                                alternative -> {
                                    var term = (AqpNonAnalyzedQueryNode) alternative;
                                    assertEquals("title", term.getFieldAsString());
                                    return term.getTextAsString();
                                })
                        .sorted()
                        .toList());
    }

    private static final class ExpansionProcessor extends AqpMultiWordProcessor {
        QueryNode expand(FieldQueryNode node) throws QueryNodeException {
            return expandMultiToken(node);
        }
    }

    @SuppressWarnings(
            "deprecation") // The legacy processor consumes the original synonym stream layout.
    private static Analyzer analyzer() throws Exception {
        return analyzer(
                new String[][] {
                    {"hubble space", "hst"},
                    {"hubble space", "telescope"},
                    {"space", "cosmos"}
                });
    }

    @SuppressWarnings(
            "deprecation") // The legacy processor consumes the original synonym stream layout.
    private static Analyzer analyzer(String[][] mappings, String... ignored) throws Exception {
        var builder = new SynonymMap.Builder(true);
        for (String[] mapping : mappings) {
            var input = SynonymMap.Builder.join(mapping[0].split(" "), new CharsRefBuilder());
            builder.add(input, new CharsRef(mapping[1]), true);
        }
        var map = builder.build();
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                var tokenizer = new WhitespaceTokenizer();
                var synonyms = new SynonymFilter(tokenizer, map, false);
                return new TokenStreamComponents(
                        tokenizer,
                        ignored.length == 0
                                ? synonyms
                                : new StopFilter(
                                        synonyms, new CharArraySet(List.of(ignored), false)));
            }
        };
    }
}
