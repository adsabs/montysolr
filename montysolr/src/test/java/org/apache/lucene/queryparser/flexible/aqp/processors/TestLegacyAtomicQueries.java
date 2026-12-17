package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.OrQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.List;

public class TestLegacyAtomicQueries extends LuceneTestCase {

    public void testBoostWrapperWithoutAValueBuildsTheUnboostedTerm() throws Exception {
        var term = new FieldQueryNode("title", "orbit", 0, 5);
        var wrapper = wrap(parse("orbit"), "BOOST", List.of(term));

        assertEquals(
                new TermQuery(new Term("title", "orbit")),
                build(new AqpBOOSTProcessor().process(wrapper)));
    }

    public void testFuzzyWrapperWithoutAValueBuildsTheExactTerm() throws Exception {
        var term = new FieldQueryNode("title", "orbit", 0, 5);
        var wrapper = wrap(parse("orbit"), "FUZZY", List.of(term));

        Query query = build(new AqpFUZZYProcessor().process(wrapper));
        assertTrue(matches(query, "title", "orbit"));
        assertFalse(matches(query, "title", "orbix"));
    }

    public void testAtomKeepsExplicitRequiredAndProhibitedModifiers() throws Exception {
        QueryNode requiredAtom = legacyAtom("+title:orbit", "abstract");
        assertTrue(requiredAtom instanceof ModifierQueryNode);
        ModifierQueryNode required = (ModifierQueryNode) requiredAtom;
        assertEquals(ModifierQueryNode.Modifier.MOD_REQ, required.getModifier());
        assertEquals(Boolean.TRUE, required.getTag(AqpMODIFIERProcessor.EXPLICIT_MODIFIER_TAG));

        Query requiredQuery =
                build(
                        new OrQueryNode(
                                List.of(requiredAtom, legacyAtom("title:quasar", "abstract"))));
        assertTrue(matches(requiredQuery, "title", "orbit"));
        assertFalse(matches(requiredQuery, "title", "quasar"));

        QueryNode prohibitedAtom = legacyAtom("-title:spiral", "abstract");
        assertTrue(prohibitedAtom instanceof ModifierQueryNode);
        assertEquals(
                ModifierQueryNode.Modifier.MOD_NOT,
                ((ModifierQueryNode) prohibitedAtom).getModifier());
        Query prohibitedQuery =
                build(
                        new OrQueryNode(
                                List.of(legacyAtom("title:orbit", "abstract"), prohibitedAtom)));
        assertTrue(matches(prohibitedQuery, "title", "orbit"));
        assertFalse(matches(prohibitedQuery, "title", "orbit spiral"));
        assertFalse(matches(prohibitedQuery, "title", "spiral"));

        Query plain = build(legacyAtom("title:meteor", "abstract"));
        assertEquals(new TermQuery(new Term("title", "meteor")), plain);
        assertTrue(matches(plain, "title", "meteor"));
        assertFalse(matches(plain, "title", "orbit"));
    }

    public void testNucleusPropagatesExplicitFieldAndPreservesDefaultField() throws Exception {
        Query explicit = build(legacyNucleus("title:orbit", "abstract"));
        assertEquals(new TermQuery(new Term("title", "orbit")), explicit);
        assertTrue(matches(explicit, "title", "orbit"));
        assertFalse(matches(explicit, "abstract", "orbit"));

        Query unfielded = build(legacyNucleus("quasar", "abstract"));
        assertEquals(new TermQuery(new Term("abstract", "quasar")), unfielded);
        assertTrue(matches(unfielded, "abstract", "quasar"));
        assertFalse(matches(unfielded, "title", "quasar"));
    }

    public void testNucleusWithEmptyLegacyFieldKeepsTheValuesDefaultField() throws Exception {
        AqpANTLRNode syntax = parse("quasar");
        AqpANTLRNode wrapper = first(syntax, "TMODIFIER");
        AqpANTLRNode emptyField = firstLeaf(parse("placeholder"));
        emptyField.setTokenLabel("FIELD");
        emptyField.setTokenName("FIELD");
        var term = fieldValue(first(syntax, "QNORMAL"), "abstract");

        Query query =
                build(
                        new AqpNUCLEUSProcessor()
                                .process(wrap(wrapper, "NUCLEUS", List.of(emptyField, term))));

        assertTrue(matches(query, "abstract", "quasar"));
        assertFalse(matches(query, "title", "quasar"));
    }

    public void testMultitermBuildsARequiredBoostedDisjunctionFromAdsTokens() throws Exception {
        AqpANTLRNode legacy = legacyMultiterm("+title:(orbit quasar)^2", "abstract");
        QueryNode processed = new AqpMULTITERMProcessor().process(legacy);
        assertTrue(processed instanceof ModifierQueryNode);
        assertEquals(
                ModifierQueryNode.Modifier.MOD_REQ, ((ModifierQueryNode) processed).getModifier());

        Query query =
                build(new OrQueryNode(List.of(processed, legacyAtom("title:meteor", "abstract"))));
        for (String term : List.of("orbit", "quasar")) {
            float unboosted = score(new TermQuery(new Term("title", term)), "title", term);
            assertTrue(unboosted > 0f);
            assertEquals(unboosted * 2f, score(query, "title", term), 0.00001f);
        }
        assertFalse(matches(query, "title", "meteor"));
        assertFalse(matches(query, "abstract", "orbit"));
    }

