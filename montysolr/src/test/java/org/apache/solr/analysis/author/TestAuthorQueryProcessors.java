package org.apache.solr.analysis.author;

import monty.solr.util.MontySolrQueryTestCase;
import monty.solr.util.SolrTestSetup;
import org.adsabs.solr.AdsConfig.F;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.AqpAdsabsQueryTreeBuilder;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAnalyzerProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsAuthorPreProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAdsabsExpandAuthorSearchProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.BooleanQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.BoostQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.GroupQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.ModifierQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QuotedFieldQueryNode;
import org.apache.lucene.queryparser.flexible.standard.config.StandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.standard.nodes.WildcardQueryNode;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.MultiTermQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.WildcardQuery;
import org.apache.lucene.util.automaton.ByteRunAutomaton;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.search.AqpAdsabsQParser;
import org.junit.BeforeClass;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public class TestAuthorQueryProcessors extends MontySolrQueryTestCase {

    @BeforeClass
    public static void beforeClass() throws Exception {
        schemaString = "schema.xml";
        configString = "solrconfig.xml";
        SolrTestSetup.initCore(configString, schemaString);
    }

    public void testParenthesizedAuthorCommaKeepsNameOrder() throws Exception {
        assertU(delQ("*:*"));
        assertU(adoc(F.ID, "1", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith, Alice"));
        assertU(adoc(F.ID, "2", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Alice, Smith"));
        assertU(adoc(F.ID, "3", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith", F.AUTHOR, "Alice"));
        assertU(commit());

        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:(Smith, Alice)"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1']",
                "not(//doc/str[@name='id'][.='2'])",
                "not(//doc/str[@name='id'][.='3'])");
        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:(Smith; Alice)"),
                "//doc/str[@name='id'][.='3']");

        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:(+Smith, +Alice)"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1']",
                "not(//doc/str[@name='id'][.='3'])");
        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:(Smith^2, Alice^2)"),
                "//*[@numFound='1']",
                "//doc/str[@name='id'][.='1']",
                "not(//doc/str[@name='id'][.='3'])");
        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:(Smith^2, Alice^3)"),
                "//doc/str[@name='id'][.='3']");
    }

    public void testCommaJoinsTwoRequiredAuthorTermsWithoutLosingTheirModifier() throws Exception {
        QueryNode comma = findDelimiter(new ADSSyntaxParser().parse("Smith, Alice", ""));
        assertNotNull(comma);
        var left = new ModifierQueryNode(authorTerm("Smith"), ModifierQueryNode.Modifier.MOD_REQ);
        var right =
                new ModifierQueryNode(
                        new FieldQueryNode("author", "Alice", 7, 12),
                        ModifierQueryNode.Modifier.MOD_REQ);
        var group = new GroupQueryNode(new BooleanQueryNode(List.of(left, comma, right)));

        var result = (GroupQueryNode) authorProcessor().process(group);
        assertEquals(1, result.getChild().getChildren().size());
        var joined = (ModifierQueryNode) result.getChild().getChildren().getFirst();
        assertEquals(ModifierQueryNode.Modifier.MOD_REQ, joined.getModifier());
        var name = (QuotedFieldQueryNode) joined.getChild();
        assertEquals("Smith, Alice", name.getTextAsString());
        assertEquals(0, name.getBegin());
        assertEquals(12, name.getEnd());
    }

    public void testCommaDoesNotJoinRequiredAndUnmodifiedAuthorTerms() throws Exception {
        assertAuthorTermsRemainSeparate(
                new ModifierQueryNode(authorTerm("Smith"), ModifierQueryNode.Modifier.MOD_REQ),
                authorTerm("Alice"));
        assertAuthorTermsRemainSeparate(
                authorTerm("Smith"),
                new ModifierQueryNode(authorTerm("Alice"), ModifierQueryNode.Modifier.MOD_REQ));
    }

    public void testCommaDoesNotJoinAnAuthorWithANonAuthorField() throws Exception {
        QueryNode nonAuthor = new FieldQueryNode("title", "J", 0, 1);
        assertAuthorTermsRemainSeparate(authorTerm("Smith"), nonAuthor);
    }

    public void testTwoNodeAuthorBooleanStopsBeforeLookingForAThirdNode() throws Exception {
        QueryNode comma = findDelimiter(new ADSSyntaxParser().parse("Smith, Alice", ""));
        assertNotNull("expected comma syntax in the fixture", comma);
        assertAuthorBooleanChildrenRemain(List.of(authorTerm("Smith"), comma));
    }

    public void testNonParserNodeIsNotTreatedAsAnAuthorComma() throws Exception {
        QueryNode comma = findDelimiter(new ADSSyntaxParser().parse("Smith, Alice", ""));
        assertNotNull("expected comma syntax in the fixture", comma);
        QueryNode nonParserSeparator =
                new BooleanQueryNode(List.of(comma, new FieldQueryNode("title", "J", 0, 1)));

        assertAuthorBooleanChildrenRemain(
                List.of(authorTerm("Smith"), nonParserSeparator, authorTerm("J")));
    }

    public void testLiteralCommaTokenDoesNotJoinAuthorNamesWithoutADelimiterNode()
            throws Exception {
        QueryNode separator = findDelimiter(new ADSSyntaxParser().parse("Smith, Alice", ""));
        assertNotNull(separator);
        var literal = (AqpANTLRNode) AqpQProcessor.getTerminalNode(separator);
        assertEquals(",", literal.getTokenInput());

        assertAuthorBooleanChildrenRemain(
                List.of(authorTerm("Smith"), literal, authorTerm("Alice")));
    }

    public void testCommaDoesNotJoinInitialsWithMismatchedModifiers() throws Exception {
        assertAuthorTermsRemainSeparate(
                new ModifierQueryNode(authorTerm("J"), ModifierQueryNode.Modifier.MOD_REQ),
                new ModifierQueryNode(authorTerm("R"), ModifierQueryNode.Modifier.MOD_NONE));
    }

    public void testCommaDoesNotJoinTwoProhibitedAuthorTerms() throws Exception {
        assertAuthorTermsRemainSeparate(
                new ModifierQueryNode(authorTerm("Smith"), ModifierQueryNode.Modifier.MOD_NOT),
                new ModifierQueryNode(authorTerm("Alice"), ModifierQueryNode.Modifier.MOD_NOT));
    }

    public void testCommaDoesNotApplyABoostFromOneAuthorTermToItsNeighbor() throws Exception {
        assertAuthorTermsRemainSeparate(
                new BoostQueryNode(authorTerm("Smith"), 2f), authorTerm("Alice"));
        assertAuthorTermsRemainSeparate(
                authorTerm("Smith"), new BoostQueryNode(authorTerm("Alice"), 2f));
    }

    private static void assertAuthorTermsRemainSeparate(QueryNode left, QueryNode right)
            throws Exception {
        QueryNode comma = findDelimiter(new ADSSyntaxParser().parse("Smith, Alice", ""));
        assertNotNull("expected comma syntax in the fixture", comma);
        assertAuthorBooleanChildrenRemain(List.of(left, comma, right));
    }

    private static void assertAuthorBooleanChildrenRemain(List<QueryNode> children)
            throws Exception {
        var grouped = new GroupQueryNode(new BooleanQueryNode(children));

        var result = (GroupQueryNode) authorProcessor().process(grouped);

        assertEquals(children, result.getChild().getChildren());
    }

    private static FieldQueryNode authorTerm(String name) {
        return new FieldQueryNode("author", name, 0, name.length());
    }

    private static QueryNode findDelimiter(QueryNode query) {
        if (query instanceof AqpANTLRNode token && "QDELIMITER".equals(token.getTokenName())) {
            return token;
        }
        if (query.getChildren() != null) {
            for (QueryNode child : query.getChildren()) {
                QueryNode delimiter = findDelimiter(child);
                if (delimiter != null) {
                    return delimiter;
                }
            }
        }
        return null;
    }

    public void testAuthorCommaDoesNotCrossQuotedOrWildcardTerms() throws Exception {
        assertEquals(
                parseAuthorQuery("author:(Smith, \"Alice\")", null, null),
                parseAuthorQuery("author:(Smith; \"Alice\")", null, null));
        assertEquals(
                parseAuthorQuery("author:(Smith, \"Ali*\")", null, null),
                parseAuthorQuery("author:(Smith; \"Ali*\")", null, null));
        assertEquals(
                parseAuthorQuery("author:(Smith, Ali*)", null, null),
                parseAuthorQuery("author:(Smith; Ali*)", null, null));
    }

    public void testQuotedAuthorWildcardsKeepTheirPublicQuerySemantics() throws Exception {
        assertU(delQ("*:*"));
        assertU(adoc(F.ID, "1", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith, James"));
        assertU(adoc(F.ID, "2", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith, Jane"));
        assertU(adoc(F.ID, "3", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith, Mark"));
        assertU(adoc(F.ID, "4", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Jones, James"));
        assertU(adoc(F.ID, "5", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smithsonian, James"));
        assertU(adoc(F.ID, "6", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith, Christine"));
        assertU(adoc(F.ID, "7", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Jones, Christine"));
        assertU(adoc(F.ID, "8", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Jones Forman, Christine"));
        assertU(commit());

        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:\"Smith*\""),
                "//*[@numFound='5']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']",
                "//doc/str[@name='id'][.='3']",
                "//doc/str[@name='id'][.='5']",
                "//doc/str[@name='id'][.='6']",
                "not(//doc/str[@name='id'][.='4'])");
        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:\"Smith, J*\""),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']",
                "not(//doc/str[@name='id'][.='3'])",
                "not(//doc/str[@name='id'][.='4'])");

        Query singleTermPrefix = parseAuthorQuery("author:\"smith*\"", null, null);
        assertTrue(hasWildcardTerm(singleTermPrefix, "smith*"));
        Query initialPrefix = parseAuthorQuery("author:\"smith, j*\"", null, null);
        assertFalse(hasWildcardTerm(initialPrefix, "smith, j*"));
        assertTrue(prefixTerms(initialPrefix).contains("smith, j"));

        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:\"Jones, C\""),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='7']",
                "//doc/str[@name='id'][.='8']",
                "not(//doc/str[@name='id'][.='6'])");
        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:\"Jones, C*\""),
                "//doc/str[@name='id'][.='8']");

        Query curatedInitial = parseAuthorQuery("author:\"jones, c*\"", null, null);
        assertFalse(hasWildcardTerm(curatedInitial, "jones, c*"));
        assertTrue(prefixTerms(curatedInitial).contains("jones, c"));
    }

    public void testQuotedSurnameWithTrailingStarBecomesAWildcardAtItsOriginalOffsets()
            throws Exception {
        String input = "Smith*";
        var quoted = new QuotedFieldQueryNode("author", input, 5, 5 + input.length());

        var processed = preprocessAuthor(quoted);
        assertTrue(processed instanceof WildcardQueryNode);
        assertEquals(input, processed.getTextAsString());
        assertEquals(5, processed.getBegin());
        assertEquals(11, processed.getEnd());
    }

    public void testQuotedWildcardWithSpaceRemainsQuoted() throws Exception {
        String input = "Smith J*";
        var quoted = new QuotedFieldQueryNode("author", input, 5, 5 + input.length());

        var processed = preprocessAuthor(quoted);

        assertTrue(processed instanceof QuotedFieldQueryNode);
        assertEquals(input, processed.getTextAsString());
    }

    public void testQuotedBareStarAndPunctuationDoNotBecomeAuthorPrefixes() throws Exception {
        for (String input :
                List.of("*", " smith*", ",smith*", "?smith*", "^smith*", "smith?*", "smith^*")) {
            var quoted = new QuotedFieldQueryNode("author", input, 5, 5 + input.length());
            var processed = preprocessAuthor(quoted);
            assertTrue(input, processed instanceof QuotedFieldQueryNode);
            assertEquals(input, processed.getTextAsString());
        }
    }

    public void testAuthorInitialWildcardRetainsSourceRangeWhenConvertedToAName() throws Exception {
        var input = new WildcardQueryNode("author", "smith j*", 5, 13);
        var result = preprocessAuthor(input);

        assertFalse(result instanceof WildcardQueryNode);
        assertEquals("smith j", result.getTextAsString());
        assertEquals(5, result.getBegin());
        assertEquals(13, result.getEnd());
    }

    public void testAuthorWildcardIsRetainedWhenItIsNotOnlyOnTheInitial() throws Exception {
        for (String input : List.of("smith ja*", "smi* j*")) {
            var processed =
                    preprocessAuthor(new WildcardQueryNode("author", input, 0, input.length()));
            assertTrue(input, processed instanceof WildcardQueryNode);
            assertEquals(input, processed.getTextAsString());
        }
    }

    private FieldQueryNode preprocessAuthor(FieldQueryNode input) throws QueryNodeException {
        return (FieldQueryNode) authorProcessor().process(input);
    }

    private static AqpAdsabsAuthorPreProcessor authorProcessor() {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.AUTHOR_FIELDS,
                Map.of("author", new int[0]));
        var processor = new AqpAdsabsAuthorPreProcessor();
        processor.setQueryConfigHandler(config);
        return processor;
    }

    public void testTwoLetterAuthorPrefixesRespectBoundedRewriteSettings() throws Exception {
        String query = "author:\"boundedprefix, yu\"";
        for (String policy : List.of("topterms", "topterms_blended", "topterms_boosted")) {
            assertTrue(
                    policy,
                    prefixTerms(parseAuthorQuery(query, policy, null))
                            .contains("boundedprefix, yu "));
        }
        assertFalse(
                prefixTerms(parseAuthorQuery(query, "constant", null))
                        .contains("boundedprefix, yu "));

        MultiTermQuery.RewriteMethod bounded =
                new MultiTermQuery.TopTermsScoringBooleanQueryRewrite(1024);
        assertTrue(
                prefixTerms(parseAuthorQuery(query, null, bounded)).contains("boundedprefix, yu "));
        assertTrue(
                prefixTerms(parseAuthorQuery(query, "", bounded)).contains("boundedprefix, yu "));
        assertFalse(
                prefixTerms(
                                parseAuthorQuery(
                                        query, null, MultiTermQuery.CONSTANT_SCORE_BOOLEAN_REWRITE))
                        .contains("boundedprefix, yu "));
    }

    public void testExtraPartsPreventTwoLetterNameExpansionInsideTheLastWord() throws Exception {
        try (var analyzer = new KeywordAnalyzer()) {
            Query query = expandAuthor("Vega, Yu", "vega, yu mae", analyzer);
            assertTrue(matchesNormalizedAuthor(query, "vega, yu mae", analyzer));
            assertTrue(matchesNormalizedAuthor(query, "vega, yu mae ellis", analyzer));
            assertFalse(matchesNormalizedAuthor(query, "vega, yu maelstrom", analyzer));
        }
    }

    public void testMiddleInitialExpansionStopsAtTheEndOfTheOriginalName() throws Exception {
        try (var analyzer = new KeywordAnalyzer()) {
            Query query = expandAuthor("Vega, A Morgan", "vega, a morgan x elena", analyzer);
            assertTrue(matchesNormalizedAuthor(query, "vega, a morgan x elena", analyzer));
            assertTrue(matchesNormalizedAuthor(query, "vega, andrea", analyzer));
            assertFalse(matchesNormalizedAuthor(query, "vega, bryan", analyzer));
        }
    }

    private static Query expandAuthor(String original, String variant, KeywordAnalyzer analyzer)
            throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.AUTHOR_FIELDS,
                Map.of("author", new int[0]));
        config.set(StandardQueryConfigHandler.ConfigurationKeys.ANALYZER, analyzer);
        var processor = new AqpAdsabsExpandAuthorSearchProcessor();
        processor.setQueryConfigHandler(config);

        var input = new FieldQueryNode("author", variant, 0, original.length());
        input.setTag(AqpAdsabsAnalyzerProcessor.ORIGINAL_VALUE, original);
        return new AqpAdsabsQueryTreeBuilder().build(processor.process(input));
    }

    private static boolean matchesNormalizedAuthor(
            Query query, String author, KeywordAnalyzer analyzer) {
        var index = new MemoryIndex();
        index.addField("author", author, analyzer);
        return index.search(query) > 0;
    }

    private Query parseAuthorQuery(
            String query, String fieldPrefixRewrite, MultiTermQuery.RewriteMethod defaultRewrite)
            throws Exception {
        SolrQueryRequest request =
                fieldPrefixRewrite == null
                        ? req("defType", "aqp", "q", query)
                        : req(
                                "defType",
                                "aqp",
                                "q",
                                query,
                                "aqp.qprefix.scoring.author",
                                fieldPrefixRewrite);
        try {
            AqpAdsabsQParser parser = (AqpAdsabsQParser) getParser(request);
            if (defaultRewrite != null) {
                parser.getParser().setMultiTermRewriteMethod(defaultRewrite);
            }
            return parser.parse();
        } finally {
            request.close();
        }
    }

    private List<String> prefixTerms(Query query) {
        List<String> terms = new ArrayList<>();
        for (Query leaf : multiTermQueries(query)) {
            if (leaf instanceof PrefixQuery) {
                terms.add(((PrefixQuery) leaf).getPrefix().text());
            }
        }
        return terms;
    }

    private boolean hasWildcardTerm(Query query, String term) {
        for (Query leaf : multiTermQueries(query)) {
            if (leaf instanceof WildcardQuery
                    && term.equals(((WildcardQuery) leaf).getTerm().text())) {
                return true;
            }
        }
        return false;
    }

    private List<Query> multiTermQueries(Query query) {
        List<Query> leaves = new ArrayList<>();
        query.visit(
                new QueryVisitor() {
                    @Override
                    public QueryVisitor getSubVisitor(BooleanClause.Occur occur, Query parent) {
                        return this;
                    }

                    @Override
                    public void consumeTermsMatching(
                            Query source, String field, Supplier<ByteRunAutomaton> automaton) {
                        if ("author".equals(field)) {
                            leaves.add(source);
                        }
                    }
                });
        return leaves;
    }

    public void testInitialAuthorSearchExpandsOnlyTheMatchingNamePrefix() throws Exception {
        assertU(delQ("*:*"));
        assertU(adoc(F.ID, "1", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith, James"));
        assertU(adoc(F.ID, "2", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith, Jane"));
        assertU(adoc(F.ID, "3", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Smith, Mark"));
        assertU(adoc(F.ID, "4", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Jones, James"));
        assertU(commit());

        assertQ(
                req("defType", "aqp", "fl", "id", "q", "author:\"Smith, J\""),
                "//*[@numFound='2']",
                "//doc/str[@name='id'][.='1']",
                "//doc/str[@name='id'][.='2']",
                "not(//doc/str[@name='id'][.='3'])",
                "not(//doc/str[@name='id'][.='4'])");
    }
}
