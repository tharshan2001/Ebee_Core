package com.ebee.assistant.model;

/** Who may be shown a page or guide. */
public enum Audience {
    ADMIN, SUPER_ADMIN;

    public boolean allows(boolean superAdmin) {
        return this == ADMIN || superAdmin;
    }
}
