package org.adsabs.solr.analysis;

import org.apache.solr.analysis.WriteableExplicitSynonymMap;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestProcessCuratedAuthorSynonyms {

    @Test
    public void testParseGroups() {
        String inputString = "Stern, Carolyn\nGrant, Carolyn\n\nMiller, Bill\nMiller, William\n";
        InputStream is = new ByteArrayInputStream(inputString.getBytes(StandardCharsets.UTF_8));
        BufferedReader inputReader = new BufferedReader(new InputStreamReader(is));
        ArrayList<List<String>> groups = ProcessCuratedAuthorSynonyms.parseGroups(inputReader);
        ArrayList<List<String>> expected = new ArrayList<List<String>>() {{
            add(new ArrayList<String>() {{
                add("Stern, Carolyn");
                add("Grant, Carolyn");
            }});
            add(new ArrayList<String>() {{
                add("Miller, Bill");
                add("Miller, William");
            }});
        }};
        assertEquals(groups, expected);
    }

    @Test
    public void testTrailingGroupDelimiterDoesNotAddAnEmptyGroup() throws Exception {
        try (var reader =
                new BufferedReader(new StringReader("Stern, Carolyn\nGrant, Carolyn\n \n"))) {
            assertEquals(
                    List.of(List.of("Stern, Carolyn", "Grant, Carolyn")),
                    ProcessCuratedAuthorSynonyms.parseGroups(reader));
        }
    }

    @Test
    public void testReadFailureReportsTheErrorAndKeepsOnlyCompletedGroups() throws Exception {
        var captured = new ByteArrayOutputStream();
        var previousErrorStream = System.err;
        try (var diagnostics = new PrintStream(captured, true, StandardCharsets.UTF_8);
                var input =
                        new BufferedReader(
                                new StringReader(
                                        "Stern, Carolyn\nGrant, Carolyn\n\nMiller, Bill\n")) {
                            @Override
                            public String readLine() throws IOException {
                                String line = super.readLine();
                                if (line == null) {
                                    throw new IOException(
                                            "Curated synonym input ended unexpectedly");
                                }
                                return line;
                            }
                        }) {
            System.setErr(diagnostics);
            assertEquals(
                    List.of(List.of("Stern, Carolyn", "Grant, Carolyn")),
                    ProcessCuratedAuthorSynonyms.parseGroups(input));
        } finally {
            System.setErr(previousErrorStream);
        }
        var output = captured.toString(StandardCharsets.UTF_8);
        assertTrue(
                output, output.contains("IOException: Curated synonym input ended unexpectedly"));
    }

    @Test
    public void testExportedRulesRemainUsableAndKeepCuratedGroupsIndependent() throws Exception {
        var output = Files.createTempFile("curated-authors", ".txt");
        try {
            String grouped = "STERN, CAROLYN\nGRANT, CAROLYN\n\nMILLER, WILLIAM\nMILLER, BILL";
            try (var reader = new BufferedReader(new StringReader(grouped))) {
                ProcessCuratedAuthorSynonyms.processSynonyms(reader, output.toString());
            }
            var rules = loadRules(output);

            assertEquals(
                    Set.of("GRANT, C", "GRANT, CAROLYN\\b.*", "GRANT,", "GRANT, CAROLYN"),
                    rules.get("STERN, CAROLYN"));
            assertTrue(rules.get("MILLER, BILL").contains("MILLER, WILLIAM"));
            assertFalse(rules.get("MILLER, BILL").contains("GRANT, CAROLYN"));
            assertFalse(rules.get("STERN, CAROLYN").contains("MILLER, BILL"));
        } finally {
            Files.delete(output);
        }
    }

    @Test
    public void testPermutingCuratedAlternativesPreservesTheExportedRule() throws Exception {
        // These two names collide under Java's String hash, which makes a rule
        // sensitive to insertion order unless its alternatives are ordered first.
        String forward = exportClaraRule("Wilson, Clara\nAa, Clara\nBB, Clara\n");
        String reverse = exportClaraRule("Wilson, Clara\nBB, Clara\nAa, Clara\n");

        assertTrue(forward, forward.contains("Aa\\,\\ Clara"));
        assertTrue(forward, forward.contains("BB\\,\\ Clara"));
        assertEquals(forward, reverse);
    }

    private static String exportClaraRule(String group) throws IOException {
        var output = Files.createTempFile("curated-author-order", ".txt");
        try (var reader = new BufferedReader(new StringReader(group))) {
            ProcessCuratedAuthorSynonyms.processSynonyms(reader, output.toString());
            return Files.readAllLines(output).stream()
                    .filter(line -> line.startsWith("Wilson\\,\\ Clara=>"))
                    .findFirst()
                    .orElseThrow();
        } finally {
            Files.delete(output);
        }
    }

    @Test
    public void testCommandImportsFileAndWritesUsableSynonymRules() throws Exception {
        var input = Files.createTempFile("curated-author-input", ".txt");
        var output = Files.createTempFile("curated-author-output", ".txt");
        try {
            Files.writeString(input, "KEELER, JAMES\nKEELER, JIM\n");
            ProcessCuratedAuthorSynonyms.main(
                    new String[] {input.toString(), output.toString(), "unused"});
            var rules = loadRules(output);

            assertTrue(rules.get("KEELER, JIM").contains("KEELER, JAMES"));
            assertTrue(rules.get("KEELER, JAMES").contains("KEELER, JIM"));
        } finally {
            Files.delete(input);
            Files.delete(output);
        }
    }

    static WriteableExplicitSynonymMap loadRules(Path output) throws IOException {
        var rules = new WriteableExplicitSynonymMap();
        rules.setOutput(output.toString());
        try {
            rules.populateMap(rules.getLines(output.toString()));
            return rules;
        } finally {
            // A read-only view must not let the finalizer recreate the exported file.
            rules.setOutput(null);
        }
    }

    @Test
    public void testTransformGroup1() {
        List<String> group = new ArrayList<String>() {{
            add("STERN, CAROLYN");
            add("GRANT, CAROLYN");
        }};
        HashMap<String, HashSet<String>> transformed = ProcessCuratedAuthorSynonyms.transformGroup(group);
        HashMap<String, HashSet<String>> expected = new HashMap<String, HashSet<String>>() {{
            put("STERN, CAROLYN", new HashSet<String>() {{
                addAll(Arrays.asList("GRANT, C", "GRANT, CAROLYN\\b.*", "GRANT,", "GRANT, CAROLYN"));
            }});
            put("GRANT, CAROLYN", new HashSet<String>() {{
                addAll(Arrays.asList("STERN, C", "STERN, CAROLYN", "STERN, CAROLYN\\b.*", "STERN,"));
            }});
        }};
        assertEquals(expected, transformed);
    }

    @Test
    public void testTransformGroup2() {
        List<String> group = new ArrayList<String>() {{
            add("MÜLLER, WILLIAM");
            add("MÜLLER, BILL");
        }};
        HashMap<String, HashSet<String>> transformed = ProcessCuratedAuthorSynonyms.transformGroup(group);
        HashMap<String, HashSet<String>> expected = new HashMap<String, HashSet<String>>() {{
            put("MUELLER, BILL", new HashSet<String>() {{
                addAll(Arrays.asList("MÜLLER,", "MUELLER, WILLIAM\\b.*", "MULLER, BILL", "MUELLER, WILLIAM", "MULLER, B", "MULLER, WILLIAM\\b.*", "MÜLLER, WILLIAM\\b.*", "MÜLLER, W", "MULLER, BILL\\b.*", "MUELLER, W", "MULLER, WILLIAM", "MUELLER,", "MÜLLER, BILL\\b.*", "MÜLLER, BILL", "MULLER,", "MULLER, W", "MÜLLER, B", "MÜLLER, WILLIAM"));
            }});
            put("MULLER, BILL", new HashSet<String>() {{
                addAll(Arrays.asList("MUELLER, BILL", "MÜLLER,", "MUELLER, WILLIAM\\b.*", "MUELLER, B", "MÜLLER, W", "MUELLER, WILLIAM", "MÜLLER, WILLIAM", "MULLER, WILLIAM\\b.*", "MÜLLER, WILLIAM\\b.*", "MUELLER, W", "MULLER, WILLIAM", "MUELLER,", "MÜLLER, BILL\\b.*", "MÜLLER, BILL", "MULLER,", "MULLER, W", "MÜLLER, B", "MUELLER, BILL\\b.*"));
            }});
            put("MUELLER, WILLIAM", new HashSet<String>() {{
                addAll(Arrays.asList("MUELLER, BILL", "MÜLLER,", "MUELLER, B", "MULLER, BILL", "MULLER, B", "MULLER, WILLIAM\\b.*", "MÜLLER, WILLIAM\\b.*", "MÜLLER, W", "MULLER, BILL\\b.*", "MÜLLER, WILLIAM", "MULLER, WILLIAM", "MUELLER,", "MÜLLER, BILL\\b.*", "MÜLLER, BILL", "MULLER,", "MULLER, W", "MÜLLER, B", "MUELLER, BILL\\b.*"));
            }});
            put("MULLER, WILLIAM", new HashSet<String>() {{
                addAll(Arrays.asList("MUELLER, BILL", "MÜLLER,", "MUELLER, B", "MULLER, BILL", "MUELLER, WILLIAM", "MULLER, B", "MUELLER, WILLIAM\\b.*", "MÜLLER, WILLIAM\\b.*", "MÜLLER, W", "MULLER, BILL\\b.*", "MUELLER, W", "MÜLLER, WILLIAM", "MUELLER,", "MÜLLER, BILL\\b.*", "MÜLLER, BILL", "MULLER,", "MÜLLER, B", "MUELLER, BILL\\b.*"));
            }});
            put("MÜLLER, BILL", new HashSet<String>() {{
                addAll(Arrays.asList("MUELLER, BILL", "MÜLLER,", "MUELLER, WILLIAM\\b.*", "MUELLER, B", "MULLER, BILL", "MUELLER, WILLIAM", "MÜLLER, WILLIAM", "MULLER, B", "MULLER, WILLIAM\\b.*", "MÜLLER, WILLIAM\\b.*", "MÜLLER, W", "MULLER, BILL\\b.*", "MUELLER, W", "MULLER, WILLIAM", "MUELLER,", "MULLER,", "MULLER, W", "MUELLER, BILL\\b.*"));
            }});
            put("MÜLLER, WILLIAM", new HashSet<String>() {{
                addAll(Arrays.asList("MUELLER, BILL", "MÜLLER,", "MUELLER, WILLIAM\\b.*", "MUELLER, B", "MULLER, BILL", "MUELLER, WILLIAM", "MULLER, B", "MULLER, WILLIAM\\b.*", "MULLER, BILL\\b.*", "MUELLER, W", "MULLER, WILLIAM", "MUELLER,", "MÜLLER, BILL\\b.*", "MÜLLER, BILL", "MULLER,", "MULLER, W", "MÜLLER, B", "MUELLER, BILL\\b.*"));
            }});
        }};

        assertEquals(expected, transformed);
    }
}
