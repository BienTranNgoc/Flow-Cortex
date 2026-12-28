package com.flowcortex.film.application;

import java.util.List;
import java.util.UUID;

/**
 * A film was deleted for good, so its pictures go back to expiry, and so does the member's own music, whose id is among
 * them. Published in the purge's transaction.
 */
public record FilmPicturesUnused(UUID filmId, List<UUID> pictureIds) {
}
