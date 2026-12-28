package com.flowcortex.film.application;

import java.util.List;
import java.util.UUID;

/** A film was deleted for good, so its pictures go back to expiry. Published in the purge's transaction. */
public record FilmPicturesUnused(UUID filmId, List<UUID> pictureIds) {
}
