package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.LowerCaseFilter;
import org.apache.lucene.analysis.TokenFilter;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.solr.SolrTestCaseJ4;
import org.junit.BeforeClass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class TestAuthorEvidenceNormalization extends SolrTestCaseJ4 {
    @BeforeClass
    public static void initEvidenceCore() throws Exception {
        String conf = "deploy/adsabs/server/solr/collection1/conf/";
        var source = Path.of(SolrTestSetup.getRepoUrl(Path.of(conf + "schema.xml")).toURI());
        var schema = createTempDir().resolve("schema.xml");
        Files.writeString(
                schema,
                Files.readString(source)
                        .replace(
                                "<field name=\"author\" type=\"author\"",
                                "<field name=\"author\" type=\"evidence_fixture\"")
                        .replace(
                                "</types>",
                                """
                        <fieldType name="evidence_fixture" class="solr.TextField">
                            <analyzer type="index" class="%s"/>
                            <analyzer type="query">
                                <tokenizer class="solr.KeywordTokenizerFactory"/>
                                <filter class="solr.LowerCaseFilterFactory"/>
                            </analyzer>
                        </fieldType>
                        </types>
                        """
                                        .formatted(EvidenceAnalyzer.class.getName()))
                        .replace(
                                "</fields>",
                                """
                        <field name="editor_biography" type="ads_text" indexed="true" stored="false"/>
                        </fields>
                        """));
        SolrTestSetup.initCore(conf + "solrconfig.xml", schema.toString());
        assertU(
                adoc(
                        "id",
                        "97401",
                        "bibcode",
                        "failed-normalization-title",
                        "title",
                        "Avery Faultquasar emission",
                        "author",
                        "Curie, Marie"));
        assertU(
                adoc(
                        "id",
                        "97402",
                        "bibcode",
                        "failed-normalization-abstract",
                        "abstract",
                        "Avery Faultquasar emission"));
        assertU(
                adoc(
                        "id",
                        "97403",
                        "bibcode",
                        "healthy-normalization-abstract",
                        "abstract",
                        "Avery Quasar emission"));
        String longPhrase = "faint distant stellar giants illuminate isolated nebulae";
        assertU(adoc("id", "97404", "bibcode", "long-phrase-title", "title", longPhrase));
        assertU(
                adoc(
                        "id",
                        "97405",
                        "bibcode",
                        "long-phrase-editor",
                        "editor_biography",
                        longPhrase));
        assertU(commit("waitSearcher", "true"));
    }

    public void testAuthorNormalizationFailureKeepsTheOriginalTitleSearch() {
        assertQ(
                req("defType", "aqp", "q", "Avery Faultquasar emission", "qf", "title", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='97401']");
    }

    public void testAuthorEvidenceProbeFinishesAnalysisBeforeFallingBackToAbstract() {
        assertQ(
                req("defType", "aqp", "q", "Avery Quasar emission", "qf", "title", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='97403']");
    }

    public void testLongPhraseDoesNotExpandAcrossAnEditorFieldPrefix() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "\"faint distant stellar giants illuminate isolated nebulae\"",
                        "qf",
                        "editor_biography title",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='97404']");
    }

    public static final class EvidenceAnalyzer extends Analyzer {
        @Override
        protected TokenStreamComponents createComponents(String fieldName) {
            var tokenizer = new KeywordTokenizer();
            return new TokenStreamComponents(
                    tokenizer,
                    new TokenFilter(new LowerCaseFilter(tokenizer)) {
                        private final CharTermAttribute term =
                                addAttribute(CharTermAttribute.class);
                        private boolean probe;
                        private boolean ended;

                        @Override
                        public void reset() throws IOException {
                            super.reset();
                            probe = false;
                            ended = false;
                        }

                        @Override
                        public boolean incrementToken() throws IOException {
                            if (!input.incrementToken()) {
                                return false;
                            }
                            String value = term.toString();
                            if (value.equals("faultquasar, avery")
                                    || value.equals("avery, faultquasar")) {
                                throw new IOException("cannot read author normalization data");
                            }
                            probe = value.equals("quasar, avery") || value.equals("avery, quasar");
                            return true;
                        }

                        @Override
                        public void end() throws IOException {
                            super.end();
                            ended = true;
                        }

                        @Override
                        public void close() throws IOException {
                            try {
                                if (probe && !ended) {
                                    throw new IOException(
                                            "author probe closed before reading final state");
                                }
                            } finally {
                                super.close();
                            }
                        }
                    });
        }
    }
}
