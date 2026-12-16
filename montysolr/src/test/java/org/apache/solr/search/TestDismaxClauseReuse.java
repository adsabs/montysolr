package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.solr.SolrTestCaseJ4;
import org.junit.BeforeClass;

import java.util.Map;

public class TestDismaxClauseReuse extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initSchema() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        SolrTestSetup.initCore(conf + "solrconfig.xml", conf + "schema.xml");
    }

    public void testReusedParserKeepsPrefixAndOrderedPhraseQueriesDistinct() throws Exception {
        try (var request = req("q", "title:weak*");
                var analyzer = new WhitespaceAnalyzer()) {
            var outer =
                    (AqpExtendedDismaxQParser) QParser.getParser("title:weak*", "adismax", request);
            var parser = outer.new ExtendedSolrQueryParser(outer, "title");
            var ordered = new MemoryIndex();
            ordered.addField("title", "weak lensing", analyzer);
            var reversed = new MemoryIndex();
            reversed.addField("title", "lensing weak", analyzer);

            var prefix = parser.getPrefixQuery("title", "wea");
            var phrase = parser.getFieldQuery("title", "weak lensing", 0);

            assertEquals(1, ordered.createSearcher().count(prefix));
            assertEquals(1, reversed.createSearcher().count(prefix));
            assertEquals(1, ordered.createSearcher().count(phrase));
            assertEquals(0, reversed.createSearcher().count(phrase));
        }
    }

    public void testReusedParserPreservesSignedStopwordInTheNewClauseList() throws Exception {
        String unfielded = "\uFFFC\uFFFC\uFFFC";
        try (var request = req("q", "+the");
                var analyzer = new KeywordAnalyzer()) {
            var outer = (AqpExtendedDismaxQParser) QParser.getParser("+the", "adismax", request);
            var parser = outer.new ExtendedSolrQueryParser(outer, unfielded);
            parser.addAlias(unfielded, 0f, Map.of("series", 1f));
            var index = new MemoryIndex();
            index.addField("series", "the", analyzer);
            var searcher = index.createSearcher();

            parser.setUnfieldedClauseModifiers(outer.splitIntoClauses("+the", false));
            assertEquals(1, searcher.count(parser.getFieldQuery(unfielded, "the", false, false)));

            parser.setUnfieldedClauseModifiers(outer.splitIntoClauses("-the", false));
            assertEquals(1, searcher.count(parser.getFieldQuery(unfielded, "the", false, false)));

            parser.setUnfieldedClauseModifiers(outer.splitIntoClauses("the", false));
            assertNull(parser.getFieldQuery(unfielded, "the", false, false));
        }
    }
}
