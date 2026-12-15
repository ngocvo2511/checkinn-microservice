package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.VietnameseParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Phase 10 step 1, opt-in ({@code -Dphase10.regexCount=<regex-inventory TSV>}): counts, for every inventoried regex whose input
 * is the user's sentence, how many user turns of the existing harness datasets (and, apart, of the phase 10 datasets) it
 * matches. Offline and read-only: no production code changes, no model. The sentence is approximated the way the parser
 * sees it ({@link VietnameseParser#normalize}, trailing punctuation removed; raw rows: lower case NFC). Rows reading an
 * intermediate text (input "internal") are counted on that same approximation and flagged as such; rows reading a model
 * span or non-user data are not measurable here. Writes {@code target/phase10/regex-counts.tsv}.
 */
class Phase10RegexCountTest {
    static final List<String> PHASE10 = List.of("advanced-dev-v1", "advanced-holdout-v1");

    @Test void countRegexMatchesOnDatasetSentences() throws Exception {
        String inventory = System.getProperty("phase10.regexCount");
        Assumptions.assumeTrue(inventory != null && !inventory.isBlank(), "phase10.regexCount not set: count not requested");
        var older = new LinkedHashSet<String>(); var phase10 = new LinkedHashSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES)
            for (var c : HybridLiveEvaluation.Datasets.load(name).cases())
                for (var t : c.turns()) if (t.user() != null) (PHASE10.contains(name) ? phase10 : older).add(t.user());
        var out = new StringBuilder("id\tmeasured\tmatchKind\told\tphase10\n");
        out.append("#sentences\t-\t-\t").append(older.size()).append('\t').append(phase10.size()).append('\n');
        var lines = Files.readAllLines(Path.of(inventory), StandardCharsets.UTF_8);
        var header = List.of(lines.get(0).split("\t", -1));
        int id = header.indexOf("id"), kind = header.indexOf("kind"), input = header.indexOf("input"), regex = header.indexOf("regex");
        for (String line : lines.subList(1, lines.size())) {
            var f = line.split("\t", -1);
            String in = f[input];
            if (!Set.of("sentence", "internal", "raw").contains(in)) { out.append(f[id]).append("\tNOT_MEASURABLE_").append(in.toUpperCase(Locale.ROOT)).append("\t-\t-\t-\n"); continue; }
            String text = javaLiterals(f[regex]);
            if (text == null) { out.append(f[id]).append("\tNOT_RESOLVED\t-\t-\t-\n"); continue; }
            Pattern pattern;
            try { pattern = Pattern.compile(text); } catch (RuntimeException e) { out.append(f[id]).append("\tNOT_COMPILABLE\t-\t-\t-\n"); continue; }
            boolean whole = f[kind].contains("matches"); // the match() helpers return a Matcher that callers use with find()
            boolean raw = in.equals("raw");
            out.append(f[id]).append('\t').append(in.equals("internal") ? "APPROXIMATE" : "YES").append('\t').append(whole ? "matches" : "find")
                    .append('\t').append(count(pattern, older, whole, raw)).append('\t').append(count(pattern, phase10, whole, raw)).append('\n');
        }
        var target = Path.of("target/phase10/regex-counts.tsv");
        Files.createDirectories(target.getParent());
        Files.writeString(target, out.toString(), StandardCharsets.UTF_8);
    }

    static int count(Pattern pattern, Collection<String> sentences, boolean whole, boolean raw) {
        int n = 0;
        for (String s : sentences) {
            String text = raw ? Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFC)
                    : VietnameseParser.normalize(s).replaceAll("[.?!]+$", "").trim();
            var m = pattern.matcher(text);
            if (whole ? m.matches() : m.find()) n++;
        }
        return n;
    }

    /** One Java string literal, or literals joined by {@code +}; anything else (a constant, a call) is not resolvable here. */
    static String javaLiterals(String source) {
        var out = new StringBuilder(); int i = 0; String s = source.strip(); boolean any = false;
        while (i < s.length()) {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
            if (i >= s.length()) break;
            if (any) { if (s.charAt(i) != '+') return null; i++; while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
            if (i >= s.length() || s.charAt(i) != '"') return null;
            i++;
            while (true) {
                if (i >= s.length()) return null;
                char c = s.charAt(i++);
                if (c == '"') break;
                if (c != '\\') { out.append(c); continue; }
                char e = s.charAt(i++);
                switch (e) {
                    case 'n' -> out.append('\n'); case 't' -> out.append('\t'); case 'r' -> out.append('\r');
                    case '"' -> out.append('"'); case '\'' -> out.append('\''); case '\\' -> out.append('\\');
                    case 'u' -> { out.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; }
                    default -> { return null; }
                }
            }
            any = true;
        }
        return any ? out.toString() : null;
    }
}
