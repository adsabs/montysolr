package org.apache.lucene.queryparser.flexible.aqp.util;

import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.config.QueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.parser.EscapeQuerySyntax;
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.core.processors.QueryNodeProcessorPipeline;
import org.apache.lucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl;

import java.util.Iterator;
import java.util.List;

/**
 * This class is used for debugging purposes (eg. from unittests
 * or when the query parser was invoked with debuqQuery=true)
 * <p>
 * The debugging output shows the stage of the AST tree after
 * each processing stage completed. Including the changes in
 * the internal 'map'.
 */
public class AqpDebuggingQueryNodeProcessorPipeline extends
        QueryNodeProcessorPipeline {

    EscapeQuerySyntax escaper = new EscapeQuerySyntaxImpl();
    private final Class<? extends QueryNodeProcessorPipeline> originalProcessorClass;

    public AqpDebuggingQueryNodeProcessorPipeline(QueryConfigHandler queryConfig,
                                                  Class<? extends QueryNodeProcessorPipeline> originalClass) {
        super(queryConfig);
        originalProcessorClass = originalClass;
    }

    public QueryNode process(QueryNode queryTree) throws QueryNodeException {
        String oldVal = queryTree.toString();
        String oldMap = harvestTagMap(queryTree);

        int i = 1;
        System.out.println(this.getClass().toGenericString());
        System.out.println("     0. starting");
        System.out.println("--------------------------------------------");
        System.out.println(oldVal);

        Iterator<QueryNodeProcessor> it = this.iterator();

        QueryNodeProcessor processor;
        while (it.hasNext()) {
            processor = it.next();

            System.out.println("     " + i + ". step "
                    + processor.getClass().toString());
            queryTree = processor.process(queryTree);
            String newVal = queryTree.toString();
            String newMap = harvestTagMap(queryTree);
            System.out.println("     Tree changed: "
                    + (newVal.equals(oldVal) ? "NO" : "YES"));

            if (!newMap.equals(oldMap)) {
                System.out.println("     Tags changed: YES");
                System.out.println("     -----------------");
                System.out.println(newMap);
                System.out.println("     -----------------");
            }
            System.out.println(newVal.equals(oldVal) ? (newMap.equals(oldMap) ? "" : newVal) : newVal);

            System.out.println("--------------------------------------------");


            oldVal = newVal;
            oldMap = newMap;
            i += 1;
        }

        System.out.println();
        System.out.println("final result:");
        System.out.println("--------------------------------------------");
        System.out.println(queryTree);
        return queryTree;

    }

    private String harvestTagMap(QueryNode queryTree) {
        StringBuffer output = new StringBuffer();
        harvestTagMapDesc(queryTree, output);
        return output.toString().trim();
    }

    private void harvestTagMapDesc(QueryNode queryTree, StringBuffer output) {
        if (queryTree.getTagMap().size() > 0) {
            output.append(queryTree.toQueryString(escaper));
            output.append(" : ");
            // output.append(queryTree.getClass().getSimpleName());
            // output.append(" : ");
            output.append(queryTree.getTagMap());
            output.append("\n");
        }
        List<QueryNode> children = queryTree.getChildren();
        if (children != null) {
            for (QueryNode child : queryTree.getChildren()) {
                harvestTagMapDesc(child, output);
            }
        }
    }

    public Class<? extends QueryNodeProcessorPipeline> getOriginalProcessorClass() {
        return originalProcessorClass;
    }
}
