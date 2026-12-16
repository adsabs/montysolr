package org.apache.solr.analysis.author;

import junit.framework.TestCase;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

public class TestAuthorUtils extends TestCase {

    public void testNormalizeAuthor() {

        assertEquals("Kurtz, Michael", AuthorUtils.normalizeAuthor("Kurtz,   Michael"));
        assertEquals("Huchra, J", AuthorUtils.normalizeAuthor("Huchra,    J."));
        assertEquals("Gomez, Hector Q", AuthorUtils.normalizeAuthor(" Gomez,   Hector Q  "));
        assertEquals("Gómez, Hector Q", AuthorUtils.normalizeAuthor("Gómez, Hector Q"));
        assertEquals("Radio, F M", AuthorUtils.normalizeAuthor("Radio, F.M."));
        assertEquals("NA49 COLLABORATION,", AuthorUtils.normalizeAuthor("NA49 COLLABORATION"));
        assertEquals("29, 000 STARDUST HOME DUSTERS", AuthorUtils.normalizeAuthor("29, 000 STARDUST HOME DUSTERS"));
        // unicode character vs unicode+accent
        // U+0061 (a) + U+0300
        // U+00E0 (à)
        assertEquals("G\u00E0mez, Hector Q", AuthorUtils.normalizeAuthor("G\u0061\u0300mez, Hector Q."));
        assertEquals("G\u00E0mez, Hector Q", AuthorUtils.normalizeAuthor("G\u00E0mez, Hector Q."));

        assertEquals("hey, joe", AuthorUtils.normalizeAuthor("hey,_joe"));
        assertEquals("hey, joe", AuthorUtils.normalizeAuthor("hey, joe$#@^&*!!!"));

        assertEquals("GómezFoo, He ctor 29Q", AuthorUtils.normalizeAuthor("%$Gómez_Foo, He-ctor;  29Q."));
        assertEquals("Gómez, Hector Q", AuthorUtils.normalizeAuthor("  Gómez,\n Hector    Q "));

        assertEquals("Moon, D S", AuthorUtils.normalizeAuthor("Moon, D. -S."));
        assertEquals("Moon, D S", AuthorUtils.normalizeAuthor("Moon, D.-S."));
        assertEquals("Moon, D S", AuthorUtils.normalizeAuthor("Moon, D.--S."));
        assertEquals("Moon, D S", AuthorUtils.normalizeAuthor("Moon, D. -S.-"));
        assertEquals("Moon, Dae Sik", AuthorUtils.normalizeAuthor("Moon, Dae-Sik"));
        assertEquals("Moon, Dae Sik", AuthorUtils.normalizeAuthor("Moon, Dae -Sik"));
        assertEquals("Moon, Dae Sik", AuthorUtils.normalizeAuthor("Moon, Dae - Sik "));
        assertEquals("áéíóůÁÉÍÓŮ,", AuthorUtils.normalizeAuthor("áéíóůÁÉÍÓŮ"));
        // this character gets removed ⻉
        assertEquals("\u8349,", AuthorUtils.normalizeAuthor("\u8349")); // 草

    }

    public void testNormalizeAuthorDoesNotAddSurnameCommaAfterWildcard() {
        assertEquals("Smith", AuthorUtils.normalizeAuthor("Smith*"));
        assertEquals("Smith", AuthorUtils.normalizeAuthor("Smith?"));
    }

