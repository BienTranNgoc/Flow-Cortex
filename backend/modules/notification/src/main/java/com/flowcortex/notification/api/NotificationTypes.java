package com.flowcortex.notification.api;

/** Types a member can switch off on their own, besides switching every in-app notification off. */
public final class NotificationTypes {

    /** Someone followed the member; the choice is {@code newFollower} on the preferences route. */
    public static final String NEW_FOLLOWER = "new_follower";

    private NotificationTypes() {
    }
}
