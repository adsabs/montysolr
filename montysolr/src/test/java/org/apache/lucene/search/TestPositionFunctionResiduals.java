package org.apache.lucene.search;

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

public class TestPositionFunctionResiduals extends MontySolrQueryTestCase {

    private static final String[] FIXTURE_IDS = {"7901", "7902", "7903", "7904"};

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "deploy/adsabs/server/solr/collection1/conf/schema.xml";
        configString = "deploy/adsabs/server/solr/collection1/conf/solrconfig.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Before
    public void addFixtures() {
        assertU(
                adoc(
                        "id",
                        FIXTURE_IDS[0],
                        "bibcode",
                        "position-residual-valid",
                        "institution",
                        "nebula probe",
                        "aff_id",
                        "nebula",
                        "title",
                        "nebula",
                        "author",
                        "source"));
        assertU(
                adoc(
                        "id",
                        FIXTURE_IDS[1],
                        "bibcode",
                        "position-residual-split",
                        "aff_id",
                        "nebula",
                        "institution",
                        "probe"));
        assertU(
                adoc(
                        "id",
                        FIXTURE_IDS[2],
                        "bibcode",
                        "position-residual-late",
                        "institution",
                        "aurora",
                        "institution",
                        "nebula probe",
                        "aff_id",
                        "catalog",
                        "aff_id",
                        "nebula"));
        assertU(
                adoc(
                        "id",
                        FIXTURE_IDS[3],
                        "bibcode",
                        "position-residual-comet",
                        "institution",
                        "comet"));
        assertU(commit("waitSearcher", "true"));
    }

    @After
    public void removeFixtures() {
        for (String id : FIXTURE_IDS) {
            assertU(delI(id));
        }
        assertU(commit("waitSearcher", "true"));
    }

    @Test
    public void testVirtualPhraseStaysWithinOnePhysicalField() {
        assertQ(
                req("q", "pos(inst:\"nebula probe\",1)", "fl", "bibcode"),
                "//*[@numFound='1']",
                "//doc/str[@name='bibcode'][.='position-residual-valid']",
                "not(//doc/str[@name='bibcode'][.='position-residual-split'])",
                "not(//doc/str[@name='bibcode'][.='position-residual-late'])");
    }

    @Test
    public void testComposedVirtualDisjunctionUsesMappedFieldPositions() {
        assertQ(
                req("q", "pos(inst:(nebula OR comet),1)", "fl", "bibcode", "sort", "id asc"),
                "//*[@numFound='3']",
                "//result/doc[1]/str[@name='bibcode'][.='position-residual-valid']",
                "//result/doc[2]/str[@name='bibcode'][.='position-residual-split']",
                "//result/doc[3]/str[@name='bibcode'][.='position-residual-comet']",
                "not(//doc/str[@name='bibcode'][.='position-residual-late'])");
    }

    @Test
    public void testVirtualAliasUsesConfiguredMappedFieldsAndPositionGap() {
        assertQ(
                req("q", "pos(inst:nebula,1)", "fl", "bibcode", "sort", "id asc"),
                "//*[@numFound='2']",
                "//result/doc[1]/str[@name='bibcode'][.='position-residual-valid']",
                "//result/doc[2]/str[@name='bibcode'][.='position-residual-split']",
                "not(//doc/str[@name='bibcode'][.='position-residual-late'])");
    }

    @Test
    public void testOneBasedPositionsQuotedLiteralsAndDefaultEnd() {
        assertQ(
                req("q", "pos(title:nebula,1)", "fl", "bibcode"),
                "//*[@numFound='1']",
                "//doc/str[@name='bibcode'][.='position-residual-valid']");

        assertQ(
                req("q", "pos(title:nebula,\"1\",\"1\")", "fl", "bibcode"),
                "//*[@numFound='1']",
                "//doc/str[@name='bibcode'][.='position-residual-valid']");

        assertQ(req("q", "pos(title:nebula,2)", "fl", "bibcode"), "//*[@numFound='0']");
    }

