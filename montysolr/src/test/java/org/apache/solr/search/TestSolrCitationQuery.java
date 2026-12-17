package org.apache.solr.search;

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.junit.BeforeClass;


public class TestSolrCitationQuery extends MontySolrQueryTestCase {


    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "schema.xml";

        configString = "solrconfig.xml";

        SolrTestSetup.initCore(configString, schemaString);
        indexCitationGraph();
    }

    private static void indexCitationGraph() {
        assertU(adoc("id", "0", "bibcode", "a",
                "reference", "b", "reference", "c", "reference", "b"
        ));
        assertU(adoc("id", "1", "bibcode", "b",
                "reference", "X",
                "citation", "A", "citation", "D"
        ));
        assertU(commit("waitSearcher", "true"));
        assertU(adoc("id", "2", "bibcode", "c",
                "reference", "E", "reference", "F",
                "citation", "A"
        ));
        assertU(adoc("id", "3", "bibcode", "d",
                "reference", "B",
                "citation", "A"
        ));
        assertU(commit("waitSearcher", "true"));
        assertU(adoc("id", "4", "bibcode", "e",
                "citation", "C"
        ));
        assertU(adoc("id", "5", "bibcode", "f",
                "citation", "C"
        ));
        assertU(commit("waitSearcher", "true"));
    }

    public void testBibcodeLookupIsCaseInsensitive() {
        assertQ(req("q", "*:*"),
                "//*[@numFound='6']"
        );

        assertQ(req("q", "bibcode:A", "fl", "bibcode"),
                "//*[@numFound='1']",
                "//result/doc[1]/str[@name='bibcode']='a'"
        );
    }

    public void testCitationsOfUncitedPaperAreEmpty() {
        assertQ(req("q", "citations(bibcode:A)"),
                "//*[@numFound='0']"
        );
    }

    public void testCitationsOperatorsFindCitingPapers() {
        assertQ(req("q", "citations(bibcode:b)", "fl", "bibcode"),
                "//*[@numFound='2']",
                "//result/doc/str[@name='bibcode']='a'",
                "//result/doc/str[@name='bibcode']='d'"
        );


        assertQ(req("q", "joincitations(bibcode:B)", "fl", "bibcode"),
                "//*[@numFound='2']",
                "//result/doc/str[@name='bibcode']='a'",
                "//result/doc/str[@name='bibcode']='d'"
        );
    }

    public void testReferencesOperatorsFindReferencedPapersWithoutDuplicates() {
        assertQ(req("q", "references(bibcode:A)", "fl", "bibcode"),
                "//*[@numFound='3']",
                "//result/doc/str[@name='bibcode']='b'",
                "//result/doc/str[@name='bibcode']='c'",
                "//result/doc/str[@name='bibcode']='d'"
        );
        assertQ(req("q", "joinreferences(bibcode:A)", "fl", "bibcode"),
                "//*[@numFound='3']",
                "//result/doc/str[@name='bibcode']='b'",
                "//result/doc/str[@name='bibcode']='c'",
                "//result/doc/str[@name='bibcode']='d'"
        );


    }

    // Uniquely for Junit 3
    public static junit.framework.Test suite() {
        return new junit.framework.JUnit4TestAdapter(TestSolrCitationQuery.class);
    }

}
