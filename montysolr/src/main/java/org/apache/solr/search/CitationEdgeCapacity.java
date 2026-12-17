package org.apache.solr.search;

final class CitationEdgeCapacity {
    private CitationEdgeCapacity() {}

    static int next(int size, int currentCapacity) {
        return Math.max(size + 1, (currentCapacity * 3) / 2 + 1);
    }
}
