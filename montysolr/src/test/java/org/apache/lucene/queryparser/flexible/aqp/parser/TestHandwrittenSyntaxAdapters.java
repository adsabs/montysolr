package org.apache.lucene.queryparser.flexible.aqp.parser;

import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.Token;
import org.antlr.runtime.TokenSource;
import org.apache.lucene.queryparser.flexible.aqp.AqpSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeParseException;
import org.apache.lucene.queryparser.flexible.core.messages.QueryParserMessages;
import org.apache.lucene.queryparser.flexible.messages.Message;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestHandwrittenSyntaxAdapters extends LuceneTestCase {

    public void testInitializeGrammarReturnsEachWorkingParserAdapter() throws Exception {
        for (AqpSyntaxParser parser : adapters()) {
            var configured = parser.initializeGrammar("unused-by-handwritten-adapter");
            var operand =
                    (AqpANTLRNode) AqpQProcessor.getTerminalNode(configured.parse("alpha", ""));
            assertEquals("alpha", operand.getTokenInput());
        }
    }

    public void testRecoveredSyntaxErrorsRetainTheQueryAndDiagnostic() throws Exception {
        String malformed = "title:(red AND";
        for (AqpSyntaxParser parser : adapters()) {
            QueryNodeParseException error =
                    expectThrows(
                            QueryNodeParseException.class, () -> parser.parse(malformed, "body"));
            assertDiagnostic(error, malformed, "syntax error");
        }
    }

    public void testTokenStreamErrorsRetainTheQueryAndDiagnostic() throws Exception {
        String query = "requested query";
        for (AqpSyntaxParser parser : adapters()) {
            QueryNodeParseException error =
                    expectThrows(
                            QueryNodeParseException.class,
                            () ->
                                    parser.parseTokenStream(
                                            new CommonTokenStream(new FailingTokenSource()),
                                            query,
                                            "body"));
            assertDiagnostic(error, query, "controlled token stream failure");
        }
    }

    private static List<AqpSyntaxParser> adapters() {
        return List.of(
                new ADSSyntaxParser(),
                new ExtendedLuceneGrammarSyntaxParser(),
                new StandardLuceneGrammarSyntaxParser());
    }

    private static void assertDiagnostic(
            QueryNodeParseException error, String query, String detail) {
        assertEquals(query, error.getQuery());
        Message message = error.getMessageObject();
        assertNotNull(message);
        assertEquals(QueryParserMessages.INVALID_SYNTAX_CANNOT_PARSE, message.getKey());
        assertEquals(query, message.getArguments()[0]);
        assertTrue(
                String.valueOf(message.getArguments()[1]),
                String.valueOf(message.getArguments()[1]).contains(detail));
    }

    private static final class FailingTokenSource implements TokenSource {
        @Override
        public Token nextToken() {
            throw new AssertionError("controlled token stream failure");
        }

        @Override
        public String getSourceName() {
            return "extension input";
        }
    }
}
