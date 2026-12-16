package org.apache.solr.analysis.author;

import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class TestAuthorNormalizeFilterFactory extends BaseTokenStreamTestCase {
    public void testConfiguredApostropheRetentionCanonicalizesCurlyApostrophes() throws Exception {
        var factory =
                new AuthorNormalizeFilterFactory(new HashMap<>(Map.of("keepApostrophe", "true")));
        var tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader("O’Neill, Siobhan"));

        assertTokenStreamContents(
                factory.create(tokenizer),
                new String[] {"O'Neill, Siobhan"},
                new String[] {AuthorUtils.AUTHOR_INPUT});
    }

    public void testRejectsMisspelledApostropheOption() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new AuthorNormalizeFilterFactory(
                                        new HashMap<>(Map.of("keepApostrophes", "true"))));
        assertTrue(error.getMessage(), error.getMessage().contains("keepApostrophes"));
    }
}
