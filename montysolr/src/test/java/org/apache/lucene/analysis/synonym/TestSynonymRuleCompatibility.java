package org.apache.lucene.analysis.synonym;

import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.IOException;
import java.io.StringReader;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

@SuppressWarnings("deprecation") // The shipped factory applies these rules with SynonymFilter.
public class TestSynonymRuleCompatibility extends BaseTokenStreamTestCase {
    public void testEscapedSeparatorsAndATrailingBackslashRemainLiteral() throws Exception {
        try (var analyzer = new KeywordAnalyzer()) {
            var parser = new NewSolrSynonymParser(true, false, analyzer);
            String rules =
                    "# not-a-rule=>wrong\n\n"
                            + "alpha\\,prime=>beta\\=>out\n"
                            + "\\#marker=>literal-marker\n"
                            + "trailer=>backslash\\\n"
                            + "orb,orbit\n";
            var reader = new StringReader(rules);
            parser.add(reader);
            expectThrows(IOException.class, reader::read);
            var synonyms = parser.build();

            assertEquals(
                    List.of("beta=>out"), rewrite(synonyms, new KeywordTokenizer(), "alpha,prime"));
            assertEquals(
                    List.of("literal-marker"),
                    rewrite(synonyms, new KeywordTokenizer(), "#marker"));
            assertEquals(
                    List.of("backslash\\"), rewrite(synonyms, new KeywordTokenizer(), "trailer"));
            assertEquals(List.of("orb"), rewrite(synonyms, new KeywordTokenizer(), "orbit"));
            assertEquals(
                    List.of("# not-a-rule"),
                    rewrite(synonyms, new KeywordTokenizer(), "# not-a-rule"));
        }
    }

    public void testPairedBackslashesDecodeToOneLiteralBackslashOnBothSides() throws Exception {
        try (var analyzer = new KeywordAnalyzer()) {
            var parser = new NewSolrSynonymParser(true, false, analyzer);
            parser.add(new StringReader("catalog\\\\draft=>archive\\\\published\n"));
            var synonyms = parser.build();

            assertEquals(
                    List.of("archive\\published"),
                    rewrite(synonyms, new KeywordTokenizer(), "catalog\\draft"));
            assertEquals(
                    List.of("catalog\\\\draft"),
                    rewrite(synonyms, new KeywordTokenizer(), "catalog\\\\draft"));
        }
    }

    public void testMultipleUnescapedArrowsReportTheInvalidLineAndCloseTheReader()
            throws Exception {
        try (var analyzer = new KeywordAnalyzer()) {
            var parser = new NewSolrSynonymParser(true, false, analyzer);
            var reader = new StringReader("# header\nalpha=>beta=>gamma\n");
            ParseException error = expectThrows(ParseException.class, () -> parser.add(reader));
            assertTrue(error.getMessage(), error.getMessage().contains("line 2"));
            expectThrows(IOException.class, reader::read);
        }
    }

    public void testAcronymAliasesAddCasePreservingMatchesOnlyAtTheLetterThreshold()
            throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var builder =
                    new NewSynonymFilterFactory.BestEffortIgnoreCaseSelectively(new HashMap<>());
            var parser = builder.getParser(analyzer);
            parser.add(
                    new StringReader(
                            "JWST image=>webb\nIR camera=>infrared\n"
                                    + "X Ray=>singleinitial\nIr telescope=>mixedcase\nNova=>astral\n"));
            var synonyms = parser.build();

            assertTrue(rewrite(synonyms, new WhitespaceTokenizer(), "JWST image").contains("webb"));
            assertTrue(rewrite(synonyms, new WhitespaceTokenizer(), "jwst image").contains("webb"));
            assertTrue(
                    rewrite(synonyms, new WhitespaceTokenizer(), "IR camera").contains("infrared"));
            assertTrue(
                    rewrite(synonyms, new WhitespaceTokenizer(), "ir camera").contains("infrared"));
            assertTrue(
                    rewrite(synonyms, new WhitespaceTokenizer(), "x ray")
                            .contains("singleinitial"));
            assertEquals(
                    List.of("X", "Ray"), rewrite(synonyms, new WhitespaceTokenizer(), "X Ray"));
            assertEquals(
                    List.of("Ir", "telescope"),
                    rewrite(synonyms, new WhitespaceTokenizer(), "Ir telescope"));
            assertEquals(List.of("astral"), rewrite(synonyms, new WhitespaceTokenizer(), "Nova"));
        }
    }

    public void testBestEffortRetainsMultiwordSourceTermsButReplacesASingleWord() throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var parser =
                    new NewSynonymFilterFactory.BestEffort(new HashMap<>()).getParser(analyzer);
            parser.add(new StringReader("planet=>exoplanet\nred giant=>giant star\n"));
            var map = parser.build();

            assertEquals(List.of("exoplanet"), rewrite(map, new WhitespaceTokenizer(), "planet"));
            var terms = rewrite(map, new WhitespaceTokenizer(), "red giant");
            terms.sort(null);
            assertEquals(List.of("giant", "giant star", "red"), terms);
        }
    }

    private static List<String> rewrite(SynonymMap synonyms, Tokenizer tokenizer, String text)
            throws IOException {
        tokenizer.setReader(new StringReader(text));
        try (var filter = new SynonymFilter(tokenizer, synonyms, false)) {
            var term = filter.addAttribute(CharTermAttribute.class);
            var rewritten = new ArrayList<String>();
            filter.reset();
            while (filter.incrementToken()) {
                rewritten.add(term.toString());
            }
            filter.end();
            return rewritten;
        }
    }
}
