package com.ebee.common.port;

import java.util.UUID;

/** For entry points outside the security filter (WebSockets), so they refuse the same tokens it does. */
public interface AccessTokenPort {

    /** An unexpired access token of an active user who is not a suspended driver. */
    boolean isUsable(String token);

    /**
     * Whether the device is still signed in. For connections that stay open longer than their token lasts.
     * True without an id: tokens from before sessions were kept carry none.
     */
    boolean isSignedIn(UUID sessionId);
}
