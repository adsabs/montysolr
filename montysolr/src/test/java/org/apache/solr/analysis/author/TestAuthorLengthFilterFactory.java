package org.apache.solr.analysis.author;

import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class TestAuthorLengthFilterFactory extends BaseTokenStreamTestCase {
    public void testConfiguredLimitAllowsBoundaryAndRejectsTheNextWord() throws IOException {
        var factory = factory(Map.of("maxlen", "2"));
        assertNames(factory, "Vera Rubin", "Vera Rubin");
        assertNames(factory, "Vera Cooper Rubin");
    }

    public void testOmittedLimitDoesNotFilterLongAuthorNames() throws IOException {
        assertNames(factory(Map.of()), "Vera Florence Cooper Rubin", "Vera Florence Cooper Rubin");
    }

    public void testUnknownConfigurationOptionNamesTheInvalidParameter() {
        var error =
                expectThrows(
                        IllegalArgumentException.class, () -> factory(Map.of("maxLength", "2")));
        assertTrue(error.getMessage(), error.getMessage().contains("maxLength"));
    }

    private static AuthorDetectAndIgnoreFilterFactory factory(Map<String, String> args) {
        return new AuthorDetectAndIgnoreFilterFactory(new HashMap<>(args));
    }

    private static void assertNames(
            AuthorDetectAndIgnoreFilterFactory factory, String name, String... expected)
            throws IOException {
        var tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader(name));
        assertTokenStreamContents(factory.create(tokenizer), expected);
    }
}
