package org.adsabs;

/**
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */


import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queries.mlt.MoreLikeThisQuery;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.TermRangeQuery;
import org.apache.solr.common.util.ContentStream;
import org.apache.solr.common.util.ContentStreamBase;
import org.apache.solr.common.util.ContentStreamBase.StringStream;
import org.apache.solr.common.util.Utils;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.request.SolrQueryRequestBase;
import org.apache.solr.schema.IndexSchema;
import org.apache.solr.schema.IntPointField;
import org.apache.solr.schema.SchemaField;
import org.junit.BeforeClass;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;


/**
 * This test verifies all indexes are in place and the search against
 * them works. This is the main test for the whole ADS search.
 *
 * Exercesis both indexing and searching, as configured
 * for the ADS. The test does not need a working solr installation,
 * it is using both solr example config and the specific ads config.
 *
 *    KEEP IT FREE FROM DEPENDENCIES!!!
 *
 **/
public class TestAdsAllFields extends MontySolrQueryTestCase {

    public void testIdentifierFieldAppliesToEveryGroupClause() throws Exception {
        assertU(delQ("*:*"));
        assertU(commit("waitSearcher", "true", "expungeDeletes", "true"));
        try {
            assertU(adoc("id", "100", "bibcode", "identifier-groups-unicode",
                    "doi", "doi:ŽŠČŘĎŤŇ:123456789"));
            assertU(adoc("id", "201", "bibcode", "issue25-first", "doi", "doi:issue25-first"));
            assertU(adoc("id", "202", "bibcode", "issue25-second", "doi", "doi:issue25-second"));
            assertU(adoc("id", "203", "bibcode", "issue25-wrong-field", "title", "doi:issue25-second"));
            assertU(commit("waitSearcher", "true"));

            assertQ(req("q", "doi:(\"doi:issue25-first\" OR \"doi:issue25-second\")"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='201']",
                    "//doc/str[@name='id'][.='202']",
                    "not(//doc/str[@name='id'][.='203'])");
            assertQ(req("q", "doi:(\"doi:ŽŠČŘĎŤŇ:123456789\" OR \"ŽŠČŘĎŤŇ:123456789\")"),
                    "//*[@numFound='1']", "//doc/int[@name='recid'][.='100']");
        } finally {
            assertU(delQ("*:*"));
            assertU(commit("waitSearcher", "true", "expungeDeletes", "true"));
        }
    }

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "deploy/adsabs/server/solr/collection1/conf/schema.xml";

        configString = "deploy/adsabs/server/solr/collection1/conf/solrconfig.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }

