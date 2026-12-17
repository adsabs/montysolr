package org.apache.lucene.queryparser.flexible.aqp.processors;

import org.antlr.runtime.CommonToken;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.util.AqpCommonTree;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.tests.util.LuceneTestCase;

import java.util.Map;

public class TestAqpDEFOPProcessor extends LuceneTestCase {
    public void testSingleChildDefaultOperatorCollapsesNestedDefaultWrappers() throws Exception {
        AqpCommonTree input =
                node(1, "DEFOP", node(1, "DEFOP", node(1, "DEFOP", node(2, "probe"))));

        QueryNode processed = new AqpDEFOPProcessor().process(input.toQueryNodeTree());

        assertTrue(processed instanceof AqpANTLRNode);
        var term = (AqpANTLRNode) processed;
        assertEquals("QNORMAL", term.getTokenName());
        assertEquals("probe", term.getTokenLabel());
        assertTrue(term.isLeaf());
    }

    public void testExtensionReadsTheConfiguredDefaultOperator() throws Exception {
        var processor = new ConfiguredProcessor();
        var config = new StandardQueryConfigHandler();
        processor.setQueryConfigHandler(config);

        config.set(
                StandardQueryConfigHandler.ConfigurationKeys.DEFAULT_OPERATOR,
                StandardQueryConfigHandler.Operator.AND);
        assertEquals(StandardQueryConfigHandler.Operator.AND, processor.configuredOperator());
        config.set(
                StandardQueryConfigHandler.ConfigurationKeys.DEFAULT_OPERATOR,
                StandardQueryConfigHandler.Operator.OR);
        assertEquals(StandardQueryConfigHandler.Operator.OR, processor.configuredOperator());
    }

    public void testExtensionReportsMissingDefaultOperatorConfiguration() {
        var processor = new ConfiguredProcessor();
        var missingConfig = expectThrows(QueryNodeException.class, processor::configuredOperator);
        assertTrue(missingConfig.getMessage(), missingConfig.getMessage().contains("is missing"));

        var config = new StandardQueryConfigHandler();
        config.unset(StandardQueryConfigHandler.ConfigurationKeys.DEFAULT_OPERATOR);
        processor.setQueryConfigHandler(config);
        var missingOperator = expectThrows(QueryNodeException.class, processor::configuredOperator);
        assertTrue(
                missingOperator.getMessage(), missingOperator.getMessage().contains("is missing"));
    }

    private static final class ConfiguredProcessor extends AqpDEFOPProcessor {
        StandardQueryConfigHandler.Operator configuredOperator() throws QueryNodeException {
            return getDefaultOperator();
        }
    }

    private static AqpCommonTree node(int type, String label, AqpCommonTree... children) {
        var tree = new AqpCommonTree(new CommonToken(type, label));
        tree.setTypeToNameMap(Map.of(1, "DEFOP", 2, "QNORMAL"));
        for (AqpCommonTree child : children) {
            tree.addChild(child);
        }
        return tree;
    }
}
