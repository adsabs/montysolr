package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsFixQPOSITIONProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsQPOSITIONProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQPHRASEProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

public class TestLegacyPositionMarkers extends LuceneTestCase {
    public void testBareAuthorWithTrailingDollarReportsUnsupportedLastAuthorSyntax() {
        assertUnsupportedLastAuthor("author:two$");
    }

    public void testQuotedAuthorWithTrailingDollarReportsUnsupportedLastAuthorSyntax() {
        assertUnsupportedLastAuthor("author:\"two phrase$\"");
    }

    public void testQuotedLoneDollarIsParsedAsLiteralText() throws Exception {
        var tree = new AqpQPHRASEProcessor().process(rewriteAuthorPositions("title:\"$\""));
        while (!tree.isLeaf()) {
            tree = tree.getChildren().getLast();
        }
        assertTrue(tree.toString(), tree instanceof QuotedFieldQueryNode);
        assertEquals("$", ((QuotedFieldQueryNode) tree).getTextAsString());
    }

    public void testBareLastAuthorMarkerRendersAsAPositionNode() throws Exception {
        assertPositionInSyntaxDiagnostic("author:two$");
    }

    public void testQuotedLastAuthorMarkerRendersAsAPositionNode() throws Exception {
        assertPositionInSyntaxDiagnostic("author:\"two phrase$\"");
    }

    private static void assertPositionInSyntaxDiagnostic(String input) throws QueryNodeException {
        var parsed = new ADSSyntaxParser().parse(input, "");
        var fixed = new AqpAdsabsFixQPOSITIONProcessor().process(parsed);
        String diagnostic = fixed.toString();
        assertTrue(diagnostic, diagnostic.contains("<astQPOSITION "));
    }

    private static void assertUnsupportedLastAuthor(String input) {
        var failure = expectThrows(QueryNodeException.class, () -> rewriteAuthorPositions(input));
        assertTrue(failure.getMessage(), failure.getMessage().contains("Invalid argument: $"));
    }

    private static QueryNode rewriteAuthorPositions(String input) throws QueryNodeException {
        var syntax = new ADSSyntaxParser().parse(input, "");
        var legacyMarkers = new AqpAdsabsFixQPOSITIONProcessor().process(syntax);
        return new AqpAdsabsQPOSITIONProcessor().process(legacyMarkers);
    }
}
