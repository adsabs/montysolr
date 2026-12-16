package org.apache.lucene.analysis.miscellaneous;

import org.apache.lucene.tests.analysis.BaseTokenStreamTestCase;

import java.io.StringReader;
import java.util.HashMap;
import java.util.Map;

public class TestAdsSpecialCharactersFilter extends BaseTokenStreamTestCase {

    public void testUpperAndLowerCaseGreekLettersFoldToNames() throws Exception {
        String[] names =
                ("alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu "
                                + "nu xi omicron pi rho sigma tau upsilon phi chi psi omega")
                        .split(" ");
        assertFolded("Α Β Γ Δ Ε Ζ Η Θ Ι Κ Λ Μ Ν Ξ Ο Π Ρ Σ Τ Υ Φ Χ Ψ Ω", names);
        assertFolded("α β γ δ ε ζ η θ ι κ λ μ ν ξ ο π ρ σ τ υ φ χ ψ ω", names);
    }

    public void testFoldingPreservesOtherCharactersAndTokenBoundaries() throws Exception {
        assertFolded("UV λ-ray café ∞", "UV", "lambda-ray", "café", "∞");
    }

    public void testFoldingLongTokenRetainsEveryExpansion() throws Exception {
        assertFolded("Ψ".repeat(200), "psi".repeat(200));
    }

    public void testRejectsUnknownFoldingOptions() {
        var error =
                expectThrows(
                        IllegalArgumentException.class,
                        () ->
                                new AdsSpecialCharactersFilterFactory(
                                        new HashMap<>(Map.of("preserveOriginal", "true"))));
        assertTrue(error.getMessage(), error.getMessage().contains("preserveOriginal"));
    }

    private void assertFolded(String input, String... expected) throws Exception {
        assertTokenStreamContents(
                new AdsSpecialCharactersFilter(whitespaceMockTokenizer(new StringReader(input))),
                expected);
    }
}
