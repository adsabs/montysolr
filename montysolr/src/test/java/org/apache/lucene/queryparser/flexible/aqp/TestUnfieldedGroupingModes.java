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

import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpDisjunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpOrQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpWhiteSpacedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpDEFOPUnfieldedTokens;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class TestUnfieldedGroupingModes extends LuceneTestCase {
    private static final String STRATEGY = "aqp.unfielded.tokens.strategy";
    private static final String TOKEN_TYPE = "aqp.unfielded.tokens.new.type";

    public void testTagModeKeepsOriginalTermsAndTheirExactSharedSource() throws Exception {
        QueryNode root = group("alpha  beta", Map.of());
        List<QueryNode> children = root.getChildren();
        assertEquals(2, children.size());
        assertEquals("alpha", terminal(children.get(0)).getTokenInput());
        assertEquals("beta", terminal(children.get(1)).getTokenInput());
        for (QueryNode child : children) {
            assertEquals(
                    "alpha  beta",
                    terminal(child).getTag(AqpDEFOPUnfieldedTokens.PLAIN_TOKEN_CONCATENATED));
        }
    }

    public void testTagModeUsesTheOriginalSourceForAMixedLuceneTerminal() throws Exception {
        QueryNode parsed = new ADSSyntaxParser().parse("title:alpha beta", "");
        AqpANTLRNode mixed = (AqpANTLRNode) parsed.getChildren().get(0);
        AqpANTLRNode sourceTerminal = terminal(mixed);
        AqpANTLRNode qnormal = (AqpANTLRNode) mixed.findChild("QNORMAL");

        // Preserve the lexer-backed source token while modelling a downstream
        // extension that has already built a Lucene terminal for this operand.
        FieldQueryNode luceneTerminal =
                new FieldQueryNode(
                        "title",
                        sourceTerminal.getTokenInput(),
                        sourceTerminal.getInputTokenStart(),
                        sourceTerminal.getInputTokenEnd());
        qnormal.set(List.of(sourceTerminal, luceneTerminal));

        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of(STRATEGY, "tag"));
        var processor = new AqpDEFOPUnfieldedTokens();
        processor.setQueryConfigHandler(config);

        List<QueryNode> children = processor.process(parsed).getChildren();

        assertEquals(2, children.size());
        QueryNode mixedTerminal = AqpQProcessor.getTerminalNode(children.get(0));
        assertTrue(mixedTerminal instanceof FieldQueryNode);
        assertEquals("alpha", ((FieldQueryNode) mixedTerminal).getTextAsString());
        assertEquals(
                "title:alpha beta",
                mixedTerminal.getTag(AqpDEFOPUnfieldedTokens.PLAIN_TOKEN_CONCATENATED));
        assertEquals(
                "title:alpha beta",
                terminal(children.get(1)).getTag(AqpDEFOPUnfieldedTokens.PLAIN_TOKEN_CONCATENATED));
    }

    public void testJoinPreservesAuthoredWhitespaceAndUsesFallbackSeparators() throws Exception {
        assertEquals(
                "alpha  beta",
                ((AqpWhiteSpacedQueryNode)
                                group("alpha  beta", Map.of(STRATEGY, "join")).getChildren().get(0))
                        .getTextAsString());

        QueryNode parsed = new ADSSyntaxParser().parse("alpha  beta", "");
        for (QueryNode child : parsed.getChildren()) {
            AqpANTLRNode sourceTerminal = terminal(child);
            QueryNode parent = sourceTerminal.getParent();
            List<QueryNode> terminals = new ArrayList<>(parent.getChildren());
            terminals.add(
                    new FieldQueryNode(
                            "",
                            sourceTerminal.getTokenInput(),
                            sourceTerminal.getInputTokenStart(),
                            sourceTerminal.getInputTokenEnd()));
            parent.set(terminals);
        }

        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of(STRATEGY, "join"));
        var processor = new AqpDEFOPUnfieldedTokens();
        processor.setQueryConfigHandler(config);
        QueryNode joined = processor.process(parsed);
        assertEquals(
                "alpha beta",
                ((AqpWhiteSpacedQueryNode) joined.getChildren().get(0)).getTextAsString());
    }

    public void testExclusionClausesSeparateGroupsForEveryStrategy() throws Exception {
        for (String strategy : List.of("tag", "join", "add", "multiply", "disjuncts")) {
            List<QueryNode> children =
                    group("alpha beta -gamma delta epsilon", Map.of(STRATEGY, strategy))
                            .getChildren();
            int exclusionIndex = strategy.equals("tag") ? 2 : 1;
            assertEquals(strategy.equals("tag") ? 5 : 3, children.size());
            assertEquals("gamma", terminal(children.get(exclusionIndex)).getTokenInput());

            if (strategy.equals("tag")) {
                assertEquals(
                        "alpha beta",
                        terminal(children.get(0))
                                .getTag(AqpDEFOPUnfieldedTokens.PLAIN_TOKEN_CONCATENATED));
                assertEquals(
                        "delta epsilon",
                        terminal(children.get(3))
                                .getTag(AqpDEFOPUnfieldedTokens.PLAIN_TOKEN_CONCATENATED));
            } else {
                assertEquals(strategy, "alpha beta", replacementText(children.get(0)));
                assertEquals(strategy, "delta epsilon", replacementText(children.get(2)));
            }
        }
    }

    public void testBoostedTermSeparatesPlainGroupsWithoutDroppingItsModifier() throws Exception {
        var nodes =
                group("red dwarf quasar^4 infrared source", Map.of(STRATEGY, "join")).getChildren();
        assertEquals("red dwarf", ((AqpWhiteSpacedQueryNode) nodes.get(0)).getTextAsString());
        var boosted = (AqpANTLRNode) nodes.get(1);
        assertEquals("quasar", terminal(boosted).getTokenInput());
        var boost = boosted.findChild("BOOST");
        assertEquals("^4", terminal(boost).getTokenInput());
        assertEquals("infrared source", ((AqpWhiteSpacedQueryNode) nodes.get(2)).getTextAsString());
        assertEquals(3, nodes.size());
    }

    public void testLeafTermModifierOnlyStartsANewJoinGroupWhenIgnored() throws Exception {
        QueryNode parsed = new ADSSyntaxParser().parse("alpha beta gamma", "");
        AqpANTLRNode source =
                (AqpANTLRNode) new ADSSyntaxParser().parse("source^4", "").getChildren().get(0);
        AqpANTLRNode sourceTModifier = (AqpANTLRNode) source.getChildren().get(0);
        AqpANTLRNode extensionLeaf = (AqpANTLRNode) sourceTModifier.findChild("FUZZY").cloneTree();
        assertTrue(extensionLeaf.isLeaf());

        // Model an extension grammar that emits its recognized term modifier directly
        // under TMODIFIER, before the ordinary FIELD subtree.
        AqpANTLRNode modifiedTerm = (AqpANTLRNode) parsed.getChildren().get(1);
        AqpANTLRNode termModifier = (AqpANTLRNode) modifiedTerm.getChildren().get(0);
        List<QueryNode> termModifierChildren = new ArrayList<>(termModifier.getChildren());
        termModifierChildren.add(0, extensionLeaf);
        termModifier.set(termModifierChildren);

        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, Map.of());
        var processor =
                new AqpDEFOPUnfieldedTokens(
                        List.of("PLUS", "MINUS"),
                        List.of("FUZZY"),
                        List.of(),
                        List.of("QNORMAL", "QTRUNCATED", "QDELIMITER"),
                        List.of("QTRUNCATED"),
                        "join");
        processor.setQueryConfigHandler(config);

        List<QueryNode> groups = processor.process(parsed).getChildren();
        assertEquals(2, groups.size());
        assertEquals("alpha", terminal(groups.get(0)).getTokenInput());
        assertEquals("beta gamma", ((AqpWhiteSpacedQueryNode) groups.get(1)).getTextAsString());
    }

    public void testLocalAcronymLimitOnlyLowercasesGroupsBeyondItsThreshold() throws Exception {
        assertEquals(
                "NASA ADS",
                joined(
                        "NASA ADS",
                        Map.of(STRATEGY, "join", "aqp.unfielded.max.uppercase.tokens", "2")));
        assertEquals(
                "nasa ads",
                joined(
                        "NASA ADS",
                        Map.of(STRATEGY, "join", "aqp.unfielded.max.uppercase.tokens", "1")));
    }

    public void testAddModeKeepsAnOriginalBranchAndAJoinedBranch() throws Exception {
        QueryNode root = group("alpha beta", Map.of(STRATEGY, "add"));
        AqpOrQueryNode alternatives = (AqpOrQueryNode) root.getChildren().get(0);
        List<QueryNode> branches = alternatives.getChildren();
        assertEquals(2, branches.size());
        QueryNode original = branches.get(0).getChildren().get(0);
        assertEquals(
                List.of("alpha", "beta"),
                original.getChildren().stream()
                        .map(TestUnfieldedGroupingModes::terminal)
                        .map(AqpANTLRNode::getTokenInput)
                        .toList());
        var joined = (AqpWhiteSpacedQueryNode) branches.get(1).getChildren().get(0);
        assertEquals("alpha beta", joined.getTextAsString());
    }

    public void testAddKeepsTheOriginalFieldTokenAndScopesTheJoinedAlternative() throws Exception {
        QueryNode root = group("title:alpha  beta", Map.of(STRATEGY, "add"));
        var alternatives = (AqpOrQueryNode) root.getChildren().getFirst();
        var original = alternatives.getChildren().getFirst().getChildren().getFirst();
        var term = terminal(original.getChildren().getFirst());
        var fieldNode = (AqpANTLRNode) term.getParent().getParent();
        assertEquals("alpha", term.getTokenInput());
        assertEquals(6, term.getInputTokenStart());
        assertEquals("title", ((AqpANTLRNode) fieldNode.getChildren().getFirst()).getTokenInput());

        var joined =
                (AqpWhiteSpacedQueryNode)
                        alternatives.getChildren().getLast().getChildren().getFirst();
        assertEquals("title", joined.getFieldAsString());
        assertEquals("alpha  beta", joined.getTextAsString());
    }

    public void testJoinModeKeepsTheExplicitFieldAtEachGroupingBoundary() throws Exception {
        List<QueryNode> groups =
                group("title:alpha beta abstract:gamma delta", Map.of(STRATEGY, "join"))
                        .getChildren();
        assertEquals(2, groups.size());
        var title = (AqpWhiteSpacedQueryNode) groups.get(0);
        var abs = (AqpWhiteSpacedQueryNode) groups.get(1);
        assertEquals("title", title.getFieldAsString());
        assertEquals("alpha beta", title.getTextAsString());
        assertEquals("abstract", abs.getFieldAsString());
        assertEquals("gamma delta", abs.getTextAsString());
    }

    public void testOnlyUnescapedFieldPrefixesAreExplicitAndKeepTheirSourceOffsets()
            throws Exception {
        var explicit =
                (AqpWhiteSpacedQueryNode)
                        group("title:alpha\t beta", Map.of(STRATEGY, "join")).getChildren().get(0);
        assertEquals("title", explicit.getFieldAsString());
        assertEquals("alpha\t beta", explicit.getTextAsString());

        var escaped =
                (AqpWhiteSpacedQueryNode)
                        group("title\\:alpha\t beta", Map.of(STRATEGY, "join"))
                                .getChildren()
                                .get(0);
        assertNull(escaped.getFieldAsString());
        assertEquals("title\\:alpha\t beta", escaped.getTextAsString());

        List<QueryNode> repeated =
                group("title:alpha title:beta", Map.of(STRATEGY, "join")).getChildren();
        assertEquals(2, repeated.size());
        for (int i = 0; i < repeated.size(); i++) {
            AqpANTLRNode terminal = terminal(repeated.get(i));
            assertEquals(i == 0 ? "alpha" : "beta", terminal.getTokenInput());
            AqpANTLRNode field = (AqpANTLRNode) terminal.getParent().getParent();
            assertEquals("FIELD", field.getTokenLabel());
            assertEquals("title", ((AqpANTLRNode) field.getChildren().get(0)).getTokenInput());
        }
    }

    public void testJoinDoesNotAbsorbAnAlreadyGroupedExtensionOperand() throws Exception {
        QueryNode parsed = new ADSSyntaxParser().parse("alpha beta gamma delta", "");
        QueryNode termModifier = parsed.getChildren().get(1).getChildren().getFirst();
        QueryNode field = termModifier.getChildren().getFirst();
        var group = new GroupQueryNode(field.getChildren().getFirst());
        termModifier.set(List.of(group));
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of(STRATEGY, "join"));
        var processor = new AqpDEFOPUnfieldedTokens();
        processor.setQueryConfigHandler(config);

        List<QueryNode> clauses = processor.process(parsed).getChildren();

        assertEquals(3, clauses.size());
        assertEquals("alpha", terminal(clauses.getFirst()).getTokenInput());
        assertEquals("beta", terminal(clauses.get(1)).getTokenInput());
        assertEquals(
                "gamma delta", ((AqpWhiteSpacedQueryNode) clauses.getLast()).getTextAsString());
    }

    public void testJoiningWildcardWordsKeepsTheNewTokenTruncated() throws Exception {
        QueryNode root = group("alpha beta*", Map.of(STRATEGY, "join", TOKEN_TYPE, "phrase"));
        assertEquals(1, root.getChildren().size());
        AqpANTLRNode token = terminal(root.getChildren().get(0));
        assertEquals("alpha beta*", token.getTokenInput());
        var wildcard = (AqpANTLRNode) token.getParent();
        assertEquals("QTRUNCATED", wildcard.getTokenName());
        assertEquals("QTRUNCATED", wildcard.getTokenLabel());
    }

    public void testDisjunctionEscapesAnUnquotedCommaWithoutChangingThePhrase() throws Exception {
        QueryNode root = group("alpha, beta", Map.of(STRATEGY, "disjuncts"));
        var choice = (AqpDisjunctionQueryNode) root.getChildren().get(0);
        var words = (AqpWhiteSpacedQueryNode) choice.getChildren().get(0);
        var phrase = (AqpWhiteSpacedQueryNode) choice.getChildren().get(1);
        assertEquals("alpha\\, beta", words.getTextAsString());
        assertEquals("\"alpha, beta\"", phrase.getTextAsString());
    }

    public void testDisjunctionDoesNotDoubleEscapeAnAlreadyEscapedComma() throws Exception {
        var choice =
                (AqpDisjunctionQueryNode)
                        group("alpha\\, beta", Map.of(STRATEGY, "disjuncts")).getChildren().get(0);
        var words = (AqpWhiteSpacedQueryNode) choice.getChildren().get(0);
        var phrase = (AqpWhiteSpacedQueryNode) choice.getChildren().get(1);
        assertEquals("alpha\\, beta", words.getTextAsString());
        assertEquals("\"alpha\\, beta\"", phrase.getTextAsString());
    }

    public void testConfiguredIgnoredFieldStartsASeparateGroupingBoundary() throws Exception {
        List<QueryNode> children =
                group(
                                "title:alpha beta gamma",
                                Map.of(STRATEGY, "join", "aqp.unfielded.ignore.fields", "title"))
                        .getChildren();
        assertEquals(2, children.size());

        AqpANTLRNode original = (AqpANTLRNode) children.get(0);
        AqpANTLRNode terminal = terminal(original);
        assertEquals("alpha", terminal.getTokenInput());
        assertEquals("FIELD", ((AqpANTLRNode) terminal.getParent().getParent()).getTokenLabel());

        assertEquals("beta gamma", ((AqpWhiteSpacedQueryNode) children.get(1)).getTextAsString());
    }

    public void testConfiguredAndConstructorIgnoredFieldsBothSeparateGroups() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER,
                Map.of("aqp.unfielded.ignore.fields", "abstract"));
        var processor =
                new AqpDEFOPUnfieldedTokens(
                        List.of("PLUS", "MINUS"),
                        List.of(""),
                        List.of("title"),
                        List.of("QNORMAL", "QTRUNCATED", "QDELIMITER"),
                        List.of("QTRUNCATED"),
                        "join");
        processor.setQueryConfigHandler(config);

        List<QueryNode> children =
                processor
                        .process(
                                new ADSSyntaxParser()
                                        .parse(
                                                "title:alpha beta abstract:gamma delta keyword:epsilon zeta",
                                                ""))
                        .getChildren();

        assertEquals(5, children.size());
        assertEquals(
                List.of("alpha", "beta", "gamma", "delta"),
                children.subList(0, 4).stream()
                        .map(TestUnfieldedGroupingModes::terminal)
                        .map(AqpANTLRNode::getTokenInput)
                        .toList());
        var joined = (AqpWhiteSpacedQueryNode) children.get(4);
        assertEquals("keyword", joined.getFieldAsString());
        assertEquals("epsilon zeta", joined.getTextAsString());
    }

    public void testJoinReplacesSyntaxWithTheConfiguredPhraseType() throws Exception {
        QueryNode root = group("alpha beta", Map.of(STRATEGY, "join", TOKEN_TYPE, "phrase"));
        AqpANTLRNode injected = terminal(root.getChildren().get(0));
        assertEquals("INJECTED", injected.getTokenName());
        assertEquals("\"alpha beta\"", injected.getTokenInput());

        AqpANTLRNode phrase = (AqpANTLRNode) injected.getParent();
        assertEquals("QPHRASE", phrase.getTokenName());
        assertEquals("QPHRASE", phrase.getTokenLabel());
    }

    public void testStandaloneStarDoesNotJoinEitherNeighbor() throws Exception {
        List<QueryNode> children =
                group("alpha beta * gamma", Map.of(STRATEGY, "join")).getChildren();
        assertEquals(3, children.size());
        assertEquals("alpha beta", ((AqpWhiteSpacedQueryNode) children.get(0)).getTextAsString());
        assertEquals("*", terminal(children.get(1)).getTokenInput());
        assertEquals("gamma", terminal(children.get(2)).getTokenInput());
    }

    private static QueryNode group(String input, Map<String, String> options) throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, options);
        var processor = new AqpDEFOPUnfieldedTokens();
        processor.setQueryConfigHandler(config);
        return processor.process(new ADSSyntaxParser().parse(input, ""));
    }

    private static String joined(String input, Map<String, String> options) throws Exception {
        return ((AqpWhiteSpacedQueryNode) group(input, options).getChildren().get(0))
                .getTextAsString();
    }

    private static String replacementText(QueryNode node) {
        if (node instanceof AqpWhiteSpacedQueryNode words) {
            return words.getTextAsString();
        }
        List<QueryNode> children = node.getChildren();
        if (children == null) {
            return null;
        }
        for (QueryNode child : children) {
            String text = replacementText(child);
            if (text != null) {
                return text;
            }
        }
        return null;
    }

    private static AqpANTLRNode terminal(QueryNode node) {
        return (AqpANTLRNode) AqpQProcessor.getTerminalNode(node);
    }
}
