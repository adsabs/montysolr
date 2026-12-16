package org.apache.solr.util;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class TestWebUtils {
    @Test
    public void urlWithoutQueryHasNoParameters() throws Exception {
        assertEquals(Map.of(), WebUtils.getUrlParameters("https://example.invalid/catalog"));
        assertEquals(Map.of(), WebUtils.getUrlParameters("https://example.invalid/catalog?"));
    }

    @Test
    public void callerCanSupplyPerRequestDefaultsWhenTheUrlHasNoQuery() throws Exception {
        String url = "https://example.invalid/catalog";
        var parameters = WebUtils.getUrlParameters(url);
        parameters.putIfAbsent("format", List.of("json"));

        assertEquals(Map.of("format", List.of("json")), parameters);
        assertEquals(Map.of(), WebUtils.getUrlParameters(url));
    }

    @Test
    public void urlQueryPreservesRepeatedValuesAndValuelessFlags() throws Exception {
        assertEquals(
                Map.of(
                        "facet",
                        List.of("galaxies", "stars"),
                        "debug",
                        List.of(""),
                        "name",
                        List.of("Café & tea")),
                WebUtils.getUrlParameters(
                        "https://example.invalid/catalog?"
                                + "facet=galaxies%26facet=stars&debug&name=Caf%C3%A9+%2526+tea"));
    }

    @Test
    public void singleValueQueryUsesTheLastValueAndDecodesEachComponentOnce() throws Exception {
        assertEquals(
                Map.of("field name", "Café & tea", "flag", "", "empty", ""),
                WebUtils.parseQueryString(
                        "field+name=discarded&flag&empty=&field+name=Caf%C3%A9+%26+tea"));
        assertEquals(Map.of(), WebUtils.parseQueryString(""));
    }
}
