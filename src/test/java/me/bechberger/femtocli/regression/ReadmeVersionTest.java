package me.bechberger.femtocli.regression;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The README dependency snippets show the version of the pom: release.py updates both, this catches drift. */
class ReadmeVersionTest {
    private static final Pattern SNIPPET =
            Pattern.compile("<artifactId>femtocli(?:-minimal)?</artifactId>\\s*<version>([^<]+)</version>");

    @Test
    void readmeDependencySnippetsShowThePomVersion() throws Exception {
        String pom = Files.readString(Path.of("pom.xml"));
        Matcher p = Pattern.compile("<artifactId>femtocli</artifactId>\\s*<version>([^<]+)</version>").matcher(pom);
        org.junit.jupiter.api.Assertions.assertTrue(p.find(), "pom.xml has no femtocli version");
        List<String> shown = new ArrayList<>();
        Matcher m = SNIPPET.matcher(Files.readString(Path.of("README.md")));
        while (m.find()) {
            shown.add(m.group(1));
        }
        assertFalse(shown.isEmpty(), "README.md has no femtocli dependency snippet");
        for (String v : shown) {
            assertEquals(p.group(1), v, "README.md dependency snippet and pom.xml disagree; release.py updates both");
        }
    }
}
