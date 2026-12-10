package com.ebee.common.live;

import java.util.UUID;

/**
 * An entity whose saves the admin hears about. Annotate it with
 * {@code @EntityListeners(LiveFeedListener.class)} as well.
 */
public interface LiveFeed {

    UUID getId();

    String liveTopic();
}
