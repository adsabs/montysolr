package org.apache.solr.handler.batch;

import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.common.params.ModifiableSolrParams;

public class TestBatchHandlerRequestData extends LuceneTestCase {
    public void testStoredQueryDecodesDelimitersWithoutCreatingExtraParameters() throws Exception {
        var data =
                new BatchHandlerRequestData(
                        null,
                        "q=title%3A%22%C3%89%26B%3DC%2B%22&fq=year%3A2024&fq=kind%3Aarticle&blank=");

        var params = data.getReqParams();
        assertEquals("title:\"É&B=C+\"", params.get("q"));
        assertNull(params.get("B"));
        assertArrayEquals(new String[] {"year:2024", "kind:article"}, params.getParams("fq"));
        assertEquals("", params.get("blank"));
    }

    public void testAsciiRequestParametersSurviveTheStoredUrlRoundTrip() throws Exception {
        var original = new ModifiableSolrParams();
        original.set("q", "author:\"Smith, A B\"");
        original.add("fq", "bibcode:2024A&A...", "title:source=survey");
        var request = new BatchHandlerRequestData(null, original);
        var restored = new BatchHandlerRequestData(null, request.url).getReqParams();

        assertEquals(original.get("q"), restored.get("q"));
        assertArrayEquals(original.getParams("fq"), restored.getParams("fq"));
    }
}
