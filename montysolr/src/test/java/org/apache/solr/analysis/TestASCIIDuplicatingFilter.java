package org.apache.solr.analysis;

import org.apache.lucene.analysis.CachingTokenFilter;
import org.apache.lucene.analysis.TokenFilterFactory;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.DuplicateTermAttribute;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class TestASCIIDuplicatingFilter extends BaseTokenStreamTestCase {

    public void testMultiTermComponentEmitsTheOriginalAndFoldedAlternativeAtOnePosition()
            throws Exception {
        var factory = new ASCIIDuplicatingFilterFactory(new HashMap<>());
        var component = (TokenFilterFactory) factory.getMultiTermComponent();
        assertTokenStreamContents(
                component.create(whitespaceMockTokenizer(new StringReader("čtyři"))),
                new String[] {"čtyři", "ctyri"},
                new int[] {1, 0});
    }

    public void testRejectsAnUnknownDuplicationOption() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new ASCIIDuplicatingFilterFactory(
                                        new HashMap<>(Map.of("foldOnly", "true"))));
        assertTrue(error.getMessage(), error.getMessage().contains("foldOnly"));
    }

    public void testAnalysisDiagnosticsExposeThePreservedOriginalToken() throws Exception {
        try (var tokens =
                new DuplicatingFilter(whitespaceMockTokenizer(new StringReader("čtyři")))) {
            tokens.reset();
            assertTrue(tokens.incrementToken());
            String attributes = tokens.reflectAsString(false);
            assertTrue(attributes, attributes.contains("duplicate=čtyři"));
            assertFalse(tokens.incrementToken());
            tokens.end();
        }
    }

    public void testBufferedAnalysisRestoresEachTokensOwnOriginalText() throws Exception {
        try (var stream =
                new CachingTokenFilter(
                        new DuplicatingFilter(
                                whitespaceMockTokenizer(new StringReader("čtyři café"))))) {
            var term = stream.addAttribute(CharTermAttribute.class);
            var original = stream.addAttribute(DuplicateTermAttribute.class);
            for (int pass = 0; pass < 2; pass++) {
                stream.reset();
                for (String expected : new String[] {"čtyři", "café"}) {
                    assertTrue(stream.incrementToken());
                    assertEquals(expected, term.toString());
                    assertEquals(expected, original.getValue());
                }
                assertFalse(stream.incrementToken());
                stream.end();
            }
        }
    }

    public void testEmittedTokensDoNotRetainDuplicateTermMetadata() throws Exception {
        var stream =
                new ASCIIDuplicatingFilterFactory(new HashMap<>())
                        .create(whitespaceMockTokenizer(new StringReader("čtyři")));
        var term = stream.addAttribute(CharTermAttribute.class);
        var duplicateTerm = stream.addAttribute(DuplicateTermAttribute.class);

        try (stream) {
            stream.reset();
            assertTrue(stream.incrementToken());
            assertEquals("čtyři", term.toString());
            assertNull(duplicateTerm.getValue());

            assertTrue(stream.incrementToken());
            assertEquals("ctyri", term.toString());
            assertNull(duplicateTerm.getValue());

            assertFalse(stream.incrementToken());
            stream.end();
        }
    }

    public void test() throws Exception {
        ASCIIDuplicatingFilterFactory factory = new ASCIIDuplicatingFilterFactory(new HashMap<String, String>());

        TokenStream stream = factory.create(whitespaceMockTokenizer(new StringReader("čtyřista čtyřicet čtyři")));
        String[] expected = new String[]{"čtyřista", "ctyrista", "čtyřicet", "ctyricet", "čtyři", "ctyri"};
        int[] increments = new int[]{1, 0, 1, 0, 1, 0};
        String W = TypeAttribute.DEFAULT_TYPE;
        String D = OnChangeDuplicatingFilter.DUPLICATE;
        String[] types = new String[]{W, D, W, D, W, D};
        assertTokenStreamContents(stream, expected, increments);

        stream = factory.create(whitespaceMockTokenizer(new StringReader("čtyřista čtyřicet čtyři")));
        assertTokenStreamContents(stream, expected, types);


        // test it doesnt interfere
        stream = factory.create(whitespaceMockTokenizer(new StringReader("Cyril Methood")));
        assertTokenStreamContents(stream,
                new String[]{"Cyril", "Methood"},
                new int[]{1, 1});
    }
}
