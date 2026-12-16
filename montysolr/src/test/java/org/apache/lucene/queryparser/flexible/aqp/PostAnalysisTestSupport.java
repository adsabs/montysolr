package org.apache.lucene.queryparser.flexible.aqp;

import org.apache.lucene.analysis.core.WhitespaceAnalyzer;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.memory.MemoryIndex;
import org.apache.lucene.queryparser.flexible.aqp.config.AqpAdsabsQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.parser.AqpStandardQueryConfigHandler;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpAnalyzerQueryNodeProcessor;
import org.apache.lucene.queryparser.flexible.aqp.processors.AqpPostAnalysisProcessor;
import org.apache.lucene.queryparser.flexible.core.QueryNodeException;
import org.apache.lucene.queryparser.flexible.core.nodes.FieldQueryNode;
import org.apache.lucene.queryparser.flexible.core.nodes.QueryNode;
import org.apache.lucene.queryparser.flexible.standard.nodes.MultiPhraseQueryNode;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.MultiPhraseQuery;
import org.apache.lucene.search.Query;

import java.util.List;
import java.util.Map;

final class PostAnalysisTestSupport {
    static final int ORIGIN = 37;

    private PostAnalysisTestSupport() {}

    static List<List<List<QueryNode>>> paths(
            String source, List<int[]> omitted, FieldQueryNode... terms) throws QueryNodeException {
        return paths(source, omitted, Map.of(), terms);
    }

    static List<List<List<QueryNode>>> paths(
            String source,
            List<int[]> omitted,
            Map<String, String> parameters,
            FieldQueryNode... terms)
            throws QueryNodeException {
        for (var term : terms) {
            term.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_TEXT, source);
            term.setTag(AqpAnalyzerQueryNodeProcessor.SOURCE_QUERY_START, ORIGIN);
            term.setTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_RANGES, omitted);
        }
        return extractor(parameters).extract(phrase(terms));
    }

    static PathExtractor extractor(Map<String, String> parameters) {
        var config = new AqpAdsabsQueryConfigHandler();
        config.set(AqpStandardQueryConfigHandler.ConfigurationKeys.NAMED_PARAMETER, parameters);
        var extractor = new PathExtractor();
        extractor.setQueryConfigHandler(config);
        return extractor;
    }

    static final class PathExtractor extends AqpPostAnalysisProcessor {
        List<List<List<QueryNode>>> extract(QueryNode query) throws QueryNodeException {
            return extractQueries(query);
        }
    }

    static MultiPhraseQueryNode phrase(FieldQueryNode... terms) {
        var phrase = new MultiPhraseQueryNode();
        for (var term : terms) {
            phrase.add(term);
        }
        return phrase;
    }

    static FieldQueryNode token(String source, String text) {
        int begin = ORIGIN + source.indexOf(text);
        return new FieldQueryNode("title", text, begin, begin + text.length());
    }

    static FieldQueryNode omitted(String source, String text) {
        var term = token(source, text);
        term.setTag(AqpAnalyzerQueryNodeProcessor.OMITTED_SOURCE_TOKEN, true);
        return term;
    }

    static int[] range(FieldQueryNode term) {
        return new int[] {term.getBegin(), term.getEnd()};
    }

    static Query phraseAlternatives(List<List<List<QueryNode>>> paths) {
        var disjunction = new BooleanQuery.Builder();
        for (var path : paths) {
            var phrase = new MultiPhraseQuery.Builder();
            for (var slot : path) {
                phrase.add(
                        slot.stream()
                                .map(node -> new Term("title", text(node)))
                                .toArray(Term[]::new));
            }
            disjunction.add(phrase.build(), BooleanClause.Occur.SHOULD);
        }
        return disjunction.build();
    }

    static String text(QueryNode node) {
        return ((FieldQueryNode) node).getTextAsString();
    }

    static boolean matches(Query query, String title) throws Exception {
        return score(query, title) > 0f;
    }

    static float score(Query query, String title) throws Exception {
        try (var analyzer = new WhitespaceAnalyzer()) {
            var index = new MemoryIndex();
            index.addField("title", title, analyzer);
            return index.search(query);
        }
    }
}
