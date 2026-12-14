package com.ebee.common.port;

/** Hands out links to private files. */
public interface PrivateLinkPort {

    /**
     * A link that expires to the file at {@code storedUrl}, if it is one of ours inside {@code folder};
     * otherwise the address unchanged.
     */
    String linkFor(String storedUrl, String folder);
}
