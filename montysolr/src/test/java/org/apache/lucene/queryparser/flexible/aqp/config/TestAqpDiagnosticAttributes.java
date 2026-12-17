package org.apache.lucene.queryparser.flexible.aqp.config;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpOptimizationProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.util.AttributeSource;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.response.SolrQueryResponse;
import org.junit.BeforeClass;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedback.TYPE.DEPRECATED;
import static org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedback.TYPE.WARN;
import static org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackEventHandler.ACTION.SAVE_EVENT;
import static org.apache.lucene.queryparser.flexible.aqp.config.AqpFeedbackEventHandler.ACTION.STOP;

public class TestAqpDiagnosticAttributes extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initFixture() throws Exception {
        SolrTestSetup.initCore(
                "solr/collection1/conf/solrconfig-wordcloud.xml",
                "solr/collection1/conf/schema-minimal.xml");
    }

    public void testStoppedFeedbackDoesNotReachLaterHandlersOrDiagnostics() {
        var source = new AttributeSource();
        var feedback = new AqpFeedbackImpl();
        source.addAttributeImpl(feedback);
        feedback.registerEventHandler(event -> event.getType() == WARN ? STOP : SAVE_EVENT);
        var downstream = new ArrayList<AqpFeedbackEvent>();
        feedback.registerEventHandler(
                event -> {
                    downstream.add(event);
                    return SAVE_EVENT;
                });

        var blocked = event(feedback, WARN);
        var delivered = event(feedback, DEPRECATED);
        feedback.sendEvent(blocked);
        feedback.sendEvent(delivered);
        assertEquals(List.of(delivered), downstream);
        assertEquals(List.of(DEPRECATED), feedbackTypes(source));
    }

    public void testRepeatedFeedbackIsReportedOnceAndClearRetainsTheHandler() {
        var source = new AttributeSource();
        var feedback = new AqpFeedbackImpl();
        source.addAttributeImpl(feedback);
        feedback.registerEventHandler(event -> SAVE_EVENT);
        feedback.registerEventHandler(event -> SAVE_EVENT);
        var warning = event(feedback, WARN);
        feedback.sendEvent(warning);
        feedback.sendEvent(warning);
        assertEquals(List.of(WARN), feedbackTypes(source));

        source.clearAttributes();
        assertEquals(List.of(), feedbackTypes(source));
        feedback.sendEvent(event(feedback, DEPRECATED));
        assertEquals(List.of(DEPRECATED), feedbackTypes(source));
    }

    public void testRequestDebugReflectionDistinguishesLocalAndOuterParameters() {
        try (var request = req("q", "title:probe", "df", "title")) {
            var response = new SolrQueryResponse();
            var local = params("df", "abstract");
            var diagnostic = new AqpRequestParamsImpl();
            diagnostic.setRequest(request);
            diagnostic.setResponse(response);
            diagnostic.setParams(request.getParams());
            diagnostic.setLocalParams(local);
            diagnostic.setQueryString("title:probe");
            var source = new AttributeSource();
            source.addAttributeImpl(diagnostic);
            Map<String, Object> snapshot = new LinkedHashMap<>();
            source.reflectWith(
                    (type, name, value) -> {
                        if (type == AqpRequestParams.class) {
                            snapshot.put(name, value);
                        }
                    });
            assertEquals(
                    Map.of(
                            "req",
                            request,
                            "rsp",
                            response,
                            "localParams",
                            local,
                            "params",
                            request.getParams(),
                            "query",
                            "title:probe"),
                    snapshot);
        }
    }

    private static AqpFeedbackEvent event(AqpFeedbackImpl feedback, AqpFeedback.TYPE type) {
        return feedback.createEvent(
                type,
                AqpOptimizationProcessor.class,
                new FieldQueryNode("title", "probe", 0, 5),
                "query feedback");
    }

    private static List<AqpFeedback.TYPE> feedbackTypes(AttributeSource source) {
        var levels = new ArrayList<AqpFeedback.TYPE>();
        source.reflectWith(
                (type, name, value) -> {
                    if (type == AqpFeedback.class && "feedback".equals(name)) {
                        levels.add((AqpFeedback.TYPE) value);
                    }
                });
        return levels;
    }
}
