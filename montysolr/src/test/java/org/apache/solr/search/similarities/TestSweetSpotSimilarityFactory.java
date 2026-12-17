package org.apache.solr.search.similarities;

import org.apache.lucene.misc.SweetSpotSimilarity;
import org.apache.lucene.tests.util.LuceneTestCase;
import org.apache.solr.common.params.ModifiableSolrParams;

public class TestSweetSpotSimilarityFactory extends LuceneTestCase {
    public void testConfiguredSweetSpotAppliesEqualNormsInsideTheRangeAndPenalizesBothSides() {
        var factory = new SweetSpotSimilarityFactory();
        factory.init(
                new ModifiableSolrParams().set("min", "2").set("max", "4").set("steepness", "0.5"));
        var similarity = (SweetSpotSimilarity) factory.getSimilarity();

        float plateau = similarity.lengthNorm(3);
        assertEquals(1f, plateau, 0f);
        assertEquals(plateau, similarity.lengthNorm(2), 0f);
        assertEquals(plateau, similarity.lengthNorm(4), 0f);
        assertTrue(similarity.lengthNorm(1) < plateau);
        assertEquals(similarity.lengthNorm(1), similarity.lengthNorm(5), 0f);
        assertTrue(similarity.lengthNorm(6) < similarity.lengthNorm(5));
    }
}
