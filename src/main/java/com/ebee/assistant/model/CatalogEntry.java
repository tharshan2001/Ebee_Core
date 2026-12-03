package com.ebee.assistant.model;

import java.util.List;

/**
 * One thing Mr. Buzz can offer: an admin page, a written workflow guide, a live answer from Ebee data, something to prepare for approval, or a form to fill in.
 *
 * @param route    admin route that the entry opens
 * @param summary  one line saying what it is for
 * @param keywords phrases people use when they mean this
 * @param about    everyday descriptions of when someone needs this, in their words; searched, never shown
 * @param steps    guide steps; empty for a page
 * @param note     extra line under a guide; may be null
 * @param related  ids of entries worth suggesting next
 */
public record CatalogEntry(
        String id,
        Type type,
        String title,
        String route,
        String summary,
        Audience audience,
        List<String> keywords,
        List<String> about,
        List<String> steps,
        String note,
        List<String> related) {

    public enum Type { PAGE, GUIDE, DATA, ACTION, FORM }

    /** True for entries that begin adding something, by conversation or by a form. */
    public boolean adds() {
        return type == Type.ACTION || type == Type.FORM;
    }
}
