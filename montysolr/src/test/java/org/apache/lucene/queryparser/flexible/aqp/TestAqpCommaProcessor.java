/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAndQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpCOMMAProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.List;

public class TestAqpCommaProcessor extends LuceneTestCase {

    public void testSemicolonCreatesExplicitRequiredGroups() throws Exception {
        QueryNode result =
                new AqpCOMMAProcessor().process(legacyGroup("SEMICOLON", "alpha", "beta"));

        assertTrue(result instanceof AqpAndQueryNode);
        List<QueryNode> children = result.getChildren();
        assertEquals(2, children.size());
        for (QueryNode child : children) {
            assertTrue(child instanceof GroupQueryNode);
        }
        assertEquals("alpha", terminalInput(children.get(0).getChildren().get(0)));
        assertEquals("beta", terminalInput(children.get(1).getChildren().get(0)));
    }

    public void testLegacyCommaKeepsAllOperandsInUnorderedProximity() throws Exception {
        var near =
                (AqpNearQueryNode)
                        new AqpCOMMAProcessor()
                                .process(legacyGroup("COMMA", "alpha", "beta", "gamma"));
        assertEquals(1, near.getSlop().intValue());
        assertFalse(near.getInOrder());
        assertEquals(
                List.of("alpha", "beta", "gamma"),
                near.getChildren().stream().map(TestAqpCommaProcessor::terminalInput).toList());
    }

    public void testAnOrderedExtensionStillUsesUnorderedProximityForAnInitial() throws Exception {
        var near = orderedComma("j", "x");
        assertFalse(near.getInOrder());
    }

    public void testAnOrderedExtensionStillUsesUnorderedProximityWhenTheSecondOperandIsLonger()
            throws Exception {
        var near = orderedComma("sol", "galaxy");
        assertFalse(near.getInOrder());
    }

    public void testAnOrderedExtensionKeepsOrderForEqualThreeLetterOperands() throws Exception {
        var near = orderedComma("sol", "sky");
        assertTrue(near.getInOrder());
    }

    private static AqpNearQueryNode orderedComma(String left, String right) throws Exception {
        var processor =
                new AqpCOMMAProcessor() {
                    @Override
                    protected String getTokenInput(QueryNode child) {
                        ((AqpNearQueryNode) child.getParent()).setInOrder(true);
                        return super.getTokenInput(child);
                    }
                };
        return (AqpNearQueryNode) processor.process(legacyGroup("COMMA", left, right));
    }

    public void testLegacyCommaExtractsTheFirstChildFromAGroupWrapper() throws Exception {
        QueryNode modifier = parsedClause("alpha").getChildren().getFirst();
        QueryNode termModifier = modifier.getChildren().getLast();

        assertEquals("alpha", new TokenInputProcessor().input(new GroupQueryNode(termModifier)));
    }

    public void testLegacyCommaDoesNotInventInputForAnEmptyFieldWrapper() throws Exception {
        QueryNode modifier = parsedClause("alpha").getChildren().getFirst();
        var termModifier = (AqpANTLRNode) modifier.getChildren().getLast();
        termModifier.getChild("FIELD").set(List.of());

        assertNull(new TokenInputProcessor().input(termModifier));
    }

    private static final class TokenInputProcessor extends AqpCOMMAProcessor {
        String input(QueryNode node) {
            return getTokenInput(node);
        }
    }

    public void testLegacyCommaKeepsOperandsWithoutDirectFieldInput() throws Exception {
        for (int i = 0; i < 2; i++) {
            AqpANTLRNode comma = legacyGroup("COMMA", "alpha", "beta");
            var modifier = (AqpANTLRNode) comma.getChildren().get(i).getChildren().getLast();
            modifier.getChild("FIELD").setTokenLabel("NESTED");

            var near = (AqpNearQueryNode) new AqpCOMMAProcessor().process(comma);
            assertEquals(
                    List.of("alpha", "beta"),
                    near.getChildren().stream().map(TestAqpCommaProcessor::terminalInput).toList());
        }
    }

