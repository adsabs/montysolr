package org.apache.solr.analysis.author;

import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.core.WhitespaceTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.FlagsAttributeImpl;
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.tests.analysis.CannedTokenStream;
import org.apache.lucene.tests.analysis.Token;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;


public class TestAuthorTransliterationFilter extends BaseTokenStreamTestCase {

    final class TestFilter extends TokenFilter {
        private final TypeAttribute typeAtt = addAttribute(TypeAttribute.class);

        public TestFilter(TokenStream input) {
            super(input);
        }

        public boolean incrementToken() throws IOException {
            if (!input.incrementToken())
                return false;
            typeAtt.setType(AuthorUtils.AUTHOR_INPUT);
            return true;
        }
    }

    public void testAuthorSynonyms() throws Exception {

        checkIt("Müller, Bill", "Müller, Bill", "Mueller, Bill", "Muller, Bill");
        checkIt("Peißker, L", "Peißker, L", "Peissker, L");

    }

    public void testAccents() throws Exception {
        checkIt("Jeřábková, Tereza", "Jeřábková, Tereza", "Jerabkova, Tereza");
        checkIt("Dupré", "Dupré", "Dupre,");
        checkIt("Duprè", "Duprè", "Dupre,"); // Dupre\\xcc\\x80
        checkIt("\u0141", "Ł", "L,");
        checkIt("Mendigutıa", "Mendigutıa", "Mendigutia,");
        checkIt("krivodubski, v", "krivodubski, v", "krivodubskyi, v", "krivodubskiy, v", "krivodubskij, v", "krivodubskii, v");

    }

    public void testTransliteratedTokensShareTheOriginalPositionAndOffsets() throws Exception {
        var input = new Token("Peißker, L", 3, 13);
        input.setType(AuthorUtils.AUTHOR_INPUT);
        input.setPositionIncrement(3);
        var stream =
                new AuthorTransliterationFilter(
                        new CannedTokenStream(0, 13, input), AuthorUtils.AUTHOR_INPUT);

        assertTokenStreamContents(
                stream,
                new String[] {"Peißker, L", "Peissker, L"},
                new int[] {3, 3},
                new int[] {13, 13},
                new String[] {AuthorUtils.AUTHOR_INPUT, AuthorUtils.AUTHOR_TRANSLITERATED},
                new int[] {3, 0});
    }

    public void testUnchangedNameDoesNotCopyTokenStateBeforeANameWithVariants() throws Exception {
        var input = new WhitespaceTokenizer();
        input.setReader(new StringReader("Smith, Dupré"));
        int[] copies = {0};
        try (var stream = new AuthorTransliterationFilter(input, null)) {
            stream.addAttributeImpl(
                    new FlagsAttributeImpl() {
                        @Override
                        public FlagsAttributeImpl clone() {
                            copies[0]++;
                            return (FlagsAttributeImpl) super.clone();
                        }
                    });
            var term = stream.addAttribute(CharTermAttribute.class);
            var position = stream.addAttribute(PositionIncrementAttribute.class);
            stream.reset();

            assertTrue(stream.incrementToken());
            assertEquals("Smith,", term.toString());
            assertEquals("no variants need state from the unchanged name", 0, copies[0]);

            assertTrue(stream.incrementToken());
            assertEquals("Dupré", term.toString());
            assertTrue(stream.incrementToken());
            assertEquals("Dupre,", term.toString());
            assertEquals(0, position.getPositionIncrement());
            assertFalse(stream.incrementToken());
            stream.end();
        }
    }

    public void testAllTypesModeTransliteratesNonAuthorsWhileTheAuthorOnlyModeDoesNot()
            throws Exception {
        var input = new Token("Dupré", 0, 5);
        input.setType("literal");
        assertTokenStreamContents(
                new AuthorTransliterationFilter(new CannedTokenStream(input), null),
                new String[] {"Dupré", "Dupre,"});
        assertTokenStreamContents(
                new AuthorTransliterationFilter(
                        new CannedTokenStream(input), AuthorUtils.AUTHOR_INPUT),
                new String[] {"Dupré"});
    }

    public void testFactoryNullInputTypeTransliteratesNonAuthorTokens() throws Exception {
        var factory = new AuthorTransliterationFactory(new HashMap<>(Map.of("inputType", "null")));
        var word = new Token("Dupré", 0, 5);
        word.setType("literal");

        assertTokenStreamContents(
                factory.create(new CannedTokenStream(word)),
                new String[] {"Dupré", "Dupre,"},
                new String[] {"literal", AuthorUtils.AUTHOR_TRANSLITERATED});
    }

    public void testTransliterationFactoryRejectsAnUnknownTypeOption() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new AuthorTransliterationFactory(
                                        new HashMap<>(Map.of("outputType", "transliterated"))));
        assertTrue(error.getMessage(), error.getMessage().contains("outputType"));
    }

    public void testTransliterationIsLocaleIndependent() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ROOT);
            Set<String> expected = new HashSet<>(AuthorUtils.getAsciiTransliteratedVariants("KIEV, I"));

            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            Set<String> actual = new HashSet<>(AuthorUtils.getAsciiTransliteratedVariants("KIEV, I"));

            assertEquals(expected, actual);
        } finally {
            Locale.setDefault(previous);
        }
    }

    private void checkIt(String input, String... expected) throws Exception {
        Reader reader = new StringReader(input);
        Tokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(reader);
        AuthorTransliterationFactory factory = new AuthorTransliterationFactory(new HashMap<String, String>());
        TokenStream stream = factory.create(new TestFilter(tokenizer));
        assertTokenStreamContents(stream, expected);
    }
}
