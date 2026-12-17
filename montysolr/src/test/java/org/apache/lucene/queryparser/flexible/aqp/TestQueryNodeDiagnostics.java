package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.queryparser.flexible.aqp.builders.AqpFunctionQueryBuilder;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsIdentifierNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsSynonymQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFuzzyModifierNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor.OriginalInput;
import org.apache.lucene.queryparser.flexible.core.QueryNodeError;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class TestQueryNodeDiagnostics {
    private static final EscapeQuerySyntaxImpl ESCAPE = new EscapeQuerySyntaxImpl();

    @Test
    public void synonymControlDiagnosticDistinguishesActivationFromSuppression() {
        var node = new AqpAdsabsSynonymQueryNode(term("probe"), true);
        assertEquals("#title:probe", node.toQueryString(ESCAPE).toString());
        assertTrue(node.toString().contains("<synonymNode activated='true'>"));

        node.setActivated(false);
        assertEquals("=title:probe", node.toQueryString(ESCAPE).toString());
        assertTrue(node.toString().contains("<synonymNode activated='false'>"));
    }

    @Test
    public void nullSynonymOperandRaisesAQueryNodeErrorNamingTheOperand() {
        var error =
                assertThrows(QueryNodeError.class, () -> new AqpAdsabsSynonymQueryNode(null, true));
        assertEquals("child", error.getMessageObject().getArguments()[0]);
    }

    @Test
    public void nestedProximityDiagnosticParenthesizesTheLeadingNearClause() {
        var inner = new AqpNearQueryNode(List.of(term("first"), term("second")), 2);
        var outer = new AqpNearQueryNode(List.of(inner, term("last")), 4);
        assertEquals("#title:first", inner.toQueryString(ESCAPE).toString());
        assertEquals("(##title:first)", outer.toQueryString(ESCAPE).toString());
    }

    @Test
    public void nullProximityOperandListRaisesAQueryNodeErrorNamingTheOperands() {
        var error = assertThrows(QueryNodeError.class, () -> new AqpNearQueryNode(null, 2));
        assertEquals("children", error.getMessageObject().getArguments()[0]);
    }

    @Test
    public void identifierSerializationQuotesEmbeddedDelimitersAndKeepsExplicitField() {
        String text = "10.1234/\"example\"";
        var explicit = new AqpAdsabsIdentifierNode("doi", text, 0, text.length());
        var implicit = new AqpAdsabsIdentifierNode(null, text, 0, text.length());
        assertEquals("doi:\"10.1234/\\\"example\\\"\"", explicit.toQueryString(ESCAPE).toString());
        assertEquals("\"10.1234/\\\"example\\\"\"", implicit.toQueryString(ESCAPE).toString());
    }

    @Test
    public void fuzzySerializationKeepsTheRequiredModifierInsideTheOperand() {
        var required = new ModifierQueryNode(term("probe"), ModifierQueryNode.Modifier.MOD_REQ);
        var node = new AqpFuzzyModifierNode(required, 1.5f);

        assertEquals("(+title:probe)~1.5", node.toQueryString(ESCAPE).toString());
        assertTrue(node.toString().contains("<fuzzy value='1.5'>"));
        assertTrue(node.toString().contains("probe"));
    }

    @Test
    public void nullFuzzyOperandRaisesAQueryNodeErrorNamingTheQuery() {
        var error = assertThrows(QueryNodeError.class, () -> new AqpFuzzyModifierNode(null, 1f));
        assertEquals("query", error.getMessageObject().getArguments()[0]);
    }

    @Test
    public void functionDiagnosticsNameTheFunctionAndRenderItsRegisteredBuilder() throws Exception {
        var builder = new SelectionBuilder();
        var function =
                new AqpFunctionQueryNode(
                        "select", builder, List.of(new OriginalInput("title:probe", 0, 11)));

        assertEquals("select()", function.toQueryString(ESCAPE).toString());
        assertTrue(function.toString(), function.toString().contains("name=\"select\""));
        assertTrue(function.toString(), function.toString().contains("title:probe"));
    }

    @Test
    public void unnamedFunctionDiagnosticIdentifiesTheExtensionBuilderClass() throws Exception {
        var function =
                new AqpFunctionQueryNode(
                        null,
                        new SelectionBuilder(),
                        List.of(new OriginalInput("title:probe", 0, 11)));
        assertTrue(
                function.toString(),
                function.toString().contains(SelectionBuilder.class.getName()));
    }

    private static final class SelectionBuilder implements AqpFunctionQueryBuilder {
        @Override
        public MatchAllDocsQuery build(QueryNode node) {
            return new MatchAllDocsQuery();
        }

        @Override
        public String toString() {
            return "select()";
        }
    }

    private static FieldQueryNode term(String text) {
        return new FieldQueryNode("title", text, 0, text.length());
    }
}
