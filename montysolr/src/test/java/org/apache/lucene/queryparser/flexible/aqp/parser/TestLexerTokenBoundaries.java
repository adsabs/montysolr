package org.apache.lucene.queryparser.flexible.aqp.parser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.Token;
import org.antlr.runtime.TokenSource;
import org.apache.lucene.tests.util.LuceneTestCase;

import static org.apache.lucene.queryparser.flexible.aqp.parser.GrammarTestStreams.grammarInput;

public class TestLexerTokenBoundaries extends LuceneTestCase {
    private static final String TERM_BOUNDARIES =
            "\u0000\b\u000B\f\u000E\u001F#%&+,-./09;>@ABCDEFMNOPQRSTUZ_`abcdefmnopqrstuz|"
                    + "\u007F\u201B\u201F\u2FFF\u3001\uFFFF";

    public void testTermStartCharacterBoundaries() {
        String input =
                "#x &x ,x .x 9x ;x >x @x Ax Zx _x zx |x \u007Fx \u201Bx "
                        + "\u201Fx \u2FFFx \u3001x \uFFFFx\u3000end foo\\ bar";
        assertBothLexers(
                input,
                "TERM_NORMAL:#x",
                "TERM_NORMAL:&x",
                "TERM_NORMAL:,x",
                "TERM_NORMAL:.x",
                "TERM_NORMAL:9x",
                "TERM_NORMAL:;x",
                "TERM_NORMAL:>x",
                "TERM_NORMAL:@x",
                "TERM_NORMAL:Ax",
                "TERM_NORMAL:Zx",
                "TERM_NORMAL:_x",
                "TERM_NORMAL:zx",
                "TERM_NORMAL:|x",
                "TERM_NORMAL:\u007Fx",
                "TERM_NORMAL:\u201Bx",
                "TERM_NORMAL:\u201Fx",
                "TERM_NORMAL:\u2FFFx",
                "TERM_NORMAL:\u3001x",
                "TERM_NORMAL:\uFFFFx",
                "TERM_NORMAL:end",
                "TERM_NORMAL:foo\\ bar");
    }

