package org.apache.solr.search;

import monty.solr.util.SolrTestSetup;
import org.apache.lucene.queryparser.flexible.aqp.builders.AqpAdsabsSubQueryProvider;
import org.apache.lucene.queryparser.flexible.aqp.builders.SpanConverter;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpANTLRNode;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpFunctionQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.nodes.AqpNearQueryNode;
import org.apache.lucene.queryparser.flexible.aqp.parser.ADSSyntaxParser;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpSubqueryParserFull;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpQProcessor.OriginalInput;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpVirtualFieldsQueryNodeProcessor;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.ConstantScoreQuery;
import org.apache.lucene.search.DisjunctionMaxQuery;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.PhraseQuery;
import org.apache.lucene.search.PrefixQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.Sort;
import org.apache.lucene.search.SortField;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.solr.SolrTestCaseJ4;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.request.SolrQueryRequest;
import org.junit.BeforeClass;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

public class TestNestedPositionSubqueries extends SolrTestCaseJ4 {
    private static final String LITERAL_FIELD = "scope:notes";

    @BeforeClass
    public static void initFixture() throws Exception {
        Path config = createTempDir("position-parsers").resolve("solrconfig.xml");
        Path deployed =
                Path.of(
                        SolrTestSetup.getRepoUrl(
                                        Path.of(
                                                "deploy/adsabs/server/solr/collection1/conf/solrconfig.xml"))
                                .toURI());
        Files.writeString(
                config,
                Files.readString(deployed)
                        .replace(
                                "name=\"adismax\" class=\"solr.AqpExtendedDismaxQParserPlugin\"",
                                "name=\"adismax\" class=\""
                                        + ReparseShapeDismaxPlugin.class.getName()
                                        + "\"")
                        .replace(
                                "</config>",
                                "<queryParser name=\"native_lucene\" class=\"solr.LuceneQParserPlugin\"/>\n</config>"));
        Path schema = config.resolveSibling("schema.xml");
        Files.writeString(
                schema,
                Files.readString(deployed.resolveSibling("schema.xml"))
                        .replace(
                                "</fields>",
                                """
                        <field name="%s" type="ads_text" indexed="true" stored="true" multiValued="true"/>
                        </fields>
                        """
                                        .formatted(LITERAL_FIELD)));
        SolrTestSetup.initCore(config.toString(), schema.toString());
        assertU(
                adoc(
                        "id",
                        "35209",
                        "bibcode",
                        "b35209",
                        "title",
                        "nestedaliasfunctiontoken nestedbracefunctiontoken"));
        assertU(adoc("id", "35210", "bibcode", "b35210", "abstract", "nestedaliasfunctiontoken"));
        assertU(
                adoc(
                        "id",
                        "35211",
                        "bibcode",
                        "b35211",
                        "title",
                        "preface",
                        "title",
                        "slotconjunctionalpha slotconjunctionbeta"));
        assertU(
                adoc(
                        "id",
                        "35212",
                        "bibcode",
                        "b35212",
                        "title",
                        "slotconjunctionalpha",
                        "title",
                        "slotconjunctionbeta"));
        assertU(
                adoc(
                        "id",
                        "35213",
                        "bibcode",
                        "b35213",
                        "title",
                        "slotconjunctionalpha slotconjunctionbeta",
                        "title",
                        "epilogue"));
        assertU(
                adoc(
                        "id",
                        "35214",
                        "bibcode",
                        "b35214",
                        "title",
                        "windowtitlefirst",
                        "title",
                        "windowalpha",
                        "keyword",
                        "windowkeywordfirst",
                        "keyword",
                        "windowbeta"));
        assertU(
                adoc(
                        "id",
                        "35215",
                        "bibcode",
                        "b35215",
                        "title",
                        "windowalpha",
                        "title",
                        "windowtitlelater",
                        "keyword",
                        "windowkeywordfirst",
                        "keyword",
                        "windowbeta"));
        assertU(adoc("id", "35216", "bibcode", "b35216", "title", "thresholdalpha thresholdbeta"));
        assertU(adoc("id", "35217", "bibcode", "b35217", "title", "thresholdalpha"));
        assertU(adoc("id", "35218", "bibcode", "b35218", "title", "thresholdbeta"));
        assertU(
                adoc(
                        "id",
                        "35219",
                        "bibcode",
                        "b35219",
                        "title",
                        "thresholdalpha",
                        "title",
                        "thresholdbeta"));
        assertU(adoc("id", "35220", "bibcode", "b35220", "title", "reanalysisneedle"));
        assertU(adoc("id", "35221", "bibcode", "b35221", "title", "reanalysisshapeprobe"));
        assertU(adoc("id", "35222", "bibcode", "b35222", "title", "dust-dust plasma"));
        assertU(adoc("id", "35223", "bibcode", "b35223", "title", "dust dust plasma"));
        assertU(adoc("id", "35224", "bibcode", "b35224", "series", "seriesneedle"));
        assertU(adoc("id", "35225", "bibcode", "b35225", "title", "positionaliasprobe"));
        assertU(adoc("id", "35226", "bibcode", "b35226", "abstract", "positionaliasprobe"));
        assertU(adoc("id", "35227", "bibcode", "b35227", "keyword", "positionaliasprobe"));
        assertU(adoc("id", "35228", "bibcode", "b35228", "all", "openrangeleft openrangeright"));
        assertU(
                adoc(
                        "id",
                        "35229",
                        "bibcode",
                        "b35229",
                        "all",
                        "otherwindow",
                        "all",
                        "openrangeleft openrangeright"));
        assertU(adoc("id", "35230", "bibcode", "b35230", "all", "openrangeleft"));
        assertU(
                adoc(
                        "id",
                        "35231",
                        "bibcode",
                        "b35231",
                        LITERAL_FIELD,
                        "otherwindow",
                        LITERAL_FIELD,
                        "literalprobe literaltrail"));
        assertU(
                adoc(
                        "id",
                        "35232",
                        "bibcode",
                        "b35232",
                        LITERAL_FIELD,
                        "literalprobe literaltrail",
                        LITERAL_FIELD,
                        "otherwindow"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testNestedPositionQueryInheritsTheConfiguredFieldAlias() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(full:„nestedaliasfunctiontoken“,1)",
                        "fl",
                        "id,score"),
                "//*[@numFound='2']",
                "//doc[str[@name='id']='35209']/float[@name='score'][number(.) > 0]",
                "//doc[str[@name='id']='35210']/float[@name='score'][number(.) > 0]");

        assertQ(
                req("defType", "aqp", "q", "pos(title:„nestedaliasfunctiontoken“,1)", "fl", "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35209']",
                "not(//doc[str[@name='id']='35210'])");
    }

    public void testWrappedVirtualDisjunctionKeepsPositionExpansion() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(constant(constant(full:(thresholdalpha OR thresholdbeta))),1)",
                        "fl",
                        "id"),
                "//*[@numFound='4']",
                "//doc[str[@name='id']='35216']",
                "//doc[str[@name='id']='35217']",
                "//doc[str[@name='id']='35218']",
                "//doc[str[@name='id']='35219']");

        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(constant((full:(thresholdalpha OR thresholdbeta))^2),1)",
                        "fl",
                        "id"),
                "//*[@numFound='4']",
                "//doc[str[@name='id']='35216']",
                "//doc[str[@name='id']='35217']",
                "//doc[str[@name='id']='35218']",
                "//doc[str[@name='id']='35219']");

        assertQEx(
                "An explicit multi-field disjunction is rejected",
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=edismax qf='title abstract' v='thresholdalpha'},1)"),
                400);
    }

    public void testNestedDismaxConjunctionRequiresBothTermsInTheSelectedPosition() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=edismax qf=title q.op=AND v='thresholdalpha thresholdbeta'},1)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35216']",
                "not(//doc[str[@name='id']='35217'])",
                "not(//doc[str[@name='id']='35218'])",
                "not(//doc[str[@name='id']='35219'])");
    }

    public void testConstantScoreExplicitDisjunctionKeepsItsFieldDiagnostic() throws Exception {
        String input = "pos(constant((title:thresholdalpha OR abstract:thresholdalpha)),1)";
        try (var request = req("defType", "aqp")) {
            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () -> QParser.getParser(input, "aqp", request).getQuery());
            assertTrue(error.getMessage(), error.getMessage().contains("span multiple fields"));
        }
    }

    public void testPositionDoesNotTreatAnotherNestedFunctionAsAnAliasWrapper() throws Exception {
        try (var request =
                req("defType", "aqp", "qf", "title abstract", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();

            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    capturedPositionFunction(
                                            request,
                                            null,
                                            "edismax_always_aqp(full:positionaliasprobe)"));
            assertTrue(error.getMessage(), error.getMessage().contains("span multiple fields"));
        }
    }

    public void testUnrecognizedNestedFunctionDoesNotResolveAnEmptyAlias() throws Exception {
        try (var request = req("defType", "aqp", "qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            request.getContext()
                    .put(
                            AqpAdsabsQParser.VIRTUAL_FIELDS_CONTEXT_KEY,
                            Map.of("", Map.of("title", 1f, "abstract", 1f)));

            var parser =
                    new AqpFunctionQParser("", null, request.getParams(), request) {
                        @Override
                        public Query parseNestedQuery() throws SyntaxError {
                            // Delegate the wrapper's body without re-entering AQP, which would
                            // reset the alias map.
                            String function = consume().value;
                            String body =
                                    function.substring("adismax(".length(), function.length() - 1);
                            return QParser.getParser(body, "adismax", request).getQuery();
                        }
                    };
            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () -> capturedPositionFunction(parser, "adismax(positionaliasprobe)"));
            assertTrue(error.getMessage(), error.getMessage().contains("span multiple fields"));
        }
    }

    public void testSourceFreePositionWithNoFieldNameDoesNotUseAnEmptyAlias() throws Exception {
        try (var request = req()) {
            request.getContext()
                    .put(
                            AqpAdsabsQParser.VIRTUAL_FIELDS_CONTEXT_KEY,
                            Map.of("", Map.of("title", 1f, "abstract", 1f)));
            Query delegated =
                    new DisjunctionMaxQuery(
                            List.of(
                                    new TermQuery(new Term("title", "positionaliasprobe")),
                                    new TermQuery(new Term("abstract", "positionaliasprobe"))),
                            0f);
            var parser = delegatingPositionParser(request, delegated);

            // The plugin supplied the nested query, but the source has no alias before the colon.
            String source = ":positionaliasprobe";
            parser.setQueryNode(
                    new AqpFunctionQueryNode(
                            "pos",
                            null,
                            List.of(
                                    new OriginalInput(source, 0, source.length()),
                                    new OriginalInput("1", -1, -1))));
            var error =
                    expectThrows(
                            SyntaxError.class,
                            () -> AqpAdsabsSubQueryProvider.parsers.get("pos").parse(parser));
            assertTrue(error.getMessage(), error.getMessage().contains("span multiple fields"));
        }
    }

    public void testPositionKeepsAnExplicitDismaxAliasSeparateFromDefaultQueryFields()
            throws Exception {
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            Query query =
                    positionFunction(
                            request, params("defType", "adismax"), "full:positionaliasprobe", "1");

            assertEquals(Set.of("35225", "35226"), scores(request, query).keySet());
        }
    }

    public void testSingleFieldDismaxInsideVirtualAliasKeepsItsExplicitField() throws Exception {
        try (var request = req("defType", "aqp", "qf", "title", "f.full.qf", "series")) {
            // Initialize ADS virtual-field configuration before invoking the position function
            // with a separate nested parser, as an extension does.
            QParser.getParser("*:*", "aqp", request).getQuery();
            Query query =
                    positionFunction(
                            request, params("defType", "adismax"), "full:seriesneedle", "1");
            assertEquals(Set.of("35224"), scores(request, query).keySet());
        }
    }

    public void testCapturedFieldAliasCanExpandAnExplicitDismaxDisjunction() throws Exception {
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            Query query =
                    capturedPositionFunction(
                            request, params("defType", "adismax"), "full:positionaliasprobe");
            assertEquals(Set.of("35225", "35226"), scores(request, query).keySet());
        }
    }

    public void testAnExtensionCanRetainASeparatorBeforeTheFirstPositionalArgument()
            throws Exception {
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            var parser =
                    new AqpFunctionQParser(
                            "", params("defType", "adismax"), request.getParams(), request);
            Query query =
                    capturedPositionFunction(
                            parser,
                            "full:positionaliasprobe",
                            arguments -> {
                                QueryNode delimiter =
                                        AqpQProcessor.getTerminalNode(arguments.get(1)).getParent();
                                return List.of(
                                        delimiter, arguments.getFirst(), arguments.getLast());
                            });
            assertEquals(Set.of("35225", "35226"), scores(request, query).keySet());
        }
    }

    public void testAnExtensionCanPassAnAlreadyAnalyzedPhysicalPositionOperand() throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            var parser =
                    delegatingPositionParser(
                            request, new TermQuery(new Term("title", "windowalpha")));
            Query query =
                    capturedPositionFunction(
                            parser,
                            "title:windowalpha",
                            arguments -> {
                                var rewritten = new ArrayList<>(arguments);
                                rewritten.set(
                                        0, new FieldQueryNode("title", "windowalpha", 10, 21));
                                return rewritten;
                            });
            assertEquals(Set.of("35215"), scores(request, query).keySet());
        }
    }

    public void testNativeFunctionParserParsesNestedQueryBeforeItsPosition() throws Exception {
        try (var request = req("defType", "aqp")) {
            var parser =
                    new FunctionQParser(
                            "{!native_lucene v='title:windowalpha'},2)",
                            null,
                            request.getParams(),
                            request);
            Query query = AqpAdsabsSubQueryProvider.parsers.get("pos").parse(parser);

            assertEquals(Set.of("35214"), scores(request, query).keySet());
        }
    }

    public void testSourceFreeProgrammaticPositionUsesAnUnfieldedNestedQuery() throws Exception {
        try (var request = req("defType", "aqp", "qf", "title")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            Query query = positionUserQuery(request, "windowalpha");

            assertEquals(Set.of("35215"), scores(request, query).keySet());
        }
    }

    public void testAnUnnamedFieldWrapperDoesNotHideANestedAliasFromPosition() throws Exception {
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            var parser =
                    new AqpFunctionQParser(
                            "", params("defType", "adismax"), request.getParams(), request);
            Query positioned =
                    capturedPositionFunction(
                            parser,
                            "full:positionaliasprobe",
                            arguments -> {
                                QueryNode modifier = arguments.getFirst().getChildren().getFirst();
                                var qualified = (AqpANTLRNode) modifier.getChildren().getFirst();
                                var wrapper = new AqpANTLRNode(qualified.getTree());
                                wrapper.set(List.of(qualified));
                                modifier.set(List.of(wrapper));
                                return arguments;
                            });
            assertEquals(Set.of("35225", "35226"), scores(request, positioned).keySet());
        }
    }

    public void testAnAliasInAnotherOrBranchDoesNotAuthorizeADelegatedPositionExpansion()
            throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            Query delegated =
                    new DisjunctionMaxQuery(
                            List.of(
                                    new TermQuery(new Term("title", "positionaliasprobe")),
                                    new TermQuery(new Term("abstract", "positionaliasprobe"))),
                            0f);
            var parser = delegatingPositionParser(request, delegated);

            var error =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    capturedPositionFunction(
                                            parser,
                                            "(series:seriesneedle OR full:positionaliasprobe)"));
            assertTrue(error.getMessage(), error.getMessage().contains("span multiple fields"));
        }
    }

    public void testVirtualAliasDismaxKeepsBothFieldsWhenTheyBelongToTheAlias() throws Exception {
        try (var request = req("defType", "aqp", "qf", "title", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            Query query =
                    positionFunction(
                            request,
                            params("defType", "adismax"),
                            "full:nestedaliasfunctiontoken",
                            "1");
            assertEquals(Set.of("35209", "35210"), scores(request, query).keySet());
        }
    }

    public void testVirtualAliasDismaxRejectsAFieldOutsideItsExpansion() throws Exception {
        try (var request = req("defType", "aqp", "qf", "title", "f.full.qf", "title series")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            var error =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    positionFunction(
                                            request,
                                            params("defType", "adismax"),
                                            "full:seriesneedle",
                                            "1"));
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("cannot handle explicit multi-field queries"));
        }
    }

    public void testNestedDismaxCannotExpandPositionOntoAnUnconfiguredAliasField()
            throws Exception {
        String argument = "full:positionaliasprobe";
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            assertEquals(
                    Set.of("35225", "35226"),
                    scores(request, positionUserQuery(request, argument)).keySet());

            // A delegated parser may expand the name in more fields than ADS configures for
            // positioning.
            request.setParams(
                    params("defType", "aqp", "qf", "keyword", "f.full.qf", "title series"));
            var error = expectThrows(SyntaxError.class, () -> positionUserQuery(request, argument));
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("only configured virtual-field compositions"));
        }
    }

    public void testVirtualAliasCannotHideASecondMappedOriginFromPositionExpansion()
            throws Exception {
        String argument =
                "constant(full:(nestedaliasfunctiontoken AND abstract:nestedaliasfunctiontoken))";
        String input = "pos(" + argument + ",1)";

        try (var request = req("defType", "aqp", "qf", "title", "f.full.qf", "title abstract")) {
            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () -> QParser.getParser(input, "aqp", request).getQuery());
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("boolean queries that span multiple fields"));
        }

        try (var request = req("defType", "aqp", "qf", "title", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    capturedPositionFunction(
                                            request, params("defType", "adismax"), argument));
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("boolean queries that span multiple fields"));
        }
    }

    public void testNestedFunctionCannotHideAnExplicitPhysicalOrigin() throws Exception {
        String input =
                "pos(full:(nestedaliasfunctiontoken AND "
                        + "constant(abstract:nestedaliasfunctiontoken)),1)";
        try (var request = req("defType", "aqp", "qf", "title", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () -> QParser.getParser(input, "aqp", request).getQuery());
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("boolean queries that span multiple fields"));
        }
    }

    public void testPositionExpandsAliasesThroughLeadingAndTrailingModifiers() {
        assertQ(
                req("defType", "aqp", "q", "pos(+full:„nestedaliasfunctiontoken“,1)", "fl", "id"),
                "//*[@numFound='2']",
                "//doc[str[@name='id']='35209']",
                "//doc[str[@name='id']='35210']");

        assertQ(
                req("defType", "aqp", "q", "pos(full:„nestedaliasfunctiontoken“^2,1)", "fl", "id"),
                "//*[@numFound='2']",
                "//doc[str[@name='id']='35209']",
                "//doc[str[@name='id']='35210']");
    }

    public void testExplicitPositionSourceUsesTheShippedAstShapes() throws Exception {
        QueryNode source =
                new ADSSyntaxParser()
                        .parse(
                                "pos(constant(full:(nestedaliasfunctiontoken AND "
                                        + "constant(abstract:nestedaliasfunctiontoken))),1)",
                                "");
        while (source instanceof AqpANTLRNode ast
                && !"QFUNC".equals(ast.getTokenName())
                && !source.isLeaf()) {
            source = source.getChildren().getFirst();
        }

        assertTrue(source instanceof AqpANTLRNode);
        AqpANTLRNode position = (AqpANTLRNode) source;
        assertEquals("QFUNC", position.getTokenName());
        List<QueryNode> functionChildren = position.getChildren();
        assertNotNull(functionChildren);
        assertEquals(3, functionChildren.size());
        assertTrue(functionChildren.get(0) instanceof AqpANTLRNode);
        assertTrue(functionChildren.get(1) instanceof AqpANTLRNode);
        assertEquals("RPAREN", ((AqpANTLRNode) functionChildren.get(2)).getTokenName());

        List<QueryNode> arguments = functionChildren.get(1).getChildren();
        assertNotNull(arguments);
        assertFalse(arguments.isEmpty());
        assertTrue(arguments.getFirst() instanceof AqpANTLRNode);
        assertFalse("QDELIMITER".equals(((AqpANTLRNode) arguments.getFirst()).getTokenName()));

        // QFUNC captures this raw parser tree as source; only the earlier legacy-position pass can
        // substitute a function node, and its synthesized node is handled before the ANTLR cast.
        assertShippedPositionAstNodeShapes(position);
    }

    private static void assertShippedPositionAstNodeShapes(QueryNode node) {
        assertTrue(node instanceof AqpANTLRNode);
        AqpANTLRNode ast = (AqpANTLRNode) node;
        List<QueryNode> children = ast.getChildren();
        if ("FIELD".equals(ast.getTokenName())) {
            assertNotNull(children);
            assertFalse(children.isEmpty());
            assertTrue(children.get(0) instanceof AqpANTLRNode);
            if (children.size() >= 2) {
                assertNotNull(((AqpANTLRNode) children.get(0)).getTokenInput());
            }
        }
        if (children != null) {
            for (QueryNode child : children) {
                assertShippedPositionAstNodeShapes(child);
            }
        }
    }

    public void testPositionRejectsAnOutOfAliasFieldEvenUnderAFunctionScoreWrapper()
            throws Exception {
        try (var request =
                req("defType", "aqp", "qf", "title", "f.full.qf", "title series", "boost", "2")) {
            QParser.getParser("*:*", "aqp", request).getQuery();

            var failure =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    positionFunction(
                                            request,
                                            params("defType", "adismax"),
                                            "full:seriesneedle",
                                            "1"));
            assertTrue(
                    failure.getMessage(),
                    failure.getMessage().contains("cannot handle explicit multi-field"));
        }
    }

    public void testPositionHandlesPhrasesAndPrefixQueriesAcrossVirtualFields() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(full:„thresholdalpha thresholdbeta“,1)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35216']",
                "not(//doc[str[@name='id']='35219'])");

        assertQ(
                req("defType", "aqp", "q", "pos(full:thresholdalpha*,1)", "fl", "id"),
                "//*[@numFound='3']",
                "//doc[str[@name='id']='35216']",
                "//doc[str[@name='id']='35217']",
                "//doc[str[@name='id']='35219']");
    }

    public void testNestedWrappersPreserveVirtualOriginsAndRejectExplicitMixes() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(constant(constant(full:„nestedaliasfunctiontoken“)),1)",
                        "fl",
                        "id,score"),
                "//*[@numFound='2']",
                "//doc[str[@name='id']='35209']/float[@name='score'][number(.) > 0]",
                "//doc[str[@name='id']='35210']/float[@name='score'] = "
                        + "//doc[str[@name='id']='35209']/float[@name='score']");

        assertQEx(
                "A nested wrapper cannot mix a virtual alias with an explicit mapped field",
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(constant(constant(full:(nestedaliasfunctiontoken AND title:nestedbracefunctiontoken))),1)"),
                400);

        assertQEx(
                "A wrapped virtual disjunction cannot mix an explicit mapped field",
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(constant(constant(full:(nestedaliasfunctiontoken OR title:nestedbracefunctiontoken))),1)"),
                400);
    }

    public void testSyntheticPositionDispatchExpandsVirtualAliasAndRejectsExplicitDisjunction()
            throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("full:thresholdalpha", "aqp", request).getQuery();

            Query aliasDisjunction =
                    positionFunction(request, "full:(thresholdalpha OR thresholdbeta)", "1");
            var hits =
                    request.getSearcher()
                            .search(
                                    aliasDisjunction,
                                    10,
                                    new Sort(new SortField("id", SortField.Type.STRING)));
            List<String> orderedIds = new java.util.ArrayList<>();
            for (var hit : hits.scoreDocs) {
                orderedIds.add(request.getSearcher().storedFields().document(hit.doc).get("id"));
            }
            assertEquals(List.of("35216", "35217", "35218", "35219"), orderedIds);

            SyntaxError error =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    positionFunction(
                                            request,
                                            "{!type=edismax qf='title abstract' v='thresholdalpha'}",
                                            "1"));
            assertTrue(error.getMessage(), error.getMessage().contains("span multiple fields"));
        }
    }

    public void testSyntheticPositionDispatchFindsAnAliasBehindGroupedExtensionInput()
            throws Exception {
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();

            Query groupedAlias =
                    positionFunction(
                            request,
                            params("defType", "adismax"),
                            "(full:positionaliasprobe)",
                            "1");
            assertEquals(Set.of("35225", "35226"), scores(request, groupedAlias).keySet());
        }
    }

    public void testPositionResolvesAliasWhenAnExtensionSuppliesAProcessedFunctionChild()
            throws Exception {
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();

            for (String wrapper : List.of("constant", "boost")) {
                Query query =
                        positionWithProcessedWrapper(request, wrapper, "full:positionaliasprobe");
                assertEquals(
                        wrapper,
                        Set.of("35225", "35226", "35227"),
                        scores(request, query).keySet());
            }
        }
    }

    public void testMixedSourceTreeFindsTheAliasAfterAnAlreadyAnalyzedPrefix() throws Exception {
        assertAliasAfterProcessedPrefix(
                new FieldQueryNode("abstract", "positionaliasprobe", 0, 20));
    }

    public void testPositionFindsTheAliasAfterAnOpaqueFunctionPrefix() throws Exception {
        String operand = "positionaliasprobe";
        var prefix =
                new AqpFunctionQueryNode(
                        "extension",
                        null,
                        List.of(new OriginalInput(operand, 0, operand.length())));
        assertAliasAfterProcessedPrefix(prefix);
    }

    public void testPositionFindsTheAliasAfterAFunctionWhoseNameWasAlreadyProcessed()
            throws Exception {
        String operand = "positionaliasprobe";
        var parsed = (AqpANTLRNode) new ADSSyntaxParser().parse("constant(" + operand + ")", "");
        var rawFunction = parsed.findChild("QFUNC");
        var children = rawFunction.getChildren();
        children.set(
                0,
                new AqpFunctionQueryNode(
                        "constant",
                        null,
                        List.of(new OriginalInput(operand, 0, operand.length()))));
        rawFunction.set(children);
        assertAliasAfterProcessedPrefix(rawFunction);
    }

    private static void assertAliasAfterProcessedPrefix(QueryNode prefix) throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            Query delegated =
                    new DisjunctionMaxQuery(
                            List.of(
                                    new TermQuery(new Term("title", "positionaliasprobe")),
                                    new TermQuery(new Term("abstract", "positionaliasprobe"))),
                            0f);
            var parser = delegatingPositionParser(request, delegated);
            Query query =
                    capturedPositionFunction(
                            parser,
                            "full:positionaliasprobe",
                            arguments -> {
                                var source = (AqpANTLRNode) arguments.getFirst();
                                var modifier = source.findChild("MODIFIER");
                                var children = modifier.getChildren();
                                children.addFirst(prefix);
                                modifier.set(children);
                                return arguments;
                            });
            assertEquals(Set.of("35225", "35226"), scores(request, query).keySet());
        }
    }

    public void testPositionAcceptsTypedQueryWithoutTextualArguments() throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            var term = new TermQuery(new Term("title", "windowalpha"));
            var parser =
                    new AqpFunctionQParser("", null, request.getParams(), request) {
                        @Override
                        public Query parseNestedQuery() {
                            return term;
                        }

                        @Override
                        public int parseInt() {
                            return 2;
                        }
                    };
            parser.setQueryNode(new AqpFunctionQueryNode("pos", null, null, new ArrayList<>()));

            Query query = AqpAdsabsSubQueryProvider.parsers.get("pos").parse(parser);
            assertEquals(Set.of("35214"), scores(request, query).keySet());
        }
    }

    public void testPositionCanReadATypedOperandFollowedByATextualPosition() throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            String source = "title:windowalpha";
            var operand = new OriginalInput(source, 0, source.length());
            var parser =
                    delegatingPositionParser(
                            request, QParser.getParser(source, "aqp", request).getQuery());
            parser.setQueryNode(
                    new AqpFunctionQueryNode(
                            "pos", null, List.of(operand, new OriginalInput("2", -1, -1))));
            // The extension already compiled this operand and no longer retains its text.
            operand.value = null;

            Query query = AqpAdsabsSubQueryProvider.parsers.get("pos").parse(parser);
            assertEquals(Set.of("35214"), scores(request, query).keySet());
        }
    }

    public void testPositionUsesATypedOperandAfterItsCapturedSourceChildrenAreConsumed()
            throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            var parser =
                    delegatingPositionParser(
                            request, new TermQuery(new Term("title", "windowalpha")));
            Query query =
                    capturedPositionFunction(
                            parser,
                            "title:windowalpha",
                            arguments -> {
                                var clause = (AqpANTLRNode) arguments.getFirst();
                                var field = clause.findChild("FIELD");
                                var consumed = new AqpANTLRNode(field.getTree());
                                consumed.set(List.of());
                                arguments.set(0, consumed);
                                return arguments;
                            });
            assertEquals(Set.of("35215"), scores(request, query).keySet());
        }
    }

    public void testPositionFindsTheAliasUnderAnUnnamedFieldWrapperWithAnAnalyzedCompanion()
            throws Exception {
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            String input = "full:positionaliasprobe";
            var parser =
                    new AqpFunctionQParser(
                            "", params("defType", "adismax"), request.getParams(), request);
            Query query =
                    capturedPositionFunction(
                            parser,
                            input,
                            arguments -> {
                                var clause = (AqpANTLRNode) arguments.getFirst();
                                var tmodifier = clause.findChild("TMODIFIER");
                                var qualified = tmodifier.getChild("FIELD");
                                var wrapper = new AqpANTLRNode(qualified.getTree());
                                wrapper.set(
                                        List.of(
                                                qualified,
                                                new FieldQueryNode(
                                                        "title",
                                                        "positionaliasprobe",
                                                        5,
                                                        input.length())));
                                tmodifier.set(List.of(wrapper));
                                return arguments;
                            });
            assertEquals(Set.of("35225", "35226"), scores(request, query).keySet());
        }
    }

    public void testPhysicalPositionCanUseAnAlreadyAnalyzedFieldNameNode() throws Exception {
        assertPositionWithoutLexicalFieldName(
                field -> {
                    var children = field.getChildren();
                    children.set(0, new FieldQueryNode("title", "windowalpha", 6, 17));
                    field.set(children);
                });
    }

    public void testPhysicalPositionCanUseAFieldNameWhoseInputWasConsumed() throws Exception {
        assertPositionWithoutLexicalFieldName(
                field -> ((AqpANTLRNode) field.getChildren().getFirst()).setTokenInput(null));
    }

    private static void assertPositionWithoutLexicalFieldName(
            java.util.function.Consumer<AqpANTLRNode> consume) throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            var parser =
                    delegatingPositionParser(
                            request, new TermQuery(new Term("title", "windowalpha")));
            Query query =
                    capturedPositionFunction(
                            parser,
                            "title:windowalpha",
                            arguments -> {
                                var clause = (AqpANTLRNode) arguments.getFirst();
                                consume.accept(clause.findChild("FIELD"));
                                return arguments;
                            });
            assertEquals(Set.of("35215"), scores(request, query).keySet());
        }
    }

    public void testSourceFreeTypedWrapperCannotAuthorizeExpansionOfMultipleFields()
            throws Exception {
        try (var request = req("defType", "aqp")) {
            QParser.getParser("*:*", "aqp", request).getQuery();
            Query delegated =
                    new ConstantScoreQuery(
                            new DisjunctionMaxQuery(
                                    List.of(
                                            new TermQuery(new Term("title", "positionaliasprobe")),
                                            new TermQuery(
                                                    new Term("abstract", "positionaliasprobe"))),
                                    0f));
            var parser = delegatingPositionParser(request, delegated);
            String operand = "full:positionaliasprobe";
            var wrapper =
                    new AqpFunctionQueryNode(
                            "constant",
                            null,
                            List.of(new OriginalInput(operand, 0, operand.length())));
            var error =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    capturedPositionFunction(
                                            parser,
                                            "constant(" + operand + ")",
                                            arguments -> {
                                                arguments.set(0, wrapper);
                                                return arguments;
                                            }));
            assertTrue(error.getMessage(), error.getMessage().contains("span multiple fields"));
        }
    }

    public void testProcessedWrapperSourceDoesNotHideAnExplicitPhysicalField() throws Exception {
        try (var request = req("defType", "aqp", "qf", "keyword", "f.full.qf", "title abstract")) {
            QParser.getParser("*:*", "aqp", request).getQuery();

            for (String wrapper : List.of("constant", "boost")) {
                SyntaxError error =
                        expectThrows(
                                SyntaxError.class,
                                () ->
                                        positionWithProcessedWrapper(
                                                request,
                                                wrapper,
                                                "full:(nestedaliasfunctiontoken AND abstract:nestedaliasfunctiontoken)"));
                assertTrue(error.getMessage(), error.getMessage().contains("span multiple fields"));
            }
        }
    }

    public void testNegativePositionUsesTheExtensionTermFieldRatherThanItsDisplayString()
            throws Exception {
        try (var request = req("defType", "aqp")) {
            var term =
                    new TermQuery(new Term("title", "windowalpha")) {
                        @Override
                        public String toString(String field) {
                            return "extension:windowalpha";
                        }
                    };
            assertEquals(
                    Set.of("35214"),
                    scores(request, positionOnDelegateQuery(request, term)).keySet());
        }
    }

    public void testNegativePositionUsesTheExtensionPhraseFieldRatherThanItsDisplayString()
            throws Exception {
        try (var request = req("defType", "aqp")) {
            var phrase =
                    new PhraseQuery("title", "thresholdalpha", "thresholdbeta") {
                        @Override
                        public String toString(String field) {
                            return "extension:threshold phrase";
                        }
                    };
            assertEquals(
                    Set.of("35216"),
                    scores(request, positionOnDelegateQuery(request, phrase)).keySet());
        }
    }

    public void testNegativePositionUsesTheWholeMultiPhraseFieldInsteadOfItsDisplayPrefix()
            throws Exception {
        try (var request = req("defType", "aqp")) {
            var phrase =
                    new MultiPhraseQuery.Builder()
                            .add(
                                    new Term[] {
                                        new Term(LITERAL_FIELD, "literalprobe"),
                                        new Term(LITERAL_FIELD, "otherprobe")
                                    })
                            .add(new Term(LITERAL_FIELD, "literaltrail"))
                            .build();
            assertEquals(
                    Set.of("35231"),
                    scores(request, positionOnDelegateQuery(request, phrase)).keySet());
        }
    }

    public void testNegativePositionUsesTheExtensionPrefixFieldRatherThanItsDisplayString()
            throws Exception {
        try (var request = req("defType", "aqp")) {
            var prefix =
                    new PrefixQuery(new Term("title", "windowal")) {
                        @Override
                        public String toString(String field) {
                            return "extension:windowal*";
                        }
                    };
            assertEquals(
                    Set.of("35214"),
                    scores(request, positionOnDelegateQuery(request, prefix)).keySet());
        }
    }

    public void testSingletonConjunctionSharesTheDirectPositionQueryCacheKey() throws Exception {
        try (var request = req("defType", "aqp")) {
            Query term = new TermQuery(new Term("title", "windowalpha"));
            Query wrapped = new BooleanQuery.Builder().add(term, BooleanClause.Occur.MUST).build();

            Query direct = positionOnDelegateQuery(request, term);
            Query singleton = positionOnDelegateQuery(request, wrapped);

            assertEquals(Set.of("35214"), scores(request, singleton).keySet());
            assertEquals(
                    "the extension's singleton conjunction has the same positional filter",
                    direct,
                    singleton);
            assertEquals(direct.hashCode(), singleton.hashCode());
        }
    }

    public void testEmptyDisjunctionFromADetachedPositionDelegateMatchesNothing() throws Exception {
        try (var request = req()) {
            var parser =
                    new AqpFunctionQParser("", null, request.getParams(), null) {
                        @Override
                        public Query parseNestedQuery() {
                            consume();
                            return new DisjunctionMaxQuery(List.of(), 0f);
                        }
                    };

            Query query = capturedPositionFunction(parser, "title:windowalpha");

            assertEquals(0, request.getSearcher().count(query));
        }
    }

    public void testUnsignedZeroStartSelectsOnlyTheFirstPosition() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(title:windowalpha,0,1)",
                        "fl",
                        "id",
                        "sort",
                        "id asc"),
                "//*[@numFound='1']",
                "//result/doc[1]/str[@name='id'][.='35215']",
                "not(//doc[str[@name='id']='35214'])");
    }

    public void testZeroStartNeedsOnlyIndexedPositionsForOneClause() {
        assertQ(
                req("defType", "aqp", "q", "pos(all:openrangeleft,0,1)", "fl", "id"),
                "//*[@numFound='2']",
                "//doc[str[@name='id']='35228']",
                "//doc[str[@name='id']='35230']");
    }

    public void testZeroStartNeedsOnlyIndexedPositionsForAConjunction() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=edismax qf=all q.op=AND v='openrangeleft openrangeright'},0,1)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35228']");
    }

    public void testZeroStartOnAnExplicitLuceneConjunctionDoesNotRequireStoredValues() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=native_lucene v='+all:openrangeleft +all:openrangeright'},0,1)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35228']");
    }

    public void testNestedVirtualAliasModifierKeepsNegativePositionSemantics() {
        assertQ(
                req("defType", "aqp", "q", "pos(constant(+full:„windowalpha“),-1)", "fl", "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35214']",
                "not(//doc[str[@name='id']='35215'])");
    }

    public void testNestedConstantsKeepTheConcreteFieldsPositionGap() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(constant(constant(title:windowalpha)),2)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35214']");
    }

    public void testBoostedVirtualTermStillScoresEveryConfiguredField() throws Exception {
        var ordinary = positionScores("pos(full:„nestedaliasfunctiontoken“,1)");
        var boosted = positionScores("pos((full:„nestedaliasfunctiontoken“)^3,1)");

        assertEquals(Set.of("35209", "35210"), ordinary.keySet());
        assertEquals(ordinary.keySet(), boosted.keySet());
        for (var entry : ordinary.entrySet()) {
            assertTrue(entry.getValue() > 0);
            assertEquals(
                    entry.getKey(), entry.getValue() * 3f, boosted.get(entry.getKey()), 0.00001f);
        }
    }

    public void testFullAqpReparseOnlyBoostsTheMatchingConfiguredField() throws Exception {
        String input = "edismax_always_aqp(nestedaliasfunctiontoken)";
        try (var unitRequest = req("defType", "aqp", "q", input, "qf", "title abstract");
                var weightedRequest = req("defType", "aqp", "q", input, "qf", "title^3 abstract")) {
            var unit = scores(unitRequest, input);
            var weighted = scores(weightedRequest, input);

            assertEquals(Set.of("35209", "35210"), unit.keySet());
            assertEquals(unit.keySet(), weighted.keySet());
            assertTrue(unit.get("35209") > 0);
            assertEquals(3f * unit.get("35209"), weighted.get("35209"), 0.00001f);
            assertEquals(unit.get("35210"), weighted.get("35210"), 0.00001f);
        }
    }

    public void testCombinedAqpCanProgrammaticallyReparseItsDismaxTree() throws Exception {
        try (var request = req("defType", "aqp")) {
            TermQuery directTerm = new TermQuery(new Term("title", "reanalysisneedle"));
            BooleanQuery booleanAlternative =
                    new BooleanQuery.Builder()
                            .add(
                                    new TermQuery(new Term("title", "reanalysisneedle")),
                                    BooleanClause.Occur.MUST)
                            .add(
                                    new BoostQuery(
                                            new TermQuery(new Term("title", "reanalysisneedle")),
                                            3.5f),
                                    BooleanClause.Occur.SHOULD)
                            .setMinimumNumberShouldMatch(1)
                            .build();
            BooleanQuery emptyAlternative = new BooleanQuery.Builder().build();
            float tieBreaker = 0.35f;
            Query source =
                    new DisjunctionMaxQuery(
                            List.of(directTerm, booleanAlternative, emptyAlternative), tieBreaker);

            List<String> parsedInputs = new ArrayList<>();
            QParser delegate =
                    new QParser("initial input", null, request.getParams(), request) {
                        @Override
                        public Query parse() throws SyntaxError {
                            parsedInputs.add(getString());
                            return QParser.getParser(getString(), "native_lucene", request)
                                    .getQuery();
                        }
                    };

            // The registered parser's parse() does not call reParse(); exercise its public walker
            // directly.
            var adapter =
                    (AqpSubqueryParserFull)
                            AqpAdsabsSubQueryProvider.parsers.get("edismax_combined_aqp");
            Query reparsed = adapter.reParse(source, delegate, TermQuery.class);

            assertEquals(
                    List.of(
                            "title:reanalysisneedle",
                            "title:reanalysisneedle",
                            "title:reanalysisneedle"),
                    parsedInputs);
            assertEquals(
                    "Reparsing must preserve boosts and Boolean/disjunction semantics",
                    source,
                    reparsed);

            var sourceScores = scores(request, source);
            var reparsedScores = scores(request, reparsed);
            assertEquals(Set.of("35220"), sourceScores.keySet());
            assertEquals(sourceScores.keySet(), reparsedScores.keySet());
            assertEquals(sourceScores.get("35220"), reparsedScores.get("35220"), 0.00001f);
        }
    }

    public void testAlwaysAqpReanalyzesBoostedBooleanDisjunctAndPreservesItsScore()
            throws Exception {
        try (var request = req("defType", "aqp", "aqp.reparse.shape.test", "true")) {
            var ordinary = scores(request, "title:reanalysisneedle");
            var reparsed = scores(request, alwaysAqpQuery(request, "reanalysisneedle"));

            assertEquals(Set.of("35220"), reparsed.keySet());
            assertEquals(ordinary.keySet(), reparsed.keySet());
            assertEquals(2.5f * ordinary.get("35220"), reparsed.get("35220"), 0.00001f);
        }
    }

    public void testAlwaysAqpReparseKeepsMatchesWhenADelegateReturnsAnEmptyAlternative()
            throws Exception {
        try (var request =
                req(
                        "defType",
                        "aqp",
                        "aqp.reparse.shape.test",
                        "true",
                        "aqp.reparse.empty.alternative",
                        "true")) {
            var ordinary = scores(request, "title:reanalysisneedle");
            var reparsed = scores(request, alwaysAqpQuery(request, "reanalysisneedle"));

            assertEquals(Set.of("35220"), reparsed.keySet());
            assertEquals(2.5f * ordinary.get("35220"), reparsed.get("35220"), 0.00001f);
        }
    }

    public void testAlwaysAqpRemovesTheClosingParameterMarkerBeforeExactTermReparse()
            throws Exception {
        try (var request =
                req(
                        "defType",
                        "aqp",
                        "aqp.reparse.shape.test",
                        "true",
                        "aqp.reparse.shape.field",
                        "bibcode")) {
            var bridge =
                    new FunctionQParser("}b35220", null, request.getParams(), request) {
                        @Override
                        public QParser subQuery(String input, String defaultType)
                                throws SyntaxError {
                            if (!"aqp".equals(defaultType)) {
                                return super.subQuery(input, defaultType);
                            }
                            int opening = input.indexOf(":(");
                            String field = input.substring(0, opening);
                            String term = input.substring(opening + 2, input.length() - 1);
                            return new TermQParserPlugin()
                                    .createParser(
                                            term,
                                            params("f", field, "v", term),
                                            request.getParams(),
                                            request);
                        }
                    };
            var framed = AqpAdsabsSubQueryProvider.parsers.get("edismax_always_aqp").parse(bridge);

            assertEquals(Set.of("35220"), scores(request, framed).keySet());
        }
    }

    public void testAlwaysAqpReparseRetainsExactSearchMode() throws Exception {
        try (var request = req("defType", "aqp", "aqp.reparse.shape.test", "true")) {
            String phrase = "\"dust-dust plasma\"";
            var analyzed = scores(request, alwaysAqpQuery(request, phrase));
            var exact =
                    scores(
                            request,
                            alwaysAqpQuery(request, "{!adismax aqp.exact.search=true}" + phrase));

            assertEquals(Set.of("35222", "35223"), analyzed.keySet());
            assertEquals(Set.of("35222"), exact.keySet());
        }
    }

    private static Query positionWithProcessedWrapper(
            SolrQueryRequest request, String wrapper, String wrappedArgument) throws Exception {
        Query parsed = QParser.getParser(wrappedArgument, "aqp", request).getQuery();
        boolean boost = "boost".equals(wrapper);
        String argument = wrapper + "(" + wrappedArgument + (boost ? ",2)" : ")");
        Query wrapped = boost ? new BoostQuery(parsed, 2f) : new ConstantScoreQuery(parsed);
        QueryNode wrapperSource = new ADSSyntaxParser().parse(argument, "");
        while (wrapperSource instanceof AqpANTLRNode ast
                && !"QFUNC".equals(ast.getTokenName())
                && !wrapperSource.isLeaf()) {
            wrapperSource = wrapperSource.getChildren().getFirst();
        }
        var processedWrapper =
                new AqpFunctionQueryNode(
                        wrapper,
                        null,
                        List.of(new OriginalInput(wrappedArgument, 0, wrappedArgument.length())));
        processedWrapper.setSourceNode((AqpANTLRNode) wrapperSource);

        return capturedPositionFunction(
                delegatingPositionParser(request, wrapped),
                argument,
                arguments -> {
                    arguments.set(0, processedWrapper);
                    return arguments;
                });
    }

    private static Query capturedPositionFunction(
            SolrQueryRequest request, SolrParams local, String argument) throws Exception {
        return capturedPositionFunction(
                new AqpFunctionQParser("", local, request.getParams(), request), argument);
    }

    private static Query capturedPositionFunction(AqpFunctionQParser parser, String argument)
            throws Exception {
        return capturedPositionFunction(parser, argument, UnaryOperator.identity());
    }

    private static Query capturedPositionFunction(
            AqpFunctionQParser parser,
            String argument,
            UnaryOperator<List<QueryNode>> rewriteArguments)
            throws Exception {
        var source = new ADSSyntaxParser().parse("pos(" + argument + ",1)", "");
        while (source instanceof AqpANTLRNode ast
                && !"QFUNC".equals(ast.getTokenName())
                && !source.isLeaf()) {
            source = source.getChildren().getFirst();
        }
        QueryNode arguments = source.getChildren().get(1);
        arguments.set(rewriteArguments.apply(arguments.getChildren()));

        var function =
                new AqpFunctionQueryNode(
                        "pos",
                        null,
                        List.of(
                                new OriginalInput(argument, 4, 4 + argument.length()),
                                new OriginalInput("1", -1, -1)));
        function.setSourceNode((AqpANTLRNode) source);
        parser.setQueryNode(function);
        return AqpAdsabsSubQueryProvider.parsers.get("pos").parse(parser);
    }

    private static Query positionOnDelegateQuery(SolrQueryRequest request, Query delegated)
            throws Exception {
        String input = delegated.toString();
        var parser = delegatingPositionParser(request, delegated);
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "pos",
                        null,
                        List.of(
                                new OriginalInput(input, 0, input.length()),
                                new OriginalInput("-1", -1, -1))));
        return AqpAdsabsSubQueryProvider.parsers.get("pos").parse(parser);
    }

    private static AqpFunctionQParser delegatingPositionParser(
            SolrQueryRequest request, Query delegated) {
        return new AqpFunctionQParser("", null, request.getParams(), request) {
            @Override
            public Query parseNestedQuery() throws SyntaxError {
                consume();
                return delegated;
            }
        };
    }

    private static Query positionUserQuery(SolrQueryRequest request, String argument)
            throws Exception {
        // An extension can delegate only the user query, without the dismax boost wrappers.
        var parser =
                new AqpFunctionQParser("", null, request.getParams(), request) {
                    @Override
                    public Query parseNestedQuery() throws SyntaxError {
                        String userQuery = consume().value;
                        return new AqpExtendedDismaxQParser(userQuery, null, getParams(), getReq())
                                .getHighlightQuery();
                    }
                };
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "pos",
                        null,
                        List.of(
                                new OriginalInput(argument, 0, argument.length()),
                                new OriginalInput("1", -1, -1))));
        return AqpAdsabsSubQueryProvider.parsers.get("pos").parse(parser);
    }

    private static Query positionFunction(SolrQueryRequest request, String... arguments)
            throws Exception {
        return positionFunction(request, null, arguments);
    }

    private static Query positionFunction(
            SolrQueryRequest request, SolrParams local, String... arguments) throws Exception {
        var parser = new AqpFunctionQParser("", local, request.getParams(), request);
        parser.setQueryNode(
                new AqpFunctionQueryNode(
                        "pos",
                        null,
                        java.util.Arrays.stream(arguments)
                                .map(value -> new OriginalInput(value, 0, value.length()))
                                .toList()));
        return AqpAdsabsSubQueryProvider.parsers.get("pos").parse(parser);
    }

    private static Map<String, Float> positionScores(String query) throws Exception {
        try (var request = req("defType", "aqp", "q", query)) {
            return scores(request, query);
        }
    }

    private static Map<String, Float> scores(SolrQueryRequest request, String query)
            throws Exception {
        return scores(request, QParser.getParser(query, "aqp", request).getQuery());
    }

    private static Map<String, Float> scores(SolrQueryRequest request, Query parsed)
            throws Exception {
        var scores = new HashMap<String, Float>();
        var searcher = request.getSearcher();
        for (var hit : searcher.search(parsed, 10).scoreDocs) {
            scores.put(searcher.storedFields().document(hit.doc).get("id"), hit.score);
        }
        return scores;
    }

    private static Query alwaysAqpQuery(SolrQueryRequest request, String input) throws Exception {
        var parser = new FunctionQParser(input, null, request.getParams(), request);
        return AqpAdsabsSubQueryProvider.parsers.get("edismax_always_aqp").parse(parser);
    }

    public void testCapturedLegacyPositionQueryKeepsItsSelectedField() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(title:^\"nestedaliasfunctiontoken\",1)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35209']");

        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(full:(title:^\"nestedaliasfunctiontoken\"),1)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35209']");
    }

    public void testLegacyPositionSyntaxResolvesItsOriginalVirtualField() {
        assertQ(
                req("defType", "aqp", "q", "full:^\"nestedaliasfunctiontoken\"", "fl", "id"),
                "//*[@numFound='2']",
                "//doc[str[@name='id']='35209']",
                "//doc[str[@name='id']='35210']");

        assertQ(
                req("defType", "aqp", "q", "=full:^\"nestedaliasfunctiontoken\"", "fl", "id"),
                "//*[@numFound='2']",
                "//doc[str[@name='id']='35209']",
                "//doc[str[@name='id']='35210']");

        assertQ(
                req("defType", "aqp", "q", "title:^\"nestedaliasfunctiontoken\"", "fl", "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35209']",
                "not(//doc[str[@name='id']='35210'])");
    }

    public void testVirtualPositionProximityExpansionRetainsItsAliasTag() throws Exception {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(
                AqpAdsabsQueryConfigHandler.ConfigurationKeys.VIRTUAL_FIELDS,
                Map.of("full", Map.of("title", 1f, "abstract", 1f)));
        var processor = new AqpVirtualFieldsQueryNodeProcessor();
        processor.setQueryConfigHandler(config);

        var near =
                new AqpNearQueryNode(
                        List.of(
                                new FieldQueryNode(
                                        "full", "windowalpha", 0, "windowalpha".length()),
                                new FieldQueryNode("full", "windowbeta", 0, "windowbeta".length())),
                        1);
        var expanded = processor.process(near);

        assertEquals("full", expanded.getTag("virtual-field"));
    }

    public void testVirtualFieldConjunctsUseIndependentSameSlotWindows() {
        assertQ(
                req("defType", "aqp", "q", "pos(full:(windowalpha AND windowbeta),2)", "fl", "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35214']",
                "not(//doc[str[@name='id']='35215'])");

        assertQ(
                req("defType", "aqp", "q", "pos(full:(windowalpha AND windowbeta),1)", "fl", "id"),
                "//*[@numFound='0']");
    }

    public void testUnpositionedMatchAllContributesNoOrdinalMatches() {
        assertQ(
                req("defType", "aqp", "q", "pos({!type=native_lucene v='*:*'},1)", "fl", "id"),
                "//*[@numFound='0']");
    }

    public void testUnknownFunctionIsRejectedBeforeUnsupportedBuilderDispatch() throws Exception {
        try (var request = req("defType", "aqp")) {
            var error =
                    expectThrows(
                            SyntaxError.class,
                            () ->
                                    QParser.getParser(
                                                    "unregisteredpositionprobe(1)", "aqp", request)
                                            .getQuery());
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("Unknown function \"unregisteredpositionprobe\""));
        }
    }

    public void testLocalParameterQueriesPreserveExplicitValuesAndNormalizeQuotes() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=native_lucene v='title:„nestedbracefunctiontoken“'},1)",
                        "fl",
                        "id,score"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35209']/float[@name='score'][number(.) > 0]");
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=term f=title v=nestedaliasfunctiontoken},1)",
                        "fl",
                        "id,score"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35209']/float[@name='score'][number(.) > 0]");
    }

    public void testPositivePositionRestrictsEveryRequiredTermToTheSelectedValue() {
        String conjunction = "title:slotconjunctionalpha AND title:slotconjunctionbeta";
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=native_lucene v='" + conjunction + "'},2)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35211']");
    }

    public void testNegativePositionRestrictsEveryRequiredTermToTheFinalValue() {
        String conjunction = "title:slotconjunctionalpha AND title:slotconjunctionbeta";
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=native_lucene v='" + conjunction + "'},-1)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35211']");
    }

    public void testNegativeRangeOnWrappedConjunctionSelectsTheRequestedValue() {
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos(constant(title:(slotconjunctionalpha AND slotconjunctionbeta)),-2,-2)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35213']",
                "not(//doc[str[@name='id']='35211'])");
    }

    public void testMixedPositionRangeExcludesTermsOutsideItsNegativeEnd() {
        String conjunction = "title:slotconjunctionalpha AND title:slotconjunctionbeta";
        assertQ(
                req(
                        "defType",
                        "aqp",
                        "q",
                        "pos({!type=native_lucene v='" + conjunction + "'},0,-2)",
                        "fl",
                        "id"),
                "//*[@numFound='1']",
                "//doc[str[@name='id']='35213']");
    }

    public void testMixedProximityClausesReportTheConversionSite() throws Exception {
        String input =
                "pos({!type=native_lucene v='title:(+slotconjunctionalpha -slotconjunctionbeta)'},1)";
        try (var request = req()) {
            var error =
                    expectThrows(
                            SyntaxError.class,
                            () -> QParser.getParser(input, "aqp", request).getQuery());
            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("Unsupported clause inside span query"));
            assertEquals(
                    SpanConverter.class.getName(),
                    error.getCause().getStackTrace()[0].getClassName());
        }
    }

    public void testRequiredConjunctionReportsTheSpanConversionStackTrace() throws Exception {
        String input =
                "{!type=native_lucene v='title:(+slotconjunctionalpha "
                        + "+(slotconjunctionbeta -windowalpha))'}";
        try (var request = req()) {
            var arguments = new AqpFunctionQParser("", null, request.getParams(), request);
            arguments.setQueryNode(
                    new AqpFunctionQueryNode(
                            "pos",
                            null,
                            List.of(
                                    new OriginalInput(input, 0, input.length()),
                                    new OriginalInput("1", 0, 1))));
            var error =
                    expectThrows(
                            SyntaxError.class,
                            () -> AqpAdsabsSubQueryProvider.parsers.get("pos").parse(arguments));

            assertTrue(
                    error.getMessage(),
                    error.getMessage().contains("Unsupported clause inside span query"));
            assertEquals(SpanConverter.class.getName(), error.getStackTrace()[0].getClassName());
        }
    }

    public void testUnterminatedNestedQuoteReturnsBadRequest() {
        assertQEx(
                "Unterminated typographic phrases inside a function's nested local query are rejected",
                req("defType", "aqp", "q", "pos({!type=native_lucene v='title:„unterminated'},1)"),
                400);
    }

    // edismax_always_aqp seeds adismax with the literal "xxx"; supply its otherwise-unreachable
    // Boolean/boost shape only for these focused reparse tests.
    public static final class ReparseShapeDismaxPlugin extends AqpExtendedDismaxQParserPlugin {
        @Override
        public QParser createParser(
                String query, SolrParams localParams, SolrParams params, SolrQueryRequest request) {
            if (!"xxx".equals(query)
                    || !request.getParams().getBool("aqp.reparse.shape.test", false)) {
                return super.createParser(query, localParams, params, request);
            }
            return new QParser(query, localParams, params, request) {
                @Override
                public Query parse() {
                    String field = request.getParams().get("aqp.reparse.shape.field", "title");
                    Query boostedFirstClause =
                            new BoostQuery(
                                    new TermQuery(new Term(field, "reanalysisshapeprobe")), 7f);
                    BooleanQuery booleanDisjunct =
                            new BooleanQuery.Builder()
                                    .add(boostedFirstClause, BooleanClause.Occur.SHOULD)
                                    .build();
                    var boostedDisjunct = new BoostQuery(booleanDisjunct, 2.5f);
                    List<Query> alternatives =
                            request.getParams().getBool("aqp.reparse.empty.alternative", false)
                                    ? List.of(new BooleanQuery.Builder().build(), boostedDisjunct)
                                    : List.of(boostedDisjunct);
                    return new DisjunctionMaxQuery(alternatives, 0f);
                }
            };
        }
    }
}
