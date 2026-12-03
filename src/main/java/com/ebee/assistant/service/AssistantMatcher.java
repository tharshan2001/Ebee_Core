package com.ebee.assistant.service;

import com.ebee.assistant.model.CatalogEntry;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Matches a typed question to catalogue entries by plain word rules. No model is involved. */
@Component
public class AssistantMatcher {

    /** Words that say nothing about which page or workflow is meant. */
    private static final Set<String> FILLER = Set.of(
            "a", "an", "the", "i", "we", "me", "my", "our", "us", "you", "to", "of", "for", "in", "on", "at", "is",
            "are", "do", "doe", "can", "could", "would", "should", "please", "and", "or", "it", "this", "that",
            "how", "where", "what", "which", "who", "when", "show", "find", "open", "go", "take", "see", "view",
            "page", "screen", "get", "want", "need", "there", "with", "from", "work", "explain", "step", "process");

    private static final Pattern WANTS_STEPS =
            Pattern.compile("\\b(how|explain|steps?|process|guide|workflow|procedure)\\b");
    private static final Pattern WANTS_PAGE =
            Pattern.compile("\\b(where|open|go to|take me|page|screen|show)\\b");

    /** Enough to prefer a guide for "how" questions and a page for "where" questions. */
    private static final int TYPE_BOOST = 15;

    public record Match(CatalogEntry entry, int score) {
    }

    /** Entries that share a keyword or title word with the question, best first. */
    public List<Match> rank(String text, Collection<CatalogEntry> entries) {
        String question = text.toLowerCase(Locale.ROOT);
        Set<String> words = words(question);
        if (words.isEmpty()) {
            return List.of();
        }
        boolean wantsSteps = WANTS_STEPS.matcher(question).find();
        boolean wantsPage = !wantsSteps && WANTS_PAGE.matcher(question).find();

        List<Match> matches = new ArrayList<>();
        for (CatalogEntry entry : entries) {
            int score = score(entry, words);
            if (score == 0) {
                continue;
            }
            boolean guide = entry.type() == CatalogEntry.Type.GUIDE;
            if ((wantsSteps && guide) || (wantsPage && !guide)) {
                score += TYPE_BOOST;
            }
            matches.add(new Match(entry, score));
        }
        matches.sort(Comparator.comparingInt(Match::score).reversed());
        return matches;
    }

    /** The best matching keyword counts most (longer phrases more), with a little for each title word. */
    private int score(CatalogEntry entry, Set<String> words) {
        int best = 0;
        int extra = 0;
        for (String keyword : entry.keywords()) {
            Set<String> needed = words(keyword.toLowerCase(Locale.ROOT));
            if (!needed.isEmpty() && words.containsAll(needed)) {
                int value = 10 * needed.size();
                extra += best > 0 ? 1 : 0;
                best = Math.max(best, value);
            }
        }
        for (String titleWord : words(entry.title().toLowerCase(Locale.ROOT))) {
            if (words.contains(titleWord)) {
                extra += 2;
            }
        }
        return best + extra;
    }

    private Set<String> words(String text) {
        Set<String> words = new LinkedHashSet<>();
        Arrays.stream(text.split("[^a-z0-9]+"))
                .filter(w -> !w.isEmpty())
                .map(AssistantMatcher::singular)
                .filter(w -> !FILLER.contains(w))
                .forEach(words::add);
        return words;
    }

    private static String singular(String word) {
        if (word.length() > 4 && word.endsWith("ies")) {
            return word.substring(0, word.length() - 3) + "y";
        }
        if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }
}
