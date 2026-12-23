package com.flowcortex.notification.api;

/**
 * Raises one notification that stands for several events, or replaces it while it grows. Published and delivered like
 * {@link NotificationRequested}. Under an id already stored, a larger {@code size} takes over the text, link and time
 * and makes the notification unread again; the same or a smaller size changes nothing, so a late or repeated delivery
 * cannot bring an older text back.
 *
 * @param notification the text for the whole group; producers reuse its {@code id} for every size of one group
 * @param size         how many events the group stands for, at least 1
 */
public record GroupedNotification(NotificationRequested notification, int size) {

    public GroupedNotification {
        if (notification == null || size < 1) {
            throw new IllegalArgumentException("Invalid notification group");
        }
    }
}
