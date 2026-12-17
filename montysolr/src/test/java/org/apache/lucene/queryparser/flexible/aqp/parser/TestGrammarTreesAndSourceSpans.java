package org.apache.lucene.queryparser.flexible.aqp.parser;

import org.antlr.runtime.CommonToken;
import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.Token;
import org.antlr.runtime.TokenSource;
import org.antlr.runtime.tree.CommonTree;
import org.apache.lucene.queryparser.flexible.core.QueryNodeParseException;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.apache.lucene.queryparser.flexible.aqp.parser.GrammarTestStreams.grammarInput;
import static org.apache.lucene.queryparser.flexible.aqp.parser.GrammarTestStreams.parserTokens;

public class TestGrammarTreesAndSourceSpans extends LuceneTestCase {

    public void testExtendedLexerOperatorBoundariesAndSpans() {
        String input =
                "Alpha && beta OR andromeda NEAR12 gamma^2.5~0.8 NOTable !negative -positive NOT z";
        List<String> expected =
                Arrays.asList(
                        "TERM_NORMAL:Alpha@0-4",
                        "AND:&&@6-7",
                        "TERM_NORMAL:beta@9-12",
                        "OR:OR@14-15",
                        "TERM_NORMAL:andromeda@17-25",
                        "NEAR:NEAR12@27-32",
                        "TERM_NORMAL:gamma@34-38",
                        "CARAT:^2.5@39-42",
                        "TILDE:~0.8@43-46",
                        "TERM_NORMAL:NOTable@48-54",
                        "MINUS:!@56-56",
                        "TERM_NORMAL:negative@57-64",
                        "MINUS:-@66-66",
                        "TERM_NORMAL:positive@67-74",
                        "NOT:NOT@76-78",
                        "TERM_NORMAL:z@80-80");
        ExtendedLuceneGrammarLexer lexer = new ExtendedLuceneGrammarLexer(grammarInput(input));

        assertEquals(expected, visibleTokens(lexer, ExtendedLuceneGrammarParser.tokenNames));

        String operators = "AND && and OR || or NOT NEAR7";
        ExtendedLuceneGrammarLexer operatorLexer =
                new ExtendedLuceneGrammarLexer(grammarInput(operators));
        assertEquals(
                Arrays.asList(
                        "AND:AND@0-2",
                        "AND:&&@4-5",
                        "AND:and@7-9",
                        "OR:OR@11-12",
                        "OR:||@14-15",
                        "OR:or@17-18",
                        "NOT:NOT@20-22",
                        "NEAR:NEAR7@24-28"),
                visibleTokens(operatorLexer, ExtendedLuceneGrammarParser.tokenNames));
    }

    public void testWildcardLexingDistinguishesEscapesAndTermCharacters() {
        String input = "*a+b-c? foo\\*bar x*y?z ? w";
        List<String> expected =
                Arrays.asList(
                        "TERM_TRUNCATED:*a+b-c?@0-6",
                        "TERM_NORMAL:foo\\*bar@8-15",
                        "TERM_TRUNCATED:x*y?z@17-21",
                        "QMARK:?@23-23",
                        "TERM_NORMAL:w@25-25");

        ExtendedLuceneGrammarLexer extended = new ExtendedLuceneGrammarLexer(grammarInput(input));
        StandardLuceneGrammarLexer standard = new StandardLuceneGrammarLexer(grammarInput(input));
        assertEquals(expected, visibleTokens(extended, ExtendedLuceneGrammarParser.tokenNames));
        assertEquals(expected, visibleTokens(standard, StandardLuceneGrammarParser.tokenNames));
    }

