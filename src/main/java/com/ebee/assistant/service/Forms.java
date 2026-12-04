package com.ebee.assistant.service;

import com.ebee.assistant.model.CatalogEntry;

import java.util.Optional;
import java.util.Set;

/**
 * Things the admin app can add through a form in the chat. Mr. Buzz only names the form: the browser fills it in
 * and saves through the same endpoint as the page, with the person's own sign-in, so that endpoint's role and
 * field checks are the ones that apply. Nothing is written from here.
 */
final class Forms {

    private static final Set<String> KNOWN =
            Set.of("product", "supplier", "customer", "expense", "category", "unit", "location");

    private Forms() {
    }

    /** "action-add-product" and "form-add-unit" name the forms "product" and "unit". */
    static Optional<String> of(CatalogEntry entry) {
        String id = entry.id();
        int at = id.indexOf("-add-");
        return entry.adds() && at >= 0 ? Optional.of(id.substring(at + 5)).filter(KNOWN::contains) : Optional.empty();
    }
}
