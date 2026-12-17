package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpBooleanQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpDisjunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNotQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardLuceneParser;
import org.apache.lucene.queryparser.flexible.core.QueryNodeError;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

public class TestBooleanNodeSyntax extends LuceneTestCase {
    public void testSerializedNestedDisjunctionKeepsConjunctionPrecedenceWhenReparsed()
            throws Exception {
        var alternatives = new AqpOrQueryNode(List.of(term("dust"), term("ring")));
        var conjunction = new AqpBooleanQueryNode(List.of(alternatives, term("planet")));
        conjunction.setOperator("AND");
        String serialized = syntax(conjunction);
        assertTrue(serialized, serialized.endsWith(" AND title:planet"));
        assertTrue(serialized, syntax(alternatives).startsWith("("));
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = AqpStandardLuceneParser.init();
            parser.setAnalyzer(analyzer);
            Query reparsed = parser.parse(serialized, "title");
            assertMatches(true, reparsed, analyzer, "dust planet");
            assertMatches(true, reparsed, analyzer, "ring planet");
            assertMatches(false, reparsed, analyzer, "dust");
            assertMatches(false, reparsed, analyzer, "planet");
        }
    }

    public void testExplicitGroupSuppliesExactlyOneSetOfParentheses() {
        var alternatives = new AqpOrQueryNode(List.of(term("dust"), term("ring")));
        var group = new GroupQueryNode(alternatives);
        String serialized = syntax(group);
        assertTrue(serialized, serialized.startsWith("("));
        assertTrue(serialized, serialized.endsWith(")"));
        assertEquals(serialized, 1, serialized.chars().filter(ch -> ch == '(').count());
        assertEquals(serialized, 1, serialized.chars().filter(ch -> ch == ')').count());
    }

    public void testAnEmptyBooleanNodeHasNoClausesInSyntaxOrDiagnostics() throws Exception {
        var empty = new AqpOrQueryNode(List.of());
        assertEquals("", syntax(empty));
        var xml = parseXml(empty.toString());
        assertEquals("boolean", xml.getTagName());
        assertEquals("OR", xml.getAttribute("operation"));
        assertEquals(0, xml.getChildNodes().getLength());
    }

    public void testDisjunctionDiagnosticsPreserveBothOperandsAndTheActualTieBreaker()
            throws Exception {
        var disjunction = new AqpDisjunctionQueryNode(List.of(term("dust"), term("ring")), 0.25f);
        assertEquals("(title:dust | title:ring)", syntax(disjunction));
        var built = (DisjunctionMaxQuery) new AqpAdsabsQueryTreeBuilder().build(disjunction);
        var xml = parseXml(disjunction.toString());
        assertEquals("disjunction", xml.getTagName());
        assertEquals(
                built.getTieBreakerMultiplier(),
                Float.parseFloat(xml.getAttribute("tieBreaker")),
                0f);
        assertEquals(
                "dust", ((Element) xml.getElementsByTagName("field").item(0)).getAttribute("text"));
        assertEquals(
                "ring", ((Element) xml.getElementsByTagName("field").item(1)).getAttribute("text"));
    }

    public void testEmptyDisjunctionAndAbsentClauseListAreDistinct() {
        assertEquals("", syntax(new AqpDisjunctionQueryNode(List.of(), 0f)));
        expectThrows(QueryNodeError.class, () -> new AqpDisjunctionQueryNode(null, 0f));
    }

    public void testBinaryNotRejectsMissingExclusionClause() {
        var clauses = new ArrayList<QueryNode>(List.of(term("dust")));
        var error =
                expectThrows(IllegalArgumentException.class, () -> new AqpNotQueryNode(clauses));
        assertTrue(error.getMessage(), error.getMessage().contains("at least two clauses"));
    }

    public void testBinaryNotKeepsFirstOperandAndExcludesTheSecond() throws Exception {
        var clauses = new ArrayList<QueryNode>(List.of(term("dust"), term("ring")));
        var query = new AqpAdsabsQueryTreeBuilder().build(new AqpNotQueryNode(clauses));
        try (var analyzer = new WhitespaceAnalyzer()) {
            assertMatches(true, query, analyzer, "dust");
            assertMatches(false, query, analyzer, "dust ring");
            assertMatches(false, query, analyzer, "planet");
        }
    }

    private static FieldQueryNode term(String token) {
        return new FieldQueryNode("title", token, 0, token.length());
    }

    private static String syntax(QueryNode node) {
        return node.toQueryString(new ADSEscapeQuerySyntaxImpl()).toString();
    }

    private static Element parseXml(String xml) throws Exception {
        return DocumentBuilderFactory.newDefaultInstance()
                .newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)))
                .getDocumentElement();
    }

    private static void assertMatches(
            boolean expected, Query query, WhitespaceAnalyzer analyzer, String text) {
        var index = new MemoryIndex();
        index.addField("title", text, analyzer);
        assertEquals(text, expected, index.search(query) > 0f);
    }
}
