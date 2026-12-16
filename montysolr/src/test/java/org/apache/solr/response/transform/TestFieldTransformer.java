package org.apache.solr.response.transform;

import monty.solr.util.MontySolrAbstractTestCase;
import monty.solr.util.SolrTestSetup;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.params.MapSolrParams;
import org.apache.solr.common.util.NamedList;
import org.junit.BeforeClass;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class TestFieldTransformer extends MontySolrAbstractTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "solr/collection1/conf/schema-field-transformer.xml";

        configString = "solr/collection1/conf/solrconfig-field-transformer.xml";

        SolrTestSetup.initCore(configString, schemaString);
    }


    @Override
    public void setUp() throws Exception {
        super.setUp();

        assertU(adoc("id", "3", "bibcode", "b3",
                "reference", "b2", "reference", "b3", "reference", "b4", "reference", "foo",
                "body", "foo bar baz"));

        assertU(commit());
    }

    public void testNamedFieldsTransformerLimitsOnlyTheRequestedField() throws Exception {
        try (var request = req()) {
            var transformer =
                    new FieldTransformerFactory()
                            .create("fields", params("reference", "1"), request);
            var result = new SolrDocument();
            result.setField("reference", new ArrayList<>(List.of("first", "second")));
            result.setField("body", List.of("complete", "body"));

            transformer.transform(result, 0);
            assertEquals("[fields]", transformer.getName());
            assertEquals(List.of("first"), result.getFieldValues("reference"));
            assertEquals(List.of("complete", "body"), result.getFieldValues("body"));
        }
    }

    public void testNamedFieldWithoutAnOverrideUsesTheConfiguredLimit() throws Exception {
        String property = "test.fieldTransformer.referenceLimit";
        String previous = System.setProperty(property, "2");
        try (var request = req()) {
            var factory = new FieldTransformerFactory();
            var config = new NamedList<String>();
            config.add("default", property);
            factory.init(config);

            var selection = new MapSolrParams(Collections.singletonMap("reference", null));
            var transform = factory.create("fields", selection, request);
            var result = new SolrDocument();
            result.setField("reference", new ArrayList<>(List.of("first", "second", "third")));
            result.setField("body", List.of("unchanged", "body", "values"));
            transform.transform(result, 0);

            assertEquals(List.of("first", "second"), result.getFieldValues("reference"));
            assertEquals(List.of("unchanged", "body", "values"), result.getFieldValues("body"));
        } finally {
            if (previous == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
        }
    }

    public void test() throws Exception {

        assertQ(req("q", "bibcode:b3", "fl", "id,reference"),
                "//*[@numFound='1']",
                "//doc/int[@name='id'][.='3']",
                "//doc/arr[@name='reference']/str[.='b2']",
                "//doc/arr[@name='reference']/str[.='b3']",
                "//doc/arr[@name='reference']/str[.='b4']"
        );

        assertQ(req("q", "bibcode:b3",
                        "fl", "id,reference,body,[fields reference=2 body=3]",
                        "indent", "true"),
                "//*[@numFound='1']",
                "//doc/int[@name='id'][.='3']",
                "//doc/arr[@name='reference']/str[.='b2']",
                "//doc/arr[@name='reference']/str[.='b3']",
                "not(//doc/arr[@name='reference']/str[.='b4'])",
                "//doc/str[@name='body'][.='foo bar baz']"
        );

    }
}
