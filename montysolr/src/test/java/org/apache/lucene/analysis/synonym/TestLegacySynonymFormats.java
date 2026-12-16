package org.apache.lucene.analysis.synonym;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.IOException;
import java.io.StringReader;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.List;

public class TestLegacySynonymFormats extends BaseTokenStreamTestCase {
    public void testWordnetFlushesEachSynsetIncludingTheFinalOne() throws Exception {
        var map =
                wordnet(
                        true,
                        rule(1, "red") + rule(1, "scarlet") + rule(2, "blue") + rule(2, "azure"));

        assertEquals(List.of("red", "scarlet"), terms(map, "scarlet"));
        assertEquals(List.of("azure", "blue"), terms(map, "blue"));
        assertEquals(List.of("unrelated"), terms(map, "unrelated"));
    }

    public void testWordnetCanonicalizesAliasesAndDecodesApostrophes() throws Exception {
        var map = wordnet(false, rule(1, "O''Brien") + rule(1, "alias") + rule(2, "single"));

        assertEquals(List.of("O'Brien"), terms(map, "alias"));
        assertEquals(List.of("O'Brien"), terms(map, "O'Brien"));
        assertEquals(List.of("single"), terms(map, "single"));
    }

    public void testWordnetDoesNotMarkSingletonSynsetsAsSynonyms() throws Exception {
        var map =
                wordnet(
                        false,
                        rule(1, "first-singleton")
                                + rule(2, "red")
                                + rule(2, "scarlet")
                                + rule(3, "last-singleton"));

        assertEquals(List.of(TypeAttribute.DEFAULT_TYPE), types(map, "first-singleton"));
        assertEquals(List.of(SynonymGraphFilter.TYPE_SYNONYM), types(map, "scarlet"));
        assertEquals(List.of(TypeAttribute.DEFAULT_TYPE), types(map, "last-singleton"));
    }

    public void testWordnetKeepsAllAliasesInALargeSynset() throws Exception {
        List<String> aliases = List.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j");
        var source = new StringBuilder();
        aliases.forEach(alias -> source.append(rule(1, alias)));
        assertEquals(aliases, terms(wordnet(true, source.toString()), "j"));
    }

    public void testWordnetRejectsAnAnalyzedTermWithNoTokens() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = new NewWordnetSynonymParser(true, true, analyzer);
            expectThrows(ParseException.class, () -> parser.parse(new StringReader(rule(1, " "))));
        }
    }

    public void testSemicolonExpandsAllExplicitInputsToAllOutputs() throws Exception {
        var map = semicolon(false, "# source comment\n\n old ; ancient => new ; fresh\n");
        assertEquals(List.of("fresh", "new"), terms(map, "ancient"));
        assertEquals(List.of("fresh", "new"), terms(map, "old"));
        assertEquals(List.of("new"), terms(map, "new"));
    }

    public void testSemicolonCommentCannotInstallAnExplicitMapping() throws Exception {
        var map =
                semicolon(false, "# retired nickname => deprecated\nactive nickname => current\n");

        assertEquals(List.of("current"), terms(map, "active nickname"));
        assertEquals(List.of("#", "nickname", "retired"), terms(map, "# retired nickname"));
    }

    public void testSemicolonEquivalenceCanExpandOrCanonicalize() throws Exception {
        assertEquals(
                List.of("azure", "blue", "indigo"),
                terms(semicolon(true, "blue;azure;indigo"), "indigo"));
        assertEquals(List.of("blue"), terms(semicolon(false, "blue;azure;indigo"), "indigo"));
    }

    public void testEscapedRuleSeparatorsAreNotSplitIntoAdditionalInputs() throws Exception {
        var map = semicolon(false, "left\\;right => combined\nx\\=>y => literal\n");
        assertEquals(List.of("combined"), terms(map, "left\\;right"));
        assertEquals(List.of("left"), terms(map, "left"));
        assertEquals(List.of("literal"), terms(map, "x\\=>y"));
    }

    public void testSemicolonIgnoresEmptyAliasesAroundAnExplicitMapping() throws Exception {
        var map = semicolon(false, ";left;;right;=>;combined;\n");
        assertEquals(List.of("combined"), terms(map, "left"));
        assertEquals(List.of("combined"), terms(map, "right"));
    }

    public void testSemicolonRetainsABackslashAtTheEndOfTheLastRule() throws Exception {
        var map = semicolon(false, "alias => literal\\");
        assertEquals(List.of("literal\\"), terms(map, "alias"));
    }

    public void testParsersCloseSuppliedReadersOnSuccessAndFailure() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var wordnet = new NewWordnetSynonymParser(true, true, analyzer);
            var goodWordnet = new StringReader(rule(1, "valid"));
            wordnet.parse(goodWordnet);
            expectThrows(IOException.class, goodWordnet::read);
            var badWordnet = new StringReader(rule(1, " "));
            expectThrows(ParseException.class, () -> wordnet.parse(badWordnet));
            expectThrows(IOException.class, badWordnet::read);

            var semicolon = new NewSemicolonSynonymParser(true, true, analyzer);
            var goodSemicolon = new StringReader("a;b");
            semicolon.add(goodSemicolon);
            expectThrows(IOException.class, goodSemicolon::read);
            var badSemicolon = new StringReader("a=>b=>c");
            expectThrows(ParseException.class, () -> semicolon.add(badSemicolon));
            expectThrows(IOException.class, badSemicolon::read);
        }
    }

    public void testSemicolonRejectsAmbiguousMappings() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = new NewSemicolonSynonymParser(true, true, analyzer);
            expectThrows(ParseException.class, () -> parser.add(new StringReader("a=>b=>c")));
        }
    }

    private static String rule(int id, String term) {
        return "s(" + (100000000 + id) + ",1,'" + term + "',n,1,0).\n";
    }

    private static SynonymMap wordnet(boolean expand, String source) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = new NewWordnetSynonymParser(true, expand, analyzer);
            parser.parse(new StringReader(source));
            return parser.build();
        }
    }

    private static SynonymMap semicolon(boolean expand, String source) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser = new NewSemicolonSynonymParser(true, expand, analyzer);
            parser.add(new StringReader(source));
            return parser.build();
        }
    }

    private static List<String> types(SynonymMap map, String input) throws Exception {
        var tokenizer = new WhitespaceTokenizer();
        tokenizer.setReader(new StringReader(input));
        try (var stream = new SynonymGraphFilter(tokenizer, map, false)) {
            var type = stream.addAttribute(TypeAttribute.class);
            var types = new ArrayList<String>();
            stream.reset();
            while (stream.incrementToken()) {
                types.add(type.type());
            }
            stream.end();
            return types;
        }
    }

    private static List<String> terms(SynonymMap map, String input) throws Exception {
        var tokenizer = new WhitespaceTokenizer();
        tokenizer.setReader(new StringReader(input));
        try (var stream = new SynonymGraphFilter(tokenizer, map, false)) {
            var term = stream.addAttribute(CharTermAttribute.class);
            var terms = new ArrayList<String>();
            stream.reset();
            while (stream.incrementToken()) {
                terms.add(term.toString());
            }
            stream.end();
            terms.sort(null);
            return terms;
        }
    }
}
