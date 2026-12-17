package org.apache.solr.analysis.author;

import monty.solr.util.MontySolrAbstractLuceneTestCase;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.miscellaneous.LimitTokenCountFilter;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;

import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TestPythonicAuthorNormalizeFilter extends MontySolrAbstractLuceneTestCase {
    public void testRejectsAnUnknownNameOrderOption() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new PythonicAuthorNormalizeFilterFactory(
                                        new HashMap<>(Map.of("nameOrder", "familyFirst"))));
        assertTrue(error.getMessage(), error.getMessage().contains("nameOrder"));
    }

    public void test() throws Exception {

        compare("Ringo Starr", "Ringo Starr,", "Starr, Ringo");
        compare("W K H Panofsky", "W K H Panofsky,", "Panofsky, W K H");
        compare("Ibanez y Gracia, Maria Luisa, II, (ed.)", "Ibanez y Gracia, Maria Luisa, II, (ed.)", "Ibanez y Gracia, Maria Luisa");
        compare("Ibanez y Gracia, Maria Luisa, II., ed.", "Ibanez y Gracia, Maria Luisa, II., ed.", "Ibanez y Gracia, Maria Luisa");
        compare("Epstein, Brian, The Fifth Beatle", "Epstein, Brian, The Fifth Beatle", "Epstein, Brian");
        compare("Michael Edward Peskin", "Michael Edward Peskin,", "Peskin, Michael Edward");
        compare("M.E. Peskin", "M.E. Peskin,", "Peskin, M. E.");
        compare("M.E.Peskin", "M.E.Peskin,", "Peskin., M. E."); // Retain the parser's trailing-period behavior.
        compare("Ronaldo", "Ronaldo,");
        compare("Cantina Octavia Jones-Smith", "Cantina Octavia Jones-Smith,", "Jones-Smith, Cantina Octavia");
        compare("Jean-Luc Picard", "Jean-Luc Picard,", "Picard, Jean-Luc");
        compare("Jean Luc Picard", "Jean Luc Picard,", "Picard, Jean Luc");
        compare("Jean Luc de Picard", "Jean Luc de Picard,", "de Picard, Jean Luc");
        compare("Juan Q. Xavier Velasquez y Garcia, Jr.", "Juan Q. Xavier Velasquez y Garcia, Jr.", "Velasquez y Garcia, Juan Q. Xavier");
        compare("Jean-Luc Picard;Jean Luc de Picardie", "Jean-Luc Picard,", "Picard, Jean-Luc", "Jean Luc de Picardie,", "de Picardie, Jean Luc");
        compare("Pinilla-Alonso", "Pinilla-Alonso,");
        compare("Pinilla Alonso,", "Pinilla Alonso,");
        compare("Pinilla-Alonso, Brava", "Pinilla-Alonso, Brava");

        compare("purpose of this review is to bridge the gap between", "purpose of this review is to bridge the gap between,", "between, purpose of this review is to bridge the gap");
        compare("o' sullivan", "o'sullivan,");
        compare("o'sullivan", "o'sullivan,");
        compare("o' john o'sullivan", "o' john o'sullivan,", "o'sullivan, o'john");
        compare("o' john, o'sullivan", "o'john, o'sullivan");
        compare("Joachim von Lubow", "Joachim von Lubow,", "von Lubow, Joachim");
        compare("Gerard 't Hooft", "Gerard 't Hooft,", "'t Hooft, Gerard");
        compare("Pieter J. in 't Veld", "Pieter J. in 't Veld,", "'t Veld, Pieter J. in");
        compare("first", "first,");
        compare("first;james", "first,", "james,");
        compare("james; first; foo", "james,", "first,", "foo,");
        compare("V Maestro", "V Maestro,", "Maestro, V");
        compare("Maestro, V", "Maestro, V");
        compare("Maestro, J", "Maestro, J");
        compare("J Maestro", "J Maestro,", "Maestro, J");
        compare("Alves de Oliveira", "Alves de Oliveira,", "de Oliveira, Alves");

        // #16 github: honorifics, when the only thing we have, should be treated as surnames
        compare("goodman", "goodman,");
        compare("alissa goodman", "alissa goodman,", "goodman, alissa");

    }

    public void testAnalyzerReuseAfterRejectedLongAuthor() throws Exception {
        Analyzer analyzer = new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                KeywordTokenizer tokenizer = new KeywordTokenizer();
                TokenStream normalized = new PythonicAuthorNormalizerFilter(tokenizer);
                return new TokenStreamComponents(tokenizer,
                        new AuthorDetectAndIgnoreFilter(normalized, 6));
            }
        };

        try {
            assertEquals(0, collect(analyzer,
                    "purpose of this review is to bridge the gap between").size());

            ArrayList<String> actual = collect(analyzer, "Boser, S");
            assertEquals(1, actual.size());
            assertEquals("Boser, S", actual.get(0));
        } finally {
            analyzer.close();
        }
    }

    public void testWildcardAuthorAndNormalizedAliasesKeepTheirOwnSourcePayloads()
            throws Exception {
        try (var analyzer = authorAnalyzer(false)) {
            assertEquals(
                    List.of(
                            new NameToken("Maestro, J?", "Maestro, J?", AuthorUtils.AUTHOR_INPUT),
                            new NameToken("Ringo Starr,", "Ringo Starr,", AuthorUtils.AUTHOR_INPUT),
                            new NameToken(
                                    "Starr, Ringo", "Ringo Starr,", AuthorUtils.AUTHOR_INPUT)),
                    names(analyzer, "Maestro, J?;Ringo Starr"));
        }
    }

    public void testWildcardWithoutCommaKeepsItsSearchTermAndCanonicalSource() throws Exception {
        try (var analyzer = authorAnalyzer(false)) {
            assertEquals(
                    List.of(new NameToken("Mae*", "Mae*,", AuthorUtils.AUTHOR_INPUT)),
                    names(analyzer, "Mae*"));
        }
    }

    public void testWildcardsInsideNaturalOrderAuthorsDoNotCreateReorderedAliases()
            throws Exception {
        try (var analyzer = authorAnalyzer(false)) {
            assertEquals(
                    List.of(
                            new NameToken("John Sm*th", "John Sm*th,", AuthorUtils.AUTHOR_INPUT),
                            new NameToken("John Sm?th", "John Sm?th,", AuthorUtils.AUTHOR_INPUT)),
                    names(analyzer, "John Sm*th;John Sm?th"));
        }
    }

    public void testBlankMiddleEntryDoesNotBorrowThePrecedingAuthorsNormalizedName()
            throws Exception {
        try (var analyzer = authorAnalyzer(false)) {
            assertEquals(
                    List.of(
                            new NameToken("Ringo Starr,", "Ringo Starr,", AuthorUtils.AUTHOR_INPUT),
                            new NameToken("Starr, Ringo", "Ringo Starr,", AuthorUtils.AUTHOR_INPUT),
                            new NameToken("", ",", AuthorUtils.AUTHOR_INPUT),
                            new NameToken("Maestro, J", "Maestro, J", AuthorUtils.AUTHOR_INPUT)),
                    names(analyzer, "Ringo Starr;;Maestro, J"));
        }
    }

    public void testNameWithFirstAndMiddleButNoSurnameIsRejected() throws Exception {
        try (var analyzer = authorAnalyzer(false)) {
            // The title before the two suffixes prevents the parser from recovering a surname.
            assertEquals(List.of(), names(analyzer, "John Paul Dr Jr, Sr"));
            assertEquals(
                    List.of(new NameToken("Maestro, J", "Maestro, J", AuthorUtils.AUTHOR_INPUT)),
                    names(analyzer, "Maestro, J"));
        }
    }

    public void testSeparatorsWithoutAuthorTextProduceNoNames() throws Exception {
        try (var analyzer = authorAnalyzer(false)) {
            assertEquals(List.of(), names(analyzer, ";;"));
        }
    }

    public void testReusedAnalyzerDoesNotEmitBufferedNamesFromAnEarlierLimitedStream()
            throws Exception {
        try (var analyzer = authorAnalyzer(true)) {
            assertEquals(
                    List.of(
                            new NameToken(
                                    "Ringo Starr,", "Ringo Starr,", AuthorUtils.AUTHOR_INPUT)),
                    names(analyzer, "Ringo Starr;Jean Luc Picard"));
            assertEquals(
                    List.of(new NameToken("Boser, S", "Boser, S", AuthorUtils.AUTHOR_INPUT)),
                    names(analyzer, "Boser, S"));
        }
    }

    private static Analyzer authorAnalyzer(boolean limit) {
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                var tokenizer = new KeywordTokenizer();
                TokenStream normalized = new PythonicAuthorNormalizerFilter(tokenizer);
                return new TokenStreamComponents(
                        tokenizer,
                        limit ? new LimitTokenCountFilter(normalized, 1, false) : normalized);
            }
        };
    }

    private static List<NameToken> names(Analyzer analyzer, String input) throws Exception {
        List<NameToken> tokens = new ArrayList<>();
        try (var stream = analyzer.tokenStream("author", input)) {
            var terms = stream.addAttribute(CharTermAttribute.class);
            var payload = stream.addAttribute(PayloadAttribute.class);
            var type = stream.addAttribute(TypeAttribute.class);
            stream.reset();
            while (stream.incrementToken()) {
                tokens.add(
                        new NameToken(
                                terms.toString(),
                                payload.getPayload().utf8ToString(),
                                type.type()));
            }
            stream.end();
        }
        return tokens;
    }

    private record NameToken(String term, String original, String type) {}

    private ArrayList<String> collect(Analyzer analyzer, String input) throws Exception {
        TokenStream stream = analyzer.tokenStream("author", new StringReader(input));
        ArrayList<String> tokens = new ArrayList<String>();
        try {
            stream.reset();
            CharTermAttribute term = stream.getAttribute(CharTermAttribute.class);
            while (stream.incrementToken()) {
                tokens.add(term.toString());
            }
            stream.end();
            return tokens;
        } finally {
            stream.close();
        }
    }

    public void compare(String input, String... expected) throws Exception {
        Reader reader = new StringReader(input);
        Tokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(reader);
        PythonicAuthorNormalizeFilterFactory factory = new PythonicAuthorNormalizeFilterFactory(new HashMap<String, String>());
        TokenStream stream = factory.create(tokenizer);
        stream.reset();
        CharTermAttribute termAtt = stream.getAttribute(CharTermAttribute.class);

        ArrayList<String> data = new ArrayList<String>();
        while (stream.incrementToken()) {
            data.add(termAtt.toString());
        }
        String[] actuals = new String[data.size()];
        int i = 0;
        for (String s : data) {
            actuals[i] = s;
            i++;
        }
        assertArrayEquals("Tokenization differs for: " + input,
                expected, actuals);
    }


}
