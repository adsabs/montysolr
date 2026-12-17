package org.apache.solr.search;

import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.HashMap;

public class TestDismaxUserFieldPatterns extends LuceneTestCase {
    public void testRenderedPatternsRetainMatchingAndBoostPriorityWhenReusedAsRules() {
        var general = new AqpExtendedDismaxQParser.DynamicField("author_*");
        var precise = new AqpExtendedDismaxQParser.DynamicField("author_normalized_*");
        var excluded = new AqpExtendedDismaxQParser.DynamicField("*_private");
        var patterns = new HashMap<String, Float>();
        patterns.put(general.toString(), 2f);
        patterns.put(precise.toString(), 5f);
        patterns.put("-" + excluded, null);
        var fields = new AqpExtendedDismaxQParser.UserFields(patterns, false);

        assertTrue(fields.isAllowed("author_name"));
        assertTrue(fields.isAllowed("author_normalized_name"));
        assertFalse(fields.isAllowed("author_normalized_private"));
        assertFalse(fields.isAllowed("title_normalized_name"));
        assertEquals(Float.valueOf(2f), fields.getBoost("author_name"));
        assertEquals(Float.valueOf(5f), fields.getBoost("author_normalized_name"));
    }
}
