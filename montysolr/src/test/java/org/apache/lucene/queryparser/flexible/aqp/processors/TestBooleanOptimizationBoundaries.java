package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAndQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode.Modifier;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.TermRangeQueryNode;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.List;

public class TestBooleanOptimizationBoundaries extends LuceneTestCase {
    public void testEmptyConjunctionIsRejectedBeforeItCanBeBuilt() {
        var error = expectThrows(IllegalArgumentException.class, () -> and());
        assertTrue(error.getMessage(), error.getMessage().contains("at least one clause"));
    }

    public void testBareProhibitionMatchesEverythingExceptItsOperand() throws Exception {
        Query query = optimize(new ModifierQueryNode(term("dust"), Modifier.MOD_NOT));
        assertMatches(true, query, "rings");
        assertMatches(false, query, "rings dust");
    }

    public void testExplicitModifierOverrideMakesPreviouslyProhibitedOperandRequired()
            throws Exception {
        var root = and(term("rings"), new ModifierQueryNode(term("dust"), Modifier.MOD_NOT));
        root.setOverrideModifiers(true);
        var operands = root.getChildren();
        root.applyModifier(operands, Modifier.MOD_REQ);
        root.set(operands);

        Query query = optimize(root);
        assertMatches(true, query, "rings dust");
        assertMatches(false, query, "rings");
        assertMatches(false, query, "dust");
    }

    public void testRequiredOnlyBooleanRootBecomesTheTermQuery() throws Exception {
        var required = new ModifierQueryNode(term("dust"), Modifier.MOD_REQ);
        Query query = optimize(new BooleanQueryNode(List.of(required)));
        assertEquals(new TermQuery(new Term("title", "dust")), query);
        assertMatches(true, query, "dust rings");
        assertMatches(false, query, "rings");
    }

    public void testNestedAndGroupsFoldIntoOneConjunctionWithoutDroppingOperands()
            throws Exception {
        var root = and(and(term("dust"), term("rings")), and(term("outer"), term("planet")));
        var query = (BooleanQuery) optimize(root);
        assertEquals(4, query.clauses().size());
        assertTrue(query.clauses().stream().allMatch(clause -> clause.isRequired()));
        assertMatches(true, query, "dust rings outer planet");
        assertMatches(false, query, "dust rings planet");
        assertMatches(false, query, "dust outer planet");
    }