    public void testExportReturnsSortedBibcodesAndScixIds() throws Exception {
        try {
            assertU(
                    adoc(
                            "id",
                            "9002",
                            "bibcode",
                            "2024ApJ...900..102Z",
                            "title",
                            "Export target",
                            "scix_id",
                            "SciX-002"));
            assertU(adoc("id", "9001", "bibcode", "2024ApJ...900..101A", "title", "Export target"));
            assertU(
                    adoc(
                            "id",
                            "9003",
                            "bibcode",
                            "2024ApJ...900..100B",
                            "title",
                            "Other record",
                            "scix_id",
                            "SciX-other"));
            assertU(commit("waitSearcher", "true"));

            Map<?, ?> result =
                    (Map<?, ?>)
                            Utils.fromJSONString(
                                    h.query(
                                            "/export",
                                            req(
                                                    "q",
                                                    "title:target",
                                                    "sort",
                                                    "bibcode asc",
                                                    "fl",
                                                    "bibcode,scix_id")));
            Map<?, ?> response = (Map<?, ?>) result.get("response");
            assertEquals(2L, ((Number) response.get("numFound")).longValue());
            assertEquals(
                    List.of(
                            Map.of("bibcode", "2024ApJ...900..101A"),
                            Map.of("bibcode", "2024ApJ...900..102Z", "scix_id", "SciX-002")),
                    response.get("docs"));
        } finally {
            assertU(delQ("id:(9001 OR 9002 OR 9003)"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    private float scoreFor(String query, String id) throws Exception {
        try (SolrQueryRequest request = req("q", query, "fq", "id:" + id,
                "fl", "id,score", "rows", "1", "wt", "json")) {
            Map<?, ?> result = (Map<?, ?>) Utils.fromJSONString(h.query(request));
            Map<?, ?> response = (Map<?, ?>) result.get("response");
            assertEquals(1L, ((Number) response.get("numFound")).longValue());
            Map<?, ?> document = (Map<?, ?>) ((List<?>) response.get("docs")).get(0);
            assertEquals(id, document.get("id"));
            return ((Number) document.get("score")).floatValue();
        }
    }



    public void testHighlightingInsideReferencesOperator() throws Exception {
        try {
            assertU(adoc("id", "105", "bibcode", "b105", "title", "exoplanet source"));
            assertU(adoc("id", "106", "bibcode", "b106", "title", "exoplanet target",
                    "citation", "b105"));
            assertU(commit("waitSearcher", "true"));
            assertQ(req("defType", "aqp", "q", "references(title:exoplanet)",
                            "hl", "true", "hl.fl", "title", "fl", "id,recid,title"),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='106']",
                    "//lst[@name='106']/arr[@name='title']/str[contains(.,'em>exoplanet')]");
        } finally {
            assertU(delI("105"));
            assertU(delI("106"));
            assertU(commit("waitSearcher", "true"));
        }
    }

    public void testSchemaFields() throws Exception {
        // checking the schema
        IndexSchema schema = h.getCore().getLatestSchema();

        SchemaField field = schema.getField("id");
        assertTrue(field.indexed() && field.stored() && field.isRequired()
                && !field.multiValued());

        field = schema.getUniqueKeyField();
        field.getName().equals("id");

        field = schema.getField("bibcode");
        assertTrue(field.indexed() && field.stored() && field.isRequired()
                && !field.multiValued());
        field.checkSortability();

        field = schema.getField("recid");
        assertTrue(field.indexed() && field.stored() && !field.isRequired()
                && !field.multiValued());
        field.checkSortability();
        assertTrue(field.getType().getClass().isAssignableFrom(IntPointField.class));

        // check field ID is copied to field RECID
        //      List<CopyField> copyFields = schema.getCopyFieldsList("id");
        //      assertTrue(copyFields.size() == 1);
        //      CopyField cField = copyFields.get(0);
        //      cField.getSource().getName().equals("id");
        //      cField.getDestination().getName().equals(F.RECID);
        //      field = cField.getDestination();
    }

    private void indexRepresentativeRecords() throws Exception {
        // check authors are correctly indexed/searched
        assertU(adoc("id", "0", "bibcode", "b1", "author", "Dall'oglio, Antonella"));
        assertU(adoc("id", "1", "bibcode", "b2", "author", "VAN DER KAMP, A; Von Accomazzi, Alberto, III, Dr.;Kao, P'ing-Tzu"));
        assertU(adoc("id", "2", "bibcode", "b3", "author", "'t Hooft, Furst Middle"));
        assertU(adoc("id", "3", "bibcode", "b4", "author", "O, Paul S.; Last, Furst Middle More"));
        assertU(adoc("id", "4", "bibcode", "b5", "author", "O, Paul S.", "author", "Last, Furst Middle More"));
        assertU(adoc("id", "5", "bibcode", "b6", "author", "van Tiggelen, Bart A., Jr."));
        assertU(adoc("id", "6", "bibcode", "b7", "author", "Łuczak, Andrzej;John Doe Jr;Mac Low, Furst Middle;'t Hooft, Furst Middle"));
        assertU(adoc("id", "7", "bibcode", "b8", "author", "Łuczak, Andrzej", "author", "John Doe Jr",
                "author", "Mac Low, Furst Middle", "author", "'t Hooft, Furst Middle"));


        // this one JSON document shows our fields and their values (what is sent to /solr/update)
        String json = "{\"add\": {"
                + "\"doc\": {" +
                "\"id\": 100" +

                // not needed; it will be taken from 'id'
                //", \"recid\": 100" +

                ", \"abstract\": \"all no-sky survey q'i quotient\"" +
                ", \"aff_id\": [\"61814\", \"A1036\", \"-\"]" +
                ", \"aff_abbrev\": [\"CfA\", \"Harvard U/Dep Ast\", \"-\"]" +
                ", \"aff_canonical\": [\"Harvard Smithsonian Center for Astrophysics\", \"Harvard University, Department of Astronomy\", \"-\"]" +
                ", \"aff\": [\"-\", \"NASA Kavli space center, Cambridge, MA 02138, USA\", \"Einstein institute, Zurych, Switzerland\"]" +
                ", \"institution\": [\"CfA\", \"Harvard U/Dep Ast\", \"-\", \"foo/bar baz\"]" +
                ", \"aff_facet\": [[\"A1234\", \"facet abbrev/parent abbrev\"]]" +
                ", \"aff_facet_hier\": [\"1/1812/61814\", \"1/8264/61814\", \"1/1812/A1036\", \"-\"]" +

                ", \"alternate_bibcode\": [\"2014JNuM..455...1a1\", \"2014JNuM..455...1a2\"]" +
                ", \"alternate_title\": \"This is of the alternate\"" +

                // order and length must be the same for author,aff, email
                // missing value must be indicated by '-'
                ", \"author\": [\"t' Hooft, van X\", \"Anders, John Michael\", \"Einstein, A\"]" +
                ", \"author_count\": 5" +
                // author_facet_hier must be generated (solr doesn't modify it)
                ", \"author_facet_hier\": [\"0/T Hooft, V\", \"1/T Hooft, V/T Hooft, Van X\", \"0/Anders, J M\", \"1/Anders, J M/Anders, John Michael\", \"0/Einstein, A\"]" +
                // in the future, this can contain normalized author names
                ", \"author_norm\": [\"t' Hooft, van X\", \"Anders, John Michael\", \"Einstein, A\"]" +

                ", \"bibcode\": \"2014JNuM..455...10B\"" +
                ", \"bibgroup\": [\"Cfa\"]" +
                ", \"bibgroup_facet\": [\"Cfa\"]" +
                /*
                 * Bibstem is derived from bibcode, it is either the bibcode[4:9] OR
                 * bibcode[4:13] when the volume information is NOT present
                 *
                 * So this bibcode: 2012yCat..35a09143M
                 * has bibstem:     yCat, yCat..35a
                 *
                 * But this bicode: 2012yCat..35009143M
                 * has bibstem:     yCat
                 *
                 * Bibstem is not case sensitive (at least for now, so the above values
                 * are lowercased)
                 *
                 */
                ", \"bibstem\": [\"JNuM\", \"JNuM..455\"]" +
                ", \"body\": \"Some fulltext hashimoto added\"" +
                ", \"book_author\": [\"book, author\", \"book, fauthor\"]" +
                ", \"caption\": [\"caption1 captionFoo\", \"caption2\"]" +
                ", \"citation\": [\"2014JNuM..455...10C\", \"2014JNuM..455...10D\"]" +
                ", \"cite_read_boost\": 0.52" +
                ", \"citation_count\": 10" +
                ", \"citation_count_norm\": 0.2" +
                ", \"classic_factor\": 5002" +
                ", \"comment\": [\"comment1 commentFoo\", \"comment2\"]" +
                ", \"database\": [\"ASTRONOMY\", \"PHYSICS\"]" +

                ", \"data\": [\"NED:15\", \"CDS:5\"]" +
                ", \"data_count\": 20" +
                // it is solr format for the pubdate, must be in the right format
                // we need to add 30 minutes to every day; this allows us to search
                // for ranges effectively; thus:
                // 2013-08-5 -> 2013-08-05T00:30:00Z
                // 2013-08   -> 2013-08-01T00:30:00Z
                // 2013      -> 2013-01-01T00:30:00Z
                ", \"date\": \"2013-08-05T00:30:00Z\"" +
                ", \"doctype\": \"article\"" +
                ", \"doctype_facet_hier\": [\"0/Article\", \"1/Article/Book chapter\"]" +
                ", \"doi\": \"doi:ŽŠČŘĎŤŇ:123456789\"" +
                ", \"editor\": [\"t' Hooft, van X\"]" +
                ", \"eid\": \"00001\"" +
                ", \"email\": [\"-\", \"anders@email.com\", \"-\"]" +
                // entry_date --> see below
                ", \"esources\": [\"AUTHOR_HTML\", \"PUB_PDF\"]" +
                // Field that contains both grant ids and grant agencies.
                ", \"grant\": [\"NASA\", \"123456-78\", \"NSF-AST\", \"0618398\"]" +
                // grant_agency/grant_id
                ", \"grant_facet_hier\": [\"0/NASA\", \"1/NASA/123456-78\"]" +
                // pipeline is now filling this field (we do no more copyfield)
                ", \"identifier\": [\"arxiv:1234.5678\", \"ARXIV:hep-ph/1234\", \"2014JNuM..455...1a1\", \"2014JNuM..455...1a2\", \"2014JNuM..455...10B\"]" +
                ", \"ids_data\": [\"{whatever: here there MAST}\"]" +
                ", \"issue\": \"24i\"" +

                ", \"keyword\": [\"Classical statistical mechanics\", \"foo bar\"]" +
                ", \"keyword_norm\": [\"angular momentum\", \"89.20.Hh\"]" +
                ", \"keyword_schema\": [\"ADS\", \"PACS Codes\"]" +
                ", \"keyword_facet\": [\"angular momentum kw\"]" +

                // ["{whatever: here there MAST}",
                // {"foo": ["bar", "baz"], "one": {"two": "three"}}
                ", \"links_data\": [\"{whatever: here there MAST}\"," +
                "\"{\\\"foo\\\": [\\\"bar\\\", \\\"baz\\\"], \\\"one\\\": {\\\"two\\\": \\\"three\\\"}}\"]" +

                ", \"nedid\": [\"X+1-5 =6\", \"foo bar\"]" +
                ", \"nedtype\": [\"Other\", \"type2\"]" +
                ", \"ned_object_facet_hier\": [ \"0/Other\", \"1/Other/X+1-5 =6\", \"0/type2\", \"1/type2/foo bar\"]" +

                ", \"orcid_pub\": [\"1111-2222-3333-4444\", \"-\", \"0000-0002-4110-3511\"]" +
                ", \"orcid_user\": [\"-\", \"-\", \"0000-0002-4110-3511\"]" +
                ", \"orcid_other\": [\"1111-2222-3333-4444\", \"1111-2222-3333-5555\", \"-\"]" +
                ", \"origin\": [\"Springer\", \"ADS Metadata\"]" +

                // we actually index only the first token '2056'
                ", \"page\": [\"2056\", \"55\"]" +
                ", \"page_count\": 23" +
                ", \"page_range\": \"23-55s\"" +
                // this list should contain normalized values
                ", \"property\": [\"Catalog\", \"Nonarticle\", \"Data\"]" +
                // must be: "yyyy-MM-dd (metadata often is just: yyyy-MM|yyyy)
                ", \"pubdate\": \"2013-08-05\"" +
                ", \"publisher\": \"Academic Press\"" +
                ", \"pubnote\": [\"pubnote1 pubnoteFoo\", \"pubnote2\"]" +
                ", \"read_count\": 50" +
                ", \"reader\": [\"abaesrwersdlfkjsd\", \"asfasdflkjsdfsldj\"]" +
                ", \"reference\": [\"2014JNuM..455...10R\", \"2014JNuM..455...10T\"]" +
                ", \"series\": \"s123\"" +
                ", \"simbad_object_facet_hier\": [\"0/HII Region\", \"1/HII Region/9000000\"]" +
                ", \"simbtype\": [\"Galaxy\", \"HII Region\"]" +
                ", \"simbid\": [5, 3000001]" +
                ", \"title\": \"This is of the title\"" +

                ", \"update_timestamp\": \"2010-03-04T22:01:32.809Z\"" +
                ", \"version\": \"1.2.3\"" +
                ", \"volume\": \"l24\"" +
                ", \"year\": \"2013\"" +

                // timestamps grouped for sanity-sake
                ", \"entry_date\": \"2017-09-19T11:01:32.809000Z\"" + // iso format (2017-09-19T11:01:32.809+00:00) is NOT accepted
                ", \"metadata_ctime\": \"2017-09-19T11:01:32.809Z\"" +   // missing 'Z' (not accepted)
                ", \"metadata_mtime\": \"2017-09-19T11:01:32.809Z\"" +
                ", \"fulltext_ctime\": \"2017-09-19T11:01:32.809Z\"" +
                ", \"fulltext_mtime\": \"2017-09-19T11:01:32.809Z\"" +
                ", \"nonbib_ctime\": \"2017-09-19T11:01:32.809Z\"" +
                ", \"nonbib_mtime\": \"2017-09-19T11:01:32.809Z\"" +
                ", \"metrics_ctime\": \"2017-09-19T11:01:32.809Z\"" +
                ", \"metrics_mtime\": \"2017-09-19T11:01:32.809Z\"" +
                ", \"orcid_ctime\": \"2017-09-19T11:01:32.809Z\"" +
                ", \"orcid_mtime\": \"2017-09-19T11:01:32.809Z\"" +


                "}" +
                "}}";
        updateJ(json, null);


        assertU(adoc("id", "101", "bibcode", "2014JNuM..455...10C",
                "title", "citation 1", "read_count", "0", "cite_read_boost", "0.4649",
                "classic_factor", "5000", "citation", "2014JNuM..455...10B",
                "reader", "0xeeeeeeee", "reader", "1xeeeeeeee", "reader", "2xeeeeeeee"));
        assertU(adoc("id", "102", "bibcode", "2014JNuM..455...10D",
                "title", "citation 2", "read_count", "1", "cite_read_boost", "0.373",
                "classic_factor", "1500", "citation", "2014JNuM..455...10B"));
        assertU(adoc("id", "103", "bibcode", "2014JNuM..455...10R",
                "title", "reference 1", "read_count", "19", "cite_read_boost", "0.2416",
                "classic_factor", "0", "reader", "4xeeeeeeee", "reader", "1xeeeeeeee"));
        assertU(adoc("id", "104", "bibcode", "2014JNuM..455...10T",
                "title", "reference 2", "read_count", "15", "cite_read_boost", "0.4104"));

        assertU(commit());
        assertU(adoc("id", "20", "bibcode", "b20", "title", "datetest",
                "pubdate", "1976-01-01", "date", "1976-01-01T00:30:00Z"));
        assertU(adoc("id", "21", "bibcode", "b21", "title", "datetest",
                "pubdate", "1976-01-02", "date", "1976-01-02T00:30:00Z"));
        assertU(adoc("id", "22", "bibcode", "b22", "title", "datetest",
                "pubdate", "1976-02-01", "date", "1976-02-01T00:30:00Z"));
        assertU(adoc("id", "23", "bibcode", "b23", "title", "datetest",
                "pubdate", "1976-01-02", "date", "1976-01-02T00:30:00Z"));
        assertU(adoc("id", "24", "bibcode", "b24", "title", "datetest",
                "pubdate", "1976-30-12", "date", "1976-12-30T00:30:00Z")); // year 76 had only 30 days in Dec
        assertU(adoc("id", "25", "bibcode", "b25", "title", "datetest",
                "pubdate", "1977-01-01", "date", "1977-01-01T00:30:00Z"));

        assertU(adoc("id", "50", "bibcode", "b50", "author", "Bond, E J"));
        assertU(adoc("id", "51", "bibcode", "b51", "author", "Bond, Edwin James"));
        assertU(adoc("id", "52", "bibcode", "b52", "author", "Bond, E James"));
        assertU(adoc("id", "53", "bibcode", "b53", "author", "Bond, Edwin J"));
        assertU(adoc("id", "54", "bibcode", "b54", "author", "Bond, EJames"));
        assertU(adoc("id", "55", "bibcode", "b55", "author", "Bond, E"));
        assertU(adoc("id", "56", "bibcode", "b56", "author", "Bond, J"));
        assertU(adoc("id", "57", "bibcode", "b57", "author", "Bond,"));

        assertU(adoc("id", "60", "bibcode", "b60", "abstract", "all no-sky survey"));


        assertU(commit("waitSearcher", "true"));
    }

    public void testNedTitleSynonymSearch() throws Exception {
        assertU(adoc("id", "100", "bibcode", "title-synonym-base"));
        assertU(commit("waitSearcher", "true"));

        assertU(adoc("id", "9801", "bibcode", "2014NED...980...01A", "title", "NED"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("q", "title:NED"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9801']");
        assertQ(req("q", "title:\"NASA ipac extragalactic database\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9801']");
        assertQ(req("q", "title:\"NED database\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9801']");
        assertQ(req("q", "title:\"NED data base\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9801']");
        assertQ(req("q", "title:\"NASA IPAC extragalactic datbase\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9801']");
        assertQ(req("q", "title:\"nasa extra galactic data base\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9801']");

        assertU(adoc("id", "9802", "bibcode", "2014NED...980...02A",
                "title", "prefix NED suffix"));
        assertU(adoc("id", "9804", "bibcode", "2014NED...980...04A",
                "title", "national aeronautics and space administration ipac extragalactic database"));
        assertU(adoc("id", "9805", "bibcode", "2014NED...980...05A",
                "title", "prefix NED gap suffix"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("q", "title:\"NASA ipac extragalactic database\"",
                        "fq", "{!terms f=id}9801,9804"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='9801']",
                "//doc/str[@name='id'][.='9804']");
        assertQ(req("q", "title:\"prefix NASA ipac extragalactic database suffix\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9802']",
                "not(//doc/str[@name='id'][.='9805'])");
        assertQ(req("q", "title:\"prefix NASA ipac extragalactic database suffix\"~1"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='9802']",
                "//doc/str[@name='id'][.='9805']");
        assertU(adoc("id", "9806", "bibcode", "2014NED...980...06A",
                "title", "administration space aeronautics national"));
        assertU(commit("waitSearcher", "true"));
        try {
            assertQ(req("q", "title:\"NASA\""),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9804']",
                    "not(//doc/str[@name='id'][.='9806'])");
        } finally {
            assertU(delI("9806"));
            assertU(commit("waitSearcher", "true"));
        }
        assertQ(req("q", "title:\"prefix  NASA ipac extragalactic database suffix\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9802']",
                "not(//doc/str[@name='id'][.='9805'])");
        assertQ(req("q", "title:\"prefix NASA  ipac extragalactic   database suffix\""),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='9802']",
                "not(//doc/str[@name='id'][.='9805'])");
        assertU(adoc("id", "9807", "bibcode", "2014NED...980...07A",
                "title", "prefix national aeronautics and space administration ipac extragalactic database suffix"));
        assertU(commit("waitSearcher", "true"));
        try {
            assertQ(req("q", "title:\"prefix NASA  ipac extragalactic   database suffix\"",
                            "fq", "{!terms f=id}9805,9807"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9807']",
                    "not(//doc/str[@name='id'][.='9805'])");
        } finally {
            assertU(delI("9807"));
            assertU(commit("waitSearcher", "true"));
        }
        assertU(delI("9801"));
        assertU(delI("9802"));
        assertU(delI("9804"));
        assertU(delI("9805"));
        // MLT below uses corpus statistics, including unmerged deleted postings.
        assertU(commit("waitSearcher", "true", "expungeDeletes", "true"));
        assertQ(req("q", "id:100"),
                "//*[@numFound='1']"
        );
    }

    public void testIdentifiersAndSimpleTextFields() throws Exception {
        indexRepresentativeRecords();

        /*
         * id - str type, the unique id key, we do no processing
         */

        assertQ(req("q", "id:100"), "//*[@numFound='1']");
        assertQ(req("q", "id:0100"), "//*[@numFound='0']");

        /*
         * recid - recid is a int field
         */
        assertQ(req("q", "recid:100"), "//*[@numFound='1']");
        assertQ(req("q", "recid:0100"), "//*[@numFound='1']");
        assertQ(req("q", "recid:[99 TO 100]"), "//*[@numFound='1']");
        assertQ(req("q", "recid:[99 TO *]"), "//*[@numFound>='1']");


        /*
         * bibcodes
         */

        assertQ(req("q", "bibcode:2014JNuM..455...10B"), "//*[@numFound='1']");
        assertQ(req("q", "bibcode:2014Jnum..455...10b"), "//*[@numFound='1']");
        assertQ(req("q", "bibcode:2014JNuM..*"), "//*[@numFound='5']");
        assertQ(req("q", "bibcode:2014JnUm..*"), "//*[@numFound='5']");
        assertQ(req("q", "bibcode:2014JNu?..455...10B"), "//*[@numFound='1']");
        assertQ(req("q", "bibcode:2014JNuM..*", "sort", "bibcode desc,date desc"), "//*[@numFound='5']");

        /*
         * alternate_bibcode
         */
        assertQ(req("q", "alternate_bibcode:2014JNuM..455...1a2"), "//*[@numFound='1']");
        assertQ(req("q", "identifier:2014JNuM..455...1a2"), "//*[@numFound='1']");

        /*
         * bibstem
         */
        assertQ(req("q", "bibstem:JNUM"), "//*[@numFound='1']");
        assertQ(req("q", "bibstem:jnum"), "//*[@numFound='1']");

        assertQ(req("q", "bibstem:jnum..455"), "//*[@numFound='1']");
        assertQ(req("q", "bibstem:jnum..45*"), "//*[@numFound='1']");
        assertQ(req("q", "bibstem:jnum..45?"), "//*[@numFound='1']");


        //XXX: this has changed, the last dot gets removed when we try to guess regex query
        // need a better solution for this ambiguity yCat..* becomes 'yCat.*'
        assertQ(req("q", "bibstem:jnum..*"), "//*[@numFound='1']");
        assertQ(req("q", "bibstem:jnum.*"), "//*[@numFound='1']");
        assertQ(req("q", "bibstem:jnum*"), "//*[@numFound='1']");


        /*
         * caption
         */
        assertQ(req("q", "caption:caption1"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQ(req("q", "caption:captionfoo"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");


        /*
         * comment
         */
        assertQ(req("q", "comment:comment1"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQ(req("q", "comment:commentfoo"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");

        /*
         * collection
         *
         * mapped to search inside database
         */

        assertQ(req("q", "collection:astronomy"), "//*[@numFound='1']");
        assertQ(req("q", "collection:ASTRONOMY"), "//*[@numFound='1']");
        assertQ(req("q", "collection:ASTRONOM*"), "//*[@numFound='1']");

        /*
         * doi:
         *
         * According to the standard, doi can contain almost any utf-8
         * char
         */

        assertQ(req("q", "doi:\"doi:ŽŠČŘĎŤŇ:123456789\""), "//*[@numFound='1']");
        assertQ(req("q", "doi:ŽŠČŘĎŤŇ\\:123456789"), "//*[@numFound='1']");
        assertQ(req("q", "doi:\"doi:žščřďťň:123456789\""), "//*[@numFound='1']");
        //assertQ(req("q", "doi:\"doi:žščŘĎŤŇ?123456789\""), "//*[@numFound='1']");
        assertQ(req("q", "doi:\"doi:žščŘĎŤŇ\\?123456789\""), "//*[@numFound='0']");
    }

    public void testAuthorAffiliationAndIdentitySearch() throws Exception {
        indexRepresentativeRecords();

        /*
         * author
         *
         * here we really test only the import mechanism, the order of authors
         * and duplication and constant scoring. The parsing logic has its own unittest
         */
        assertQ(req("q", "author:\"Einstein, A\"",
                        "aqp.constant_scoring", "author^13 title^12",
                        "aqp.classic_scoring.modifier", "0.48",
                        "fl", "recid,score"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']",
                "//doc/float[@name='score'][.='13.0']" // 13.00 * (cite_read_boost + aqp.classic_scoring.modifier)
        );
        assertQ(req("q", "author:\"Einstein, A\" AND author:\"Anders\"",
                        "aqp.constant_scoring", "author^13",
                        "aqp.classic_scoring.modifier", "0.48",
                        "fl", "recid,score"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']",
                "//doc/float[@name='score'][.='26.0']");
        assertQ(req("q", "author:\"Einstein, A\" OR author:\"Anders\"",
                        "aqp.constant_scoring", "author^13",
                        "aqp.classic_scoring.modifier", "0.48",
                        "fl", "recid,score"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']",
                "//doc/float[@name='score'][.='26.0']");

        assert responseFor(
                        req("q", "author:\"Einstein, A\"", "fl", "author_norm", "indent", "false"))
                .contains(
                        "<arr name=\"author_norm\">"
                                + "<str>t' Hooft, van X</str>"
                                + "<str>Anders, John Michael</str>"
                                + "<str>Einstein, A</str></arr>");

        // Leading apostrophes retain a word boundary; internal elisions join letters.
        assertQ(req("q", "author:\"'t Hoof*\""),
                "//*[@numFound='2']",
                "//doc/int[@name='recid'][.='2']",
                "//doc/int[@name='recid'][.='7']");
        assertQ(req("q", "author:\"t' Hoof*\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");

        /*
         * book_author
         */
        assertQ(req("q", "book_author:\"book, fauthor\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");

        /*
         * author_count
         */
        assertQ(req("q", "author_count:5"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQ(req("q", "author_count:[0 TO 6]"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");

        /*
         * pos() testing on the author search
         */
        assertQ(req("q", "pos(author:\"Anders, John Michael\", 2)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "pos(author:\"Anders, John Michael\", 1, 2)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "pos(author:\"Einstein, A\", 1, 2)"),
                "//*[@numFound='0']"
        );


        /*
         * author facets - should be case insensitive
         */

        assertQ(req("q", "author_facet_hier:\"0/Anders, J M\""), "//*[@numFound='1']");
        assertQ(req("q", "author_facet_hier:\"0/anders, j m\""), "//*[@numFound='1']");
        assertQ(req("q", "author_facet_hier:\"1/Anders, J M/Anders, John Michael\""), "//*[@numFound='1']");
        assertQ(req("q", "author_facet_hier:\"1/Anders, J M/ANDERS, john michael\""), "//*[@numFound='1']");
        assertQ(req("q", "author_facet_hier:\"1/Einstein, A\""), "//*[@numFound='0']");


        /*
         * affil - is a virtual field;
         * all aff_ fields must be the same order as authors
         */

        assertQ(req("q", "affil:NASA"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "affil:NASA AND author:\"Anders\""),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "affil:SPACE"), "//*[@numFound='0']"); // be case sensitive with uppercased query terms
        assertQ(req("q", "affil:KAVLI"), "//*[@numFound='0']"); // same here
        assertQ(req("q", "affil:kavli"), // otherwise case-insensitive
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "affil:Kavli"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "affil:\"kavli space\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );

        assertQ(req("q", "institution:\"foo\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "institution:\"bar baz\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "institution:\"foo/bar baz\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "institution:\"foo bar\""),
                "//*[@numFound='0']"
        );
        assertQ(req("q", "institution:\"baz\""),
                "//*[@numFound='0']");

        // inst -> institution (synonym)
        assertQ(req("q", "inst:\"foo\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        // A virtual field expands to both aff_id and institution.  Positional
        // matching must be applied independently to each physical field.
        assertQ(req("q", "pos(inst:\"foo\", 4)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "pos(inst:\"A1036\", 2)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        // Exercise the negative index against exact affiliation keywords rather
        // than the display value Harvard U/Dep Ast, whose analyzer shape is not
        // a plain searchable phrase.
        assertU(adoc("id", "19201", "bibcode", "b19201",
                "institution", "slot0",
                "institution", "target",
                "institution", "slot2",
                "institution", "slot3"));
        assertU(adoc("id", "19202", "bibcode", "b19202",
                "institution", "target",
                "institution", "slot1",
                "institution", "slot2",
                "institution", "slot3"));
        assertU(commit());
        try {
            assertQ(req("q", "pos(inst:target,-3)"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='19201']",
                    "not(//doc/str[@name='id'][.='19202'])");
        } finally {
            assertU(delI("19201"));
            assertU(delI("19202"));
            assertU(commit());
        }
        assertU(adoc("id", "19204", "bibcode", "b19204", "aff_id", "scorebranch"));
        assertU(adoc("id", "19205", "bibcode", "b19205", "institution", "scorebranch"));
        assertU(commit());
        try {
            // Compare each virtual branch with its physical-field consumer: the
            // configured aff_id^2 branch doubles its same-field score, while the
            // institution branch retains its physical score.
            assertQ(req("q", "pos(inst:scorebranch,1)", "fl", "id"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='19204']",
                    "//doc/str[@name='id'][.='19205']");
            float physicalAffiliation = scoreFor("pos(aff_id:scorebranch,1)", "19204");
            float virtualAffiliation = scoreFor("pos(inst:scorebranch,1)", "19204");
            float physicalInstitution = scoreFor("pos(institution:scorebranch,1)", "19205");
            float virtualInstitution = scoreFor("pos(inst:scorebranch,1)", "19205");
            assertTrue(virtualAffiliation > physicalAffiliation);
            assertEquals(2.0f, virtualAffiliation / physicalAffiliation, 0.00001f);
            assertEquals(1.0f, virtualInstitution / physicalInstitution, 0.00001f);
        } finally {
            assertU(delI("19204"));
            assertU(delI("19205"));
            assertU(commit());
        }
        assertU(adoc("id", "19206", "bibcode", "b19206", "institution", "aff_id:foo"));
        assertU(commit());
        try {
            assertQ(req("q", "pos(inst:\"aff_id:foo\",1)", "fl", "id"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='19206']");
        } finally {
            assertU(delI("19206"));
            assertU(commit());
        }
        assertQ(req("q", "pos(inst:(foo AND \"bar baz\"), 4)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "pos(inst:(foo AND missing), 4)"),
                "//*[@numFound='0']"
        );
        assertQ(req("q", "pos(inst:(foo NOT \"bar baz\"), 4)"),
                "//*[@numFound='0']"
        );
        // The deployed HST synonym must survive virtual-field positional projection
        // even when only the expanded phrase is present in the fixture.
        assertU(adoc("id", "19203", "bibcode", "b19203", "title", "Hubble Space Telescope"));
        assertU(commit());
        try {
            assertQ(req("q", "pos(abs:HST,1)"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='19203']");
            assertQ(req("q", "pos(inst:(foo^2 OR baz),4)"),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='100']");
            assertQ(req("q", "pos(inst:foo^2,4)"),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='100']");
        } finally {
            assertU(delI("19203"));
            assertU(commit());
        }
        assertQueryParseException(req("q", "pos((inst:foo AND title:foo), 1)"));
        assertQ(req("q", "pos(constant(inst:foo),4)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQueryParseException(req("q", "pos(constant(inst:foo AND title:foo), 1)"));
        assertQueryParseException(req("q", "pos(orcid_pub:foo OR orcid_user:foo OR orcid_other:foo, 1)"));


        assertQ(req("q", "affil:\"Kavli\""),
                "//*[@numFound='1']");
        assertQ(req("q", "aff_canonical:\"Harvard\""),
                "//*[@numFound='1']");
        // assertQ(req("q", "aff_facet:\"A1234\""),
        //  	"//*[@numFound='1']");
        assertQ(req("q", "aff_id:\"61814\""),
                "//*[@numFound='1']");
        assertQ(req("q", "aff:\"02138\""),
                "//*[@numFound='1']");
        assertQ(req("q", "aff_canonical:\"Smithsonian\""),
                "//*[@numFound='1']");
        assertQ(req("q", "institution:\"Harvard U/Dep Ast\""),
                "//*[@numFound='1']");

        assert responseFor(req("q", "recid:100", "indent", "false", "fl", "aff"))
                .contains(
                        "<arr name=\"aff\">"
                                + "<str>-</str>"
                                + "<str>NASA Kavli space center, Cambridge, MA 02138, USA</str>"
                                + "<str>Einstein institute, Zurych, Switzerland</str></arr>");
        assertQ(req("q", "=affil:\"acr::nasa\" AND recid:100"),
                "//*[@numFound='1']"
        );
        assertQ(req("q", "pos(aff:kavli, 2) AND recid:100"),
                "//*[@numFound='1']"
        );


        /*
         * editor
         */
        assertQ(req("q", "editor:\"'t hooft, v x\""),
                "//*[@numFound='0']");
        assertQ(req("q", "editor:\"t' hooft, v x\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");


        /*
         * email
         */
        assertQ(req("q", "email:anders@email.com"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "pos(email:anders@email.com, 2)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "pos(email:anders@email.com, 1)"),
                "//*[@numFound='0']"
        );

        assertQ(req("q", "email:anders@*"), "//*[@numFound='1']");

        // one has to use pos() to combine author and email
        assertQ(req("q", "email:anders@email.com AND author:\"Einstein, A\""),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "pos(email:anders@email.com, 2) AND pos(author:\"Anders\", 2)"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        /*
         * entdate - human readable form of entry_date
         * entry_date
         */
        assertQ(req("q", "entry_date:\"2017-09-19T11:01:32.809Z\""),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        assertQ(req("q", "pubdate:2013-08-05"),
                "//*[@numFound='1']"
        );
        assertQ(req("q", "entdate:2017-09-19"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "entdate:2017-09"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "entdate:2017"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        // order/gaps are important
        assert responseFor(req("q", "recid:100", "indent", "false", "fl", "email"))
                .contains(
                        "<arr name=\"email\">"
                                + "<str>-</str>"
                                + "<str>anders@email.com</str>"
                                + "<str>-</str></arr>");

        // Isolated documents make each underlying virtual-field branch
        // observable and provide controls for negative positional indices.
        assertU(adoc("id", "200", "bibcode", "orcid-pub-first",
                "orcid_pub", "pub-first"));
        assertU(adoc("id", "201", "bibcode", "orcid-user-first",
                "orcid_user", "user-first"));
        assertU(adoc("id", "202", "bibcode", "orcid-other-first",
                "orcid_other", "other-first"));
        assertU(adoc("id", "203", "bibcode", "orcid-pub-last",
                "orcid_pub", "pub-before", "orcid_pub", "pub-last"));
        assertU(adoc("id", "205", "bibcode", "inst-quoted-prefix",
                "institution", "institution:foo"));
        assertU(commit());
        assertU(adoc("id", "204", "bibcode", "orcid-hst-synonym",
                "title", "Hubble Space Telescope"));
        assertU(commit());
        try {
            /*
             * orcid, added 30/12/14; they must correspond to the author array
             * - updated 13/11/15 - orcid field is now a virtual one; and we have
             *   orcid_pub,_user,_other
             */
            assertQ(req("q", "orcid_pub:1111-2222-3333-4444"),
                    "//doc/int[@name='recid'][.='100']",
                    "//*[@numFound='1']"
            );
            assertQ(req("q", "orcid_pub:1111*"),
                    "//doc/int[@name='recid'][.='100']",
                    "//*[@numFound='1']"
            );
            assert responseFor(req("q", "recid:100", "indent", "false", "fl", "orcid_pub"))
                    .contains(
                            "<arr name=\"orcid_pub\">"
                                    + "<str>1111-2222-3333-4444</str>"
                                    + "<str>-</str>"
                                    + "<str>0000-0002-4110-3511</str></arr>");
            // this is only present in orcid_other
            assertQ(req("q", "orcid:1111-2222-3333-5555"),
                    "//doc/int[@name='recid'][.='100']",
                    "//*[@numFound='1']"
            );
            assertQ(req("q", "orcid_other:1111-2222-3333-5555"),
                    "//doc/int[@name='recid'][.='100']",
                    "//*[@numFound='1']"
            );
            assertQ(req("q", "orcid:\"^1111-2222-3333-4444\""),
                    "//doc/int[@name='recid'][.='100']",
                    "//*[@numFound='1']");
            assertQ(req("q", "orcid:\"^0000-0002-4110-3511\""),
                    "//*[@numFound='0']");
            assertQ(req("q", "orcid:\"^pub-first\""),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='200']");
            assertQ(req("q", "orcid:\"^user-first\""),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='201']");
            assertQ(req("q", "orcid:\"^other-first\""),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='202']");
            // Exact matching bypasses ORCID punctuation normalization, so query the indexed token.
            assertQ(req("q", "pos(=orcid:\"pubfirst\",1)"),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='200']");
            assertQ(req("q", "pos(orcid:\"pub-last\",-1)"),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='203']");
            assertQ(req("q", "pos(orcid:\"pub-before\",-1)"),
                    "//*[@numFound='0']");
            assertQ(req("q", "pos(orcid:(pub-first AND user-first),1)"),
                    "//*[@numFound='0']");
            assertQ(req("q", "pos(orcid:(pub-first^2 OR user-first),1)",
                            "rows", "2", "sort", "score desc"),
                    "//*[@numFound='2']",
                    "//result/doc[1]/int[@name='recid'][.='200']",
                    "//result/doc[2]/int[@name='recid'][.='201']");
            assertQ(req("q", "pos(abs:HST,1)"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='204']");
            assertQ(req("q", "pos(inst:\"institution:foo\",1)"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='205']");
            assertQEx("Explicit mixed-field positional queries remain invalid",
                    req("q", "pos(title:foo OR abstract:bar,1)"), 400);
            assertQEx("Explicit mixed ORCID-field positional queries remain invalid",
                    req("q", "pos(orcid_pub:pub-first OR orcid_user:user-first OR orcid_other:other-first,1)"),
                    400);
        } finally {
            assertU(delI("200"));
            assertU(delI("204"));
            assertU(delI("201"));
            assertU(delI("202"));
            assertU(delI("203"));
            assertU(delI("205"));
            assertU(commit());
        }
    }

    public void testBibliographicAndKeywordFields() throws Exception {
        indexRepresentativeRecords();

        /*
         * page
         */
        assertQ(req("q", "page:2056"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQ(req("q", "page:2056 AND page:55"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");

        /*
         * eid
         */
        assertQ(req("q", "eid:00001"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");

        /*
         * version
         */
        assertQ(req("q", "version:1.2.3"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");


        /*
         * volume
         */
        assertQ(req("q", "volume:l24"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQ(req("q", "volume:24"),
                "//*[@numFound='0']");

        /*
         * issue
         */
        assertQ(req("q", "issue:24i"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");


        /*
         * database & bibgroup
         */
        assertQ(req("q", "database:astronomy"), "//*[@numFound='1']");
        assertQ(req("q", "database:ASTRONOMY"), "//*[@numFound='1']");
        assertQ(req("q", "database:ASTRONOM*"), "//*[@numFound='1']");

        assertQ(req("q", "bibgroup:cfa"), "//*[@numFound='1']");
        assertQ(req("q", "bibgroup:CFA"), "//*[@numFound='1']");
        assertQ(req("q", "bibgroup:cf*"), "//*[@numFound='1']");
        assertQ(req("q", "bibgroup:CF*"), "//*[@numFound='1']");
        assertQ(req("q", "bibgroup:?FA", "qt", "/query", "aqp.allow.leading_wildcard", "true"),
                "//*[@numFound='1']");

        // facets are case sensitive and  you must get the exact wording
        // TODO: shall we be consistent and turn *everything* to lowercase?
        assertQ(req("q", "bibgroup_facet:Cfa"), "//*[@numFound='1']");
        assertQ(req("q", "bibgroup_facet:cfa"), "//*[@numFound='0']");


        /*
         * property
         */

        assertQ(req("q", "property:catalog AND property:nonarticle"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQ(req("q", "property:CATALOG AND property:NONARTICLE"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");


        /*
         * keywords
         */

        assertQ(req("q", "keyword:\"classical statistical mechanics\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "keyword:\"foo bar\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "keyword:\"Classical Statistical Mechanics\""), // should be case-insensitive
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );


        assertQ(req("q", "keyword_norm:\"89.20.Hh\""),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "keyword_norm:\"89.20.Hh\" AND keyword_schema:\"PACS Codes\""),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        assertQ(req("q", "keyword_norm:classical"), "//*[@numFound='0']"); // should not contain keywords
        assertQ(req("q", "keyword:89.20.Hh"), "//*[@numFound='0']"); // should not contain keywords_norm


        /*
         * keyword_facet (in marc used to be 695__b)
         */

        assertQ(req("q", "keyword_facet:\"angular momentum kw\""),
                "//*[@numFound='1']");
        assertQ(req("q", "keyword_facet:\"angular momentum\""),
                "//*[@numFound='0']");
        assertQ(req("q", "keyword_facet:angular"),
                "//*[@numFound='0']");


        /*
         * identifier
         *
         * should be translated into the correct field (currently, the grammar
         * understands only arxiv: and doi: (and doi gets handled separately)
         *
         */

        assertQ(req("q", "arxiv:1234.5678"), "//*[@numFound='1']");
        assertQ(req("q", "arxiv:\"arXiv:1234.5678\""), "//*[@numFound='1']");
        assertQ(req("q", "arXiv:1234.5678"), "//*[@numFound='1']");
        assertQ(req("q", "identifier:1234.5678"), "//*[@numFound='1']");
        assertQ(req("q", "arXiv:hep-ph/1234"), "//*[@numFound='1']");
        assertQ(req("q", "arxiv:\"ARXIV:hep-ph/1234\""), "//*[@numFound='1']");
        assertQ(req("q", "arxiv:hep-ph/1234"), "//*[@numFound='1']");
        assertQ(req("q", "identifier:hep-ph/1234"), "//*[@numFound='1']");

        assertQ(req("q", "identifier:2014JNuM..455...10B"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");


        /*
         * grants
         *
         */
        assertQ(req("q", "grant:\"NSF-AST 0618398\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "grant:(NSF-AST 0618398)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "grant:0618398"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "grant:NSF-AST"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );


        /*
         * grant_facet_hier
         */
        assertQ(req("q", "grant_facet_hier:\"0/NASA\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "grant_facet_hier:1/NASA/123456-78"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "grant_facet_hier:NASA"),
                "//*[@numFound='0']"
        );



        /*
         * title
         *
         * just basics here, the parsing tests are inside TestAdstypeFulltextParsing
         *
         */
        assertQ(req("q", "title:\"this title\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "title:\"this is of the title\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );


        /*
         * alternate_title
         *
         * should be copied into main title field
         */

        assertQ(req("q", "alternate_title:\"this alternate\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "alternate_title:\"this is of the alternate\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "title:\"this alternate\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );



        /*
         * abstract
         */

        assertQ(req("q", "abstract:no-sky"),
                "//*[@numFound='2']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "abstract:nosky"),
                "//*[@numFound='2']",
                "//doc/int[@name='recid'][.='100']"
        );


        // tokens with special characters inside must be searched as a phrase, otherwise it
        // becomes: abstract:q'i abstract:q abstract:i abstract:qi
        // but even as a phrase, it will search for: "q (i qi)"
        assertQ(req("q", "abstract:\"q\\'i\"", "fl", "recid,abstract,title"), "//*[@numFound='1']");
        assertQ(req("q", "abstract:\"q'i\"", "fl", "recid,abstract,title"), "//*[@numFound='1']");
        assertQ(req("q", "abstract:\"q\\\\'i\"", "fl", "recid,abstract,title"), "//*[@numFound='1']");


        /*
         * publisher
         */

        assertQ(req("q", "publisher:Academic Press"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );

        /*
         * pubnote
         */

        assertQ(req("q", "pubnote:pubnotefoo"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "pubnote:pubnote2"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );

        /*
         * reference
         */
        assertQ(req("q", "reference:2014JNuM..455...10R"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );


        /*
         * series
         */
        assertQ(req("q", "series:\"s123\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );

        /*
         * unfielded search
         *
         * test we get records without specifying the field (depends on the current
         * solrconfig.xml setup)
         *
         * author^2 title^1.4 abstract^1.3 keyword^1.4 keyword_norm^1.4 all full^0.1
         */

        String qf = "author^2 title^1.4 abstract^1.3 keyword^1.4 keyword_norm^1.4 all full^0.1";
        // author
        assertQ(req("q", "einstein", "qf", qf),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        // title
        assertQ(req("q", "title", "qf", qf),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        // abstract
        assertQ(req("q", "\"q'i\"", "qf", qf),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
    }

    public void testBodyAndOpenEndedDateRanges() throws Exception {
        indexRepresentativeRecords();

        /*
         * body
         */
        assertQ(req("q", "body:hashimoto"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "body:\"fulltext hashimoto\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );

        assertQ(req("q", "body:(fulltext NEAR2 added)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        try {
            /*
             * An open-ended humanized timestamp range must remain open. A finite
             * +/-1000-year substitute would incorrectly exclude this future record.
             */
            assertU(adoc("id", "998", "bibcode", "ancient-date",
                    "entry_date", "0001-01-01T00:00:00.000Z"));
            assertU(adoc("id", "999", "bibcode", "future-date",
                    "entry_date", "2025-01-01T00:00:00.000Z"));
            assertU(commit());
            assertQ(req("q", "id:999 AND entdate:[1000 TO *]", "debugQuery", "true"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='999']");
            assertQ(req("q", "id:998 AND entdate:[* TO 2012]", "debugQuery", "true"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='998']");
            assertQ(req("q", "id:998 AND entdate:[1000 TO 2012]"),
                    "//*[@numFound='0']");
            assertQ(req("q", "id:999 AND entdate:[1000 TO 2004]"),
                    "//*[@numFound='0']");
        } finally {
            assertU(delI("998"));
            assertU(delI("999"));
            assertU(commit());
        }
    }

    public void testReadAndCitationMetrics() throws Exception {
        indexRepresentativeRecords();

        /*
         * read_count (int type)
         */
        assertQ(req("q", "read_count:[0 TO 19]", "fl", "recid,bibcode,title,read_count"),
                "//doc/int[@name='recid'][.='101']",
                "//doc/int[@name='recid'][.='102']",
                "//doc/int[@name='recid'][.='103']",
                "//doc/int[@name='recid'][.='104']",
                "//*[@numFound='4']");
        assertQ(req("q", "read_count:19"),
                "//doc/int[@name='recid'][.='103']",
                "//*[@numFound='1']");
        assertQ(req("q", "read_count:15.0"),
                "//doc/int[@name='recid'][.='104']",
                "//*[@numFound='1']");
        assertQ(req("q", "read_count:1.0"),
                "//doc/int[@name='recid'][.='102']",
                "//*[@numFound='1']");
        assertQ(req("q", "read_count:0.0"),
                "//doc/int[@name='recid'][.='101']",
                "//*[@numFound='1']");
        assertQ(req("q", "read_count:[0.0 TO *]"),
                "//doc/int[@name='recid'][.='101']",
                "//*[@numFound>='4']");

        /*
         * cite_read_boost
         */
        //dumpDoc(null, "recid", "read_count", "cite_read_boost");
        assertQ(req("q", "cite_read_boost:[0.0 TO 1.0]"),
                "//doc/int[@name='recid'][.='100']",
                "//doc/int[@name='recid'][.='101']",
                "//doc/int[@name='recid'][.='102']",
                "//doc/int[@name='recid'][.='103']",
                "//doc/int[@name='recid'][.='104']",
                "//*[@numFound='5']");
        assertQ(req("q", "cite_read_boost:0.4649"),
                "//doc/int[@name='recid'][.='101']",
                "//*[@numFound='1']");
        assertQ(req("q", "cite_read_boost:0.373"),
                "//doc/int[@name='recid'][.='102']",
                "//*[@numFound='1']");
        assertQ(req("q", "cite_read_boost:0.2416"),
                "//doc/int[@name='recid'][.='103']",
                "//*[@numFound='1']");
        assertQ(req("q", "cite_read_boost:0.4104"),
                "//doc/int[@name='recid'][.='104']",
                "//*[@numFound='1']");

        assertQ(req("q", "cite_read_boost:[0.1 TO 0.373]"),
                "//doc/int[@name='recid'][.='102']",
                "//doc/int[@name='recid'][.='103']",
                "//*[@numFound='2']");
        assertQ(req("q", "cite_read_boost:[0.4103 TO 0.410399999999]"),
                "//doc/int[@name='recid'][.='104']",
                "//*[@numFound='1']");
        assertQ(req("q", "cite_read_boost:[0.41039999 TO 0.4648999999]"),
                "//doc/int[@name='recid'][.='104']",
                "//doc/int[@name='recid'][.='101']",
                "//*[@numFound='2']");
        assertQ(req("q", "cite_read_boost:[0.0 TO *]"),
                "//*[@numFound>='5']");

        /*
         * classic_factor
         */

        assertQ(req("q", "classic_factor:5000"),
                "//doc/int[@name='recid'][.='101']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "classic_factor:1500"),
                "//doc/int[@name='recid'][.='102']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "classic_factor:0"),
                "//doc/int[@name='recid'][.='103']",
                "//*[@numFound='1']"
        );

        assertQ(req("q", "classic_factor:[0 TO 5001]", "indent", "true"),
                "//doc/int[@name='recid'][.='101']",
                "//doc/int[@name='recid'][.='102']",
                "//doc/int[@name='recid'][.='103']",
                "//*[@numFound='3']"
        );

        assertQ(req("q", "classic_factor:[0 TO *]", "indent", "true"),
                "//*[@numFound>='3']"
        );
    }

    public void testObjectAndCitationFields() throws Exception {
        indexRepresentativeRecords();

        /*
         * simbid - simbad_object_ids
         */
        //dumpDoc(null, "bibcode", "simbid");
        assertQ(req("q", "simbid:5 AND simbid:3000001"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "simbid:[0 TO 9000001]"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "simbid:[0 TO *]"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        /*
         * simbtype - simbad object types, added 30/12/14
         */
        assertQ(req("q", "simbtype:HII"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "simbtype:hii"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "simbtype:\"HiI Region\""),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        /*
         * simbad_object_facet_hier, added 30/12/14
         */
        assertQ(req("q", "simbad_object_facet_hier:\"0/HII Region\""),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "simbad_object_facet_hier:\"1/HII Region/9000000\""),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        /*
         * citations - added 10/12/13
         */

        assertQ(req("q", "citation:2014JNuM..455...10C"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        // special case, subquery
        assertQ(req("q", "bibcode:2014JNuM..455...10B", "fl", "bibcode,cites:[subquery]",
                        "cites.fl", "bibcode,pubdate,author", "cites.q", "citations({! f=bibcode v=$row.bibcode})"
                ),
                "/response/result[@numFound=1]",
                "/response/result/doc/result[@name='cites'][@numFound='2']");

        /*
         * citation_count
         */

        assertQ(req("q", "citation_count:[0 TO 10]"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "citation_count:[0 TO *]"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );


        /*
         * citation_count_norm
         */
        assertQ(req("q", "citation_count_norm:[0 TO 1]"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
        assertQ(req("q", "citation_count_norm:0.2"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );
    }

    public void testDatesAndStoredJsonFields() throws Exception {
        indexRepresentativeRecords();

        /*
         * indexstamp
         */
        assertQ(req("q", "indexstamp:[\"2012-10-01T00:00:00.000\" TO *]"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound>='20']"
        );


        /*
         * date
         */
        assertQ(req("q", "date:[\"2012-10-01T00:00:00\" TO *]"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound>='1']"
        );


        /*
         * reference
         */

        assertQ(req("q", "reference:2014JNuM..455...10R"),
                "//doc/int[@name='recid'][.='100']",
                "//*[@numFound='1']"
        );

        /*
         * pubdate - 17/12/2012 changed to be the date type
         *
         * we have records with these dates:
         *    20: 1976-01-01
         *    21: 1976-01-02
         *    22: 1976-02-01
         *    23: 1976-01-02
         *    24: 1976-31-12
         *    25: 1977-01-01
         *
         * for more complete tests, look at: TestAdsabsTypeDateParsing
         */


        assertQ(req("q", "title:datetest"),
                "//*[@numFound='6']");
        assertQ(req("q", "pubdate:[1976 TO 1977]"),
                "//*[@numFound='6']");
        assertQ(req("q", "pubdate:1976"),
                "//*[@numFound='5']",
                "//doc/int[@name='recid'][.='20']",
                "//doc/int[@name='recid'][.='21']",
                "//doc/int[@name='recid'][.='22']",
                "//doc/int[@name='recid'][.='23']",
                "//doc/int[@name='recid'][.='24']"
        );


        /*
         * update_timestamp
         */
        assertQ(req("q", "update_timestamp:[\"2010-01-04T22:01:32.000\" TO \"2010-08-04T22:01:32.999\"]"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "update_timestamp:[\"2010-03-04T22:01:32.109Z\" TO \"2010-03-04T22:01:33.099Z\"]"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']"
        );


        /*
         * year
         */

        assertQ(req("q", "year:2013"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "year:[2011 TO 2014]"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "year:1995-2013"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQueryEquals(req("q", "year:1995-1996", "debugQuery", "true"), "year:[1995 TO 1996]", TermRangeQuery.class);

        /*
         * links_data (generated and stored as JSON for display purposes)
         * ids_data (generated and stored as JSON for display purposes)
         */
        assertQ(req("q", "id:100", "fl", "links_data"),
                "//doc/arr[@name='links_data']/str[contains(text(),'MAST')]",
                "//doc/arr[@name='links_data']/str[contains(text(),'{\"foo\": [\"bar\", \"baz\"], \"one\": {\"two\": \"three\"}}')]"
        );
    }

    public void testSecondOrderAndRankingQueries() throws Exception {
        indexRepresentativeRecords();

        /*
         * 2nd order queries
         */

        // references/citations() - see TestSolrCitationQuery

        // what other papers we cite
        assertQ(req("q", "references(*:*)"),
                "//*[@numFound='3']");
        assertQ(req("q", "references(id:100)"),
                "//*[@numFound='2']",
                "//doc/int[@name='recid'][.='101']",
                "//doc/int[@name='recid'][.='102']");

        // make sure the citation search optimization (short clause first)
        // works well
        assertQ(req("q", "citations(*:*) id:100"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQ(req("q", "references(id:100) *:*"),
                "//*[@numFound='2']",
                "//doc/int[@name='recid'][.='101']",
                "//doc/int[@name='recid'][.='102']");

        // who cites us
        assertQ(req("q", "citations(*:*)"),
                "//*[@numFound='3']");
        assertQ(req("q", "citations(id:101)"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");

        // just check they are working
        assertQ(req("q", "useful(*:*)"),
                "//*[@numFound='3']");
        assertQ(req("q", "reviews(*:*)"),
                "//*[@numFound='3']");


        // cut only the first n results
        assertQ(req("q", "topn(2, reviews(*:*))"),
                "//*[@numFound='2']");

        //dumpDoc(null, "id", "recid", "title");
        assertQ(req("q", "topn(5, recid:[1 TO 10], id asc)"),
                "//*[@numFound='5']",
                "//doc[1]/int[@name='recid'][.='1']",
                "//doc[2]/int[@name='recid'][.='2']",
                "//doc[3]/int[@name='recid'][.='3']",
                "//doc[4]/int[@name='recid'][.='4']");

        // TODO: I am too tired now to find out why the sorting is weird
        // but found it must be!
//    assertQ(req("q", "topn(5, recid:[1 TO 10], recid desc)", "fl", "recid"),
//				"//*[@numFound='5']",
//				"//doc[1]/int[@name='recid'][.='7']",
//				"//doc[2]/int[@name='recid'][.='6']",
//				"//doc[3]/int[@name='recid'][.='5']",
//				"//doc[4]/int[@name='recid'][.='4']");

        // trending() - what people read
        assertQ(req("q", "trending(*:*)"),
                "//*[@numFound>='2']",
                "//doc[1]/int[@name='recid'][.='101']",
                "//doc[2]/int[@name='recid'][.='103']"
        );
        assertQ(req("q", "trending(bibcode:2014JNuM..455...10C) -bibcode:2014JNuM..455...10C"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='103']");


        // test we can search for all docs that have certain field
        assertQ(req("q", "reference:*", "qt", "/query", "aqp.allow.leading_wildcard", "true"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "id:?", "qt", "/query", "aqp.allow.leading_wildcard", "true"), // but works only for text fields
                "//*[@numFound='8']"
        );

        /**
         * doctype
         */
        assertQ(req("q", "doctype:article"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");

        /**
         * doctype_facet_hier
         */
        assertQ(req("q", "doctype_facet_hier:\"0/Article\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");
        assertQ(req("q", "doctype_facet_hier:\"1/Article/Book chapter\""),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='100']");


        /**
         * Author search must give the same results if we use
         * pos() or ^author
         */
        assertQ(req("q", "author:bond"),
                "//*[@numFound='8']"
        );
        assertQ(req("q", "author:\"^bond\""),
                "//*[@numFound='8']"
        );

        assertQ(req("q", "author:\"bond, edwin james\""),
                "//*[@numFound='5']",
                "//doc/int[@name='recid'][.='50']",
                "//doc/int[@name='recid'][.='51']",
                "//doc/int[@name='recid'][.='52']",
                "//doc/int[@name='recid'][.='53']",
                "//doc/int[@name='recid'][.='55']"
        );
        assertQ(req("q", "author:\"^bond, edwin james\""),
                "//*[@numFound='5']",
                "//doc/int[@name='recid'][.='50']",
                "//doc/int[@name='recid'][.='51']",
                "//doc/int[@name='recid'][.='52']",
                "//doc/int[@name='recid'][.='53']",
                "//doc/int[@name='recid'][.='55']"
        );
        assertQ(req("q", "pos(author:\"bond, edwin james\", 1, 2)"),
                "//*[@numFound='5']",
                "//doc/int[@name='recid'][.='50']",
                "//doc/int[@name='recid'][.='51']",
                "//doc/int[@name='recid'][.='52']",
                "//doc/int[@name='recid'][.='53']",
                "//doc/int[@name='recid'][.='55']"
        );
    }

    public void testRemainingMetadataFields() throws Exception {
        indexRepresentativeRecords();

        /*
         * nedid
         * nedtype
         * ned_object_facet_hier
         */

        assertQ(req("q", "nedid:\"FoO bar\""),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "nedtype:Other"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "ned_object_facet_hier:\"0/OTHER       \""),
                "//doc[1]/int[@name='recid'][.='100']"
        );

        /*
         * page_count
         */

        assertQ(req("q", "page_count:23"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "page_count:[10 TO 24]"),
                "//doc[1]/int[@name='recid'][.='100']"
        );

        /*
         * page_range
         */

        assertQ(req("q", "page_range:23"),
                "//*[@numFound='0']" // not searchable
        );
        assertQ(req("q", "page:55", "fl", "page_range"),
                "//doc[1]/str[@name='page_range'][.='23-55s']"
        );


        /*
         * entry_date + ctimes and modtimes
         */

        assertQ(req("q", "entry_date:\"2017-09-19T11:01:32.809+00:00\""),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "entry_date:[\"2017-09-19T11:01:32.808Z\" TO \"2017-09-19T11:01:32.810Z\"]"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "entry_date:[\"2017-09-19T11:01:32.810Z\" TO \"2017-09-19T11:01:32.811Z\"]"),
                "//*[@numFound='0']"
        );

        assertQ(req("q", "entdate:[\"2017-09-19\" TO \"2017-09-30\"]"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "entdate:[\"2017-09-19\" TO \"2017-10\"]"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "entdate:[\"2017-09-19\" TO \"2018\"]"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "entdate:[\"2017-09-19\" TO *]"),
                "//doc[1]/int[@name='recid'][.='100']"
        );


        for (String s : "metadata orcid fulltext nonbib metrics".split(" ")) {
            assertQ(req("q", s + "_ctime:\"2017-09-19T11:01:32.809Z\""),
                    "//doc[1]/int[@name='recid'][.='100']"
            );
            assertQ(req("q", s + "_mtime:\"2017-09-19T11:01:32.809Z\""),
                    "//doc[1]/int[@name='recid'][.='100']"
            );
            assertQ(req("q", s + "_ctime:[\"2010-01-04T22:01:32.000\" TO \"2019-08-04T22:01:32.999\"]"),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='100']"
            );
            assertQ(req("q", s + "_mtime:[\"2010-01-04T22:01:32.000\" TO \"2019-08-04T22:01:32.000b\"]"),
                    "//*[@numFound='1']",
                    "//doc/int[@name='recid'][.='100']"
            );
        }

        /*
         * origin
         */

        assertQ(req("q", "origin:SPRINGER AND origin:\"ADS METADATA\""),
                "//doc[1]/int[@name='recid'][.='100']"
        );


        /*
         * data and data_count
         *
         */

        assertQ(req("q", "data_count:[18 TO 21]"),
                "//doc[1]/int[@name='recid'][.='100']"
        );

        assertQ(req("q", "data:(nEd OR foo)"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
        assertQ(req("q", "data:\"NED:999\"", "fl", "recid,data"), // numbers should be ignored in search, but stored
                "//doc[1]/int[@name='recid'][.='100']",
                "//doc[1]/arr[@name='data']/str[contains(text(),'NED:15')]"
        );

        /*
         * esources
         *
         */
        assertQ(req("q", "esources:pub_pDF", "fl", "recid"),
                "//doc[1]/int[@name='recid'][.='100']"
        );
    }

    public void testBigQueryQueries() throws Exception {
        indexRepresentativeRecords();

        /*
         * bigquery as a normal query
         *
         */
        // this is just encoded bitset with values of 1,10
        String stream = "QCAAAAAAAAAAAAAAAA==";
        assertQ(req("defType", "aqp", "q", "*:* AND docs(fq_foo)",
                        "fq_foo",
                        "{!bitset compression=none} " + stream
                ),
                "//*[@numFound='2']");

        // sending bibcodes as a stream
        SolrQueryRequestBase req = (SolrQueryRequestBase) req("qt", "/bigquery", "q", "docs(fq_foo)");
        List<ContentStream> streams = new ArrayList<ContentStream>(1);
        ContentStreamBase cs = new ContentStreamBase.StringStream("bibcode\nb1\nb2");
        cs.setName("fq_foo");
        cs.setContentType("big-query/csv");
        streams.add(cs);
        req.setContentStreams(streams);

        assertQ(req,
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='0']",
                "//doc/str[@name='id'][.='1']"
        );


        req = (SolrQueryRequestBase) req("qt", "/bigquery", "q", "docs(fq_foo) OR docs(fq_bar)");
        StringStream cs2 = new ContentStreamBase.StringStream("bibcode\nb3\nb4");
        cs2.setName("fq_bar");
        cs2.setContentType("big-query/csv");
        streams.add(cs2);
        req.setContentStreams(streams);

        assertQ(req,
                "//*[@numFound='4']",
                "//doc/str[@name='id'][.='0']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']",
                "//doc/str[@name='id'][.='3']"
        );


        req = (SolrQueryRequestBase) req("qt", "/bigquery", "q", "bibcode:b3 docs(fq_bar)");
        req.setContentStreams(streams);

        assertQ(req,
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='2']"
        );

        req = (SolrQueryRequestBase) req("qt", "/bigquery", "q", "docs(fq_bar) bibcode:b3");
        req.setContentStreams(streams);

        assertQ(req,
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='2']"
        );

        // without local parameters
        // assertQ(req("defType", "aqp", "q", "*:* AND docs(fq_foo)",
        //     "fq_foo",
        //      stream
        //      ),
        //      "//*[@numFound='2']");
    }

    public void testSimilarityAndConfiguredQueries() throws Exception {
        indexRepresentativeRecords();

        /*
         * similar() query
         */
        assertQ(req("q", "similar(recid:100)", "fl", "recid"),
                "//doc[1]/int[@name='recid'][.='60']"
        );

        // this must be turned into mlt query because the input is too long (protection kicks in)
        assertQueryEquals(req("q", "abstract:\"We use the Hubble Space Telescope (HST) archive of ultraviolet (UV)quasar spectroscopy toconduct the first blind survey for damped Ly-αabsorbers (DLAs) at low redshift (z <1.6). Ourstatistical sample includes 463 quasars with spectral coverage spanning a total redshift path ∆z=123.3 or an absorption path ∆X= 229.7\""),
                "like:We use the Hubble Space Telescope (HST) archive of ultraviolet (UV)quasar spectroscopy toconduct the first blind survey for damped Ly-αabsorbers (DLAs) at low redshift (z <1.6). Ourstatistical sample includes 463 quasars with spectral coverage spanning a total redshift path ∆z=123.3 or an absorption path ∆X= 229.7",
                MoreLikeThisQuery.class);

        // MoreLikeThisQuery doesn't show the field name, but i have verified it is MLT in three title, abstract, keyword fields
        assertQueryEquals(req("q", "abs:\"We use the Hubble Space Telescope (HST) archive of ultraviolet (UV)quasar spectroscopy toconduct the first blind survey for damped Ly-αabsorbers (DLAs) at low redshift (z <1.6). Ourstatistical sample includes 463 quasars with spectral coverage spanning a total redshift path ∆z=123.3 or an absorption path ∆X= 229.7\""),
                "like:We use the Hubble Space Telescope (HST) archive of ultraviolet (UV)quasar spectroscopy toconduct the first blind survey for damped Ly-αabsorbers (DLAs) at low redshift (z <1.6). Ourstatistical sample includes 463 quasars with spectral coverage spanning a total redshift path ∆z=123.3 or an absorption path ∆X= 229.7 "
                        + "like:We use the Hubble Space Telescope (HST) archive of ultraviolet (UV)quasar spectroscopy toconduct the first blind survey for damped Ly-αabsorbers (DLAs) at low redshift (z <1.6). Ourstatistical sample includes 463 quasars with spectral coverage spanning a total redshift path ∆z=123.3 or an absorption path ∆X= 229.7 "
                        + "like:We use the Hubble Space Telescope (HST) archive of ultraviolet (UV)quasar spectroscopy toconduct the first blind survey for damped Ly-αabsorbers (DLAs) at low redshift (z <1.6). Ourstatistical sample includes 463 quasars with spectral coverage spanning a total redshift path ∆z=123.3 or an absorption path ∆X= 229.7",
                BooleanQuery.class);
        // unfielded also must become like query
        assertQueryEquals(req(
                        "defType", "aqp",
                        "q", "\"Evaluated bimolecular ion molecule gas phase kinetics\"",
                        "qf", "title abstract",
                        "aqp.maxPhraseLength", "10"),
                "(like:Evaluated bimolecular ion molecule gas phase kinetics | like:Evaluated bimolecular ion molecule gas phase kinetics)",
                DisjunctionMaxQuery.class);

        // check it can deal with unfielded search
        assertQ(req("q", "\"We use the Hubble Space Telescope (HST) archive of ultraviolet (UV)quasar spectroscopy toconduct the first blind survey for damped Ly-αabsorbers (DLAs) at low redshift (z <1.6). Ourstatistical sample includes 463 quasars with spectral coverage spanning a total redshift path ∆z=123.3 or an absorption path ∆X= 229.7.  Within this survey path, we identify 4 DLAs definedas absorbers with Hicolumn densityNHi≥1020.3cm−2, which implies an incidence per absorptionlengthℓDLA(X) = 0.017+0.014−0.008at a median survey path redshift ofz= 0.623. While our estimateofℓDLA(X) is lower than earlier estimates atz≈0 from Hi21 cm emission studies, the results areconsistent within the measurement uncertainties. Our dataset is too small to properly sample theNHifrequency distribution functionf(NHi, X), but the observed distribution agrees with previousestimates atz >2. Adopting thez >2 shape off(NHi, X), we infer an Himass density atz∼0.6 ofρDLAHi= 0.25+0.20−0.12×108M⊙Mpc−3. This is significantly lower than previous estimates from targetedDLA surveys with the HST, but consistent with results from low-zHi21 cm observations, and suggeststhat the neutral gas density of the universe has been decreasingover the past 10 Gyrs.\""),
                "//*[@numFound='6']"
        );



        /*
         * these are the cases that depend on the default parameters specified in the
         * solrcofig.xml; here we just test what came up as bugs
         */
        assertQueryEquals(req("q", "affil:\"ASTRO 3D\""),
                "((aff:\"acr::astro (3d 3d)\" | aff:\"acr::astro 3 d\"))^0.5 "
                        + "(aff_abbrev:\"acr::astro (3d 3d)\" | aff_abbrev:\"acr::astro 3 d\") "
                        + "(institution:astro 3d)^2.0 aff_id:astro 3d "
                        + "(aff_canonical:\"acr::astro (3d 3d)\" | aff_canonical:\"acr::astro 3 d\")",
                BooleanQuery.class);

        assertU(adoc("id", "1845", "bibcode", "b1845", "title", "(BLAST)"));
        assertU(adoc("id", "1846", "bibcode", "b1846", "title", "B[e]"));
        assertU(adoc("id", "1847", "bibcode", "b1847", "title", "B(e)"));
        assertU(commit("waitSearcher", "true"));
        assertQ(req("q", "full:blast", "fq", "id:1845"), "//*[@numFound='1']");
        assertQ(req("q", "full:\"B[e]\""), "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1846']",
                "not(//doc/str[@name='id'][.='1847'])");
        assertQ(req("q", "full:\"B(e)\""), "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1847']",
                "not(//doc/str[@name='id'][.='1846'])");
        // A score tie must not let reader-less seeds consume trending's top-N window.
        for (int i = 0; i < 200; i++) {
            assertU(adoc("id", Integer.toString(300 + i),
                    "bibcode", "trending-empty-" + i,
                    "title", "star"));
        }
        assertU(adoc("id", "500",
                "bibcode", "trending-reader-1",
                "title", "star",
                "reader", "trending-shared-reader"));
        assertU(adoc("id", "501",
                "bibcode", "trending-reader-2",
                "title", "star",
                "reader", "trending-shared-reader"));
        assertU(commit());
        assertQ(req("q", "trending(title:star)", "fl", "recid"),
                "//*[@numFound='2']",
                "//doc/int[@name='recid'][.='500']",
                "//doc/int[@name='recid'][.='501']");
        // MoreLikeThisQuery's default token budget must not discard a shared
        // reader that occurs after 5,000 seed-reader terms.
        String[] longReaderSeed = new String[10006];
        longReaderSeed[0] = "id";
        longReaderSeed[1] = "600";
        longReaderSeed[2] = "bibcode";
        longReaderSeed[3] = "long-reader-seed";
        int longReaderPosition = 4;
        for (int i = 0; i < 5000; i++) {
            longReaderSeed[longReaderPosition++] = "reader";
            longReaderSeed[longReaderPosition++] = "long-reader-unique-" + i;
        }
        longReaderSeed[longReaderPosition++] = "reader";
        longReaderSeed[longReaderPosition] = "long-reader-shared";
        assertU(adoc(longReaderSeed));
        assertU(adoc("id", "601", "bibcode", "long-reader-peer",
                "reader", "long-reader-shared"));
        assertU(commit());
        assertQ(req("q", "trending(bibcode:long-reader-seed) -bibcode:long-reader-seed",
                        "fl", "recid"),
                "//*[@numFound='1']",
                "//doc/int[@name='recid'][.='601']");
    }

    private String responseFor(SolrQueryRequest request) throws Exception {
        try (SolrQueryRequest closeable = request) {
            return h.query(closeable);
        }
    }

    public void testGlobalExplicitSynonymPhraseSlop() throws Exception {
        try {
            assertU(adoc("id", "9896", "bibcode", "span9896", "title",
                    "prefix NASA ipac gap extragalactic database suffix"));
            assertU(adoc("id", "9897", "bibcode", "span9897", "title",
                    "prefix gap NASA ipac gap extragalactic database suffix"));
            assertU(adoc("id", "9898", "bibcode", "span9898", "title",
                    "quartz granite NED"));
            assertU(commit("waitSearcher", "true"));

            String nasaDocs = "{!terms f=id}9896,9897";
            assertQ(req("defType", "aqp", "q", "title:\"prefix NED suffix\"",
                            "fq", nasaDocs),
                    "//*[@numFound='0']");
            assertQ(req("defType", "aqp", "q", "title:\"prefix NED suffix\"~1",
                            "fq", nasaDocs),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9896']");

            assertQ(req("defType", "aqp", "q", "title:\"granite quartz NED\"~1",
                            "fq", "{!terms f=id}9898"),
                    "//*[@numFound='0']");
            assertQ(req("defType", "aqp", "q", "title:\"granite quartz NED\"~2",
                            "fq", "{!terms f=id}9898"),
                    "//*[@numFound='1']",
                    "//doc/str[@name='id'][.='9898']");
        } finally {
            for (String id : new String[]{"9896", "9897", "9898"}) {
                assertU(delI(id));
            }
            assertU(commit("waitSearcher", "true", "expungeDeletes", "true"));
        }
    }

    public void testRawPositionalPunctuationGaps() throws Exception {
        String[] ids = {"9961", "9962", "9963", "9964"};
        try {
            assertU(adoc("id", "9961", "bibcode", "span9961", "title",
                    "prefix NED < 7 suffix"));
            assertU(adoc("id", "9962", "bibcode", "span9962", "title",
                    "prefix NASA ipac extragalactic database < 7 suffix"));
            assertU(adoc("id", "9963", "bibcode", "span9963", "title",
                    "prefix NASA ipac extragalactic database 7 suffix"));
            assertU(adoc("id", "9964", "bibcode", "span9964", "title",
                    "prefix NASA ipac extragalactic database unknown < 7 suffix"));
            assertU(commit("waitSearcher", "true"));

            assertQ(req("defType", "aqp",
                            "q", "title:\"prefix NED < 7 suffix\"~0",
                            "fq", "{!terms f=id}9961,9962,9963,9964"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='9961']",
                    "//doc/str[@name='id'][.='9962']",
                    "not(//doc/str[@name='id'][.='9963'])",
                    "not(//doc/str[@name='id'][.='9964'])");
        } finally {
            for (String id : ids) {
                assertU(delI(id));
            }
            assertU(commit("waitSearcher", "true", "expungeDeletes", "true"));
        }
    }

    public void testIndependentOmittedWordsAndGlobalSlop() throws Exception {
        String[] ids = {"9861", "9862", "9863", "9864", "9865", "9866", "9867",
                "9851", "9852", "9853", "9854", "9841", "9842", "9843", "9844"};
        String[] titles = {
                "granite BY AM quartz NED", "granite BY quartz NED",
                "granite AM quartz NED", "granite quartz NED",
                "granite unknown quartz NED", "granite BY AM gap quartz NED",
                "granite AM BY quartz NED",
                "BY AM granite NED", "BY granite NED", "AM granite NED", "granite NED",
                "granite NED BY AM", "granite NED BY", "granite NED AM", "granite NED"
        };
        try {
            for (int i = 0; i < ids.length; i++) {
                assertU(adoc("id", ids[i], "bibcode", "omitted" + ids[i], "title", titles[i]));
            }
            assertU(commit("waitSearcher", "true"));
            assertQ(req("q", "title:\"granite by am quartz NED\"",
                            "fq", "{!terms f=id}9861,9862,9863,9864,9865,9866,9867"),
                    "//*[@numFound='4']",
                    "//doc/str[@name='id'][.='9861']", "//doc/str[@name='id'][.='9862']",
                    "//doc/str[@name='id'][.='9863']", "//doc/str[@name='id'][.='9864']");
            assertQ(req("q", "title:\"granite by am quartz NED\"~1",
                            "fq", "{!terms f=id}9866"),
                    "//*[@numFound='1']", "//doc/str[@name='id'][.='9866']");
            assertQ(req("q", "title:\"by am granite NED\"",
                            "fq", "{!terms f=id}9851,9852,9853,9854"),
                    "//*[@numFound='4']",
                    "//doc/str[@name='id'][.='9851']", "//doc/str[@name='id'][.='9852']",
                    "//doc/str[@name='id'][.='9853']", "//doc/str[@name='id'][.='9854']");
            assertQ(req("q", "title:\"granite NED by am\"",
                            "fq", "{!terms f=id}9841,9842,9843,9844"),
                    "//*[@numFound='4']",
                    "//doc/str[@name='id'][.='9841']", "//doc/str[@name='id'][.='9842']",
                    "//doc/str[@name='id'][.='9843']", "//doc/str[@name='id'][.='9844']");
            assertQ(req("q", "title:\"granite by of quartz NED\"",
                            "fq", "{!terms f=id}9861,9862,9863,9864,9865,9866,9867"),
                    "//*[@numFound='2']",
                    "//doc/str[@name='id'][.='9862']", "//doc/str[@name='id'][.='9864']");
        } finally {
            for (String id : ids) assertU(delI(id));
            assertU(commit("waitSearcher", "true", "expungeDeletes", "true"));
        }
    }
}