    public void testApostrophesAreSearchFoldsNotWordBoundaries() {
        for (String mark : new String[]{"'", "’", "‘", "ʼ", "ʻ", "＇"}) {
            assertEquals("AHearn, M", AuthorUtils.normalizeAuthor("A" + mark + "Hearn, M"));
            assertEquals("ONeill, Siobhan", AuthorUtils.normalizeAuthor("O" + mark + " Neill, Siobhan"));
            assertEquals("t Hooft, Gerard", AuthorUtils.normalizeAuthor(mark + "t Hooft, Gerard"));
            assertEquals("Ii, Keala", AuthorUtils.normalizeAuthor(mark + "I" + mark + "i, Ke" + mark + "ala"));
            assertEquals("A'Hearn, M", AuthorUtils.normalizeAuthor("A" + mark + "Hearn, M", true));
        }
        assertEquals("DallOglio, Antonella", AuthorUtils.normalizeAuthor("Dall'Oglio, Antonella"));
        assertEquals("Xian, Ping", AuthorUtils.normalizeAuthor("Xi'an, P'ing"));
        assertEquals("A Hearn, M", AuthorUtils.normalizeAuthor("A Hearn, M"));
        assertEquals("A Hearn, M", AuthorUtils.normalizeAuthor("A-Hearn, M"));
        assertEquals("s Gravesande, Willem", AuthorUtils.normalizeAuthor("'s-Gravesande, Willem"));
        assertEquals("q\u0301a, M", AuthorUtils.normalizeAuthor("q\u0301' a, M"));
        check("o’neill, s", "oneill, s");
        check("f’edorov", "fedorov,", "fiedorov,", "fyedorov,");
    }

    public void testParseAuthor() throws Exception {
        HashMap<String, String> expected = new HashMap<String, String>();
        expected.put("Last", "Hoover");
        expected.put("First", "Herbert");
        expected.put("Middle", "C");
        assertEquals(expected, AuthorUtils.parseAuthor("Hoover, Herbert C."));
    }

    public void testParseAuthorWithoutNormalizationKeepsNaturalNameOrder() {
        var name = AuthorUtils.parseAuthor("Grace Hopper", false);
        assertEquals("Grace", name.get("First"));
        assertEquals("Hopper", name.get("Last"));
    }

    public void testASCIIFolding() {

        assertEquals("zazolc gesla jazn", AuthorUtils.foldToAscii("zażółć gęślą jaźń"));
        assertEquals("aeiouyAEIOUY", AuthorUtils.foldToAscii("áéíóůýÁÉÍÓŮÝ"));
        assertEquals("peissker", AuthorUtils.foldToAscii("peißker"));
    }

    public void testSuffixRuleKeepsAnAlternativeAfterANonProhibitedPrecedingLetter() {
        var rule = new AuthorUtils.Resolution(new String[] {"ev,", "yev,"}, "", "r");
        assertEquals(List.of("molyev,"), rule.transform("molev,", "ev,"));
    }

    public void testSuffixRuleRejectsAnAlternativeAfterAProhibitedPrecedingLetter() {
        var rule = new AuthorUtils.Resolution(new String[] {"ev,", "yev,"}, "", "r");
        assertEquals(List.of(), rule.transform("drev,", "ev,"));
    }

    public void testConditionalSuffixRuleRequiresMoreThanOnePrefixCharacter() {
        var rule = new AuthorUtils.Resolution(new String[] {"ev,", "yev,"}, "", "r");
        assertEquals(List.of(), rule.transform("lev,", "ev,"));
    }

    public void testTransliterate() {
        check("MÜLLER, BILL", "MULLER, BILL", "MUELLER, BILL");
        check("GÓMEZ, HECTOR Q", "GOMEZ, HECTOR Q");
        check("guer\u00E7o, r", "guerco, r"); // guerço,
    }

    public void testRussianNameTransliterationPreservesGivenNameBoundaries() {
        ArrayList<String> variants = AuthorUtils.getAsciiTransliteratedVariants("krivodubski, v a");

        assertTrue(variants.toString(), variants.contains("krivodubskij, v a"));
        assertTrue(variants.toString(), variants.contains("krivodubskii, v a"));
        assertFalse(variants.contains("krivodubskij, va"));
    }

    public void testRussianShortSuffixTerminalsResolveIndependently() {
        assertEquals(Set.of("iev,", "yev,", "jev,"), AuthorUtils.transliterateRussianName("ev,"));
        assertEquals(Set.of("ev,", "yev,", "jev,"), AuthorUtils.transliterateRussianName("iev,"));
    }

