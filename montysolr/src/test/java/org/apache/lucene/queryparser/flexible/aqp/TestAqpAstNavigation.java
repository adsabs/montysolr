package org.apache.lucene.queryparser.flexible.aqp;

import org.antlr.runtime.CommonToken;
import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.RecognitionException;
import org.antlr.runtime.Token;
import org.antlr.runtime.tree.CommonTree;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFuzzyModifierNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpTreeRewriteProcessor;
import org.apache.lucene.queryparser.flexible.aqp.util.AqpCommonTree;
import org.apache.lucene.queryparser.flexible.aqp.util.AqpCommonTreeAdaptor;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl;
import org.apache.lucene.queryparser.flexible.standard.parser.ParseException;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.noggit.JSONParser;
import org.noggit.ObjectBuilder;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestAqpAstNavigation extends LuceneTestCase {
    public void testFindChildSearchesDescendantsAndReturnsNullWhenAbsent() throws Exception {
        var root = parse("title:probe");
        var normal = root.findChild("QNORMAL");
        assertNotNull(normal);
        assertEquals("probe", terminal(normal).getTokenInput());
        assertNull(root.findChild("QTRUNCATED"));
        assertNull(root.getChild("QNORMAL"));
        assertTrue(root.hasTokenName("QNORMAL", 0) > 1);
        assertEquals(0, root.hasTokenName("QTRUNCATED", 0));
        assertEquals(4, root.hasTokenName("QTRUNCATED", 4));
    }

    public void testFindChildRejectsSiblingMatchesButStopsAtAMatchingAncestor() throws Exception {
        var root = parse("alpha beta");
        expectThrows(RuntimeException.class, () -> root.findChild("QNORMAL"));
        assertSame(root, root.findChild(root.getTokenLabel()));
        assertEquals("alpha", terminal(root.getChildren().getFirst()).getTokenInput());
        assertEquals("beta", terminal(root.getChildren().getLast()).getTokenInput());
    }

    public void testNumericAstTermDistinguishesStructuralAndInvalidInput() throws Exception {
        var root = parse("1.25");
        assertNull(root.getTokenInputFloat());
        assertEquals(1.25f, terminal(root).getTokenInputFloat(), 0f);
        expectThrows(
                NumberFormatException.class, () -> terminal(parse("probe")).getTokenInputFloat());
    }

    public void testUpdatedInputOffsetsRemainAvailableToOtherAstConsumers() throws Exception {
        var node = terminal(parse("probe"));
        node.setTokenStart(13);
        assertEquals(13, node.getTokenStart());
        assertEquals(13, node.getInputTokenStart());

        node.setInputTokenStart(4);
        node.setInputTokenEnd(18);
        assertEquals(4, node.getTokenStart());
        assertEquals(4, ((CommonToken) node.getTree().getToken()).getStartIndex());
        assertEquals(18, node.getInputTokenEnd());
    }

    public void testDiagnosticXmlRetainsLiteralAttributeContentAndNestedAst() throws Exception {
        var root = parse("probe");
        var node = terminal(root);
        String text = "alpha & beta <\"x\"> 'y'";
        node.setTokenInput(text);
        node.setTokenStart(7);
        var standalone = parseXml(node.toStringNodeOnly());
        assertEquals(text, standalone.getAttribute("value"));
        assertEquals("7", standalone.getAttribute("start"));
        assertEquals(Integer.toString(node.getTokenEnd()), standalone.getAttribute("end"));

        var document = parseXml(root.toString());
        assertEquals(root.getTokenLabel(), document.getAttribute("label"));
        var descendants = document.getElementsByTagName(standalone.getTagName());
        assertEquals(1, descendants.getLength());
        assertEquals(text, ((Element) descendants.item(0)).getAttribute("value"));
    }

    public void testTokenInputUsesInclusiveOffsetsButTreatsPastTheStreamAsEof() throws Exception {
        var tree = terminal(parse("probe")).getTree();
        tree.setStartIndex(1);
        tree.setStopIndex(3);
        assertEquals("rob", tree.getTokenInput());
        tree.setStopIndex(5);
        assertEquals("<EOF>", tree.getTokenInput());
        tree.setStopIndex(4);
        tree.setStartIndex(5);
        assertEquals("<EOF>", tree.getTokenInput());
    }

    public void testXmlDiagnosticsLineUpNestedOpeningAndClosingTags() throws Exception {
        var grouped = parse("(title:probe)");
        var clause = grouped.findChild("CLAUSE");
        var nodeOnly = parseXml(clause.toStringNodeOnly());
        assertEquals("astCLAUSE", nodeOnly.getTagName());
        assertEquals("CLAUSE", nodeOnly.getAttribute("type"));
        assertFalse(nodeOnly.hasAttribute("value"));

        var lines = grouped.toString().lines().toList();
        String opening =
                lines.stream()
                        .filter(line -> line.stripLeading().startsWith("<astCLAUSE "))
                        .findFirst()
                        .orElseThrow();
        String closing =
                lines.stream()
                        .filter(line -> line.stripLeading().equals("</astCLAUSE>"))
                        .findFirst()
                        .orElseThrow();
        assertTrue("nested clause is indented", opening.indexOf('<') > 0);
        assertEquals(opening.indexOf('<'), closing.indexOf('<'));
    }

    public void testDefaultOperatorPromotesAnExplicitBooleanOrParenthesizedClause()
            throws Exception {
        var rewrite = new AqpTreeRewriteProcessor();

        var booleanQuery = (AqpANTLRNode) rewrite.process(parse("title:mars AND title:probe"));
        assertEquals("AND", booleanQuery.getTokenLabel());
        assertEquals("mars", terminal(booleanQuery.getChildren().getFirst()).getTokenInput());
        assertEquals("probe", terminal(booleanQuery.getChildren().getLast()).getTokenInput());

        var clause = (AqpANTLRNode) rewrite.process(parse("(title:probe)"));
        assertEquals("CLAUSE", clause.getTokenName());
        assertEquals("probe", terminal(clause).getTokenInput());
    }

    public void testDefaultOperatorPreservesSiblingsAndDoesNotDiscardARequiredModifier()
            throws Exception {
        var rewrite = new AqpTreeRewriteProcessor();

        var siblings = (AqpANTLRNode) rewrite.process(parse("title:mars title:probe"));
        assertEquals("DEFOP", siblings.getTokenLabel());
        assertEquals("mars", terminal(siblings.getChildren().getFirst()).getTokenInput());
        assertEquals("probe", terminal(siblings.getChildren().getLast()).getTokenInput());

        var required = (AqpANTLRNode) rewrite.process(parse("+title:probe"));
        assertEquals("DEFOP", required.getTokenLabel());
        assertNotNull(required.findChild("+"));
        assertEquals("probe", terminal(required.findChild("QNORMAL")).getTokenInput());
    }

    public void testFuzzyPreviewOmitsAnOperandAnExtensionHasNotSelected() {
        var candidate = new FieldQueryNode("title", "orbit", 0, 5);
        var preview =
                new AqpFuzzyModifierNode(candidate, 1f) {
                    @Override
                    public QueryNode getChild() {
                        return null;
                    }
                };
        assertEquals("", preview.toQueryString(new EscapeQuerySyntaxImpl()));
    }

    public void testNearPreviewOmitsAnOperandAnExtensionHasNotSelected() {
        var candidate = new FieldQueryNode("title", "orbit", 0, 5);
        var preview =
                new AqpNearQueryNode(List.of(candidate), 2) {
                    @Override
                    public QueryNode getChild() {
                        return null;
                    }
                };
        assertEquals("", preview.toQueryString(new EscapeQuerySyntaxImpl()));
    }

    public void testParserDiagnosticsSeparateSyntheticLabelsFromSourceTokens() throws Exception {
        var root = parse("probe");
        var node = terminal(root);
        assertEquals(root.getTree().getTokenLabel(), root.toQueryString(null).toString());
        assertEquals(
                "(" + node.getTree().getTokenLabel() + ":probe)",
                node.toQueryString(null).toString());
        assertNull(root.getTree().getTokenInput());
        var xml = parseXml(node.toString());
        int type = node.getTree().getToken().getType();
        assertTrue(type > Token.INVALID_TOKEN_TYPE);
        assertEquals(Integer.toString(type), xml.getAttribute("type"));
    }

    public void testTreeAdaptorRetainsTokenProvenanceWithoutAGrammarVocabulary() {
        var adaptor = new AqpCommonTreeAdaptor(null);
        var token = new CommonToken(Token.MIN_TOKEN_TYPE, "probe");
        token.setStartIndex(7);
        token.setStopIndex(11);
        var tree = (AqpCommonTree) adaptor.create(token);

        assertEquals("probe", tree.getTokenLabel());
        assertNull(tree.getTypeLabel());
        assertSame(token, adaptor.getToken(tree));
        assertEquals(7, tree.getStartIndex());
        assertEquals(11, tree.getStopIndex());
        assertNull(adaptor.getToken(new CommonTree(token)));
    }

    public void testGrammarlessTokenMapCanBeFilledByAnAstExtension() {
        var adaptor = new AqpCommonTreeAdaptor(null);
        int type = Token.MIN_TOKEN_TYPE;
        var customVocabulary = adaptor.computeTypeToNameMap(null);
        customVocabulary.put(type, "EXTENSION_TERM");

        var token = new CommonToken(type, "discovery");
        var extension = (AqpCommonTree) adaptor.create(token);
        extension.setTypeToNameMap(customVocabulary);
        assertEquals("EXTENSION_TERM", extension.getTypeLabel());
        assertNull(((AqpCommonTree) adaptor.create(token)).getTypeLabel());
    }

    public void testTreeLabelsIdentifyNilAndInvalidTokensForDiagnostics() {
        assertEquals("nil", new AqpCommonTree().getTokenLabel());
        var invalid = new AqpCommonTree(new CommonToken(Token.INVALID_TOKEN_TYPE, "bogus"));
        assertEquals("<errornode>", invalid.getTokenLabel());
    }

    public void testTokenlessTypedOperandHasNoInlineQueryPreview() throws Exception {
        // A completing parser knows the expected operand type before it has a lexer token.
        var deferred =
                new AqpCommonTree() {
                    @Override
                    public boolean isNil() {
                        return false;
                    }

                    @Override
                    public int getType() {
                        return Token.MIN_TOKEN_TYPE;
                    }

                    @Override
                    public int getTokenType() {
                        return getType();
                    }

                    @Override
                    public String getTokenInput() {
                        return null;
                    }
                };
        deferred.setTypeToNameMap(Map.of(Token.MIN_TOKEN_TYPE, "DEFERRED_OPERAND"));

        var operand = (AqpANTLRNode) deferred.toQueryNodeTree();
        assertEquals("DEFERRED_OPERAND", operand.getTokenName());
        assertNull(operand.toQueryString(new EscapeQuerySyntaxImpl()));
    }

    public void testTreeConversionPropagatesTheGrammarErrorFromAChild() {
        var adaptor = new AqpCommonTreeAdaptor(null);
        var tree =
                (AqpCommonTree) adaptor.create(new CommonToken(Token.MIN_TOKEN_TYPE, "OPERATOR"));
        var invalid = new CommonToken(Token.INVALID_TOKEN_TYPE, ")");
        var parseError = new RecognitionException();
        tree.addChild(
                (CommonTree)
                        adaptor.errorNode(new CommonTokenStream(), invalid, invalid, parseError));

        assertSame(parseError, expectThrows(RecognitionException.class, tree::toQueryNodeTree));
    }

    public void testSourceExtractionRejectsAnExtensionTokenWithoutACharacterStream() {
        var token = new CommonToken(Token.MIN_TOKEN_TYPE, "extension-value");
        var adaptor = new AqpCommonTreeAdaptor(null);
        var node = new AqpANTLRNode((AqpCommonTree) adaptor.create(token));

        var failure =
                expectThrows(
                        ParseException.class, () -> AqpQProcessor.getOriginalInput(node, Set.of()));
        assertTrue(
                failure.getMessage(), failure.getMessage().contains("doesn't have input stream"));
    }

    public void testSingleCharacterArgumentHasAnInclusiveSourceSpan() throws Exception {
        String source = "title:x";
        var original = AqpQProcessor.getOriginalInput(terminal(parse(source)), null);
        assertEquals("x", original.value);
        assertEquals(source.indexOf('x'), original.start);
        assertEquals(original.start, original.end);
    }

    public void testReconstructingNestedArgumentAccountsForAnElidedRangeDelimiter()
            throws Exception {
        String source = "author:smith AND year:[2001 TO 2008]";
        var tree = parse(source);
        var raw = AqpQProcessor.getOriginalInput(tree, Set.of());
        var expanded = AqpQProcessor.getOriginalInput(tree, Set.of("QRANGEIN"));
        assertEquals(source.substring(0, source.length() - 1), raw.value);
        assertEquals(source, expanded.value);
        assertEquals(0, expanded.start);
        assertEquals(source.length() - 1, expanded.end);
    }

    public void testJsonSerializationPreservesChildrenEscapingAndOffsets() throws Exception {
        AqpANTLRNode root = parse("alpha beta");
        AqpANTLRNode inputNode = terminal(root.getChildren().getFirst());
        int start = inputNode.getTokenStart();
        int end = inputNode.getTokenEnd();
        String quotedInput = "alpha \"quoted\"";
        inputNode.setTokenInput(quotedInput);

        JSONParser jsonParser = new JSONParser(root.toJson());
        jsonParser.setFlags(0);
        Object parsed = new ObjectBuilder(jsonParser).getValStrict();
        assertTrue(parsed instanceof Map<?, ?>);
        Map<?, ?> document = (Map<?, ?>) parsed;
        assertEquals(root.getTokenName(), document.get("name"));
        assertTrue(document.get("children") instanceof List<?>);
        List<?> children = (List<?>) document.get("children");
        assertEquals(root.getChildren().size(), children.size());

        Map<?, ?> serializedInput = findJsonInput(document, quotedInput);
        assertNotNull(serializedInput);
        assertEquals(start, ((Number) serializedInput.get("start")).intValue());
        assertEquals(end, ((Number) serializedInput.get("end")).intValue());
    }

    private static Map<?, ?> findJsonInput(Object value, String input) {
        if (!(value instanceof Map<?, ?> node)) {
            return null;
        }
        if (input.equals(node.get("input"))) {
            return node;
        }
        Object children = node.get("children");
        if (children instanceof List<?> list) {
            for (Object child : list) {
                Map<?, ?> match = findJsonInput(child, input);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    private static AqpANTLRNode parse(String query) throws Exception {
        return (AqpANTLRNode) new ADSSyntaxParser().parse(query, "");
    }

    private static AqpANTLRNode terminal(QueryNode node) {
        return (AqpANTLRNode) AqpQProcessor.getTerminalNode(node);
    }

    private static Element parseXml(String xml) throws Exception {
        return DocumentBuilderFactory.newDefaultInstance()
                .newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)))
                .getDocumentElement();
    }
}
