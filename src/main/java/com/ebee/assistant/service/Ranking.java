package com.ebee.assistant.service;

import com.ebee.assistant.model.CatalogEntry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * What to do with the retrieved entries. Meaning alone often ranks the right entry second or third, so the kind of
 * question counts too, and when that still leaves doubt the person is asked rather than guessed for.
 */
final class Ranking {

    /** Below this, nothing is close enough even to ask about. */
    static final double OFFER_FROM = 0.45;
    /** From here a match that suits the question, or stands well ahead, is simply shown. */
    static final double SHOW_FROM = 0.5;
    /** From here a match is shown whatever else was found. */
    private static final double CERTAIN = 0.65;
    private static final double CLEARLY_AHEAD = 0.1;
    /** What an entry gains by being the kind of thing asked for. */
    private static final double SUITS = 0.08;
    /** How far below a page its live figures may score and still be shown instead of it. */
    private static final double NEARLY_AS_GOOD = 0.05;
    private static final int OFFERED = 3;

    private static final Pattern FIGURES = Pattern.compile(
            "\\b(how (much|many)|which|who (owes|should)|do (i|we) have|are (there|any)|is anything|anything|any"
                    + "|what (stock|products?|items?|goods)|today'?s|this (week|month|year)|right now)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOW = Pattern.compile("^\\W*(how|where|can i|can we)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOING = Pattern.compile(
            "^\\W*(?:(?:please|pls|can you|could you|help me|let'?s|i wanna|i(?: would|'d)? ?(?:want|need|like)(?: to)?)\\s+)*"
                    + "(add|create|register|log|record|save|put in|order|buy|prepare|enter|new (product|item|customer"
                    + "|shop|supplier|vendor|expense))\\b"
                    + "|\\b(add|save|register) (their|these|the|his|her) details\\b", Pattern.CASE_INSENSITIVE);

    enum Intent { FIGURES, HOW, DOING, OTHER }

    /** One entry to show or start, several to ask about, or neither: then Mr. Buzz just talks. */
    record Decision(CatalogEntry show, List<CatalogEntry> offer) {

        static final Decision TALK = new Decision(null, List.of());
    }

    private Ranking() {
    }

    static Intent intent(String message) {
        if (DOING.matcher(message).find()) {
            return Intent.DOING;
        }
        // "How much" and "how many" ask for figures, so they are looked for before "how".
        if (FIGURES.matcher(message).find()) {
            return Intent.FIGURES;
        }
        return HOW.matcher(message).find() ? Intent.HOW : Intent.OTHER;
    }

    static Decision decide(String message, List<KnowledgeIndex.Hit> hits) {
        if (hits.isEmpty()) {
            return Decision.TALK;
        }
        Intent intent = intent(message);
        List<KnowledgeIndex.Hit> ranked = hits.stream()
                .sorted(Comparator.comparingDouble((KnowledgeIndex.Hit hit) -> weight(hit, intent)).reversed())
                .toList();
        KnowledgeIndex.Hit best = ranked.get(0);
        CatalogEntry entry = preferred(ranked);
        boolean suits = suits(best.entry(), intent);
        if (best.entry().type() == CatalogEntry.Type.ACTION) {
            // A task takes over the conversation, so it starts only when doing something was clearly asked.
            if (intent == Intent.DOING) {
                return new Decision(entry, List.of());
            }
        } else if (best.score() >= CERTAIN
                || (best.score() >= SHOW_FROM && (suits || ahead(ranked, intent)))) {
            return new Decision(entry, List.of());
        }
        if (best.score() < OFFER_FROM) {
            return Decision.TALK;
        }
        return new Decision(null, choices(ranked));
    }

    /** When a page ranks first, its live figures or its guide say more, if either was also retrieved. */
    static CatalogEntry preferred(List<KnowledgeIndex.Hit> hits) {
        CatalogEntry top = hits.get(0).entry();
        if (top.type() != CatalogEntry.Type.PAGE) {
            return top;
        }
        return hits.stream()
                .filter(hit -> hit.score() >= hits.get(0).score() - NEARLY_AS_GOOD)
                .map(KnowledgeIndex.Hit::entry)
                .filter(entry -> entry.type() == CatalogEntry.Type.DATA && entry.related().contains(top.id()))
                .findFirst()
                .orElseGet(() -> hits.stream()
                        .map(KnowledgeIndex.Hit::entry)
                        .filter(entry -> entry.type() == CatalogEntry.Type.GUIDE && top.related().contains(entry.id()))
                        .findFirst()
                        .orElse(top));
    }

    private static boolean suits(CatalogEntry entry, Intent intent) {
        return switch (intent) {
            case FIGURES -> entry.type() == CatalogEntry.Type.DATA;
            case HOW -> entry.type() == CatalogEntry.Type.GUIDE;
            case DOING -> entry.type() == CatalogEntry.Type.ACTION;
            case OTHER -> false;
        };
    }

    private static double weight(KnowledgeIndex.Hit hit, Intent intent) {
        return hit.score() + (suits(hit.entry(), intent) ? SUITS : 0);
    }

    private static boolean ahead(List<KnowledgeIndex.Hit> ranked, Intent intent) {
        CatalogEntry best = ranked.get(0).entry();
        return ranked.stream().skip(1)
                // A page and its own guide or figures are the same answer, not rivals.
                .filter(hit -> !best.related().contains(hit.entry().id()) && !hit.entry().related().contains(best.id()))
                .findFirst()
                .map(rival -> weight(ranked.get(0), intent) - weight(rival, intent) >= CLEARLY_AHEAD)
                .orElse(true);
    }

    /** The first few worth asking about; a page is left out when its own guide is already offered. */
    private static List<CatalogEntry> choices(List<KnowledgeIndex.Hit> ranked) {
        List<CatalogEntry> chosen = new ArrayList<>();
        for (KnowledgeIndex.Hit hit : ranked) {
            CatalogEntry entry = hit.entry();
            boolean repeats = chosen.stream().anyMatch(other -> other.title().equalsIgnoreCase(entry.title())
                    || (entry.type() == CatalogEntry.Type.PAGE && other.related().contains(entry.id())));
            if (!repeats && chosen.size() < OFFERED) {
                chosen.add(entry);
            }
        }
        return chosen;
    }
}
