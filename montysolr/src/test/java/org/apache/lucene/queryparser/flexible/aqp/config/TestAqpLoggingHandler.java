package org.apache.lucene.queryparser.flexible.aqp.config;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpOptimizationProcessor;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class TestAqpLoggingHandler extends LuceneTestCase {
    public void testAdsConfigurationLogsFeedbackAtItsOwnLevelAndStopsLaterHandlers() {
        var logger = (Logger) LogManager.getLogger(AqpAdsabsLoggingHandler.class);
        Level savedLevel = logger.getLevel();
        var messages = new ArrayList<Map.Entry<String, Level>>();
        var capture =
                new AbstractAppender(
                        "aqp-feedback-capture", null, null, false, Property.EMPTY_ARRAY) {
                    @Override
                    public void append(LogEvent event) {
                        String text = event.getMessage().getFormattedMessage();
                        if (text.startsWith("diagnostic-")) {
                            messages.add(Map.entry(text, event.getLevel()));
                        }
                    }
                };
        capture.start();
        logger.addAppender(capture);
        try {
            logger.setLevel(Level.DEBUG);
            var config = new AqpAdsabsQueryConfigHandler();
            var feedback = config.get(AqpStandardQueryConfigHandler.ConfigurationKeys.FEEDBACK);
            var downstream = new ArrayList<AqpFeedback.TYPE>();
            feedback.registerEventHandler(
                    event -> {
                        downstream.add(event.getType());
                        return AqpFeedbackEventHandler.ACTION.SAVE_EVENT;
                    });
            var term = new FieldQueryNode("title", "probe", 0, 5);
            for (var level :
                    List.of(
                            AqpFeedback.TYPE.INFO,
                            AqpFeedback.TYPE.DEBUG,
                            AqpFeedback.TYPE.WARN,
                            AqpFeedback.TYPE.DEPRECATED)) {
                feedback.sendEvent(
                        feedback.createEvent(
                                level,
                                AqpOptimizationProcessor.class,
                                term,
                                "diagnostic-" + level.name()));
            }

            assertEquals(
                    List.of(
                            Map.entry("diagnostic-INFO", Level.INFO),
                            Map.entry("diagnostic-DEBUG", Level.DEBUG),
                            Map.entry("diagnostic-WARN", Level.WARN)),
                    messages);
            assertTrue(downstream.toString(), downstream.isEmpty());
        } finally {
            logger.setLevel(savedLevel);
            logger.removeAppender(capture);
            capture.stop();
        }
    }
}