    public void testLiteralStartsUseTheSameBoundariesExceptForUnarySigns() {
        List<String> terms = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < TERM_BOUNDARIES.length(); i++) {
            char first = TERM_BOUNDARIES.charAt(i);
            if (first == '+' || first == '-') {
                continue;
            }
            String term = first + "z";
            terms.add(term);
            expected.add("TERM_NORMAL:" + term);
        }
        assertBothLexers(String.join(" ", terms), expected.toArray(String[]::new));
    }

    public void testEscapedDelimitersAndWhitespaceRemainInsideOneTerm() {
        String delimiters = " \t\n\r\u3000!\"'()*:?[]\\^{}~\u201C\u201D\u201E";
        List<String> terms = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < delimiters.length(); i++) {
            String term = "a\\" + delimiters.charAt(i) + "z";
            terms.add(term);
            expected.add("TERM_NORMAL:" + term);
        }
        assertBothLexers(String.join(" ", terms), expected.toArray(String[]::new));
    }

    public void testMixedCaseBooleanOperatorsRequireATokenBoundary() {
        for (String operator : List.of("AND", "OR", "NOT")) {
            for (String spelling : caseVariants(operator)) {
                assertBothLexers(
                        spelling + ") " + spelling + "z",
                        operator + ":" + spelling,
                        "RPAREN:)",
                        "TERM_NORMAL:" + spelling + "z");
            }
        }
    }

    public void testMixedCaseNearWithNumericSlopDoesNotConsumeFollowingLiteralText() {
        for (String spelling : caseVariants("NEAR")) {
            String text = spelling + "09) " + spelling + "09z";
            assertEquals(
                    List.of(
                            "NEAR:" + spelling + "09",
                            "RPAREN:)",
                            "TERM_NORMAL:" + spelling + "09z"),
                    visibleTokens(
                            new ExtendedLuceneGrammarLexer(grammarInput(text)),
                            ExtendedLuceneGrammarParser.tokenNames));
        }
    }

    private static List<String> caseVariants(String uppercase) {
        int size = 1 << uppercase.length();
        List<String> spellings = new ArrayList<>(size);
        for (int mask = 0; mask < size; mask++) {
            char[] spelling = uppercase.toCharArray();
            for (int i = 0; i < spelling.length; i++) {
                if ((mask & (1 << i)) != 0) {
                    spelling[i] = Character.toLowerCase(spelling[i]);
                }
            }
            spellings.add(new String(spelling));
        }
        return spellings;
    }

    public void testTruncatedTermsAtMinimumCharacterBoundaries() {
        char maxBmp = '\uFFFF';
        String input =
                "? * ?a *a? ?a* *a?b* a? a?b *+? *-? *\\ ? "
                        + "*#? *&? *,? *.? *9? *;? *>? *@? *Z? *_? *z? *|? "
                        + "*\u007F? *\u201B? *\u201F? *\u2FFF? *\u3001? *"
                        + maxBmp
                        + "? *+"
                        + maxBmp
                        + "? *\\"
                        + maxBmp
                        + "?";
        assertBothLexers(
                input,
                "QMARK:?",
                "STAR:*",
                "TERM_TRUNCATED:?a",
                "TERM_TRUNCATED:*a?",
                "TERM_TRUNCATED:?a*",
                "TERM_TRUNCATED:*a?b*",
                "TERM_TRUNCATED:a?",
                "TERM_TRUNCATED:a?b",
                "TERM_TRUNCATED:*+?",
                "TERM_TRUNCATED:*-?",
                "TERM_TRUNCATED:*\\ ?",
                "TERM_TRUNCATED:*#?",
                "TERM_TRUNCATED:*&?",
                "TERM_TRUNCATED:*,?",
                "TERM_TRUNCATED:*.?",
                "TERM_TRUNCATED:*9?",
                "TERM_TRUNCATED:*;?",
                "TERM_TRUNCATED:*>?",
                "TERM_TRUNCATED:*@?",
                "TERM_TRUNCATED:*Z?",
                "TERM_TRUNCATED:*_?",
                "TERM_TRUNCATED:*z?",
                "TERM_TRUNCATED:*|?",
                "TERM_TRUNCATED:*\u007F?",
                "TERM_TRUNCATED:*\u201B?",
                "TERM_TRUNCATED:*\u201F?",
                "TERM_TRUNCATED:*\u2FFF?",
                "TERM_TRUNCATED:*\u3001?",
                "TERM_TRUNCATED:*" + maxBmp + "?",
                "TERM_TRUNCATED:*+" + maxBmp + "?",
                "TERM_TRUNCATED:*\\" + maxBmp + "?");
    }

    public void testPhraseWildcardsEscapesAndCurlyQuoteBoundaries() {
        String input = "\"a\" \"\\?\" \"\\*\" \"a?b\" \"a*b\" " + "\u201Cq\u201D \u201Eo\" \"\"";
        assertBothLexers(
                input,
                "PHRASE:\"a\"",
                "PHRASE:\"\\?\"",
                "PHRASE:\"\\*\"",
                "PHRASE_ANYTHING:\"a?b\"",
                "PHRASE_ANYTHING:\"a*b\"",
                "PHRASE:\u201Cq\u201D",
                "PHRASE:\u201Eo\"",
                "DQUOTE:\"",
                "DQUOTE:\"");
    }

    public void testLongerLiteralTermsTakePrecedenceOverNumericAndOperatorPrefixes() {
        assertLiteralExtensions(
                "0",
                "9",
                "12",
                "199",
                "2025",
                "0.",
                "20-",
                "12/3/",
                "12-31-20",
                "7.4.2",
                "A",
                "AN",
                "AND",
                "N",
                "NO",
                "NOT",
                "NE",
                "NEA",
                "NEAR",
                "NEAR0",
                "NEAR9",
                "O",
                "OR",
                "T",
                "TO",
                "&",
                "&&",
                "|",
                "||");
    }

    public void testPartiallyMatchedDatesAndEscapesStillAllowLongerLiteralTerms() {
        assertLiteralExtensions(
                "0/",
                "0-0/",
                "0-0-",
                "0-00",
                "0.00",
                "000.",
                "000.0",
                "0-0-0",
                "0-0-00",
                "0-0-000",
                "0-0-0000",
                "a+",
                "a-",
                "\\",
                "\\a",
                "a\\",
                "a\\a");
    }

    public void testNumericAndDateTokensStopAtTheGrammarLengthBoundary() {
        assertBothLexers(
                "0.0 000.0\t0.00\n0. .0\u30000-0-00 0-0-000 0-0-0000 0-0-00000",
                "NUMBER:0.0",
                "NUMBER:000.0",
                "NUMBER:0.00",
                "TERM_NORMAL:0.",
                "TERM_NORMAL:.0",
                "DATE_TOKEN:0-0-00",
                "TERM_NORMAL:0-0-000",
                "DATE_TOKEN:0-0-0000",
                "TERM_NORMAL:0-0-00000");
    }

    public void testStandaloneRepeatedWildcardsDoNotSwallowAFollowingToken() {
        assertBothLexers(
                "?? ** ?* x", "QMARK:??", "STAR:*", "STAR:*", "QMARK:?", "STAR:*", "TERM_NORMAL:x");
    }

    private static void assertLiteralExtensions(String... prefixes) {
        for (String prefix : prefixes) {
            List<String> terms = new ArrayList<>();
            List<String> expected = new ArrayList<>();
            for (int i = 0; i < TERM_BOUNDARIES.length(); i++) {
                String literal = prefix + TERM_BOUNDARIES.charAt(i) + "z";
                terms.add(literal);
                expected.add("TERM_NORMAL:" + literal);
            }
            assertBothLexers(String.join(" ", terms), expected.toArray(String[]::new));
        }
    }

    public void testTruncatedTermsRetainCharactersBeforeAndAfterTheWildcard() {
        List<String> terms = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < TERM_BOUNDARIES.length(); i++) {
            char boundary = TERM_BOUNDARIES.charAt(i);
            String suffixWildcard = "a" + boundary + "?z";
            String prefixWildcard = "?" + boundary + "a*";
            terms.add(suffixWildcard);
            terms.add(prefixWildcard);
            expected.add("TERM_TRUNCATED:" + suffixWildcard);
            expected.add("TERM_TRUNCATED:" + prefixWildcard);
        }
        assertBothLexers(String.join(" ", terms), expected.toArray(String[]::new));
    }

    public void testQuotedPunctuationIsLiteralUnlessItsWildcardIsUnescaped() {
        assertBothLexers("\"a\u201Cb\"", "PHRASE:\"a\u201Cb\"");
        for (char quote : new char[] {'"', '\u201C'}) {
            char close = quote == '"' ? '"' : '\u201D';
            String literal = quote + "\\*\\?a\uFFFFb" + close;
            String escapedBackslash = quote + "\\\\*b" + close;
            String wildcardThenEscape = quote + "a*b\\?" + close;
            String escapeThenWildcard = quote + "\\*a?b" + close;
            assertBothLexers(
                    String.join(
                            " ", literal, escapedBackslash, wildcardThenEscape, escapeThenWildcard),
                    "PHRASE:" + literal,
                    "PHRASE_ANYTHING:" + escapedBackslash,
                    "PHRASE_ANYTHING:" + wildcardThenEscape,
                    "PHRASE_ANYTHING:" + escapeThenWildcard);
        }
    }

    public void testPhraseBoundariesAcrossLiteralEscapedAndWildcardContents() {
        String boundaries = TERM_BOUNDARIES + "!()[\\]{}~^:?*";
        for (char quote : new char[] {'"', '\u201C'}) {
            char close = quote == '"' ? '"' : '\u201D';
            List<String> phrases = new ArrayList<>();
            List<String> expected = new ArrayList<>();
            for (int i = 0; i < boundaries.length(); i++) {
                char value = boundaries.charAt(i);
                String escaped = quote + "a\\" + value + "b" + close;
                phrases.add(escaped);
                expected.add("PHRASE:" + escaped);

                String suffix = value == '\\' ? "\\\\" : Character.toString(value);
                String wildcard = quote + "a*" + suffix + "b" + close;
                phrases.add(wildcard);
                expected.add("PHRASE_ANYTHING:" + wildcard);
            }
            assertBothLexers(String.join(" ", phrases), expected.toArray(String[]::new));
        }
    }

    public void testUnterminatedCurlyPhraseIncludesItsTrailingEscape() {
        assertBothLexers("\u201Crotation\\", "UNTERMINATED_CURLY_PHRASE:\u201Crotation\\");
        assertBothLexers("\u201Erotation", "UNTERMINATED_CURLY_PHRASE:\u201Erotation");
    }

    private static void assertBothLexers(String input, String... expected) {
        List<String> expectedTokens = Arrays.asList(expected);
        assertEquals(
                expectedTokens,
                visibleTokens(
                        new ExtendedLuceneGrammarLexer(grammarInput(input)),
                        ExtendedLuceneGrammarParser.tokenNames));
        assertEquals(
                expectedTokens,
                visibleTokens(
                        new StandardLuceneGrammarLexer(grammarInput(input)),
                        StandardLuceneGrammarParser.tokenNames));
    }

    private static List<String> visibleTokens(TokenSource lexer, String[] tokenNames) {
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        tokens.fill();
        List<String> visible = new ArrayList<>();
        for (Token token : tokens.getTokens()) {
            if (token.getType() != Token.EOF && token.getChannel() == Token.DEFAULT_CHANNEL) {
                visible.add(tokenNames[token.getType()] + ":" + token.getText());
            }
        }
        return visible;
    }
}