    public void testUnfieldedMultitermKeepsBothAlternativesOnTheDefaultField() throws Exception {
        var node = legacyMultiterm("(orbit quasar)", "abstract");
        Query query = build(new AqpMULTITERMProcessor().process(node));

        assertTrue(matches(query, "abstract", "orbit"));
        assertTrue(matches(query, "abstract", "quasar"));
        assertFalse(matches(query, "abstract", "meteor"));
        assertFalse(matches(query, "title", "orbit"));
    }

    public void testLegacyMultitermWithAFieldMarkerButNoFieldValueUsesTheDefault()
            throws Exception {
        var node = legacyMultiterm("(orbit quasar)", "abstract");
        var emptyField = firstLeaf(parse("placeholder"));
        emptyField.setTokenLabel("FIELD");
        emptyField.setTokenName("FIELD");
        node.add(emptyField);

        Query query = build(new AqpMULTITERMProcessor().process(node));

        assertTrue(matches(query, "abstract", "orbit"));
        assertTrue(matches(query, "abstract", "quasar"));
        assertFalse(matches(query, "title", "quasar"));
    }

    public void testExplicitFieldDecodesItsEscapedNameForBothOperands() throws Exception {
        var field = firstLeaf(parse("placeholder"));
        field.setTokenInput("scope\\:notes");
        var terms =
                new OrQueryNode(
                        List.of(
                                new FieldQueryNode("title", "orbit", 0, 5),
                                new FieldQueryNode("title", "quasar", 6, 12)));
        var node = wrap(parse("orbit"), "FIELD", List.of(field, terms));

        Query query = build(new AqpFIELDProcessor().process(node));

        assertTrue(matches(query, "scope:notes", "orbit"));
        assertTrue(matches(query, "scope:notes", "quasar"));
        assertFalse(matches(query, "title", "quasar"));
    }

    public void testFieldNodeWithNullTokenInputKeepsTheOperandField() throws Exception {
        var field = firstLeaf(parse("placeholder"));
        field.setTokenInput(null);
        var operand = new FieldQueryNode("abstract", "orbit", 0, 5);
        var node = wrap(parse("orbit"), "FIELD", List.of(field, operand));

        assertEquals(
                new TermQuery(new Term("abstract", "orbit")),
                build(new AqpFIELDProcessor().process(node)));
    }

    public void testProhibitedMultitermExcludesEitherMatchingAlternative() throws Exception {
        var node = legacyMultiterm("-title:(orbit quasar)", "abstract");
        Query query =
                build(
                        new OrQueryNode(
                                List.of(
                                        new AqpMULTITERMProcessor().process(node),
                                        legacyAtom("title:meteor", "abstract"))));

        assertTrue(matches(query, "title", "meteor"));
        assertFalse(matches(query, "title", "meteor orbit"));
        assertFalse(matches(query, "title", "meteor quasar"));
    }

    public void testMultivaluePassesThroughNucleusFieldingToAQueryConsumer() throws Exception {
        AqpANTLRNode multivalue = legacyMultivalue("abstract", "orbit", "quasar");
        QueryNode passedThrough = new AqpMULTIVALUEProcessor().process(multivalue);
        assertSame(multivalue, passedThrough);

        AqpANTLRNode syntax = parse("title:placeholder");
        AqpANTLRNode modifier = first(syntax, "MODIFIER");
        AqpANTLRNode field = modifier.getChild("TMODIFIER").getChild("FIELD");
        AqpANTLRNode nucleus =
                wrap(modifier.getChild("TMODIFIER"), "NUCLEUS", List.of(field, passedThrough));
        QueryNode consumed = new AqpNUCLEUSProcessor().process(nucleus);
        assertSame(multivalue, consumed);

        Query disjunction = build(new OrQueryNode(consumed.getChildren()));
        assertTrue(matches(disjunction, "title", "orbit"));
        assertTrue(matches(disjunction, "title", "quasar"));
        assertFalse(matches(disjunction, "abstract", "orbit"));
    }

    private static QueryNode legacyAtom(String source, String defaultField) throws Exception {
        AqpANTLRNode syntax = parse(source);
        AqpANTLRNode modifier = first(syntax, "MODIFIER");
        AqpANTLRNode tmodifier = modifier.getChild("TMODIFIER");
        AqpANTLRNode field = tmodifier.getChild("FIELD");
        AqpANTLRNode normal = first(field, "QNORMAL");
        FieldQueryNode value = fieldValue(normal, defaultField);

        AqpANTLRNode sign = modifierToken(modifier);
        AqpANTLRNode modifierNode;
        if (sign == null) {
            modifierNode = emptyModifier();
        } else {
            modifierNode = wrap(modifier, "MODIFIER", List.of(sign));
        }
        AqpANTLRNode nucleus = wrap(tmodifier, "NUCLEUS", List.of(field, value));
        AqpANTLRNode atom = wrap(syntax, "ATOM", List.of(modifierNode, nucleus));
        QueryNode withNucleus = new AqpNUCLEUSProcessor().process(atom);
        return new AqpATOMProcessor().process(withNucleus);
    }