    public void testRussianAlternativesRequireAnAllowedPrecedingLetter() {
        assertEquals(Set.of("ariia,", "ariya,"), AuthorUtils.transliterateRussianName("aria,"));
        assertEquals(Set.of(), AuthorUtils.transliterateRussianName("amia,"));
    }

    public void testRussianSuffixGuardLeavesSingleLetterStemsUnexpanded() {
        assertEquals(Set.of(), AuthorUtils.transliterateRussianName("Bia, Lee"));
        assertEquals(
                Set.of("briia, lee", "briya, lee"),
                AuthorUtils.transliterateRussianName("Bria, Lee"));
    }

    public void testRussianAlternativesDoNotEmitASpacingOnlyVariant() {
        assertEquals(
                Set.of("iev, lee", "yev, lee", "jev, lee"),
                AuthorUtils.transliterateRussianName("Ev,Lee"));
    }

    public void testRussianSuffixResolutionNormalizesInputBeforeTransliteration() {
        assertEquals(
                Set.of("anaiev, z", "anayev, z", "anajev, z"),
                Set.copyOf(AuthorUtils.getAsciiTransliteratedVariants("ANAEV, Z")));
    }

    public void testRussian() {

        // must work in any direction
        check("krivodubski, v", "krivodubskii, v", "krivodubskij, v", "krivodubskiy, v", "krivodubskyi, v");
        check("krivodubskij, v", "krivodubskii, v", "krivodubski, v", "krivodubskiy, v", "krivodubskyi, v");
        check("krivodubskiy, v", "krivodubski, v", "krivodubskii, v", "krivodubskij, v", "krivodubskyi, v");
        check("krivodubskyi, v", "krivodubskii, v", "krivodubskij, v", "krivodubskiy, v", "krivodubski, v");

        // suffix -ki wont be matched because it is not preceded by selected consonant
        check("peki, v");

        // this one is
        check("pelki, v", "pelkii, v", "pelkij, v", "pelkiy, v", "pelkyi, v");

        // similar (but different suffixes)
        check("anajev, z", "anayev, z", "anaiev, z", "anaev, z");
        check("anaev, z", "anayev, z", "anaiev, z", "anajev, z");

        check("tarzjan,", "tarzian,", "tarzyan,");
        check("tarzyan,", "tarzian,", "tarzjan,");

        check("tarjan,");
        check("taryan,");

        check("fookaya,", "fookaja,", "fookaia,");

        // woman's surname
        check("sarnieva,", "sarneva,", "sarnjeva,", "sarnyeva,");
        check("sarneva,", "sarnjeva,", "sarnyeva,", "sarnieva,");

        //old pattern: looks wrong, because k is preceded by o
        //check("FOOKI, BAR", "FOOKYI, BAR", "FOOKII, BAR", "FOOKY, BAR", "FOOKIY, BAR", "FOOKIJ, BAR");
        //what we do now:
        check("fooki,");


        // first names
        check("gagarin, yuri", "gagarin, iuri");
        check("gagarin, iuri", "gagarin, yuri");

        // german modifications
        check("foo, BÄR", "foo, BAER", "foo, BAR");

        // long 'E -> E, IE, YE (seem wrong still)
        check("f'edorov", "fedorov,", "fiedorov,", "fyedorov,");
    }


    private void check(String a, String... expected) {
        ArrayList<String> actual = AuthorUtils.getAsciiTransliteratedVariants(a);

        Arrays.sort(expected);

        String[] ac = new String[actual.size()];
        actual.toArray(ac);
        Arrays.sort(ac);

//		 System.out.println(a);
//		 System.out.println(Arrays.asList(expected));
//		 System.out.println(Arrays.asList(ac));

        assertEquals(Arrays.asList(expected), Arrays.asList(ac));

    }

}