    public void testLegacyCommaAttachesProximityToAModifierProvidedByTheProcessorHook()
            throws Exception {
        var modifier = (AqpANTLRNode) parsedClause("-alpha").getChildren().getFirst();
        QueryNode sign = modifier.getChildren().getFirst();
        modifier.set(List.of(sign));
        var processor =
                new AqpCOMMAProcessor() {
                    @Override
                    protected AqpANTLRNode transformCommaNode(AqpANTLRNode comma)
                            throws QueryNodeException {
                        super.transformCommaNode(comma);
                        return modifier;
                    }
                };

        var result = (AqpANTLRNode) processor.process(legacyGroup("COMMA", "alpha", "beta"));
        assertEquals("MODIFIER", result.getTokenLabel());
        assertEquals("-", ((AqpANTLRNode) result.getChildren().getFirst()).getTokenLabel());
        var near = (AqpNearQueryNode) result.getChildren().get(1);
        assertEquals(
                List.of("alpha", "beta"),
                near.getChildren().stream().map(TestAqpCommaProcessor::terminalInput).toList());
    }

    public void testLegacyCommaRetainsTheLeadingSignOfAPreassembledModifier() throws Exception {
        AqpANTLRNode comma = legacyGroup("COMMA", "-alpha", "beta");
        var modifier = (AqpANTLRNode) comma.getChildren().getFirst();
        QueryNode sign = modifier.getChildren().getFirst();
        QueryNode operand = modifier.getChildren().getLast();
        QueryNode placeholder =
                parsedClause("placeholder").getChildren().getFirst().getChildren().getLast();
        // Assemble the extended form with a placeholder between the sign and operand.
        modifier.set(List.of(sign, placeholder, operand));

        var result = (AqpANTLRNode) new AqpCOMMAProcessor().process(comma);
        assertEquals("MODIFIER", result.getTokenLabel());
        assertEquals("-", ((AqpANTLRNode) result.getChildren().getFirst()).getTokenLabel());
        var near = (AqpNearQueryNode) result.getChildren().getLast();
        assertEquals(
                List.of("alpha", "beta"),
                near.getChildren().stream().map(TestAqpCommaProcessor::terminalInput).toList());
    }

    public void testLegacyCommaStripsALaterModifierFromTheProximityOperands() throws Exception {
        var near =
                (AqpNearQueryNode)
                        new AqpCOMMAProcessor().process(legacyGroup("COMMA", "alpha", "-beta"));
        for (QueryNode operand : near.getChildren()) {
            assertEquals("TMODIFIER", ((AqpANTLRNode) operand).getTokenLabel());
        }
        assertEquals(
                List.of("alpha", "beta"),
                near.getChildren().stream().map(TestAqpCommaProcessor::terminalInput).toList());
    }

    public void testLegacyCommaRejectsClauseOperands() throws Exception {
        AqpANTLRNode comma = legacyGroup("COMMA", "-alpha", "(beta gamma)^5");

        expectThrows(QueryNodeException.class, () -> new AqpCOMMAProcessor().process(comma));
    }

    private static AqpANTLRNode legacyGroup(String label, String... clauses) throws Exception {
        AqpANTLRNode wrapper = parsedClause(clauses[0]);
        List<QueryNode> children = new ArrayList<>(clauses.length);
        children.add(wrapper.getChildren().get(0));
        for (int i = 1; i < clauses.length; i++) {
            children.add(parsedClause(clauses[i]).getChildren().get(0));
        }
        wrapper.setTokenLabel(label);
        wrapper.setTokenName(label);
        wrapper.set(children);
        return wrapper;
    }

    private static AqpANTLRNode parsedClause(String input) throws Exception {
        return (AqpANTLRNode) new ADSSyntaxParser().parse(input, "");
    }

    private static String terminalInput(QueryNode node) {
        return ((AqpANTLRNode) AqpQProcessor.getTerminalNode(node)).getTokenInput();
    }
}