    @Test
    public void testInvalidPositionRangesDoNotMatch() {
        assertQ(req("q", "pos(title:nebula,3,1)", "fl", "bibcode"), "//*[@numFound='0']");

        assertQ(req("q", "pos(author:source,-1,-2)", "fl", "bibcode"), "//*[@numFound='0']");
    }

    @Test
    public void testExtraPositionArgumentsAreBadRequest() {
        assertQEx(
                "pos rejects more than a query and two range bounds",
                req("q", "pos(title:nebula,1,1,1)"),
                400);
    }

    @Test
    public void testExplicitMappedFieldInsideVirtualSourceIsRejected() {
        assertQEx(
                "A mapped alias cannot be combined with its explicit physical field",
                req("q", "pos(inst:(nebula AND institution:probe),1)"),
                400);
    }

    @Test
    public void testUnmappedMultiFieldSourceIsRejected() {
        assertQEx(
                "An explicit multi-field source is not valid for pos",
                req("q", "pos((title:nebula AND author:source),1)"),
                400);
    }

    @Test
    public void testSinglePhysicalFieldSourceStillMatches() {
        assertQ(
                req("q", "pos(title:nebula,1)", "fl", "bibcode"),
                "//*[@numFound='1']",
                "//doc/str[@name='bibcode'][.='position-residual-valid']");
    }

    @Test
    public void testEscapedVirtualFieldNameUsesConfiguredAlias() {
        assertQ(
                req("q", "pos(i\\nst:nebula,1)", "fl", "bibcode", "sort", "id asc"),
                "//*[@numFound='2']",
                "//result/doc[1]/str[@name='bibcode'][.='position-residual-valid']",
                "//result/doc[2]/str[@name='bibcode'][.='position-residual-split']",
                "not(//doc/str[@name='bibcode'][.='position-residual-late'])");
    }

    @Test
    public void testConstantWrappedVirtualFieldUsesConfiguredPositions() {
        assertQ(
                req("q", "pos(constant(inst:nebula),1)", "fl", "bibcode", "sort", "id asc"),
                "//*[@numFound='2']",
                "//result/doc[1]/str[@name='bibcode'][.='position-residual-valid']",
                "//result/doc[2]/str[@name='bibcode'][.='position-residual-split']",
                "not(//doc/str[@name='bibcode'][.='position-residual-late'])");
    }

    @Test
    public void testConstantWrappedVirtualSourceStillRejectsMappedFieldAmbiguity() {
        assertQEx(
                "A physical mapped field remains ambiguous inside a constant-wrapped virtual source",
                req("q", "pos(constant(inst:(nebula AND institution:probe)),1)"),
                400);
    }

    @Test
    public void testMixedSignedBoundsSelectDifferentIndexedVirtualValues() {
        assertQ(
                req("q", "pos(inst:nebula,-2,1)", "fl", "bibcode", "sort", "id asc"),
                "//*[@numFound='2']",
                "//result/doc[1]/str[@name='bibcode'][.='position-residual-valid']",
                "//result/doc[2]/str[@name='bibcode'][.='position-residual-split']",
                "not(//doc/str[@name='bibcode'][.='position-residual-late'])");

        assertQ(
                req("q", "pos(inst:nebula,-1,2)", "fl", "bibcode", "sort", "id asc"),
                "//*[@numFound='3']",
                "//result/doc[1]/str[@name='bibcode'][.='position-residual-valid']",
                "//result/doc[2]/str[@name='bibcode'][.='position-residual-split']",
                "//result/doc[3]/str[@name='bibcode'][.='position-residual-late']");
    }

    @Test
    public void testVirtualBooleanConjunctsArePositionCheckedPerMappedField() {
        assertQ(
                req("q", "pos(inst:(nebula AND probe),1)", "fl", "bibcode", "sort", "id asc"),
                "//*[@numFound='1']",
                "//doc/str[@name='bibcode'][.='position-residual-split']");
    }
}
