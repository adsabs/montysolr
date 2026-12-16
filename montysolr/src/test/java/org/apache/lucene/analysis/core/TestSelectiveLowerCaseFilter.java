package org.apache.lucene.analysis.core;

import org.apache.lucene.analysis.TokenFilterFactory;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class TestSelectiveLowerCaseFilter extends BaseTokenStreamTestCase {
    public void testRejectsUnknownCaseOptions() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new SelectiveLowerCaseFilterFactory(
                                        new HashMap<>(Map.of("preserveCase", "false"))));
        assertTrue(error.getMessage(), error.getMessage().contains("preserveCase"));
    }

    public void testMultiTermAnalysisKeepsAcronymsAndLowercasesOrdinaryWords() throws Exception {
        var factory = new SelectiveLowerCaseFilterFactory(new HashMap<>());
        var component = (TokenFilterFactory) factory.getMultiTermComponent();
        var tokens = component.create(whitespaceMockTokenizer(new StringReader("NASA QuAsAr")));
        assertTokenStreamContents(tokens, new String[] {"NASA", "quasar"});
    }
}
