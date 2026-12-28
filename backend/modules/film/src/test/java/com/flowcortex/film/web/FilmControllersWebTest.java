package com.flowcortex.film.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowcortex.film.application.FilmActions;
import com.flowcortex.film.application.FilmLibrary;
import com.flowcortex.film.application.FilmPrices;
import com.flowcortex.film.application.FilmSamples;
import com.flowcortex.film.application.FilmService;
import com.flowcortex.film.application.FilmStart;
import com.flowcortex.film.application.FilmView;
import com.flowcortex.film.application.FilmViews;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.PeopleConsent;
import com.flowcortex.film.infrastructure.FilmStore;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

class FilmControllersWebTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID FILM_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ITEM_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID SCENE_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final Instant CONFIRMED_AT = Instant.parse("2026-12-28T08:00:00Z");

    private static HandlerMethodArgumentResolver jwtResolver(UUID subject) {
        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject(subject.toString())
                .build();
        return new HandlerMethodArgumentResolver() {
            @Override
            public boolean supportsParameter(MethodParameter parameter) {
                return parameter.hasParameterAnnotation(AuthenticationPrincipal.class)
                        && Jwt.class.isAssignableFrom(parameter.getParameterType());
            }

            @Override
            public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                    NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                return jwt;
            }
        };
    }

    private static FilmView sampleFilmView() {
        return new FilmView(FILM_ID, "Đèn", FilmSituation.Status.STORYBOARD, null, "3d", "16:9", List.of(), 11,
                List.of(), List.of(), List.of(), new FilmView.Progress(6, 6, 0, 2), 0L, 40L, 30L, 10L, 100L, 20L,
                List.of(), null, false, List.of(), null);
    }

    @Test
    void filmControllerDelegatesAllMemberRoutesAndClampsListLimit() throws Exception {
        FilmService films = mock(FilmService.class);
        FilmActions actions = mock(FilmActions.class);
        FilmViews views = mock(FilmViews.class);
        FilmLibrary library = mock(FilmLibrary.class);

        Film.Content content = new Films().content();
        FilmView view = sampleFilmView();
        when(films.get(OWNER_ID, FILM_ID)).thenReturn(content);
        when(views.of(content)).thenReturn(view);
        when(library.newest(OWNER_ID, 24)).thenReturn(List.of(
                new FilmLibrary.Card(FILM_ID, "Đèn", FilmSituation.Status.STORYBOARD, null, 0, 2)));
        when(library.newest(OWNER_ID, 1)).thenReturn(List.of());
        when(films.start(eq(OWNER_ID), any(FilmStart.class))).thenReturn(new FilmService.Started(FILM_ID, true));
        when(films.estimate(OWNER_ID)).thenReturn(new FilmPrices.Estimate(50L, 80L, 4L));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new FilmController(films, actions, views, library))
                .setCustomArgumentResolvers(jwtResolver(OWNER_ID))
                .build();

        mvc.perform(get("/api/v1/films").param("limit", "99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.films[0].id").value(FILM_ID.toString()));
        verify(library).newest(OWNER_ID, 24);

        mvc.perform(get("/api/v1/films").param("limit", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.films").isArray());
        verify(library).newest(OWNER_ID, 1);

        mvc.perform(patch("/api/v1/films/{id}", FILM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Tên mới\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(FILM_ID.toString()));
        verify(library).rename(OWNER_ID, FILM_ID, "Tên mới");

        mvc.perform(delete("/api/v1/films/{id}", FILM_ID))
                .andExpect(status().isNoContent());
        verify(library).delete(OWNER_ID, FILM_ID);

        mvc.perform(post("/api/v1/films")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestKey\":\"k1\",\"story\":\"A story\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(FILM_ID.toString()));

        mvc.perform(get("/api/v1/films/estimate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expectedCredits").value(50));

        mvc.perform(get("/api/v1/films/{id}", FILM_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Đèn"));

        mvc.perform(post("/api/v1/films/{id}/storyboard", FILM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credits\":12}"))
                .andExpect(status().isAccepted());
        verify(actions).storyboard(OWNER_ID, FILM_ID, 12L);

        mvc.perform(post("/api/v1/films/{id}/shoot", FILM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credits\":40}"))
                .andExpect(status().isAccepted());
        verify(actions).shoot(OWNER_ID, FILM_ID, 40L);

        mvc.perform(post("/api/v1/films/{id}/resume", FILM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credits\":20}"))
                .andExpect(status().isAccepted());
        verify(actions).resume(OWNER_ID, FILM_ID, 20L);

        mvc.perform(post("/api/v1/films/{id}/scenes/reshoot", FILM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sceneIds\":[\"" + SCENE_ID + "\"],\"credits\":15}"))
                .andExpect(status().isAccepted());
        verify(actions).reshoot(OWNER_ID, FILM_ID, List.of(SCENE_ID), 15L);

        mvc.perform(post("/api/v1/films/{id}/items/{itemId}/redo", FILM_ID, ITEM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"PICTURE\",\"note\":\"brighter\",\"after\":1,\"credits\":5}"))
                .andExpect(status().isAccepted());
        verify(actions).redo(OWNER_ID, FILM_ID, ITEM_ID, FilmActions.Redone.PICTURE, "brighter", 1, 5L);

        mvc.perform(post("/api/v1/films/{id}/looks", FILM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectId\":\"" + ITEM_ID + "\",\"change\":\"red coat\",\"after\":1,\"credits\":8}"))
                .andExpect(status().isAccepted());
        verify(actions).look(OWNER_ID, FILM_ID, ITEM_ID, "red coat", 1, 8L);

        mvc.perform(put("/api/v1/films/{id}/lines/{lineId}", FILM_ID, ITEM_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"words\":\"Xin chào\",\"after\":1,\"credits\":2}"))
                .andExpect(status().isAccepted());
        verify(actions).rewrite(OWNER_ID, FILM_ID, ITEM_ID, "Xin chào", 1, 2L);

        mvc.perform(put("/api/v1/films/{id}/speakers/{who}/voice", FILM_ID, "narrator")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"voice\":\"v2\",\"credits\":6}"))
                .andExpect(status().isAccepted());
        verify(actions).voice(OWNER_ID, FILM_ID, "narrator", "v2", 6L);
    }

    @Test
    void sampleAndAdminControllersDelegateAndSetNoStoreHeaderOnConfirmation() throws Exception {
        FilmSamples samples = mock(FilmSamples.class);
        FilmService films = mock(FilmService.class);

        FilmSamples.Card card = new FilmSamples.Card(FILM_ID, "Mẫu", "3d", 11, "https://cdn.example/s.png");
        FilmSamples.Sample sample = new FilmSamples.Sample(
                FILM_ID, "Mẫu", "Story", "3d", "16:9",
                List.of(new FilmSamples.Entry(ITEM_ID, "Na", null)),
                List.of(new FilmSamples.Entry(SCENE_ID, "Sân", null)),
                List.of(new FilmSamples.Scene(1, 5, "summary", null, List.of(new FilmSamples.Line("Na", "Dạ.")))),
                new FilmSamples.Video("https://cdn.example/video.mp4", 11_000));
        when(samples.list()).thenReturn(List.of(card));
        when(samples.get(FILM_ID)).thenReturn(sample);

        UUID pictureId = UUID.randomUUID();
        when(films.confirmation(FILM_ID)).thenReturn(new FilmStore.Confirmed(
                FILM_ID, OWNER_ID, CONFIRMED_AT,
                new Film.Confirmation(PeopleConsent.EN.language(), PeopleConsent.EN.text(), List.of(pictureId))));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                        new FilmSampleController(samples),
                        new AdminFilmSampleController(samples),
                        new AdminFilmConfirmationController(films))
                .setCustomArgumentResolvers(jwtResolver(OWNER_ID))
                .build();

        mvc.perform(get("/api/v1/films/samples"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.samples[0].id").value(FILM_ID.toString()));

        mvc.perform(get("/api/v1/films/samples/{id}", FILM_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.film.playUrl").value("https://cdn.example/video.mp4"));

        mvc.perform(put("/api/v1/admin/films/{id}/sample", FILM_ID))
                .andExpect(status().isNoContent());
        verify(samples).mark(OWNER_ID, FILM_ID);

        mvc.perform(delete("/api/v1/admin/films/{id}/sample", FILM_ID))
                .andExpect(status().isNoContent());
        verify(samples).unmark(FILM_ID);

        mvc.perform(get("/api/v1/admin/films/{id}/people-confirmation", FILM_ID))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.filmId").value(FILM_ID.toString()))
                .andExpect(jsonPath("$.ownerId").value(OWNER_ID.toString()))
                .andExpect(jsonPath("$.language").value("en"))
                .andExpect(jsonPath("$.pictureIds[0]").value(pictureId.toString()));
        assertThat(sample.scenes()).hasSize(1);
    }
}
