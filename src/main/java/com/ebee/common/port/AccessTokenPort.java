package com.ebee.common.port;

/** For entry points outside the security filter (WebSockets), so they refuse the same tokens it does. */
public interface AccessTokenPort {

    /** An unexpired access token of an active user who is not a suspended driver. */
    boolean isUsable(String token);
}
