package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.util.AqpUtils;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

public class TestAqpLegacyTokenInputs extends LuceneTestCase {
    public void testProgrammaticConsumerCanReadTextAndFractionalNumbers() throws Exception {
        var parsed = new ADSSyntaxParser().parse("orbit 2.75", "title");
        QueryNode text = ((AqpANTLRNode) parsed.getChildren().getFirst()).findChild("QNORMAL");
        var number = ((AqpANTLRNode) parsed.getChildren().getLast()).findChild("QNORMAL");
        assertEquals("orbit", AqpUtils.getFirstChildInputString(text));
        assertEquals(Float.valueOf(2.75f), AqpUtils.getFirstChildInputFloat(number));
    }

    public void testModifierReaderDistinguishesRequiredProhibitedAndExactSyntax() throws Exception {
        var parsed = new ADSSyntaxParser().parse("+orbit -stellar =source", "title");
        var clauses = parsed.getChildren();
        assertEquals(
                AqpUtils.Modifier.PLUS,
                AqpUtils.getFirstChildInputModifier((AqpANTLRNode) clauses.get(0)));
        assertEquals(
                AqpUtils.Modifier.MINUS,
                AqpUtils.getFirstChildInputModifier((AqpANTLRNode) clauses.get(1)));
        assertEquals(
                AqpUtils.Modifier.UNKNOWN,
                AqpUtils.getFirstChildInputModifier((AqpANTLRNode) clauses.get(2)));
    }

    public void testMissingOrTerminalValueHasNoChildInput() throws Exception {
        var parsed = new ADSSyntaxParser().parse("orbit", "title");
        var value = ((AqpANTLRNode) parsed.getChildren().getFirst()).findChild("QNORMAL");
        var terminal = (AqpANTLRNode) value.getChildren().getFirst();
        assertNull(AqpUtils.getFirstChildInputString(null));
        assertNull(AqpUtils.getFirstChildInputFloat(null));
        assertNull(AqpUtils.getFirstChildInputModifier(null));
        assertNull(AqpUtils.getFirstChildInputString(terminal));
        assertNull(AqpUtils.getFirstChildInputFloat(terminal));
        assertNull(AqpUtils.getFirstChildInputModifier(terminal));
    }
}
