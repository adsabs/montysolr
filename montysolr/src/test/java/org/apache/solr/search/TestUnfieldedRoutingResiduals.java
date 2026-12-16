/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.solr.search;

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.ReadFailureDirectoryReader;
import monty.solr.util.ReadFailureDirectoryReader.Operation;
import monty.solr.util.SolrTestSetup;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.queryparser.flexible.aqp.ADSEscapeQuerySyntaxImpl;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpRequestParams;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpAdsabsSynonymQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpWhiteSpacedQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpUnfieldedSearchProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.config.QueryConfigHandler;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.util.AttributeSource;
import org.apache.solr.request.LocalSolrQueryRequest;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.response.SolrQueryResponse;
import org.junit.BeforeClass;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Consumer-visible routing coverage for unfielded author and phrase queries. */
public class TestUnfieldedRoutingResiduals extends MontySolrQueryTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "schema.xml";
        configString = "solrconfig.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    @Override
    public void tearDown() throws Exception {
        try {
            clearFixtureIndex();
        } finally {
            super.tearDown();
        }
    }

    private void clearFixtureIndex() throws Exception {
        assertU(delQ("*:*"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testIndexedAuthorPrefixRoutesMixedNameOrderWithoutCrossFieldLookalikes()
            throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99701",
                        "bibcode",
                        "routing-author-initial",
                        "author",
                        "Curie, Marie S",
                        "abstract",
                        "xray spectra"));
        assertU(
                adoc(
                        "id",
                        "99702",
                        "bibcode",
                        "routing-cross-field-decoy",
                        "author",
                        "Curie, Mark S",
                        "title",
                        "Marie",
                        "abstract",
                        "xray spectra"));
        assertU(commit("waitSearcher", "true"));

        // The indexed initial is an extension of the full-name prefix. The query's
        // normal qf is author-only, so finding the required xray keyword in abs
        // proves the author/name-plus-keyword route was selected.
        assertQ(
                req("defType", "aqp", "q", "Marie Curie xray", "qf", "author", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99701']");
        // Reversed input order resolves to the same indexed author, while the
        // decoy's terms are split across fields and cannot satisfy a name phrase.
        assertQ(
                req("defType", "aqp", "q", "Curie Marie xray", "qf", "author", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99701']");
    }

    public void testAuthorIndexNormalizationRoutesUnaccentedNamesToAccentedAuthors()
            throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99751",
                        "bibcode",
                        "routing-accented-author-index",
                        "author",
                        "Dvořák, Antonín",
                        "abstract",
                        "neutrino observatory evidence"));
        assertU(commit("waitSearcher", "true"));

        // AuthorIndex normalizes candidates with the author field's index
        // analyzer, whose ASCII folding makes the unaccented name an indexed
        // author match. The failed earlier candidate also exercises repeated
        // normalization on that analyzer before the true name candidate.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "observatory Antonin Dvorak neutrino",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99751']");
    }

    public void testAuthorLexingRoutesInternalApostropheName() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99752",
                        "bibcode",
                        "routing-apostrophe-author-index",
                        "author",
                        "O'Neill, Siobhan",
                        "abstract",
                        "neutrino observatory evidence"));
        assertU(commit("waitSearcher", "true"));

        // The apostrophe remains part of the unfielded name token, while the
        // author index analyzer normalizes it for lookup. The abstract keyword
        // again makes selecting the indexed-author route observable.
        assertQ(
                req("defType", "aqp", "q", "neutrino Siobhan O'Neill", "qf", "author", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99752']");
    }

    public void testIndexedAuthorPrefixRequiresANameTokenBoundary() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99753",
                        "bibcode",
                        "routing-author-prefix-boundary",
                        "author",
                        "Smith, Jean-Luc",
                        "abstract",
                        "quasar emission"));
        assertU(commit("waitSearcher", "true"));

        // A full name part can match through the index analyzer's hyphen-to-space
        // normalization, while a shorter prefix inside that part is not a name
        // boundary. The abstract keyword makes indexed-author routing observable.
        assertQ(
                req("defType", "aqp", "q", "Jean Smith quasar", "qf", "author", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99753']");
        assertQ(
                req("defType", "aqp", "q", "Je Smith quasar", "qf", "author", "fl", "id"),
                "//*[@numFound='0']");
    }

    public void testPartialIndexedAuthorCandidateUsesANameTokenBoundary() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99741",
                        "bibcode",
                        "routing-partial-author-name",
                        "author",
                        "Sagan, Carl E",
                        "abstract",
                        "neutrino observatory evidence"));
        assertU(
                adoc(
                        "id",
                        "99742",
                        "bibcode",
                        "routing-partial-author-lookalike",
                        "author",
                        "Sagan, Carleton",
                        "abstract",
                        "neutrino observatory evidence"));
        assertU(
                adoc(
                        "id",
                        "99745",
                        "bibcode",
                        "routing-only-lookalike",
                        "author",
                        "Morrow, Ianto",
                        "abstract",
                        "neutrino observatory evidence"));
        assertU(commit("waitSearcher", "true"));

        // The input name occurs after a non-name token. Its shortened form is a
        // prefix of the indexed given name only at a token boundary ("Carl E",
        // not "Carleton"). With qf restricted to author, the abstract keyword
        // matches demonstrate routing from indexed author evidence.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "observatory Carl Sagan neutrino",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99741']");
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "observatory Ian Morrow neutrino",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='0']");
    }

    public void testAcronymsAndIdentifierTokensDoNotBecomeAuthorCandidates() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99743",
                        "bibcode",
                        "routing-acronym-control",
                        "title",
                        "emission",
                        "abstract",
                        "NASA ADS emission"));
        assertU(
                adoc(
                        "id",
                        "99744",
                        "bibcode",
                        "routing-identifier-control",
                        "title",
                        "emission",
                        "author",
                        "M87, Quasar",
                        "abstract",
                        "M87 Quasar emission"));
        assertU(commit("waitSearcher", "true"));

        // Both phrases exist only in abstract; title-only search stays empty
        // unless the candidate tokens are incorrectly accepted as an unfielded
        // name plus keyword. All-uppercase acronyms and identifiers with digits
        // are not author-name candidates.
        assertQ(
                req("defType", "aqp", "q", "NASA ADS emission", "qf", "title", "fl", "id"),
                "//*[@numFound='0']");
        assertQ(
                req("defType", "aqp", "q", "M87 Quasar emission", "qf", "title", "fl", "id"),
                "//*[@numFound='0']");
        // A valid first token cannot make the second token a name, even
        // when peculiar metadata supplies an exact author lookup match.
        assertQ(
                req("defType", "aqp", "q", "Quasar M87 emission", "qf", "title", "fl", "id"),
                "//*[@numFound='0']");
    }

    public void testAuthorlessNameFallbackUsesAbstractEvidenceAndRequiresCapitalizedNames()
            throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99711",
                        "bibcode",
                        "routing-abstract-evidence",
                        "abstract",
                        "Avery Quasar emission features"));
        assertU(
                adoc(
                        "id",
                        "99712",
                        "bibcode",
                        "routing-title-only-evidence",
                        "title",
                        "Borealis Pulsar",
                        "abstract",
                        "emission features"));
        assertU(
                adoc(
                        "id",
                        "99713",
                        "bibcode",
                        "routing-lowercase-evidence",
                        "abstract",
                        "polaris nebula emission features"));
        assertU(
                adoc(
                        "id",
                        "99714",
                        "bibcode",
                        "routing-stopword-name-candidate",
                        "title",
                        "In The emission",
                        "abstract",
                        "emission features"));
        assertU(commit("waitSearcher", "true"));

        // There are no indexed author names. A capitalized phrase actually found
        // in abstract is routed there even when qf names only title.
        assertQ(
                req("defType", "aqp", "q", "Avery Quasar emission", "qf", "title", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99711']");
        // A title phrase alone is not abstract evidence: with title-only qf the
        // separate abstract keyword must not turn the title into a name match.
        assertQ(
                req("defType", "aqp", "q", "Borealis Pulsar emission", "qf", "title", "fl", "id"),
                "//*[@numFound='0']");
        // Lowercase words do not trigger the capitalized-name fallback either.
        assertQ(
                req("defType", "aqp", "q", "polaris nebula emission", "qf", "title", "fl", "id"),
                "//*[@numFound='0']");
        // The candidate phrase consists entirely of abstract stopwords, so the
        // abstract analyzer produces no phrase query. Ordinary title search
        // still finds this document; a false name fallback would discard it.
        assertQ(
                req("defType", "aqp", "q", "In The emission", "qf", "title", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99714']");
    }

    public void testMissingAuthorRequestKeepsOrdinaryTitleRouting() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99775",
                        "bibcode",
                        "routing-without-author-request",
                        "author",
                        "Curie, Marie",
                        "title",
                        "Marie Curie emission"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("qf", "title", "q.op", "AND")) {
            var parser =
                    (AqpAdsabsQParser) QParser.getParser("Marie Curie emission", "aqp", request);
            var config = parser.getParser().getQueryConfigHandler();
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST).setRequest(null);
            retainTitleQueryBuilder(config, request);

            String marker =
                    config.get(
                            AqpAdsabsQueryConfigHandler.ConfigurationKeys.UNFIELDED_SEARCH_FIELD);
            var input = new AqpWhiteSpacedQueryNode(marker, "Marie Curie emission", 0, 20);
            var processor = new AqpUnfieldedSearchProcessor();
            processor.setQueryConfigHandler(config);
            var routed = (AqpFunctionQueryNode) processor.process(input);
            var query = (Query) routed.getBuilder().build(routed);
            var hits = request.getSearcher().search(query, 2).scoreDocs;
            assertEquals(1, hits.length);
            assertEquals(
                    "99775", request.getSearcher().storedFields().document(hits[0].doc).get("id"));
        }
    }

    public void testRequestDetachedDuringAuthorTermSeekKeepsTitleRouting() throws Exception {
        indexReadFailureControls();
        try (var original = evidenceRequest()) {
            assertTrue(evidenceHits(original).contains("99767"));
            var core = original.getCore();
            var attachment = new AtomicReference<AqpRequestParams>();
            try (var diskReader =
                            DirectoryReader.open(
                                    original.getSearcher().getRawReader().directory());
                    var reader =
                            new ReadFailureDirectoryReader(
                                    diskReader,
                                    "author",
                                    Operation.SEEK_CEIL,
                                    () -> {
                                        var pending = attachment.getAndSet(null);
                                        if (pending != null) {
                                            pending.setRequest(null);
                                        }
                                        return false;
                                    });
                    var searcher =
                            new SolrIndexSearcher(
                                    core,
                                    core.getIndexDir(),
                                    original.getSchema(),
                                    "detaching-author-dictionary",
                                    reader,
                                    false,
                                    false,
                                    false,
                                    core.getDirectoryFactory());
                    var request = withSearcher(original, searcher)) {
                String text = "Avery Quasar emission";
                var parser = (AqpAdsabsQParser) QParser.getParser(text, "aqp", request);
                var config = parser.getParser().getQueryConfigHandler();
                retainTitleQueryBuilder(config, request);
                String unfielded =
                        config.get(
                                AqpAdsabsQueryConfigHandler.ConfigurationKeys
                                        .UNFIELDED_SEARCH_FIELD);
                var processor = new AqpUnfieldedSearchProcessor();
                processor.setQueryConfigHandler(config);

                var requestParams =
                        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.SOLR_REQUEST);
                attachment.set(requestParams);
                var routed =
                        processor.process(
                                new AqpWhiteSpacedQueryNode(unfielded, text, 0, text.length()));
                assertNull("author lookup must detach the request", requestParams.getRequest());
                var query = new AqpAdsabsQueryTreeBuilder().build(routed);
                assertEquals(Set.of("99766"), matchingIds(request, query));
            }
        }
    }

    private static void retainTitleQueryBuilder(
            QueryConfigHandler config, SolrQueryRequest request) {
        config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                .setBuilder(
                        "edismax_combined_aqp",
                        node -> {
                            String input =
                                    ((AqpFunctionQueryNode) node).getFuncValues().getFirst().value;
                            try {
                                return QParser.getParser(input, "edismax", request).getQuery();
                            } catch (SyntaxError error) {
                                throw new QueryNodeException(error);
                            }
                        });
    }

    public void testUnavailableAuthorDictionaryKeepsTheTitleOnlyQuery() throws Exception {
        assertAuthorLookupFailurePreservesTitleRouting(Operation.TERMS);
    }

    public void testOneFailedDictionaryReadKeepsBothNameOrdersOnTheSameFallbackPath()
            throws Exception {
        indexReadFailureControls();
        assertU(
                adoc(
                        "id",
                        "99768",
                        "bibcode",
                        "reverse-author-evidence",
                        "author",
                        "Avery, Quasar",
                        "abstract",
                        "emission"));
        assertU(commit("waitSearcher", "true"));

        try (var original = evidenceRequest()) {
            assertTrue(evidenceHits(original).contains("99768"));
            var failOnce = new AtomicBoolean();
            var core = original.getCore();
            try (var diskReader =
                            DirectoryReader.open(
                                    original.getSearcher().getRawReader().directory());
                    var reader =
                            new ReadFailureDirectoryReader(
                                    diskReader,
                                    "author",
                                    Operation.TERMS,
                                    () -> failOnce.getAndSet(false));
                    var searcher =
                            new SolrIndexSearcher(
                                    core,
                                    core.getIndexDir(),
                                    original.getSchema(),
                                    "transient-author-dictionary-fault",
                                    reader,
                                    false,
                                    false,
                                    false,
                                    core.getDirectoryFactory());
                    var faultyRequest = withSearcher(original, searcher)) {
                String text = "Avery Quasar emission";
                var parser = (AqpAdsabsQParser) QParser.getParser(text, "aqp", faultyRequest);
                var config = parser.getParser().getQueryConfigHandler();
                String unfielded =
                        config.get(
                                AqpAdsabsQueryConfigHandler.ConfigurationKeys
                                        .UNFIELDED_SEARCH_FIELD);
                var processor = new AqpUnfieldedSearchProcessor();
                processor.setQueryConfigHandler(config);

                failOnce.set(true);
                var routed =
                        processor.process(
                                new AqpWhiteSpacedQueryNode(unfielded, text, 0, text.length()));
                assertFalse("fixture must exercise the failed dictionary read", failOnce.get());
                assertTrue(
                        "a transient failure must keep the text fallback",
                        routed instanceof AqpFunctionQueryNode);
                var query = new AqpAdsabsQueryTreeBuilder().build(routed);
                assertEquals(Set.of("99766"), matchingIds(faultyRequest, query));
            }
        }
    }

    public void testFailedAuthorTermSeekKeepsTheTitleOnlyQuery() throws Exception {
        assertAuthorLookupFailurePreservesTitleRouting(Operation.SEEK_CEIL);
    }

    public void testFailedAbstractEvidenceSearchKeepsTheTitleOnlyQuery() throws Exception {
        indexReadFailureControls();
        try (var original = evidenceRequest()) {
            assertTrue(evidenceHits(original).contains("99767"));
            var core = original.getCore();
            try (var searcher =
                            new SolrIndexSearcher(
                                    core,
                                    core.getIndexDir(),
                                    original.getSchema(),
                                    "abstract-evidence-fault",
                                    original.getSearcher().getRawReader(),
                                    false,
                                    false,
                                    false,
                                    core.getDirectoryFactory()) {
                                @Override
                                public TopDocs search(Query query, int limit) throws IOException {
                                    if (limit == 1) {
                                        throw new IOException(
                                                "abstract evidence search did not complete");
                                    }
                                    return super.search(query, limit);
                                }
                            };
                    var faultyRequest = withSearcher(original, searcher)) {
                assertEquals(Set.of("99766"), evidenceHits(faultyRequest));
            }
        }
    }

    private void assertAuthorLookupFailurePreservesTitleRouting(Operation failure)
            throws Exception {
        indexReadFailureControls();
        try (var original = evidenceRequest()) {
            assertTrue(evidenceHits(original).contains("99767"));
            var core = original.getCore();
            try (var diskReader =
                            DirectoryReader.open(
                                    original.getSearcher().getRawReader().directory());
                    var reader = new ReadFailureDirectoryReader(diskReader, "author", failure);
                    var searcher =
                            new SolrIndexSearcher(
                                    core,
                                    core.getIndexDir(),
                                    original.getSchema(),
                                    "author-evidence-fault",
                                    reader,
                                    false,
                                    false,
                                    false,
                                    core.getDirectoryFactory());
                    var faultyRequest = withSearcher(original, searcher)) {
                assertEquals(Set.of("99766"), evidenceHits(faultyRequest));
            }
        }
    }

    private void indexReadFailureControls() {
        String text = "Avery Quasar emission";
        assertU(
                adoc(
                        "id",
                        "99766",
                        "bibcode",
                        "evidence-title",
                        "title",
                        text,
                        "author",
                        "Curie, Marie"));
        assertU(adoc("id", "99767", "bibcode", "evidence-abstract", "abstract", text));
        assertU(commit("waitSearcher", "true"));
    }

    private static SolrQueryRequest evidenceRequest() {
        return req(
                "qf",
                "title",
                "q.op",
                "AND",
                "aqp.unfielded.tokens.strategy",
                "disjuncts",
                "aqp.unfielded.tokens.new.type",
                "simple");
    }

    private static LocalSolrQueryRequest withSearcher(
            SolrQueryRequest source, SolrIndexSearcher searcher) {
        return new LocalSolrQueryRequest(source.getCore(), source.getParams()) {
            @Override
            public SolrIndexSearcher getSearcher() {
                return searcher;
            }
        };
    }

    private static Set<String> evidenceHits(SolrQueryRequest request) throws Exception {
        return matchingIds(
                request, QParser.getParser("Avery Quasar emission", "aqp", request).getQuery());
    }

    private static Set<String> matchingIds(SolrQueryRequest request, Query query)
            throws IOException {
        var searcher = request.getSearcher();
        Set<String> ids = new HashSet<>();
        for (var hit : searcher.search(query, 5).scoreDocs) {
            ids.add(searcher.storedFields().document(hit.doc).get("id"));
        }
        return ids;
    }

    public void testLongUnfieldedPhrasesSearchTextSourcesButDisqualifyAuthorFields()
            throws Exception {
        clearFixtureIndex();
        String longPhrase = "pulsar spectral emission reveals distant stellar nurseries";
        assertU(
                adoc(
                        "id",
                        "99721",
                        "bibcode",
                        "routing-long-author",
                        "author",
                        "Nurseries, Pulsar Spectral Emission Reveals Distant Stellar"));
        assertU(
                adoc(
                        "id",
                        "99722",
                        "bibcode",
                        "routing-long-book-author",
                        "book_author",
                        "Nurseries, Pulsar Spectral Emission Reveals Distant Stellar"));
        assertU(
                adoc(
                        "id",
                        "99723",
                        "bibcode",
                        "routing-long-editor",
                        "editor",
                        "Nurseries, Pulsar Spectral Emission Reveals Distant Stellar"));
        assertU(
                adoc(
                        "id",
                        "99724",
                        "bibcode",
                        "routing-long-first-author",
                        "first_author",
                        "Nurseries, Pulsar Spectral Emission Reveals Distant Stellar"));
        assertU(adoc("id", "99725", "bibcode", "routing-long-title", "title", longPhrase));
        assertU(adoc("id", "99726", "bibcode", "routing-long-abstract", "abstract", longPhrase));
        assertU(
                adoc(
                        "id",
                        "99727",
                        "bibcode",
                        "routing-six-part-author",
                        "author",
                        "Telescope, Remote Infrared Instrument Images Southern"));
        assertU(
                adoc(
                        "id",
                        "99728",
                        "bibcode",
                        "routing-long-author-nosyn",
                        "author_nosyn",
                        longPhrase));
        assertU(
                adoc(
                        "id",
                        "99729",
                        "bibcode",
                        "routing-long-first-author-nosyn",
                        "first_author_nosyn",
                        longPhrase));
        assertU(commit("waitSearcher", "true"));

        String longQuery = "\"" + longPhrase + "\"";
        String allSources =
                "author^10 first_author^8 first_author_nosyn^7 book_author^6 editor^4 title^2 abstract";
        assertQ(
                req("defType", "aqp", "q", longQuery, "qf", allSources, "fl", "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='99725']",
                "//doc/str[@name='id'][.='99726']");
        assertQ(
                req("defType", "aqp", "q", longQuery, "qf", "title", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99725']");
        assertQ(
                req("defType", "aqp", "q", longQuery, "qf", "abstract", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99726']");
        // With every configured query field disqualified as an author field, a
        // long phrase cannot be broadened through author-name variations.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        longQuery,
                        "qf",
                        "author^10 first_author^8 book_author^6 editor^4",
                        "fl",
                        "id"),
                "//*[@numFound='0']");
        // Other author-field aliases are also excluded, while the non-author
        // field and its boost remain available to the phrase search.
        assertQ(
                req("defType", "aqp", "q", longQuery, "qf", "author_nosyn^5 title^2", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99725']");
        // The long-phrase author exclusion applies only to explicit quoted
        // phrases. The same terms unquoted still search author_nosyn and title.
        assertQ(
                req("defType", "aqp", "q", longPhrase, "qf", "author_nosyn^5 title^2", "fl", "id"),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='99725']",
                "//doc/str[@name='id'][.='99728']");

        // A request-configured author field is excluded too, even when it is
        // normally a text field; abstract remains a valid source.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        longQuery,
                        "qf",
                        "title^7 abstract^2",
                        "aqp.authorFields",
                        "title",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99726']");

        // Six words stay eligible for author phrase expansion; the cutoff is
        // based on phrase parts, not the longer name fixture above.
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "\"remote infrared instrument images southern telescope\"",
                        "qf",
                        "author",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99727']");
    }

    public void testRestoredQueryContextKeepsLocalRoutingAndTheResponseDestination()
            throws Exception {
        assertU(adoc("id", "99782", "bibcode", "attribute-title", "title", "contextneedle"));
        assertU(adoc("id", "99783", "bibcode", "attribute-abstract", "abstract", "contextneedle"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req()) {
            var response = new SolrQueryResponse();
            var source = new AttributeSource();
            var pending = source.addAttribute(AqpRequestParams.class);
            pending.setRequest(request);
            pending.setResponse(response);
            pending.setQueryString("contextneedle");
            pending.setLocalParams(params("qf", "title"));
            pending.setParams(params("qf", "abstract", "sow", "true"));
            var saved = source.captureState();
            source.clearAttributes();

            var restored = new AttributeSource();
            var context = restored.addAttribute(AqpRequestParams.class);
            restored.restoreState(saved);
            assertEquals("abstract", context.getParams().get("qf"));
            var parser =
                    new AqpExtendedDismaxQParser(
                            context.getQueryString(),
                            context.getLocalParams(),
                            context.getParams(),
                            context.getRequest());
            var ids = matchingIds(context.getRequest(), parser.getQuery());
            context.getResponse().add("matched", ids);
            assertEquals(Set.of("99782"), response.getValues().get("matched"));
        }
    }

    public void testLongPhraseProvidesACanonicalFieldListToQueryBuilderExtensions()
            throws Exception {
        String phrase = "stellar winds scatter light through distant nebulae";
        String quoted = "\"" + phrase + "\"";
        try (var request = req("qf", "author^9  title^2\teditor^4  abstract^3")) {
            var parser = (AqpAdsabsQParser) QParser.getParser(quoted, "aqp", request);
            var config = parser.getParser().getQueryConfigHandler();
            String unfielded =
                    config.get(
                            AqpAdsabsQueryConfigHandler.ConfigurationKeys.UNFIELDED_SEARCH_FIELD);
            var processor = new AqpUnfieldedSearchProcessor();
            processor.setQueryConfigHandler(config);

            var routed =
                    (AqpFunctionQueryNode)
                            processor.process(
                                    new QuotedFieldQueryNode(
                                            unfielded, phrase, 0, quoted.length()));
            var local =
                    QueryParsing.getLocalParams(
                            routed.getFuncValues().getFirst().value, request.getParams());

            assertEquals("title^2 abstract^3", local.get("qf"));
            assertEquals(quoted, local.get("v"));
        }
    }

    public void testLongPhraseFallsBackToDefaultFieldOnlyWhenQueryFieldsAreUnspecified()
            throws Exception {
        String phrase = "stellar winds scatter light through distant nebulae";
        assertU(adoc("id", "99764", "bibcode", "long-phrase-default-field", "all", phrase));
        assertU(adoc("id", "99765", "bibcode", "long-phrase-other-field", "abstract", phrase));
        assertU(
                adoc(
                        "id",
                        "99773",
                        "bibcode",
                        "long-phrase-author-aliases",
                        "author_nosyn",
                        phrase,
                        "first_author_nosyn",
                        phrase));
        assertU(commit("waitSearcher", "true"));

        // Invoke the parser without the request handler's default qf list.
        String queryText = "unfielded_search:\"" + phrase + "\"";
        try (var omitted = req();
                var blank = req("qf", " \t ");
                var filtered = req("qf", "author_nosyn^10 first_author_nosyn^5")) {
            for (var request : new SolrQueryRequest[] {omitted, blank}) {
                var query = QParser.getParser(queryText, "aqp", request).getQuery();
                var searcher = request.getSearcher();
                var hits = searcher.search(query, 2).scoreDocs;
                assertEquals(1, hits.length);
                assertEquals("99764", searcher.storedFields().document(hits[0].doc).get("id"));
            }

            // A nonblank list from which every field was rejected is not a
            // request to search the default field.
            var restrictedQuery = QParser.getParser(queryText, "aqp", filtered).getQuery();
            assertEquals(0, filtered.getSearcher().count(restrictedQuery));
        }
    }

    public void testTwoCharacterIndexedNamesRemainValidUnfieldedCandidates() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99715",
                        "bibcode",
                        "routing-two-character-author",
                        "author",
                        "Wu, Li",
                        "abstract",
                        "quasar emission"));
        assertU(commit("waitSearcher", "true"));

        // Two-letter name parts are valid and use indexed-author evidence; the
        // abstract keyword distinguishes this route from ordinary author-only qf.
        assertQ(
                req("defType", "aqp", "q", "Li Wu quasar", "qf", "author", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99715']");

        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99716",
                        "bibcode",
                        "routing-single-character-initial",
                        "author",
                        "Lee, X",
                        "abstract",
                        "quasar emission"));
        assertU(commit("waitSearcher", "true"));

        // A one-character initial is below the name-token boundary. Although the
        // author and abstract provide separate pieces of evidence, author-only qf
        // must not promote them to the indexed-name-plus-keyword route.
        assertQ(
                req("defType", "aqp", "q", "X Lee quasar", "qf", "author", "fl", "id"),
                "//*[@numFound='0']");
    }

    public void testUnsignedStopwordDoesNotBroadenAQueryWithAnIndexedTerm() {
        assertU(
                adoc(
                        "id",
                        "99771",
                        "bibcode",
                        "routing-unsigned-stopword-content",
                        "title",
                        "graphite"));
        assertU(
                adoc(
                        "id",
                        "99772",
                        "bibcode",
                        "routing-unsigned-stopword-only",
                        "identifier",
                        "the"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req("defType", "aqp", "q", "graphite OR the", "qf", "title identifier", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99771']");
    }

    public void testSignedStopwordFragmentRetainsItsRequiredOrProhibitedRole() {
        assertU(
                adoc(
                        "id",
                        "99761",
                        "bibcode",
                        "routing-stopword-present",
                        "title",
                        "graphite",
                        "identifier",
                        "the"));
        assertU(adoc("id", "99762", "bibcode", "routing-stopword-absent", "title", "graphite"));
        assertU(adoc("id", "99763", "bibcode", "routing-stopword-only", "identifier", "the"));
        assertU(commit("waitSearcher", "true"));

        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "graphite AND +the",
                        "qf",
                        "title identifier",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99761']");
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "graphite AND -the",
                        "qf",
                        "title identifier",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99762']");
    }

    public void testExplicitStopwordModifierIsTransferredIntoTheDelegatedQuery() throws Exception {
        try (var request = req("qf", "title identifier", "q.op", "OR")) {
            var parser = (AqpAdsabsQParser) QParser.getParser("the", "aqp", request);
            var config = parser.getParser().getQueryConfigHandler();
            String unfielded =
                    config.get(
                            AqpAdsabsQueryConfigHandler.ConfigurationKeys.UNFIELDED_SEARCH_FIELD);

            var requiredStopword =
                    new ModifierQueryNode(
                            new FieldQueryNode(unfielded, "the", 0, 3),
                            ModifierQueryNode.Modifier.MOD_REQ);
            requiredStopword.setTag("aqp.explicit.modifier", true);
            var stopwordProcessor = new AqpUnfieldedSearchProcessor();
            stopwordProcessor.setQueryConfigHandler(config);
            var routedStopword = (ModifierQueryNode) stopwordProcessor.process(requiredStopword);
            var stopwordFunction = (AqpFunctionQueryNode) routedStopword.getChild();
            assertEquals(
                    "{!adismax aqp.preserve.unfielded.stopwords=true}the",
                    stopwordFunction.getFuncValues().getFirst().value);

            var ordinaryTerm = new FieldQueryNode(unfielded, "galaxy", 0, 6);
            var termProcessor = new AqpUnfieldedSearchProcessor();
            termProcessor.setQueryConfigHandler(config);
            var routedTerm = (AqpFunctionQueryNode) termProcessor.process(ordinaryTerm);
            assertEquals("galaxy", routedTerm.getFuncValues().getFirst().value);
        }
    }

    public void testExactParentStillKeepsAnIndexedStopwordWhenAProviderDropsLeafTags()
            throws Exception {
        assertU(adoc("id", "99766", "bibcode", "extension-with-stopword", "series", "the galaxy"));
        assertU(adoc("id", "99767", "bibcode", "extension-without-stopword", "series", "galaxy"));
        assertU(commit("waitSearcher", "true"));

        try (var request = req("qf", "series", "q.op", "OR", "sow", "false", "mm", "100%")) {
            var parser = (AqpAdsabsQParser) QParser.getParser("=galaxy", "aqp", request);
            var config = parser.getParser().getQueryConfigHandler();
            String marker =
                    config.get(
                            AqpAdsabsQueryConfigHandler.ConfigurationKeys.UNFIELDED_SEARCH_FIELD);
            var delegate = new AqpAdsabsSubQueryProvider();
            config.get(AqpAdsabsQueryConfigHandler.ConfigurationKeys.FUNCTION_QUERY_BUILDER_CONFIG)
                    .addProvider(
                            0,
                            (name, source, configuration) -> {
                                source.unsetTag("aqp.exact");
                                return delegate.getBuilder(name, source, configuration);
                            });
            String phrase = "the galaxy";
            var exact =
                    new AqpAdsabsSynonymQueryNode(
                            new FieldQueryNode(marker, phrase, 0, phrase.length()), false);
            var processor = new AqpUnfieldedSearchProcessor();
            processor.setQueryConfigHandler(config);

            var routed = (AqpAdsabsSynonymQueryNode) processor.process(exact);
            var query = new AqpAdsabsQueryTreeBuilder().build(routed.getChild());
            var searcher = request.getSearcher();
            var hits = searcher.search(query, 2);
            assertEquals(query.toString(), 1, hits.totalHits.value);
            assertEquals(
                    "99766", searcher.storedFields().document(hits.scoreDocs[0].doc).get("id"));
        }
    }

    public void testQuotedInputFromAGroupingExtensionStillUsesAuthorEvidence() throws Exception {
        assertU(
                adoc(
                        "id",
                        "99768",
                        "bibcode",
                        "routing-grouped-author",
                        "author",
                        "Curie, Marie",
                        "abstract",
                        "emission"));
        assertU(
                adoc(
                        "id",
                        "99769",
                        "bibcode",
                        "routing-grouped-other-author",
                        "author",
                        "Curie, Pierre",
                        "abstract",
                        "emission"));
        assertU(commit("waitSearcher", "true"));

        String input = "\"Marie Curie emission\"";
        try (var request = evidenceRequest()) {
            var parser = (AqpAdsabsQParser) QParser.getParser(input, "aqp", request);
            var config = parser.getParser().getQueryConfigHandler();
            String marker =
                    config.get(
                            AqpAdsabsQueryConfigHandler.ConfigurationKeys.UNFIELDED_SEARCH_FIELD);
            var preGrouped = new AqpWhiteSpacedQueryNode(marker, input, 0, input.length());

            var processor = new AqpUnfieldedSearchProcessor();
            processor.setQueryConfigHandler(config);
            String routed =
                    processor
                            .process(preGrouped)
                            .toQueryString(new ADSEscapeQuerySyntaxImpl())
                            .toString();

            var query = QParser.getParser(routed, "aqp", request).getQuery();
            var searcher = request.getSearcher();
            var hits = searcher.search(query, 2).scoreDocs;
            assertEquals(routed, 1, hits.length);
            assertEquals("99768", searcher.storedFields().document(hits[0].doc).get("id"));
        }
    }

    public void testExplicitAuthorFieldAndQuotedPhraseKeepTheirRequestedRouting() throws Exception {
        clearFixtureIndex();
        assertU(
                adoc(
                        "id",
                        "99731",
                        "bibcode",
                        "routing-explicit-author",
                        "author",
                        "Curie, Marie S"));
        assertU(
                adoc(
                        "id",
                        "99732",
                        "bibcode",
                        "routing-explicit-title",
                        "title",
                        "Marie Curie emission"));
        assertU(commit("waitSearcher", "true"));

        // Explicit field syntax addresses the author index independently of qf.
        assertQ(
                req("defType", "aqp", "q", "author:\"Curie, Marie\"", "qf", "title", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99731']");
        // Quoting an unfielded phrase is an explicit phrase request, not the
        // heuristic author-name-plus-keyword form.
        assertQ(
                req("defType", "aqp", "q", "\"Marie Curie emission\"", "qf", "title", "fl", "id"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='99732']");
    }
}