    private static QueryNode legacyNucleus(String source, String defaultField) throws Exception {
        AqpANTLRNode syntax = parse(source);
        AqpANTLRNode tmodifier = first(syntax, "MODIFIER").getChild("TMODIFIER");
        AqpANTLRNode field = tmodifier.getChild("FIELD");
        FieldQueryNode value = fieldValue(first(field, "QNORMAL"), defaultField);
        return new AqpNUCLEUSProcessor().process(wrap(tmodifier, "NUCLEUS", List.of(field, value)));
    }

    private static AqpANTLRNode legacyMultiterm(String source, String defaultField)
            throws Exception {
        AqpANTLRNode syntax = parse(source);
        AqpANTLRNode modifier = first(syntax, "MODIFIER");
        AqpANTLRNode tmodifier = modifier.getChild("TMODIFIER");
        AqpANTLRNode field = tmodifier.getChild("FIELD");
        AqpANTLRNode boost = tmodifier.getChild("BOOST");
        AqpANTLRNode sign = modifierToken(modifier);

        List<QueryNode> legacyChildren = new ArrayList<>();
        if (sign != null) {
            legacyChildren.add(wrap(modifier, "MODIFIER", List.of(sign)));
        }
        if (field.getChildren().size() > 1) {
            legacyChildren.add(field);
        }
        if (boost != null) {
            var boostValue = (AqpANTLRNode) boost.getChildren().getFirst();
            boostValue.setTokenInput(boostValue.getTokenInput().substring(1));
            legacyChildren.add(wrap(tmodifier, "TMODIFIER", List.of(boost)));
        }

        AqpANTLRNode alternatives = parse("orbit quasar");
        List<QueryNode> values = new ArrayList<>();
        for (QueryNode child : alternatives.getChildren()) {
            values.add(fieldValue(first(child, "QNORMAL"), defaultField));
        }
        legacyChildren.add(wrap(alternatives, "MULTIATOM", values));
        return wrap(syntax, "MULTITERM", legacyChildren);
    }

    private static AqpANTLRNode legacyMultivalue(String defaultField, String... terms)
            throws Exception {
        AqpANTLRNode wrapper = first(parse(terms[0]), "FIELD");
        List<QueryNode> values = new ArrayList<>(terms.length);
        for (String term : terms) {
            values.add(fieldValue(first(parse(term), "QNORMAL"), defaultField));
        }
        return wrap(wrapper, "MULTIVALUE", values);
    }

    private static FieldQueryNode fieldValue(AqpANTLRNode normal, String defaultField)
            throws Exception {
        var config = new AqpStandardQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.DEFAULT_FIELD, defaultField);
        var processor = new AqpAdsabsQNORMALProcessor();
        processor.setQueryConfigHandler(config);
        return (FieldQueryNode) processor.process(normal);
    }

    private static AqpANTLRNode emptyModifier() throws Exception {
        AqpANTLRNode leaf = firstLeaf(parse("placeholder"));
        leaf.setTokenLabel("MODIFIER");
        leaf.setTokenName("MODIFIER");
        return leaf;
    }

    private static AqpANTLRNode modifierToken(AqpANTLRNode modifier) {
        if (modifier.getChildren() != null) {
            for (QueryNode child : modifier.getChildren()) {
                AqpANTLRNode token = (AqpANTLRNode) child;
                if (token.getTokenName().equals("PLUS") || token.getTokenName().equals("MINUS")) {
                    return token;
                }
            }
        }
        return null;
    }

    private static AqpANTLRNode parse(String source) throws Exception {
        return (AqpANTLRNode) new ADSSyntaxParser().parse(source, "");
    }

    private static AqpANTLRNode first(QueryNode node, String label) {
        if (node instanceof AqpANTLRNode antlr && antlr.getTokenLabel().equals(label)) {
            return antlr;
        }
        if (node.getChildren() != null) {
            for (QueryNode child : node.getChildren()) {
                AqpANTLRNode found = first(child, label);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static AqpANTLRNode firstLeaf(QueryNode node) {
        if (node.getChildren() == null || node.getChildren().isEmpty()) {
            return (AqpANTLRNode) node;
        }
        return firstLeaf(node.getChildren().getFirst());
    }

    private static AqpANTLRNode wrap(
            AqpANTLRNode node, String label, List<? extends QueryNode> children) {
        node.setTokenLabel(label);
        node.setTokenName(label);
        node.set(new ArrayList<>(children));
        return node;
    }

    private static Query build(QueryNode node) throws Exception {
        return new AqpAdsabsQueryTreeBuilder().build(node);
    }

    private static boolean matches(Query query, String field, String text) {
        return score(query, field, text) > 0f;
    }

    private static float score(Query query, String field, String text) {
        try (var analyzer = new WhitespaceAnalyzer()) {
            MemoryIndex index = new MemoryIndex();
            index.addField(field, text, analyzer);
            return index.search(query);
        }
    }
}
