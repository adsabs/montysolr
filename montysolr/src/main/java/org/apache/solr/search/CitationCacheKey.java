package org.apache.solr.search;

final class CitationCacheKey {
    private CitationCacheKey() {}

    static int from(int referencesHash, int identifiersHash, int readerHash) {
        return referencesHash ^ identifiersHash ^ readerHash;
    }
}