    public void testExtendedParserOperatorPrecedenceRangesAndFieldGroups() throws Exception {
        assertEquals(
                "(DEFOP (OR (AND (MODIFIER (TMODIFIER (FIELD (QNORMAL alpha)))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL beta))))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL gamma))))))",
                parseExtended("alpha AND beta OR gamma", true));
        assertEquals(
                "(DEFOP (NEAR5 (MODIFIER (TMODIFIER (FIELD (QNORMAL alpha)))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL beta))))))",
                parseExtended("alpha NEAR5 beta", true));
        assertEquals(
                "(MODIFIER (TMODIFIER (FIELD title (QRANGEIN (QNORMAL a) " + "(QANYTHING *)))))",
                parseExtended("title:[a TO *]", false));
        assertEquals(
                "(CLAUSE (MODIFIER (TMODIFIER (FIELD field (DEFOP "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL one)))) "
                        + "(MODIFIER + (TMODIFIER (FIELD (QNORMAL two)))) "
                        + "(MODIFIER - (TMODIFIER (FIELD (QNORMAL three)))))))))",
                parseExtended("field:(one +two -three)", false));
    }

    public void testExtendedParserModifierAndParenthesizedClauseShapes() throws Exception {
        assertExtendedAtom(
                "+title:alpha", "(MODIFIER + (TMODIFIER (FIELD title (QNORMAL alpha))))");
        assertExtendedAtom(
                "-title:alpha^2",
                "(MODIFIER - (TMODIFIER (BOOST ^2) FUZZY (FIELD title (QNORMAL alpha))))");
        assertEquals(
                "(DEFOP (CLAUSE (MODIFIER - (TMODIFIER (DEFOP (OR "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL alpha)))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL beta))))))))))",
                parseExtended("-(alpha OR beta)", true));
        assertEquals(
                "(DEFOP (OR (MODIFIER (TMODIFIER (FIELD (QNORMAL alpha)))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL beta))))))",
                parseExtended("(alpha OR beta)", true));
        assertEquals(
                "(DEFOP (CLAUSE (MODIFIER (TMODIFIER (BOOST ^2) FUZZY "
                        + "(DEFOP (OR (MODIFIER (TMODIFIER (FIELD (QNORMAL alpha)))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL beta))))))))))",
                parseExtended("(alpha OR beta)^2", true));
        assertEquals(
                "(DEFOP (NOT (MODIFIER (TMODIFIER (FIELD (QNORMAL alpha)))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL beta))))))",
                parseExtended("alpha NOT beta", true));
    }

    public void testExtendedFieldWildcardIsNotTheMatchAllAtom() throws Exception {
        assertExtendedAtom("title:*", "(MODIFIER (TMODIFIER (FIELD title (QTRUNCATED *))))");
        assertExtendedAtom("*:*", "(MODIFIER (TMODIFIER (FIELD (QANYTHING *))))");
    }

    public void testExtendedBareModifiersDoNotConsumeTheFollowingClause() throws Exception {
        String query = "title:alpha~ beta^ gamma";
        CommonTokenStream tokens =
                parserTokens(new ExtendedLuceneGrammarLexer(grammarInput(query)), query);
        ExtendedLuceneGrammarParser parser = new ExtendedLuceneGrammarParser(tokens);
        CommonTree root = (CommonTree) parser.mainQ().getTree();

        assertEquals(0, parser.getNumberOfSyntaxErrors());
        assertEquals(3, root.getChildCount());
        assertSpan("title:alpha~", tokens, (CommonTree) root.getChild(0));
        assertSpan("beta^", tokens, (CommonTree) root.getChild(1));
        assertSpan("gamma", tokens, (CommonTree) root.getChild(2));
    }

    public void testExtendedParserKeepsBothExplicitTermModifiers() throws Exception {
        assertExtendedAtom(
                "roam~0.8^2",
                "(MODIFIER (TMODIFIER (BOOST ^2) (FUZZY ~0.8) (FIELD (QNORMAL roam))))");
        assertExtendedAtom(
                "roam^2~0.8",
                "(MODIFIER (TMODIFIER (BOOST ^2) (FUZZY ~0.8) (FIELD (QNORMAL roam))))");
    }

    public void testExtendedParserRangeShapesAndSourceSpans() throws Exception {
        assertExtendedAtom(
                "title:[alpha TO omega]",
                "(MODIFIER (TMODIFIER (FIELD title "
                        + "(QRANGEIN (QNORMAL alpha) (QNORMAL omega)))))");
        assertExtendedAtom(
                "title:[alpha]",
                "(MODIFIER (TMODIFIER (FIELD title "
                        + "(QRANGEIN (QNORMAL alpha) (QANYTHING *)))))");
        assertExtendedAtom(
                "title:[alpha omega]",
                "(MODIFIER (TMODIFIER (FIELD title "
                        + "(QRANGEIN (QNORMAL alpha) (QNORMAL omega)))))");
        assertExtendedAtom(
                "title:[* TO omega*]",
                "(MODIFIER (TMODIFIER (FIELD title "
                        + "(QRANGEIN (QANYTHING *) (QTRUNCATED omega*)))))");
        assertExtendedAtom(
                "title:{\"alpha\" \"omega*\"}",
                "(MODIFIER (TMODIFIER (FIELD title "
                        + "(QRANGEEX (QPHRASE \"alpha\") (QPHRASETRUNC \"omega*\")))))");
    }

    public void testAdsRegexAndIdentifierAreDistinctFromAnalyzedText() throws Exception {
        assertAdsAtom(
                "title:/gal[a-z]+/", "(MODIFIER (TMODIFIER (FIELD title (QREGEX /gal[a-z]+/))))");
        assertAdsAtom(
                "arXiv:1012.5859", "(MODIFIER (TMODIFIER (FIELD (QIDENTIFIER arxiv 1012.5859))))");
    }

    public void testAdsExactFieldPhraseRetainsBoostFuzzyAndNegation() throws Exception {
        assertAdsAtom(
                "-title:=\"alpha beta\"^2~1",
                "(MODIFIER - (TMODIFIER (BOOST ^2) (FUZZY ~1) "
                        + "(FIELD title (MODIFIER = (QPHRASE \"alpha beta\")))))");
    }

    public void testAdsFieldGroupKeepsItsModifiersOutsideBothOperands() throws Exception {
        assertAdsAtom(
                "title:(alpha beta)^2",
                "(MODIFIER (TMODIFIER (BOOST ^2) FUZZY (FIELD title (CLAUSE (DEFOP "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL alpha)))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL beta)))))))))");
    }

    public void testAdsParserModifiedEqualityAndRangeShapes() throws Exception {
        assertAdsAtom(
                "+title:=exact",
                "(MODIFIER + (TMODIFIER (FIELD title (MODIFIER = (QNORMAL exact)))))");
        assertAdsAtom(
                "title:[alpha TO omega]",
                "(MODIFIER (TMODIFIER (FIELD title "
                        + "(QRANGEIN (QNORMAL alpha) (QNORMAL omega)))))");
        assertAdsAtom(
                "title:[\"alpha\" omega*]",
                "(MODIFIER (TMODIFIER (FIELD title "
                        + "(QRANGEIN (QPHRASE \"alpha\") (QTRUNCATED omega*)))))");
        assertAdsAtom(
                "title:[* TO omega]",
                "(MODIFIER (TMODIFIER (FIELD title "
                        + "(QRANGEIN (QANYTHING *) (QNORMAL omega)))))");
    }

    public void testExtendedParserRejectsRangeEndingWithAnExplicitSeparator() throws Exception {
        String query = "title:[alpha TO]";

        ExtendedLuceneGrammarSyntaxParser extended = new ExtendedLuceneGrammarSyntaxParser();
        try {
            extended.parseTokenStream(
                    parserTokens(new ExtendedLuceneGrammarLexer(grammarInput(query)), query),
                    query,
                    "title");
            fail("Expected an incomplete extended range to be rejected");
        } catch (QueryNodeParseException expected) {
            // A range with an explicit TO separator must provide its upper bound.
        }
    }

    public void testExtendedParserRejectsIncompleteFieldGroup() throws Exception {
        ExtendedLuceneGrammarSyntaxParser syntaxParser = new ExtendedLuceneGrammarSyntaxParser();
        String query = "field:(one";
        try {
            syntaxParser.parseTokenStream(syntaxParser.getTokenStream(query), query, "field");
            fail("Expected an incomplete field group to be rejected");
        } catch (QueryNodeParseException expected) {
            // The grammar wrapper turns recovered ANTLR syntax errors into parse errors.
        }
    }

    public void testAdsParserPreservesAuthorDateEqualityAndGroupShapes() throws Exception {
        assertEquals(
                "(DEFOP (MODIFIER (TMODIFIER (FIELD author (QPHRASE \"A Einstein\")))))",
                parseAds("author:\"A Einstein\"", true));
        assertEquals(
                "(DEFOP (MODIFIER (TMODIFIER (FIELD (QDATE 2011-2012)))))",
                parseAds("2011-2012", true));
        assertEquals(
                "(DEFOP (OR (AND (MODIFIER (TMODIFIER (FIELD (QNORMAL a)))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL b))))) "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL c))))))",
                parseAds("a AND b OR c", true));
        assertEquals(
                "(DEFOP (MODIFIER (TMODIFIER (FIELD title (MODIFIER = " + "(QNORMAL exact))))))",
                parseAds("title:=exact", true));
        assertEquals(
                "(MODIFIER (TMODIFIER (FIELD field (CLAUSE (DEFOP "
                        + "(MODIFIER (TMODIFIER (FIELD (QNORMAL one)))) "
                        + "(MODIFIER + (TMODIFIER (FIELD (QNORMAL two)))) "
                        + "(MODIFIER - (TMODIFIER (FIELD (QNORMAL three)))))))))",
                parseAds("field:(one +two -three)", false));
    }

    public void testExtendedAstRetainsTheSourceOfEachDisjunctionOperand() throws Exception {
        String query = "title:[a TO *] OR title:\"beta gamma\"";
        CommonTokenStream tokens =
                parserTokens(new ExtendedLuceneGrammarLexer(grammarInput(query)), query);
        ExtendedLuceneGrammarParser parser = new ExtendedLuceneGrammarParser(tokens);
        CommonTree root = (CommonTree) parser.mainQ().getTree();
        CommonTree disjunction = (CommonTree) root.getChild(0);

        assertEquals("OR", disjunction.getText());
        assertSpan(query, tokens, root);
        assertSpan("title:[a TO *]", tokens, (CommonTree) disjunction.getChild(0));
        assertSpan("title:\"beta gamma\"", tokens, (CommonTree) disjunction.getChild(1));
    }

    public void testAdsAstRetainsExactFieldAndQuotedAuthorSource() throws Exception {
        String query = "title:=exact author:\"Doe, Jane\"";
        CommonTokenStream tokens = parserTokens(new ADSLexer(grammarInput(query)), query);
        ADSParser parser = new ADSParser(tokens);
        CommonTree root = (CommonTree) parser.mainQ().getTree();

        assertSpan(query, tokens, root);
        assertSpan("title:=exact", tokens, (CommonTree) root.getChild(0));
        assertSpan("author:\"Doe, Jane\"", tokens, (CommonTree) root.getChild(1));
    }

    private static void assertSpan(String expected, CommonTokenStream tokens, CommonTree node) {
        assertTrue("missing start token for " + node, node.getTokenStartIndex() >= 0);
        assertTrue(
                "missing end token for " + node,
                node.getTokenStopIndex() >= node.getTokenStartIndex());
        assertEquals(
                expected, tokens.toString(node.getTokenStartIndex(), node.getTokenStopIndex()));
    }

    private static List<String> visibleTokens(TokenSource lexer, String[] tokenNames) {
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        tokens.fill();
        List<String> visible = new ArrayList<>();
        for (Token token : tokens.getTokens()) {
            if (token.getType() != Token.EOF && token.getChannel() == Token.DEFAULT_CHANNEL) {
                CommonToken located = (CommonToken) token;
                visible.add(
                        tokenNames[token.getType()]
                                + ":"
                                + token.getText()
                                + "@"
                                + located.getStartIndex()
                                + "-"
                                + located.getStopIndex());
            }
        }
        return visible;
    }

    private static void assertExtendedAtom(String query, String expected) throws Exception {
        CommonTokenStream tokens =
                parserTokens(new ExtendedLuceneGrammarLexer(grammarInput(query)), query);
        ExtendedLuceneGrammarParser parser = new ExtendedLuceneGrammarParser(tokens);
        CommonTree atom = (CommonTree) parser.atom().getTree();

        assertEquals(0, parser.getNumberOfSyntaxErrors());
        assertEquals(expected, atom.toStringTree());
        assertSpan(query, tokens, atom);
    }

    private static void assertAdsAtom(String query, String expected) throws Exception {
        CommonTokenStream tokens = parserTokens(new ADSLexer(grammarInput(query)), query);
        ADSParser parser = new ADSParser(tokens);
        CommonTree atom = (CommonTree) parser.atom().getTree();

        assertEquals(0, parser.getNumberOfSyntaxErrors());
        assertEquals(expected, atom.toStringTree());
        assertSpan(query, tokens, atom);
    }

    private static String parseExtended(String query, boolean main) throws Exception {
        ExtendedLuceneGrammarLexer lexer = new ExtendedLuceneGrammarLexer(grammarInput(query));
        ExtendedLuceneGrammarParser parser =
                new ExtendedLuceneGrammarParser(parserTokens(lexer, query));
        CommonTree tree =
                main ? (CommonTree) parser.mainQ().getTree() : (CommonTree) parser.atom().getTree();
        assertEquals(0, parser.getNumberOfSyntaxErrors());
        return tree.toStringTree();
    }

    private static String parseAds(String query, boolean main) throws Exception {
        ADSLexer lexer = new ADSLexer(grammarInput(query));
        ADSParser parser = new ADSParser(parserTokens(lexer, query));
        CommonTree tree =
                main ? (CommonTree) parser.mainQ().getTree() : (CommonTree) parser.atom().getTree();
        assertEquals(0, parser.getNumberOfSyntaxErrors());
        return tree.toStringTree();
    }
}
