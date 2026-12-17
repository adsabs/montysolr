package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.MatchNoDocsQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.OpaqueQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.parser.ParseException;
import org.apache.lucene.tests.util.LuceneTestCase;

public class TestUnfieldedClauseInput extends LuceneTestCase {
    public void testAlreadyParsedPhraseSuppliesItsTextWithoutReintroducingQuotes()
            throws Exception {
        var processor = new AqpDEFOPUnfieldedTokens();
        var phrase = new GroupQueryNode(new QuotedFieldQueryNode("title", "weak lensing", 0, 12));

        assertEquals("weak lensing", processor.new NodeInfo(phrase).getInput());
    }

    public void testOpaqueClauseCanSupplyItsOriginalSourceInsteadOfItsInternalPayload()
            throws Exception {
        var processor = new AqpDEFOPUnfieldedTokens();
        var opaque = new OpaqueQueryNode("native", "analyzed-payload");

        assertEquals(
                "title:\"weak lensing\"",
                processor.new NodeInfo(opaque, "title:\"weak lensing\"").getInput());
    }

    public void testOpaqueClauseWithEmptySourceCannotSupplyAnInputFragment() {
        var processor = new AqpDEFOPUnfieldedTokens();
        var opaque = new OpaqueQueryNode("native", "analyzed-payload");

        var error =
                expectThrows(
                        ParseException.class,
                        () -> processor.new NodeInfo(opaque, new String("")).getInput());
        assertTrue(
                error.getMessageObject().getKey(),
                error.getMessageObject().getKey().contains("don't know how to get user input"));
    }

    public void testClauseWithoutTextReportsWhyItCannotSupplyAnInputFragment() {
        var processor = new AqpDEFOPUnfieldedTokens();
        var noText = new GroupQueryNode(new MatchNoDocsQueryNode());

        var error =
                expectThrows(ParseException.class, () -> processor.new NodeInfo(noText).getInput());
        assertTrue(
                error.getMessageObject().getKey(),
                error.getMessageObject().getKey().contains("don't know how to get user input"));
    }
}
