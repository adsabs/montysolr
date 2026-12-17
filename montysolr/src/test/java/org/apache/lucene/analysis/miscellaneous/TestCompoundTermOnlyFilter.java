package org.apache.lucene.analysis.miscellaneous;

import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class TestCompoundTermOnlyFilter extends BaseTokenStreamTestCase {
    public void testHyphenatedCompoundKeepsTheFollowingIndexedPosition() throws Exception {
        var delimiter =
                new WordDelimiterGraphFilterFactory(new HashMap<>(Map.of("catenateWords", "1")));
        var compounds = new CompoundTermOnlyFilterFactory(new HashMap<>());
        var tokens =
                delimiter.create(whitespaceMockTokenizer(new StringReader("dust-dust plasma")));

        assertTokenStreamContents(
                compounds.create(tokens), new String[] {"dustdust", "plasma"}, new int[] {1, 2});
    }

    public void testRejectsUnknownCompoundOptions() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new CompoundTermOnlyFilterFactory(
                                        new HashMap<>(Map.of("keepParts", "true"))));
        assertTrue(error.getMessage(), error.getMessage().contains("keepParts"));
    }
}
