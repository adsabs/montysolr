package org.apache.lucene.search;

import java.io.IOException;
import java.util.List;

public interface SecondOrderCollector {

    enum FinalValueType {
        ARITHM_MEAN, GEOM_MEAN, ABS_COUNT, ABS_COUNT_TEXT_WEIGHT, MAX_VALUE, MIN_VALUE,
        GEOM_MEAN_NORM, ARITHM_MEAN_NORM, ABS_COUNT_NORM,
        AGRESTI_COULL
    }

    /**
     * Called from the SecondOrderQuery when the Weight object
     * is being created. The searcher is the top searcher, therefore
     * the collector can (should|must) inspect it and discover the
     * subreaders and how they are partitioned
     * <p>
     * Must return true if the initialization succeeded, otherwise
     * the query will not be executed
     *
     * @param searcher         solr index searcher
     * @param firstOrderWeight weight built from the seed query
     */
    boolean searcherInitialization(IndexSearcher searcher, Weight firstOrderWeight) throws IOException;


    /**
     * Returns the sorted list of ScoreDoc hits that belong only
     * to this particular subreader. The range of subreaders is
     * known to the collector because we have inspected the searcher
     * before {@link SecondOrderCollector}
     *
     * @return list of collectors
     */
    List<CollectorDoc> getSubReaderResults(int docBase, int docBaseEnd) throws IOException;


    /**
     * If there are two collector instances, but they do the same,
     * they should return the same hashCode. Usually done as a combination
     * of the field and the cache
     */
    int hashCode();

    boolean equals(Object o);

    /**
     * Called by the Second Order Query before starting the search.
     * The collector should reset its data (it will collect the same
     * data, from the same query; so in theory it could just refuse
     * to collect new ones - which might be faster
     */
    void reset();


    /**
     * Sets how the implementation should compute the final
     * score (as an average of votes, maximum, minimum, etc...)
     */
    void setFinalValueType(FinalValueType type);
    FinalValueType getFinalValueType();

    ScoreMode scoreMode();
    /** A retained seed Weight may need scores even when collection itself does not. */
    default ScoreMode initializationScoreMode() {
        return scoreMode();
    }


    SecondOrderCollector copy();
}
