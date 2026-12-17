package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

public class TestLegacyClauseCatenator extends LuceneTestCase {
    public void testFirstPlainClauseCarriesAllAdjacentWords() throws Exception {
        var grouped = group("weak gravitational lensing");
        assertEquals("weak gravitational lensing", value(grouped.getChildren().getFirst()));
    }

    public void testSingleCharacterClauseRunCanBeReadBackFromItsTokenStream() throws Exception {
        String source = "a b c";
        var parser = new ADSSyntaxParser();
        var tokens = parser.getTokenStream(source);
        var syntax = parser.parseTokenStream(tokens, source, "title");
        var grouped = new AqpDEFOPChildrenCatenator().process(syntax);
        var terminal =
                (AqpANTLRNode) AqpQProcessor.getTerminalNode(grouped.getChildren().getFirst());

        // This lexer input has exactly one character per token, including hidden spaces.
        // Read the merged span through ANTLR's token-stream API, not raw metadata values.
        var tree = terminal.getTree();
        assertEquals(source, tokens.toString(tree.getTokenStartIndex(), tree.getTokenStopIndex()));
    }

    public void testQuotedClauseKeepsTheTwoPlainRunsSeparate() throws Exception {
        var grouped = group("weak lensing \"optical source\" radio emission");
        var values = grouped.getChildren().stream().map(TestLegacyClauseCatenator::value).toList();

        assertEquals("weak lensing", values.getFirst());
        int quoted = values.indexOf("\"optical source\"");
        assertTrue(values.toString(), quoted > 0 && values.indexOf("radio emission") > quoted);
    }

    public void testExplicitOrDoesNotConcatenateItsOperands() throws Exception {
        var or = group("optical OR radio").getChildren().getFirst();

        assertEquals("optical", value(or.getChildren().getFirst()));
        assertEquals("radio", value(or.getChildren().getLast()));
    }

    public void testSingleClauseIsStillUsableAsTheOriginalFieldTerm() throws Exception {
        var parsed = group("title:lensing");
        var clause = (AqpANTLRNode) parsed.getChildren().getFirst();
        var field = clause.findChild("FIELD");
        assertEquals("title", ((AqpANTLRNode) field.getChildren().getFirst()).getTokenInput());
        assertEquals("lensing", value(clause));
    }

    private static QueryNode group(String query) throws Exception {
        return new AqpDEFOPChildrenCatenator().process(new ADSSyntaxParser().parse(query, "title"));
    }

    private static String value(QueryNode clause) {
        return ((AqpANTLRNode) AqpQProcessor.getTerminalNode(clause)).getTokenInput();
    }
}
