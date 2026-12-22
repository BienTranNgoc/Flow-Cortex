package com.flowcortex.notification.api;

import java.util.Set;

/**
 * Types a member can switch off on their own, besides switching every in-app notification off. Each one is also the
 * name of its column in {@code notification_preference}.
 */
public final class NotificationTypes {

    /** Someone followed the member; the choice is {@code newFollower} on the preferences route. */
    public static final String NEW_FOLLOWER = "new_follower";
    /** Someone replied to the member's post; the choice is {@code postReply}. */
    public static final String POST_REPLY = "post_reply";
    /** Members liked the member's post; the choice is {@code postLike}. */
    public static final String POST_LIKE = "post_like";

    private static final Set<String> WITH_OWN_CHOICE = Set.of(NEW_FOLLOWER, POST_REPLY, POST_LIKE);

    private NotificationTypes() {
    }

    public static boolean hasOwnChoice(String type) {
        return WITH_OWN_CHOICE.contains(type);
    }
}
