package com.flowcortex.film.web;

import com.flowcortex.film.application.FilmSamples;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The sample films, for every signed-in member to watch. There is nothing to press on one. */
@RestController
@RequestMapping(path = "/api/v1/films/samples", produces = MediaType.APPLICATION_JSON_VALUE)
class FilmSampleController {

    record FilmSampleList(@Schema(requiredMode = RequiredMode.REQUIRED) List<FilmSamples.Card> samples) {
    }

    private final FilmSamples samples;

    FilmSampleController(FilmSamples samples) {
        this.samples = samples;
    }

    @GetMapping
    @Operation(operationId = "listFilmSamples")
    FilmSampleList list() {
        return new FilmSampleList(samples.list());
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getFilmSample")
    FilmSamples.Sample get(@PathVariable UUID id) {
        return samples.get(id);
    }
}
