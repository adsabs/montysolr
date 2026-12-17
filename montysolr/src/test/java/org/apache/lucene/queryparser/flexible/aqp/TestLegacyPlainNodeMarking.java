package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardLuceneParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpDEFOPMarkPlainNodes;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.store.Directory;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class TestLegacyPlainNodeMarking extends LuceneTestCase {
    public void testMarkOnlyKeepsTheOriginalTwoTermsInOneGroup() throws Exception {
        var parsed = new ADSSyntaxParser().parse("alpha beta", "");
        var result = new AqpDEFOPMarkPlainNodes().process(parsed);
        var first = terminal(result.getChildren().get(0));
        var second = terminal(result.getChildren().get(1));

        assertEquals("alpha", first.getTokenInput());
        assertEquals("beta", second.getTokenInput());
        assertTrue(first.containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
        assertEquals(
                first.getTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN),
                second.getTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
    }

    public void testAStandaloneTermDoesNotGetAMultiTermTag() throws Exception {
        var result = new AqpDEFOPMarkPlainNodes().process(new ADSSyntaxParser().parse("alpha", ""));
        var word = terminal(result);

        assertEquals("alpha", word.getTokenInput());
        assertFalse(word.containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
    }

    public void testAllowedFieldPreservesRawWhitespaceAndMatchesTheAuthoredPhrase()
            throws Exception {
        String source = "title:alpha\t  beta";
        var parsed = new ADSSyntaxParser().parse(source, "");
        int start = terminal(parsed.getChildren().getFirst()).getInputTokenStart();
        int end = terminal(parsed.getChildren().getLast()).getInputTokenEnd();
        var children = joining().process(parsed).getChildren();

        assertEquals(1, children.size());
        var word = terminal(children.getFirst());
        assertEquals("alpha\t  beta", word.getTokenInput());
        assertEquals("alpha beta", word.getTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN_CONCATENATED));
        assertEquals(start, word.getInputTokenStart());
        assertEquals(end, word.getInputTokenEnd());

        try (Directory directory = newDirectory();
                var analyzer = new WhitespaceAnalyzer()) {
            try (IndexWriter writer = new IndexWriter(directory, newIndexWriterConfig(analyzer))) {
                addTextDocument(writer, "adjacent", "alpha beta");
                addTextDocument(writer, "separated", "alpha nearby beta");
            }

            var queryParser = AqpStandardLuceneParser.init("ADS");
            queryParser.setAnalyzer(analyzer);
            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = newSearcher(reader);
                var hits =
                        searcher.search(
                                queryParser.parse(
                                        "title:\"" + word.getTokenInput() + "\"", "title"),
                                10);

                assertEquals(1, hits.totalHits.value);
                assertEquals("adjacent", reader.document(hits.scoreDocs[0].doc).get("id"));
            }
        }
    }

    public void testFieldAndModifierTransitionsKeepPlainRunsSeparate() throws Exception {
        var root =
                joining()
                        .process(
                                new ADSSyntaxParser()
                                        .parse(
                                                "title:alpha beta -abstract:gamma delta epsilon",
                                                ""));
        var children = root.getChildren();

        assertEquals(3, children.size());
        assertEquals("alpha beta", terminal(children.get(0)).getTokenInput());
        assertTrue(terminal(children.get(0)).containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
        assertEquals("gamma", terminal(children.get(1)).getTokenInput());
        assertFalse(terminal(children.get(1)).containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
        assertEquals("delta epsilon", terminal(children.get(2)).getTokenInput());
        assertTrue(terminal(children.get(2)).containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
    }

    public void testCoalescingPreservesAuthoredWhitespaceAndFullSourceOffsets() throws Exception {
        var parsed = new ADSSyntaxParser().parse("alpha  beta", "");
        int start = terminal(parsed.getChildren().getFirst()).getInputTokenStart();
        int end = terminal(parsed.getChildren().getLast()).getInputTokenEnd();
        var merged = joining().process(parsed).getChildren();

        assertEquals(1, merged.size());
        var word = terminal(merged.getFirst());
        assertEquals("alpha  beta", word.getTokenInput());
        assertEquals("alpha beta", word.getTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN_CONCATENATED));
        assertEquals(start, word.getInputTokenStart());
        assertEquals(end, word.getInputTokenEnd());
    }

    public void testCoalescingKeepsTheWildcardNodeForATruncatedGroup() throws Exception {
        var root = joining().process(new ADSSyntaxParser().parse("alpha beta*", ""));
        var word = terminal(root.getChildren().getFirst());

        assertEquals("alpha beta*", word.getTokenInput());
        assertEquals(0, word.getTokenStart());
        assertEquals("QTRUNCATED", ((AqpANTLRNode) word.getParent()).getTokenLabel());
    }

    public void testAllowedFieldAndModifierCanBeginAGroupButAnotherFieldBreaksIt()
            throws Exception {
        var root =
                joining()
                        .process(
                                new ADSSyntaxParser()
                                        .parse(
                                                "+title:alpha beta abstract:gamma delta epsilon",
                                                ""));

        assertEquals(
                List.of("alpha beta", "gamma", "delta epsilon"),
                root.getChildren().stream()
                        .map(TestLegacyPlainNodeMarking::terminal)
                        .map(AqpANTLRNode::getTokenInput)
                        .toList());
        assertFalse(
                terminal(root.getChildren().get(1))
                        .containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
    }

    public void testStackedExtensionModifiersKeepTheFollowingClauseSeparate() throws Exception {
        var root = new ADSSyntaxParser().parse("+title:alpha beta", "");
        var first = (AqpANTLRNode) root.getChildren().getFirst();
        var children = new ArrayList<>(first.getChildren());
        // An extension attaches a second prefix without changing the field or text.
        var exact = (AqpANTLRNode) children.getFirst().cloneTree();
        exact.setTokenLabel("=");
        exact.setTokenInput("=");
        children.add(1, exact);
        first.set(children);

        var clauses = joining().process(root).getChildren();
        assertEquals(
                List.of("alpha", "beta"),
                clauses.stream()
                        .map(TestLegacyPlainNodeMarking::terminal)
                        .map(AqpANTLRNode::getTokenInput)
                        .toList());
        assertFalse(terminal(clauses.getFirst()).containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
    }

    public void testACommaJoinsPlainNodesWithoutDiscardingPunctuation() throws Exception {
        var root = joining().process(new ADSSyntaxParser().parse("alpha, beta", ""));
        assertEquals(1, root.getChildren().size());
        assertEquals("alpha, beta", terminal(root.getChildren().getFirst()).getTokenInput());
    }

    public void testSemicolonBreaksCommaJoinableRunsAndRemainsInTheTree() throws Exception {
        var root = joining().process(new ADSSyntaxParser().parse("alpha, beta; gamma, delta;", ""));

        assertEquals(
                List.of("alpha, beta", ";", "gamma, delta", ";"),
                root.getChildren().stream()
                        .map(TestLegacyPlainNodeMarking::terminal)
                        .map(AqpANTLRNode::getTokenInput)
                        .toList());
    }

    public void testForeignGroupWrapperSeparatesRunsWithoutLosingItsTerm() throws Exception {
        var root = (AqpANTLRNode) new ADSSyntaxParser().parse("alpha beta gamma delta", "");
        var children = new ArrayList<>(root.getChildren());
        QueryNode wrappedTerm = children.get(2);
        var extensionWrapper = new GroupQueryNode(wrappedTerm);
        children.set(2, extensionWrapper);
        root.set(children);

        var rewritten = joining().process(root).getChildren();

        assertEquals(3, rewritten.size());
        assertEquals("alpha beta", terminal(rewritten.get(0)).getTokenInput());
        assertSame(extensionWrapper, rewritten.get(1));
        assertEquals("gamma", terminal(rewritten.get(1)).getTokenInput());
        assertEquals("delta", terminal(rewritten.get(2)).getTokenInput());
    }

    public void testMarkOnlyPreservesTheTreeAcrossAQuotedGap() throws Exception {
        var parsed =
                new ADSSyntaxParser().parse("alpha beta \"theta phrase\" delta epsilon zeta", "");
        var originalTerminals = terminalsInOrder(parsed);
        var originalChildren = parsed.getChildren().stream().toList();

        var marked = new AqpDEFOPMarkPlainNodes().process(parsed);
        var children = marked.getChildren();

        assertEquals(originalTerminals, terminalsInOrder(marked));
        assertEquals(originalChildren.size(), children.size());
        assertSame(originalChildren.get(2), children.get(2));
        assertTrue(terminal(children.get(0)).containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
        assertEquals(
                terminal(children.get(0)).getTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN),
                terminal(children.get(1)).getTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
        var last = terminal(children.getLast());
        var penultimate = terminal(children.get(children.size() - 2));
        assertTrue(last.containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
        assertEquals(
                last.getTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN),
                penultimate.getTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
    }

    public void testConsecutiveQuotedClausesDoNotCreateAnEmptyPlainGroup() throws Exception {
        var parsed = new ADSSyntaxParser().parse("\"cold sky\" \"warm ground\" alpha beta", "");
        var children = joining().process(parsed).getChildren();

        assertEquals(
                List.of("\"cold sky\"", "\"warm ground\"", "alpha beta"),
                children.stream()
                        .map(TestLegacyPlainNodeMarking::terminal)
                        .map(AqpANTLRNode::getTokenInput)
                        .toList());
    }

    public void testLeadingCommaUsesTheFollowingNormalTokenAsTheJoinedOperand() throws Exception {
        var root = joining().process(new ADSSyntaxParser().parse(", alpha beta", ""));
        var word = terminal(root.getChildren().getFirst());

        assertEquals(", alpha beta", word.getTokenInput());
        assertEquals("QNORMAL", ((AqpANTLRNode) word.getParent()).getTokenLabel());
    }

    public void testConsecutiveCommaOperandsRemainWhenNoOrdinaryTokenIsAvailable()
            throws Exception {
        var root = joining().process(new ADSSyntaxParser().parse(", ,", ""));
        var children = root.getChildren();

        assertEquals(1, children.size());
        assertEquals(", ,", terminal(children.getFirst()).getTokenInput());
    }

    public void testAnExplicitRequiredTermCanStartAPlainGroup() throws Exception {
        var root = joining().process(new ADSSyntaxParser().parse("+alpha beta", ""));

        assertEquals(1, root.getChildren().size());
        var modifier = root.getChildren().getFirst();
        assertEquals("PLUS", ((AqpANTLRNode) modifier.getChildren().getFirst()).getTokenName());
        assertEquals("alpha beta", terminal(modifier).getTokenInput());
    }

    public void testExactModifierIsNotAllowedToStartAPlainGroup() throws Exception {
        var parsed = new ADSSyntaxParser().parse("=alpha beta gamma", "");
        var clauses = joining().process(parsed).getChildren();

        assertEquals(2, clauses.size());
        assertEquals(
                "EQUAL",
                ((AqpANTLRNode) clauses.getFirst().getChildren().getFirst()).getTokenName());
        assertEquals("alpha", terminal(clauses.getFirst()).getTokenInput());
        assertEquals("beta gamma", terminal(clauses.getLast()).getTokenInput());
    }

    public void testPlainRunsJoinInsideARequiredGroupWithLexerBackedModifierText()
            throws Exception {
        var parsed = (AqpANTLRNode) new ADSSyntaxParser().parse("+(alpha beta)", "");
        // Supply the authored spelling for the prefix token that ADS rewrites as synthetic.
        parsed.findChild("+").setTokenInput("+");

        assertEquals(List.of("+", "alpha beta"), terminalsInOrder(joining().process(parsed)));
    }

    public void testPlainRunsJoinInsideABoostedGroupWithoutAPrefixModifier() throws Exception {
        var parsed = new ADSSyntaxParser().parse("(alpha beta)^2", "");

        assertEquals(List.of("^2", "alpha beta"), terminalsInOrder(joining().process(parsed)));
    }

    public void testMarkOnlyDoesNotTagASingletonNextToAQuotedClause() throws Exception {
        var parsed = new ADSSyntaxParser().parse("alpha \"optical source\"", "");
        var children = new AqpDEFOPMarkPlainNodes().process(parsed).getChildren();

        assertEquals("alpha", terminal(children.getFirst()).getTokenInput());
        assertFalse(terminal(children.getFirst()).containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
    }

    public void testExactGroupDoesNotCoalesceItsOperands() throws Exception {
        var parsed = new ADSSyntaxParser().parse("=(alpha beta)", "");
        var expected = terminalsInOrder(parsed);
        var actual = terminalsInOrder(joining().process(parsed));

        assertEquals(expected, actual);
        assertTrue(actual.containsAll(List.of("alpha", "beta")));
    }

    public void testQuotedClauseIsPreservedAndSeparatesAdjacentGroups() throws Exception {
        var parsed = new ADSSyntaxParser().parse("alpha beta \"theta phrase\" delta epsilon", "");
        var quoted = parsed.getChildren().get(2);
        var children = joining().process(parsed).getChildren();

        assertEquals(3, children.size());
        assertEquals("alpha beta", terminal(children.getFirst()).getTokenInput());
        assertSame(quoted, children.get(1));
        assertFalse(terminal(quoted).containsTag(AqpDEFOPMarkPlainNodes.PLAIN_TOKEN));
        assertEquals("delta epsilon", terminal(children.getLast()).getTokenInput());
    }

    private static List<String> terminalsInOrder(QueryNode node) {
        if (node.isLeaf()) {
            String text = ((AqpANTLRNode) node).getTokenInput();
            return text == null ? List.of() : List.of(text);
        }
        return node.getChildren().stream()
                .flatMap(child -> terminalsInOrder(child).stream())
                .toList();
    }

    private static void addTextDocument(IndexWriter writer, String id, String title)
            throws IOException {
        Document document = new Document();
        document.add(new StringField("id", id, Field.Store.YES));
        document.add(new TextField("title", title, Field.Store.NO));
        writer.addDocument(document);
    }

    private static AqpDEFOPMarkPlainNodes joining() {
        return new AqpDEFOPMarkPlainNodes(true, Arrays.asList("+", "-"), List.of("title"));
    }

    private static AqpANTLRNode terminal(QueryNode node) {
        return (AqpANTLRNode) AqpQProcessor.getTerminalNode(node);
    }
}