    public void testRepeatedOptionalTermDoesNotGetAnExtraVoteAfterOptimization() throws Exception {
        Query unique = optimize(new AqpOrQueryNode(List.of(term("rings"), term("dust"))));
        Query repeated =
                optimize(new AqpOrQueryNode(List.of(term("rings"), term("rings"), term("dust"))));

        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", "rings", analyzer);
            float score = index.search(unique);
            assertTrue(score > 0f);
            assertEquals(score, index.search(repeated), 0f);
        }
        assertMatches(true, repeated, "dust");
        assertMatches(false, repeated, "planet");
    }

    public void testRequiredDisjunctionIsNotFlattenedIntoTheOuterConjunction() throws Exception {
        var alternatives = new AqpOrQueryNode(List.of(term("dust"), term("rings")));
        var root = and(alternatives, and(term("outer"), term("planet")));
        Query query = optimize(root);
        assertMatches(true, query, "dust outer planet");
        assertMatches(true, query, "rings outer planet");
        assertMatches(false, query, "outer planet");
        assertMatches(false, query, "dust rings outer");
    }

    public void testSingleProhibitedBooleanOperandStillMatchesDocumentsWithoutTheTerm()
            throws Exception {
        var prohibited = new ModifierQueryNode(term("dust"), Modifier.MOD_NOT);
        Query query = optimize(new BooleanQueryNode(List.of(prohibited)));
        assertMatches(true, query, "rings");
        assertMatches(false, query, "rings dust");
    }

    public void testRangeOperandSurvivesFlatteningAlongsideNestedAlternatives() throws Exception {
        var root =
                new AqpOrQueryNode(
                        List.of(
                                new TermRangeQueryNode(
                                        term("mercury"), term("neptune"), true, true),
                                new AqpOrQueryNode(List.of(term("rings"), term("dust")))));
        var query = (BooleanQuery) optimize(root);
        assertEquals(3, query.clauses().size());
        assertMatches(true, query, "moon");
        assertMatches(true, query, "dust");
        assertMatches(false, query, "jupiter");
    }

    public void testExplicitlyDisabledSynonymsPermitFlattening() throws Exception {
        var root =
                new AqpOrQueryNode(
                        List.of(
                                new TermRangeQueryNode(
                                        term("mercury"), term("neptune"), true, true),
                                new AqpOrQueryNode(List.of(term("rings"), term("dust")))));
        root.setTag(AqpQueryTreeBuilder.SYNONYMS, false);

        var query = (BooleanQuery) optimize(root);
        assertEquals(3, query.clauses().size());
        assertMatches(true, query, "moon");
        assertMatches(true, query, "dust");
        assertMatches(false, query, "jupiter");
    }

    public void testPlainAlternativeDoesNotUnblendNestedSynonymScores() throws Exception {
        var aliases = new AqpOrQueryNode(List.of(term("red"), term("scarlet")));
        aliases.setTag(AqpQueryTreeBuilder.SYNONYMS, true);
        var query = optimize(new AqpOrQueryNode(List.of(term("planet"), aliases)));

        try (var directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer();
                var writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
            for (String title : List.of("red", "red", "scarlet", "planet", "dust")) {
                var document = new Document();
                document.add(new TextField("title", title, Field.Store.YES));
                writer.addDocument(document);
            }

            try (var reader = DirectoryReader.open(writer)) {
                var searcher = new IndexSearcher(reader);
                var results = searcher.search(query, 5);
                float red = 0f, scarlet = 0f;
                var titles = new ArrayList<String>();
                for (var hit : results.scoreDocs) {
                    String title = searcher.storedFields().document(hit.doc).get("title");
                    titles.add(title);
                    if ("red".equals(title)) {
                        red = hit.score;
                    } else if ("scarlet".equals(title)) {
                        scarlet = hit.score;
                    }
                }
                assertEquals(
                        List.of("planet", "red", "red", "scarlet"),
                        titles.stream().sorted().toList());
                assertTrue(red > 0f);
                assertEquals(red, scarlet, 0f);
            }
        }
    }

    public void testEmptyRequiredAlternativeDoesNotBecomeAnOptionalRangeMatch() throws Exception {
        var range = new TermRangeQueryNode(term("mercury"), term("neptune"), true, true);
        assertMatches(true, optimize(range), "moon");

        var empty = new ModifierQueryNode(new AqpOrQueryNode(List.of()), Modifier.MOD_REQ);
        var root = new AqpOrQueryNode(List.of(range, empty));
        assertMatches(false, optimize(root), "moon");
    }

    public void testTaggedRangeAlternativesRemainSeparateScoringBranches() throws Exception {
        var root =
                new AqpOrQueryNode(
                        List.of(
                                new TermRangeQueryNode(
                                        term("mercury"), term("neptune"), true, true),
                                new AqpOrQueryNode(List.of(term("rings"), term("dust")))));
        root.setTag(AqpQueryTreeBuilder.SYNONYMS, true);
        var query = (DisjunctionMaxQuery) optimize(root);
        assertEquals(2, query.getDisjuncts().size());
        assertMatches(true, query, "moon");
        assertMatches(true, query, "dust");
        assertMatches(false, query, "jupiter");
    }

    public void testConsecutiveModifiersUseTheOneClosestToTheTerm() throws Exception {
        var root = new AqpOrQueryNode(List.of(term("rings"), conflictingModifiers()));
        Query query =
                new AqpAdsabsQueryTreeBuilder()
                        .build(new AqpGroupQueryOptimizerProcessor().process(root));

        assertMatches(true, query, "rings");
        assertMatches(false, query, "rings dust");
        assertMatches(false, query, "dust");
    }

    public void testSingleGroupDoesNotReplaceTheInnerModifierWithItsOuterConflict()
            throws Exception {
        var root =
                new AqpOrQueryNode(
                        List.of(term("rings"), new GroupQueryNode(conflictingModifiers())));
        Query query =
                new AqpAdsabsQueryTreeBuilder()
                        .build(new AqpGroupQueryOptimizerProcessor().process(root));

        assertMatches(true, query, "rings");
        assertMatches(false, query, "rings dust");
    }

    private static ModifierQueryNode conflictingModifiers() {
        return new ModifierQueryNode(
                new ModifierQueryNode(term("dust"), Modifier.MOD_NOT), Modifier.MOD_REQ);
    }

    private static AqpAndQueryNode and(QueryNode... children) {
        return new AqpAndQueryNode(new ArrayList<>(List.of(children)));
    }

    private static FieldQueryNode term(String token) {
        return new FieldQueryNode("title", token, 0, token.length());
    }

    private static Query optimize(QueryNode node) throws Exception {
        return new AqpAdsabsQueryTreeBuilder().build(new AqpOptimizationProcessor().process(node));
    }

    private static void assertMatches(boolean expected, Query query, String tokens) {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", tokens, analyzer);
            assertEquals(tokens, expected, index.search(query) > 0f);
        }
    }
}
