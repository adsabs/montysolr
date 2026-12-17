package org.adsabs.solr.metrics.memory;

import com.sun.management.ThreadMXBean;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.handler.component.ResponseBuilder;
import org.apache.solr.response.SolrQueryResponse;
import org.junit.BeforeClass;

import java.lang.management.ManagementFactory;
import java.util.List;

public class TestRequestMemoryMetrics extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initFixture() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/solrconfig-wordcloud.xml",
                "solr/collection1/conf/schema-minimal.xml");
    }

    public void testMeasuredAllocationDeltaIsExposedInBothResponseChannels() throws Exception {
        var start = new RequestMemoryStartComponent();
        var end = new RequestMemoryEndComponent();
        var bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        try (var request = req()) {
            var response = new SolrQueryResponse();
            var builder = new ResponseBuilder(request, response, List.of(start, end));
            long before = bean.getCurrentThreadAllocatedBytes();
            start.prepare(builder);
            var payload = new byte[4096];
            request.getContext().put("retained-payload", payload);
            end.process(builder);
            long after = bean.getCurrentThreadAllocatedBytes();
            long reported = ((Number) response.getValues().get("allocatedBytes")).longValue();
            assertTrue(
                    "must account for the retained allocation: " + reported,
                    reported >= payload.length);
            assertTrue(
                    "must not exceed the full measurement interval: " + reported,
                    reported <= after - before);
            assertEquals(Long.toString(reported), response.getHttpHeader("X-Allocated-Bytes"));
        }
    }

    public void testComponentDescriptionsDistinguishAllocationSamplingFromReporting() {
        String sampling = new RequestMemoryStartComponent().getDescription();
        String reporting = new RequestMemoryEndComponent().getDescription();
        assertTrue(sampling, sampling.contains("allocated bytes") && sampling.contains("start"));
        assertTrue(reporting, reporting.contains("allocation delta") && reporting.contains("end"));
    }

    public void testRequestWithoutAStartSampleDoesNotPublishAnAllocationMetric() throws Exception {
        try (var request = req()) {
            var response = new SolrQueryResponse();
            var end = new RequestMemoryEndComponent();
            end.process(new ResponseBuilder(request, response, List.of(end)));
            assertNull(response.getValues().get("allocatedBytes"));
            assertNull(response.getHttpHeader("X-Allocated-Bytes"));
        }
    }
}
