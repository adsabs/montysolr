package org.apache.solr.analysis.author;

import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.tests.analysis.CannedTokenStream;
import org.apache.lucene.tests.analysis.Token;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import java.io.Reader;
import java.io.StringReader;
import java.util.HashMap;

public class TestAuthorVariationFilter extends BaseTokenStreamTestCase {
    public void testAuthorVariations() throws Exception {
        Reader reader = new StringReader("GOMEZ, HECTOR");
        Tokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(reader);
        AuthorQueryVariationsFilterFactory factory = new AuthorQueryVariationsFilterFactory(new HashMap<String, String>());
        TokenStream stream = factory.create(tokenizer);
        assertTokenStreamContents(
                stream,
                new String[] {
                    "GOMEZ, HECTOR", "GOMEZ,", "GOMEZ, HECTOR\\b.*", "GOMEZ, H", "GOMEZ, H\\b.*"
                },
                new int[] {0, 0, 0, 0, 0},
                new int[] {13, 13, 13, 13, 13},
                new String[] {
                    TypeAttribute.DEFAULT_TYPE,
                    AuthorUtils.AUTHOR_QUERY_VARIANT,
                    AuthorUtils.AUTHOR_QUERY_VARIANT,
                    AuthorUtils.AUTHOR_QUERY_VARIANT,
                    AuthorUtils.AUTHOR_QUERY_VARIANT
                },
                new int[] {1, 0, 0, 0, 0});

        HashMap<String, String> invalidArgs = new HashMap<>();
        invalidArgs.put("unrecognized", "true");
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () -> new AuthorQueryVariationsFilterFactory(invalidArgs));
        assertTrue(error.getMessage(), error.getMessage().contains("unrecognized"));
    }

    public void testCreateVariationsFactoryParsesTokenTypeAndRejectsUnknownOptions()
            throws Exception {
        String input = "Kurtz, Michael";
        Token token = new Token(input, 0, input.length());
        token.setType("author");
        HashMap<String, String> args = new HashMap<>();
        args.put("acronymVariations", "1");
        args.put("plainSurname", "true");
        args.put("addWildcards", "true");
        args.put("tokenType", "null");
        AuthorCreateQueryVariationsFilterFactory factory =
                new AuthorCreateQueryVariationsFilterFactory(args);

        assertTokenStreamContents(
                factory.create(new CannedTokenStream(0, input.length(), token)),
                new String[] {"Kurtz, Michael", "Kurtz, M", "Kurtz, M *", "Kurtz,"},
                new int[] {0, 0, 0, 0},
                new int[] {input.length(), input.length(), input.length(), input.length()},
                new String[] {
                    "author",
                    AuthorUtils.AUTHOR_QUERY_VARIANT,
                    AuthorUtils.AUTHOR_QUERY_VARIANT,
                    AuthorUtils.AUTHOR_QUERY_VARIANT
                },
                new int[] {1, 0, 0, 0});

        HashMap<String, String> invalidArgs = new HashMap<>();
        invalidArgs.put("unrecognized", "true");
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () -> new AuthorCreateQueryVariationsFilterFactory(invalidArgs));
        assertTrue(error.getMessage(), error.getMessage().contains("unrecognized"));
    }

    public void testPlainSuffixesBecomePrefixWildcardsButWordBoundariesStayRegexes()
            throws Exception {
        var tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader("GOMEZ, HECTOR Q"));
        assertTokenStreamContents(
                new AuthorQueryVariationsFilter(tokenizer),
                new String[] {
                    "GOMEZ, HECTOR Q",
                    "GOMEZ,",
                    "GOMEZ, HECTOR",
                    "GOMEZ, H",
                    "GOMEZ, HECTOR Q*",
                    "GOMEZ, H Q*"
                });
    }

    public void testQueryVariationsDiscardPendingNamesWhenReusedAfterPartialConsumption()
            throws Exception {
        var tokenizer = new KeywordTokenizer();
        var filter = new AuthorQueryVariationsFilter(tokenizer);
        tokenizer.setReader(new StringReader("GOMEZ, HECTOR"));
        filter.reset();
        assertTrue(filter.incrementToken());
        filter.close();

        tokenizer.setReader(new StringReader("SMITH,"));
        assertTokenStreamContents(filter, new String[] {"SMITH,", "SMITH,*"}, new int[] {1, 0});
    }

    public void testAuthorCreateQueryVariationsIncludeInitialPrefixAndSurname() throws Exception {
        String input = "Kurtz, Michael";
        Tokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader(input));
        TokenStream stream =
                new AuthorCreateQueryVariationsFilter(tokenizer, null, true, 1, true, false, false);

        assertTokenStreamContents(
                stream,
                new String[] {"Kurtz, Michael", "Kurtz, M", "Kurtz, M *", "Kurtz,"},
                new int[] {0, 0, 0, 0},
                new int[] {input.length(), input.length(), input.length(), input.length()},
                new String[] {
                    TypeAttribute.DEFAULT_TYPE,
                    AuthorUtils.AUTHOR_QUERY_VARIANT,
                    AuthorUtils.AUTHOR_QUERY_VARIANT,
                    AuthorUtils.AUTHOR_QUERY_VARIANT
                },
                new int[] {1, 0, 0, 0});
    }

    public void testAuthorCreateQueryVariationsRespectTokenType() throws Exception {
        Tokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader("Kurtz, Michael"));
        TokenStream stream =
                new AuthorCreateQueryVariationsFilter(
                        tokenizer, "author", true, 1, true, false, false);

        assertTokenStreamContents(stream, new String[] {"Kurtz, Michael"});
    }

    public void testOriginalInitialInPayloadUsesAnInlinePrefixWildcard() throws Exception {
        String expanded = "Kurtz, Michael";
        Token token = new Token(expanded, 0, expanded.length());
        token.setPayload(new BytesRef("Kurtz, M"));
        TokenStream stream =
                new AuthorCreateQueryVariationsFilter(
                        new CannedTokenStream(0, expanded.length(), token),
                        null,
                        false,
                        2,
                        true,
                        false,
                        true);

        assertTokenStreamContents(stream, new String[] {expanded, "Kurtz, M*"});
    }

    public void testInitialVariationWithoutWildcardsAtTheExactNamePartThreshold() throws Exception {
        assertTokenStreamContents(
                variations("Kurtz, Michael", 2, false, false),
                new String[] {"Kurtz, Michael", "Kurtz, M"});
    }

    public void testAlreadyInitialedPartsAreNotAbbreviatedAgainWhenAnotherNamePartIsLonger()
            throws Exception {
        assertTokenStreamContents(
                variations("Smith, A Beta", 2, false, false),
                new String[] {"Smith, A Beta", "Smith, A B"});
    }

    public void testVariationRunsForTheConfiguredAuthorTokenType() throws Exception {
        String input = "Kurtz, Michael";
        var token = new Token(input, 0, input.length());
        token.setType("author");
        var stream =
                new AuthorCreateQueryVariationsFilter(
                        new CannedTokenStream(0, input.length(), token),
                        "author",
                        false,
                        2,
                        false,
                        false,
                        false);
        assertTokenStreamContents(stream, new String[] {input, "Kurtz, M"});
    }

    public void testUnorderedGivenNamePositionsProduceCanonicalInitialCombinations()
            throws Exception {
        try (var filter =
                new AuthorCreateQueryVariationsFilter(
                        new CannedTokenStream(), null, false, 0, false, false, false)) {
            var combinations = filter.comb(3, 1, 2);
            assertArrayEquals(
                    new int[][] {{1}, {2}, {3}, {1, 2}, {1, 3}, {2, 3}, {1, 2, 3}},
                    combinations.toArray(int[][]::new));
        }
    }

    public void testInitialVariationStopsBelowTheNamePartThreshold() throws Exception {
        assertTokenStreamContents(
                variations("Kurtz, Michael", 3, true, false), new String[] {"Kurtz, Michael"});
    }

    public void testShorteningDoesNotAbbreviateANameWithOneGivenName() throws Exception {
        assertTokenStreamContents(
                variations("Smith, Alice", 0, false, true), new String[] {"Smith, Alice"});
    }

    public void testShorteningDropsTrailingGivenNamesButDoesNotDuplicateAnInitial()
            throws Exception {
        assertTokenStreamContents(
                variations("Smith, Alice Beta", 0, false, true),
                new String[] {"Smith, Alice Beta", "Smith, Alice", "Smith, A"});
        assertTokenStreamContents(
                variations("Smith, A Beta", 0, false, true),
                new String[] {"Smith, A Beta", "Smith, A"});
    }

    public void testAlreadyAbbreviatedGivenNamesGetOneInlinePrefixVariant() throws Exception {
        assertTokenStreamContents(
                variations("Kurtz, M", 2, true, false), new String[] {"Kurtz, M", "Kurtz, M*"});
    }

    public void testNaturalOrderMarkedInPayloadDoesNotShortenAnExpandedName() throws Exception {
        assertTokenStreamContents(
                variationsFromPayload("Kepler, 1362 b", "Kepler 1362 b,"),
                new String[] {"Kepler, 1362 b"});
    }

    public void testNaturalOrderWithoutACommaInPayloadDoesNotShortenAnExpandedName()
            throws Exception {
        assertTokenStreamContents(
                variationsFromPayload("Kepler, 1362 b", "Kepler 1362 b"),
                new String[] {"Kepler, 1362 b"});
    }

    private static TokenStream variationsFromPayload(String analyzed, String original) {
        Token token = new Token(analyzed, 0, original.length());
        token.setPayload(new BytesRef(original));
        return new AuthorCreateQueryVariationsFilter(
                new CannedTokenStream(0, original.length(), token),
                null,
                false,
                0,
                false,
                true,
                true);
    }

    public void testSurnameOnlyWildcardDoesNotRequireInitialVariations() throws Exception {
        assertTokenStreamContents(
                variations("Smith,", 0, true, false), new String[] {"Smith,", "Smith, *"});
        assertTokenStreamContents(variations("Smith,", 0, false, false), new String[] {"Smith,"});
    }

    private static TokenStream variations(
            String input, int threshold, boolean wildcards, boolean shorten) {
        Tokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader(input));
        return new AuthorCreateQueryVariationsFilter(
                tokenizer, null, false, threshold, wildcards, shorten, false);
    }

    public void testResetDiscardsUnconsumedAuthorVariations() throws Exception {
        String input = "Kurtz, Michael";
        Tokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader(input));
        TokenStream stream =
                new AuthorCreateQueryVariationsFilter(tokenizer, null, true, 1, true, false, false);

        stream.reset();
        assertTrue(stream.incrementToken());
        assertTrue(stream.incrementToken());
        stream.close();

        tokenizer.setReader(new StringReader("Smith, Alice"));
        assertTokenStreamContents(
                stream, new String[] {"Smith, Alice", "Smith, A", "Smith, A *", "Smith,"});
    }
}
