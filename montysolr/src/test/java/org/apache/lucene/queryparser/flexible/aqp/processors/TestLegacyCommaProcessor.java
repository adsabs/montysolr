package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAndQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.parser.ParseException;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.List;

public class TestLegacyCommaProcessor extends LuceneTestCase {
    public void testAdjacentOperandsUseACommaWithoutWhitespaceAndKeepTheirOffsets()
            throws Exception {
        AqpANTLRNode comma = legacyComma("alpha beta");
        List<QueryNode> operands = comma.getChildren();
        AqpANTLRNode firstTerm = terminal(operands.getFirst());
        AqpANTLRNode secondTerm = terminal(operands.getLast());
        int firstStart = firstTerm.getInputTokenStart();
        int firstEnd = firstTerm.getInputTokenEnd();
        int secondStart = secondTerm.getInputTokenStart();
        int secondEnd = secondTerm.getInputTokenEnd();
        assertEquals(0, firstStart);
        assertEquals(4, firstEnd);
        assertEquals(6, secondStart);
        assertEquals(9, secondEnd);

        QueryNode result = processor("not-a-placeholder").process(comma);

        assertSame(operands.getFirst(), result);
        assertEquals("alpha,beta", terminal(result).getTokenInput());
        assertEquals("beta", secondTerm.getTokenInput());
        assertEquals(firstStart, firstTerm.getInputTokenStart());
        assertEquals(firstEnd, firstTerm.getInputTokenEnd());
        assertEquals(secondStart, secondTerm.getInputTokenStart());
        assertEquals(secondEnd, secondTerm.getInputTokenEnd());
    }

    public void testFieldedOperandsUseACommaAndSpaceAndRetainTheFirstField() throws Exception {
        AqpANTLRNode comma = legacyComma("title:alpha title:beta");
        List<QueryNode> operands = comma.getChildren();
        AqpANTLRNode first = (AqpANTLRNode) operands.getFirst();
        AqpANTLRNode field = first.findChild("FIELD");

        QueryNode result = processor("not-a-placeholder").process(comma);

        assertSame(first, result);
        assertSame(field, ((AqpANTLRNode) result).findChild("FIELD"));
        assertEquals("title", ((AqpANTLRNode) field.getChildren().getFirst()).getTokenInput());
        assertEquals("alpha, beta", terminal(result).getTokenInput());
        assertEquals("beta", terminal(operands.getLast()).getTokenInput());
    }

    public void testFirstNonPlaceholderOperandBecomesTheMergeTarget() throws Exception {
        AqpANTLRNode comma = legacyComma("title:placeholder title:alpha title:beta");
        List<QueryNode> operands = comma.getChildren();

        QueryNode result = processor("placeholder").process(comma);

        assertSame(operands.get(1), result);
        assertEquals("placeholder", terminal(operands.getFirst()).getTokenInput());
        assertEquals("alpha, beta", terminal(result).getTokenInput());
        assertEquals("beta", terminal(operands.getLast()).getTokenInput());
        assertEquals("title", fieldName(result));
    }

    public void testDefaultPlaceholderDoesNotBecomePartOfAnExplicitlyFieldedName()
            throws Exception {
        var processor = new AqpAdsabsCOMMAProcessor();
        processor.setQueryConfigHandler(new AqpAdsabsQueryConfigHandler());

        var result =
                processor.process(
                        legacyComma("author:dummynonexxistingnullvalue author:curie author:marie"));

        assertEquals("curie, marie", terminal(result).getTokenInput());
        assertEquals("author", fieldName(result));
    }

    public void testAllPlaceholderOperandsFailWithoutCreatingAUserTarget() throws Exception {
        AqpANTLRNode comma = legacyComma("placeholder placeholder");

        expectThrows(ParseException.class, () -> processor("placeholder").process(comma));
    }

    public void testProcessedNestedFieldValueDelegatesToTheLegacyCommaProcessor() throws Exception {
        AqpANTLRNode parsed = parsedDefop("title:\"alpha\" title:beta");
        AqpANTLRNode processed = (AqpANTLRNode) new AqpQPHRASEProcessor().process(parsed);
        AqpANTLRNode firstField =
                ((AqpANTLRNode) processed.getChildren().getFirst()).findChild("FIELD");
        QueryNode phrase = firstField.getChildren().getLast();
        assertTrue(phrase instanceof QuotedFieldQueryNode);

        AqpANTLRNode comma = asLegacyComma(processed);
        QueryNode result = processor("not-a-placeholder").process(comma);

        assertTrue(result instanceof AqpNearQueryNode);
        assertEquals(2, result.getChildren().size());
        AqpANTLRNode resultField =
                ((AqpANTLRNode) result.getChildren().getFirst()).findChild("FIELD");
        assertSame(phrase, resultField.getChildren().getLast());
    }

    public void testNonCommaLabelDelegatesToTheLegacyCommaProcessor() throws Exception {
        QueryNode result = processor("not-a-placeholder").createQNode(parsedDefop("alpha beta"));

        assertTrue(result instanceof AqpAndQueryNode);
        assertEquals(2, result.getChildren().size());
    }

    private static AqpAdsabsCOMMAProcessor processor(String dummyValue) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpAdsabsQueryConfigHandler.ConfigurationKeys.DUMMY_VALUE, dummyValue);
        var processor = new AqpAdsabsCOMMAProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    private AqpANTLRNode legacyComma(String source) throws Exception {
        return asLegacyComma(parsedDefop(source));
    }

    private AqpANTLRNode parsedDefop(String source) throws Exception {
        AqpANTLRNode parsed = (AqpANTLRNode) new ADSSyntaxParser().parse(source, "");
        assertEquals("DEFOP", parsed.getTokenLabel());
        return parsed;
    }

    private static AqpANTLRNode asLegacyComma(AqpANTLRNode parsedDefop) {
        parsedDefop.setTokenLabel("COMMA");
        parsedDefop.setTokenName("COMMA");
        return parsedDefop;
    }

    private static AqpANTLRNode terminal(QueryNode operand) {
        return (AqpANTLRNode) AqpQProcessor.getTerminalNode(operand);
    }

    private static String fieldName(QueryNode operand) {
        AqpANTLRNode field = ((AqpANTLRNode) operand).findChild("FIELD");
        return ((AqpANTLRNode) field.getChildren().getFirst()).getTokenInput();
    }
}
