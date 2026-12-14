package org.apache.lucene.queryparser.flexible.aqp.util;

import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;

import java.util.List;

public class AqpUtils {

    public enum Modifier {
        PLUS, MINUS, UNKNOWN
    }

    public static String getFirstChildInputString(QueryNode node) {
        return getFirstChildInputString((AqpANTLRNode) node);
    }

    public static String getFirstChildInputString(AqpANTLRNode node) {
        if (node != null && node.getChildren() != null) {
            return ((AqpANTLRNode) node.getChildren().get(0)).getTokenInput();
        }
        return null;
    }

    public static Float getFirstChildInputFloat(AqpANTLRNode node) {
        if (node != null && node.getChildren() != null) {
            return Float.valueOf(((AqpANTLRNode) node.getChildren().get(0))
                    .getTokenInput());
        }
        return null;
    }

    public static Modifier getFirstChildInputModifier(AqpANTLRNode node) {
        if (node != null && node.getChildren() != null) {
            String val = ((AqpANTLRNode) node.getChildren().get(0)).getTokenName();
            if (val.equals("PLUS")) {
                return Modifier.PLUS;
            } else if (val.equals("MINUS")) {
                return Modifier.MINUS;
            } else {
                return Modifier.UNKNOWN;
            }
        }
        return null;
    }

    /**
     * Returns the outermost explicit field enclosing a syntax node, or null if unfielded.
     * Enclosing fields override nested fields, as in AqpFIELDProcessor.
     */
    public static String getExplicitField(QueryNode node) {
        String explicitField = null;
        for (QueryNode ancestor = node.getParent(); ancestor != null; ancestor = ancestor.getParent()) {
            if (ancestor instanceof AqpANTLRNode fieldNode && "FIELD".equals(fieldNode.getTokenLabel())) {
                List<QueryNode> children = fieldNode.getChildren();
                if (children != null && children.size() > 1 && children.get(0) instanceof AqpANTLRNode fieldName) {
                    explicitField = fieldName.getTokenInput();
                }
            }
        }
        return explicitField;
    }

    public static void applyFieldToAllChildren(String field, QueryNode node) {

        if (node instanceof FieldQueryNode) {
            ((FieldQueryNode) node).setField(field);
        }
        if (node.getChildren() != null) {
            for (QueryNode child : node.getChildren()) {
                applyFieldToAllChildren(field, child);
            }
        }
    }
}
