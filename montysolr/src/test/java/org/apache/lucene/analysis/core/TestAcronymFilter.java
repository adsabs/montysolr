package org.apache.lucene.analysis.core;

import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.TypeAttribute;
import org.apache.solr.analysis.AcronymTokenFilterFactory;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class TestAcronymFilter extends BaseTokenStreamTestCase {

    public void testReplace() throws Exception {
        AcronymTokenFilterFactory factory = new AcronymTokenFilterFactory(new HashMap<String, String>() {{
            put("emitBoth", "false");
            put("prefix", "acr::");
            put("setType", "ACRONYM");
        }});
        factory.setExplicitLuceneMatchVersion(true);

        TokenStream stream = factory.create(
                whitespaceMockTokenizer(new StringReader("mit MIT"))
        );
        assertTokenStreamContents(stream,
                new String[]{"mit", "acr::MIT"},
                new int[]{1, 1}
        );
        stream = factory.create(
                whitespaceMockTokenizer(new StringReader("mit MIT"))
        );
        assertTokenStreamContents(stream,
                new String[]{"mit", "acr::MIT"},
                new String[]{TypeAttribute.DEFAULT_TYPE, "ACRONYM"}
        );


    }


    public void testAdd() throws Exception {
        AcronymTokenFilterFactory factory = new AcronymTokenFilterFactory(new HashMap<String, String>() {{
            put("emitBoth", "true");
            put("prefix", "acr::");
            put("setType", "ACRONYM");
        }});
        factory.setExplicitLuceneMatchVersion(true);

        TokenStream stream = factory.create(whitespaceMockTokenizer(new StringReader("M MIT")));
        assertTokenStreamContents(stream,
                new String[]{"M", "MIT", "acr::MIT"},
                new int[]{1, 1, 0}
        );
        stream = factory.create(whitespaceMockTokenizer(new StringReader("M MIT")));
        assertTokenStreamContents(stream,
                new String[]{"M", "MIT", "acr::MIT"},
                new String[]{TypeAttribute.DEFAULT_TYPE, TypeAttribute.DEFAULT_TYPE, "ACRONYM"}
        );
    }

    public void testDigitWeightAndMinimumUppercaseCountAtTheAcronymBoundary() throws Exception {
        var factory =
                new AcronymTokenFilterFactory(
                        new HashMap<>(
                                Map.of(
                                        "emitBoth",
                                        "false",
                                        "prefix",
                                        "acr::",
                                        "setType",
                                        "ACRONYM")));
        assertTokenStreamContents(
                factory.create(whitespaceMockTokenizer(new StringReader("AB AB12 AB12c A1 1234"))),
                new String[] {"acr::AB", "acr::AB12", "AB12c", "A1", "1234"},
                new String[] {
                    "ACRONYM",
                    "ACRONYM",
                    TypeAttribute.DEFAULT_TYPE,
                    TypeAttribute.DEFAULT_TYPE,
                    TypeAttribute.DEFAULT_TYPE
                });
    }

    public void testAcronymIncludesAnExactlyEqualUppercaseRatio() {
        // The float cutoff 0.74999f widens to (786421 + 1/2) / 1048576.
        String atCutoff = "A".repeat(786_421) + "1" + "a".repeat(262_154);
        assertTrue(AcronymTokenFilter.termIsAcronym(atCutoff));
        assertFalse(AcronymTokenFilter.termIsAcronym("a" + atCutoff.substring(1)));
    }

    public void testAllowedTypeCanKeepTheOriginalWhenReplacementIsConfigured() throws Exception {
        var requested =
                new AcronymTokenFilterFactory(
                        new HashMap<>(
                                Map.of(
                                        "emitBoth",
                                        "false",
                                        "prefix",
                                        "acr::",
                                        "setType",
                                        "ACRONYM",
                                        "allowTypes",
                                        TypeAttribute.DEFAULT_TYPE)));
        var excluded =
                new AcronymTokenFilterFactory(
                        new HashMap<>(
                                Map.of(
                                        "emitBoth",
                                        "false",
                                        "prefix",
                                        "acr::",
                                        "setType",
                                        "ACRONYM",
                                        "allowTypes",
                                        "SYNONYM")));
        assertTokenStreamContents(
                requested.create(whitespaceMockTokenizer(new StringReader("MIT archive"))),
                new String[] {"MIT", "acr::MIT", "archive"},
                new int[] {1, 0, 1});
        assertTokenStreamContents(
                excluded.create(whitespaceMockTokenizer(new StringReader("MIT archive"))),
                new String[] {"acr::MIT", "archive"},
                new int[] {1, 1});
    }

    public void testRejectsAnUnknownAcronymOption() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new AcronymTokenFilterFactory(
                                        new HashMap<>(Map.of("emitOriginal", "false"))));
        assertTrue(error.getMessage(), error.getMessage().contains("emitOriginal"));
    }

    public void testOptionalTypeOverrideKeepsTheStreamTypeWhenAbsent() throws Exception {
        var factory =
                new AcronymTokenFilterFactory(
                        new HashMap<>(Map.of("emitBoth", "false", "prefix", "acr::")));
        assertTokenStreamContents(
                factory.create(whitespaceMockTokenizer(new StringReader("MIT archive"))),
                new String[] {"acr::MIT", "archive"},
                new String[] {TypeAttribute.DEFAULT_TYPE, TypeAttribute.DEFAULT_TYPE});
    }

    public void testMixedCases() throws Exception {
        AcronymTokenFilterFactory factory = new AcronymTokenFilterFactory(new HashMap<String, String>() {{
            put("emitBoth", "true");
            put("prefix", "acr::");
            put("setType", "ACRONYM");
        }});
        factory.setExplicitLuceneMatchVersion(true);

        TokenStream stream = factory.create(whitespaceMockTokenizer(new StringReader("DiRAC")));
        assertTokenStreamContents(stream,
                new String[]{"DiRAC", "acr::DiRAC"},
                new String[]{TypeAttribute.DEFAULT_TYPE, "ACRONYM"}
        );
        stream = factory.create(whitespaceMockTokenizer(new StringReader("DiRAc")));
        assertTokenStreamContents(stream,
                new String[]{"DiRAc"},
                new String[]{TypeAttribute.DEFAULT_TYPE}
        );
        stream = factory.create(whitespaceMockTokenizer(new StringReader("DDDDDiRAc5")));
        assertTokenStreamContents(stream,
                new String[]{"DDDDDiRAc5", "acr::DDDDDiRAc5"},
                new String[]{TypeAttribute.DEFAULT_TYPE, "ACRONYM"}
        );
    }
}