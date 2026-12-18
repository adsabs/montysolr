package org.apache.solr.analysis;

import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;
import org.apache.lucene.analysis.TokenStream;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class TestDateNormalizerFilter extends BaseTokenStreamTestCase {

    public void testRejectsAnUnsupportedOffsetInsteadOfSilentlyUsingTheDefault() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new DateNormalizerTokenFilterFactory(
                                        new HashMap<>(
                                                Map.of(
                                                        "format",
                                                        "yyyy-MM-dd",
                                                        "offset",
                                                        "+10MINUTES"))));
        assertTrue(error.getMessage(), error.getMessage().contains("offset"));
    }

    public void testUnparseableDateEmitsTheSentinelAndDoesNotDropLaterDates() throws Exception {
        var config = new HashMap<String, String>();
        config.put("format", "yyyy-MM-dd|yyyy");
        var factory = new DateNormalizerTokenFilterFactory(config);

        var stream =
                factory.create(whitespaceMockTokenizer(new StringReader("unknown 2023-04-17")));
        assertTokenStreamContents(
                stream, new String[] {"0000-00-00T00:00:00Z", "2023-04-17T00:30:00Z"});
    }

    public void test() throws Exception {
        HashMap<String, String> config = new HashMap<String, String>();
        config.put("format", "yyyy-MM-dd|yy-MM-dd|yy-MM|yyyy");
        DateNormalizerTokenFilterFactory factory = new DateNormalizerTokenFilterFactory(config);

        TokenStream stream;
        stream = factory.create(whitespaceMockTokenizer(new StringReader(
                "2014 2014-00 2014-12 2014-12-01 2014-12-1 2014-12-00 2014-12-0")));
        assertTokenStreamContents(stream,
                new String[]{
                        "2014-01-01T00:00:00Z",
                        "2014-01-01T00:00:00Z",
                        "2014-12-01T00:00:00Z",
                        "2014-12-01T00:30:00Z",
                        "2014-12-01T00:30:00Z",
                        "2014-12-01T00:00:00Z",
                        "2014-12-01T00:00:00Z"}
        );

    }
}
