package org.apache.solr.handler.batch;

import org.adsabs.solr.AdsConfig.F;
import org.apache.lucene.analysis.core.KeywordTokenizer;
import org.apache.lucene.analysis.synonym.NewSynonymFilterFactory;
import org.apache.solr.request.SolrQueryRequest;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.apache.lucene.tests.analysis.BaseTokenStreamTestCase.assertTokenStreamContents;

public class TestBatchProviderDumpAuthorNames extends BatchProviderTest {

    @Override
    public void setUp() throws Exception {
        super.setUp();
        assertU(delQ("*:*"));
        assertU(commit("waitSearcher", "true"));
    }

    public void testDescriptionIdentifiesAuthorSynonymOutput() {
        String description = new BatchProviderDumpAuthorNames().getDescription();
        assertTrue(description, description.contains("author names"));
        assertTrue(description, description.contains("synonym file"));
    }

    public void test() throws Exception {

        // index some data
        assertU(adoc(F.ID, "1", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk,"));
        assertU(adoc(F.ID, "2", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk, M."));
        assertU(adoc(F.ID, "3", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk,       Marel"));
        assertU(adoc(F.ID, "4", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk, Molja"));
        assertU(adoc(F.ID, "5", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk, Molja     Karel"));
        assertU(commit());

        assertU(adoc(F.ID, "7", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk, Molja K"));
        assertU(adoc(F.ID, "8", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk, M K"));
        assertU(adoc(F.ID, "9", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk, Karel     Molja"));
        assertU(adoc(F.ID, "10", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk, Karel M"));
        assertU(adoc(F.ID, "11", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk, K Molja"));
        assertU(adoc(F.ID, "12", F.BIBCODE, "xxxxxxxxxxx12", F.AUTHOR, "ǎguşan, Adrian, , Dr"));
        assertU(adoc(F.ID, "13", F.BIBCODE, "xxxxxxxxxxx13", F.AUTHOR, "")); // no author
        assertU(adoc(F.ID, "14", F.BIBCODE, "xxxxxxxxxxx14", F.AUTHOR, "á"));
        assertU(adoc(F.ID, "15", F.BIBCODE, "xxxxxxxxxxx15", F.AUTHOR, "sárname \\, name ,,,,")); // try to confuse it
        assertU(adoc(F.ID, "16", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk"));
        assertU(adoc(F.ID, "17", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Adamčuk  "));
        assertU(commit());

        assertU(adoc(F.ID, "18", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "González-Alfonso, E"));
        assertU(adoc(F.ID, "19", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Sil'chenko, E"));
        assertU(adoc(F.ID, "20", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "SAV'E, E"));
        assertU(adoc(F.ID, "21", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Wyrzykowski, Ł"));
        assertU(adoc(F.ID, "22", F.BIBCODE, "xxxxxxxxxxxxx", F.AUTHOR, "Peißker, L"));
        assertU(commit());


        BatchHandlerRequestQueue queue = new BatchHandlerRequestQueue();
        String tmpDir = Files.createTempDirectory(BatchProviderDumpAuthorNames.class.getSimpleName())
                .toAbsolutePath().toString();
        BatchProviderI provider = new BatchProviderDumpAuthorNames();

        SolrQueryRequest req = req("jobid", "00000", "#workdir", tmpDir, "sourceField", "author", "analyzerField", "author_collector");
        provider.run(req, queue);
        req.close();


        checkFile(tmpDir + "/00000",
                "adamcuk, molja karel=>adamčuk, molja karel",
                "adamcuk, molja k=>adamčuk, molja k",
                //"Adamcuk, M Karel=>Adamčuk, M Karel",
                "adamcuk, m k=>adamčuk, m k",
                "adamcuk, m=>adamčuk, m",
                //"Adamczuk, M Karel=>Adamčuk, M Karel",
                "adamcuk, karel molja=>adamčuk, karel molja",
                "adamcuk, karel m=>adamčuk, karel m",
                "!ahguşan, adrian, , dr=>ǎguşan, adrian, , dr",
                "!agusan, adrian, ,=>ǎguşan, adrian, ,",
                "!ahguşan, a ,=>ǎguşan, a ,",
                "!agusan, a , d=>ǎguşan, a , d",
                "agusan, adrian dr=>ǎguşan, adrian dr",
                "agusan, a=>ǎguşan, a",
                "!a=>á,",
                "gonzalez alfonso,=>gonzález alfonso,",
                "gonzalez alfonso, e=>gonzález alfonso, e",
                "wyrzykowski, l=>wyrzykowski, ł",
                "peissker, l=>peißker, l");

        // Consume the harvested rules: Russian transliteration must target the
        // same compact spelling that the author index now stores.
        Map<String, String> args = new HashMap<>();
        args.put("synonyms", tmpDir + "/00000");
        args.put("format", "semicolon");
        args.put("tokenizerFactory", "solr.KeywordTokenizerFactory");
        NewSynonymFilterFactory synonyms = new NewSynonymFilterFactory(args);
        synonyms.inform(h.getCore().getResourceLoader());
        KeywordTokenizer tokenizer = new KeywordTokenizer();
        tokenizer.setReader(new StringReader("savye, e"));
        assertTokenStreamContents(synonyms.create(tokenizer), new String[]{"save, e"});
    }

    public void testExportFlushesAliasesBeforeTheNextAuthorInTheSameStoredValue() throws Exception {
        assertU(
                adoc(
                        F.ID,
                        "100",
                        F.BIBCODE,
                        "author-list-export",
                        F.AUTHOR,
                        "Müller, Anna; Núñez, Beatriz"));
        assertU(commit("waitSearcher", "true"));
        var workDir = createTempDir("author-list-export");

        var provider = new BatchProviderDumpAuthorNames();
        provider.analyzerField = "author_list_collector";
        try (var request = req("jobid", "author-list", "#workdir", workDir.toString())) {
            provider.run(request, new BatchHandlerRequestQueue());
        }

        var rows = Files.readAllLines(workDir.resolve("author-list"));
        assertTrue(rows.toString(), rows.contains("muller, anna=>müller, anna"));
        assertTrue(rows.toString(), rows.contains("nunez, beatriz=>núñez, beatriz"));
        assertFalse(
                rows.toString(),
                rows.stream().anyMatch(row -> row.startsWith("muller,") && row.contains("núñez")));
    }

    public void testDumpPreservesDistinctIdentitiesForSharedAliases() throws Exception {
        assertU(adoc(F.ID, "101", F.BIBCODE, "author-alias-1", F.AUTHOR, "Müller, Anna"));
        assertU(adoc(F.ID, "102", F.BIBCODE, "author-alias-2", F.AUTHOR, "Mueller, Ánn"));
        assertU(adoc(F.ID, "103", F.BIBCODE, "author-alias-3", F.AUTHOR, "Smith, Ánn"));
        assertU(commit());

        Path workDir = createTempDir("author-alias-dump");
        BatchHandlerRequestQueue queue = new BatchHandlerRequestQueue();
        BatchProviderI provider = new BatchProviderDumpAuthorNames();
        SolrQueryRequest request =
                req(
                        "jobid",
                        "00000",
                        "#workdir",
                        workDir.toString(),
                        "sourceField",
                        "author",
                        "analyzerField",
                        "author_collector");
        try {
            provider.run(request, queue);
        } finally {
            request.close();
        }

        Map<String, Set<String>> actualRules = new HashMap<>();
        for (String line : Files.readAllLines(workDir.resolve("00000"))) {
            String[] mapping = line.split("=>", 2);
            assertEquals("Expected one mapping per output line: " + line, 2, mapping.length);
            actualRules.put(mapping[0], new HashSet<>(Arrays.asList(mapping[1].split(";"))));
        }

        Map<String, Set<String>> expectedRules = new HashMap<>();
        expectedRules.put("muller,", Set.of("müller,"));
        expectedRules.put("muller, anna", Set.of("müller, anna"));
        expectedRules.put("muller, a", Set.of("müller, a"));
        expectedRules.put("mueller,", Set.of("müller,"));
        expectedRules.put("mueller, anna", Set.of("müller, anna"));
        expectedRules.put("mueller, a", Set.of("müller, a"));
        expectedRules.put("mueller, ann", Set.of("mueller, ánn"));
        expectedRules.put("smith, ann", Set.of("smith, ánn"));
        expectedRules.put("smith, a", Set.of("smith, á"));

        assertEquals(expectedRules, actualRules);
    }

    public void testExportShorteningMergesAccentsAndOmitsAsciiOnlyAuthors() throws Exception {
        assertU(adoc(F.ID, "201", F.BIBCODE, "author-shortening-1", F.AUTHOR, "García, Ana María"));
        assertU(adoc(F.ID, "202", F.BIBCODE, "author-shortening-2", F.AUTHOR, "García, Ana Maria"));
        assertU(adoc(F.ID, "203", F.BIBCODE, "author-shortening-3", F.AUTHOR, "Smith, Bob"));
        assertU(commit());

        Path workDir = createTempDir("author-shortening-dump");
        BatchHandlerRequestQueue queue = new BatchHandlerRequestQueue();
        BatchProviderI provider = new BatchProviderDumpAuthorNames();
        SolrQueryRequest request =
                req(
                        "jobid",
                        "00000",
                        "#workdir",
                        workDir.toString(),
                        "sourceField",
                        "author",
                        "analyzerField",
                        "author_collector");
        try {
            provider.run(request, queue);
        } finally {
            request.close();
        }

        List<String> actualRules = new java.util.ArrayList<>();
        for (String line : Files.readAllLines(workDir.resolve("00000"))) {
            String[] mapping = line.split("=>", 2);
            assertEquals("Expected one mapping per output line: " + line, 2, mapping.length);
            String[] aliases = mapping[1].split(";");
            Arrays.sort(aliases);
            actualRules.add(mapping[0] + "=>" + String.join(";", aliases));
        }

        List<String> expectedRules =
                new java.util.ArrayList<>(
                        Arrays.asList(
                                "garcia,=>garcía,;garcía,",
                                "garcia, ana=>garcía, ana;garcía, ana",
                                "garcia, ana maria=>garcía, ana maria;garcía, ana maría",
                                "garcia, a=>garcía, a;garcía, a",
                                "garcia, ana m=>garcía, ana m;garcía, ana m",
                                "garcia, ana=>garcía, ana;garcía, ana",
                                "garcia, a m=>garcía, a m;garcía, a m"));
        java.util.Collections.sort(actualRules);
        java.util.Collections.sort(expectedRules);
        assertEquals(expectedRules, actualRules);
    }

    public void testExportAcceptsMinimumLengthAndMaximumWordCountNames() throws Exception {
        assertU(adoc(F.ID, "251", F.BIBCODE, "author-boundary-short", F.AUTHOR, "Å, B"));
        assertU(
                adoc(
                        F.ID,
                        "252",
                        F.BIBCODE,
                        "author-boundary-five-words",
                        F.AUTHOR,
                        "García, Ana María Lucía Elena"));
        assertU(commit("waitSearcher", "true"));

        Path workDir = createTempDir("author-boundary-dump");
        try (var request = req("jobid", "rules", "#workdir", workDir.toString())) {
            new BatchProviderDumpAuthorNames().run(request, new BatchHandlerRequestQueue());
        }

        Set<String> rules = new HashSet<>(Files.readAllLines(workDir.resolve("rules")));
        assertTrue(rules.contains("a,=>å,"));
        assertTrue(rules.contains("a, b=>å, b"));
        assertTrue(rules.contains("garcia, ana maria lucia elena=>garcía, ana maría lucía elena"));
    }

    public void testInitialExpansionDoesNotInventAShorterAliasForAOneCharacterName()
            throws Exception {
        assertU(adoc(F.ID, "301", F.BIBCODE, "author-expanded-initial", F.AUTHOR, "Surname, ß"));
        assertU(adoc(F.ID, "302", F.BIBCODE, "author-plain-initial", F.AUTHOR, "Smith, Bob"));
        assertU(commit("waitSearcher", "true"));

        Path workDir = createTempDir("author-expanded-initial");
        try (var request = req("jobid", "rules", "#workdir", workDir.toString())) {
            new BatchProviderDumpAuthorNames().run(request, new BatchHandlerRequestQueue());
        }

        assertEquals(
                List.of("surname, ss=>surname, ß"), Files.readAllLines(workDir.resolve("rules")));
    }

    public void testExportKeepsFullAliasWhenApostropheNormalizationJoinsGivenNames()
            throws Exception {
        assertU(
                adoc(
                        F.ID,
                        "351",
                        F.BIBCODE,
                        "author-joined-given-name",
                        F.AUTHOR,
                        "Núñez, Anne’ Marie"));
        assertU(commit("waitSearcher", "true"));

        Path directory = createTempDir("joined-author-export");
        try (var request = req("jobid", "rules", "#workdir", directory.toString())) {
            new BatchProviderDumpAuthorNames().run(request, new BatchHandlerRequestQueue());
        }

        List<String> rules = Files.readAllLines(directory.resolve("rules"));
        assertTrue(rules.toString(), rules.contains("nunez, anne' marie=>núñez, annemarie"));
        assertTrue(rules.toString(), rules.contains("nunez,=>núñez,"));
        assertFalse(
                rules.toString(),
                rules.stream().anyMatch(rule -> rule.startsWith("nunez, anne' m=>")));
    }

    public static String[] formatSynonyms(String[] strings) {
        String[] newLines = new String[strings.length];
        int nl = 0;
        for (String line : strings) {
            StringBuilder out = new StringBuilder();
            String[] kv = line.split("=>");
            for (int i = 0; i < kv.length; i++) {
                if (i > 0) out.append("=>");
                String[] names = kv[i].split(";");
                for (int j = 0; j < names.length; j++) {
                    if (j > 0) out.append(",");
                    out.append(names[j].trim().replace(" ", "\\ ").replace(",", "\\,"));
                }
            }
            newLines[nl++] = out.toString();
        }
        return newLines;
    }

}
