package org.apache.solr.analysis.author;

import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.pattern.PatternTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

public class TestAuthorCollectorFactory extends BaseTokenStreamTestCase {

    public void testEmitsInputAndTransliteratedTokens() throws IOException {
        assertTokens(
                String.format("%s,%s", AuthorUtils.AUTHOR_INPUT, AuthorUtils.AUTHOR_TRANSLITERATED),
                true,
                new String[] {
                    "MÜLLER, BILL",
                    "MUELLER, BILL",
                    "MULLER, BILL",
                    "MÜller, Bill",
                    "MUEller, Bill",
                    "MUller, Bill"
                },
                new String[] {
                    AuthorUtils.AUTHOR_INPUT,
                    AuthorUtils.AUTHOR_TRANSLITERATED,
                    AuthorUtils.AUTHOR_TRANSLITERATED,
                    AuthorUtils.AUTHOR_INPUT,
                    AuthorUtils.AUTHOR_TRANSLITERATED,
                    AuthorUtils.AUTHOR_TRANSLITERATED
                });
    }

    public void testEmitsOnlyInputTokens() throws IOException {
        assertTokens(
                AuthorUtils.AUTHOR_INPUT,
                true,
                new String[] {"MÜLLER, BILL", "MÜller, Bill"},
                new String[] {AuthorUtils.AUTHOR_INPUT, AuthorUtils.AUTHOR_INPUT});
    }

    public void testDoesNotEmitTransliteratedTokensWhenDisabled() throws IOException {
        assertTokens(
                AuthorUtils.AUTHOR_TRANSLITERATED,
                false,
                new String[] {"MÜLLER, BILL", "MÜller, Bill"},
                new String[] {AuthorUtils.AUTHOR_INPUT, AuthorUtils.AUTHOR_INPUT});
    }

    public void testUnrecognizedTokenTypesEmitAllTokens() throws IOException {
        assertTokens(
                "foo",
                false,
                new String[] {
                    "MÜLLER, BILL",
                    "MUELLER, BILL",
                    "MULLER, BILL",
                    "MÜller, Bill",
                    "MUEller, Bill",
                    "MUller, Bill"
                },
                new String[] {
                    AuthorUtils.AUTHOR_INPUT,
                    AuthorUtils.AUTHOR_TRANSLITERATED,
                    AuthorUtils.AUTHOR_TRANSLITERATED,
                    AuthorUtils.AUTHOR_INPUT,
                    AuthorUtils.AUTHOR_TRANSLITERATED,
                    AuthorUtils.AUTHOR_TRANSLITERATED
                });
    }

    public void testCollectorRejectsAnUnknownOptionAfterReadingTokenTypes() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new AuthorCollectorFactory(
                                        new HashMap<>(
                                                Map.of(
                                                        "tokenTypes",
                                                        AuthorUtils.AUTHOR_INPUT,
                                                        "emitToken",
                                                        "true"))));
        assertTrue(error.getMessage(), error.getMessage().contains("emitToken"));
    }

    private void assertTokens(
            String tokenTypes, boolean emitTokens, String[] expectedTerms, String[] expectedTypes)
            throws IOException {
        Map<String, String> args = new HashMap<String, String>();
        args.put("tokenTypes", tokenTypes);
        args.put("emitTokens", Boolean.toString(emitTokens));

        AuthorCollectorFactory factory = new AuthorCollectorFactory(args);
        factory.setExplicitLuceneMatchVersion(true);
        AuthorNormalizeFilterFactory normFactory =
                new AuthorNormalizeFilterFactory(new HashMap<String, String>());
        AuthorTransliterationFactory transliteratorFactory =
                new AuthorTransliterationFactory(new HashMap<String, String>());

        Tokenizer tokenizer = new PatternTokenizer(Pattern.compile(";"), -1);
        tokenizer.setReader(new StringReader("MÜLLER, BILL;MÜller, Bill"));
        TokenStream stream =
                factory.create(transliteratorFactory.create(normFactory.create(tokenizer)));
        try {
            assertTrue(stream instanceof AuthorCollectorFilter);
            stream.reset();

            TypeAttribute typeAtt = stream.getAttribute(TypeAttribute.class);
            CharTermAttribute termAtt = stream.getAttribute(CharTermAttribute.class);
            for (int i = 0; i < expectedTerms.length; i++) {
                assertTrue(stream.incrementToken());
                assertEquals(expectedTerms[i], termAtt.toString());
                assertEquals(expectedTypes[i], typeAtt.type());
            }
            assertFalse(stream.incrementToken());
        } finally {
            stream.close();
        }
    }


}
