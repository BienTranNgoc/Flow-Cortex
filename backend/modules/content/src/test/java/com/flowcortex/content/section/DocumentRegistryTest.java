package com.flowcortex.content.section;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.content.api.ContentDocumentDefinition;
import com.flowcortex.content.api.LocalizedText;
import com.flowcortex.content.api.SectionType;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class DocumentRegistryTest {

    private static final List<SectionType> TYPES = List.of(new RichTextSection(), new MediaSection());

    private static ContentDocumentDefinition def(String slug, String... types) {
        return new ContentDocumentDefinition(slug, new LocalizedText("Tiêu đề", "Title"), List.of(types), false);
    }

    @Test
    void refusesASlugWithUppercaseOrSpaces() {
        assertThatThrownBy(() -> new DocumentRegistry(List.of(def("Bad Slug", "richText")), TYPES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Bad Slug");
        assertThatThrownBy(() -> new DocumentRegistry(List.of(def("Terms", "richText")), TYPES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Terms");
    }

    @Test
    void refusesASlugOver64Characters() {
        String ok = "a".repeat(64);
        String tooLong = "a".repeat(65);
        assertThat(new DocumentRegistry(List.of(def(ok, "richText")), TYPES).find(ok)).isPresent();
        assertThatThrownBy(() -> new DocumentRegistry(List.of(def(tooLong, "richText")), TYPES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(tooLong);
    }

    @Test
    void refusesTwoDefinitionsWithOneSlug() {
        assertThatThrownBy(() -> new DocumentRegistry(
                        List.of(def("terms", "richText"), def("terms", "media")), TYPES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("terms");
    }

    @Test
    void refusesASectionTypeNoBeanRegisters() {
        assertThatThrownBy(() -> new DocumentRegistry(List.of(def("terms", "richText", "carousel")), TYPES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("carousel");
    }

    private static ContentDocumentDefinition counted(String slug, int min, int max) {
        return new ContentDocumentDefinition(
                slug, new LocalizedText("Tiêu đề", "Title"), List.of("richText"), false, min, max);
    }

    @Test
    void refusesASectionCountOutsideZeroTo100() {
        assertThatThrownBy(() -> new DocumentRegistry(List.of(counted("neg-min", -1, 1)), TYPES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("neg-min");
        assertThatThrownBy(() -> new DocumentRegistry(List.of(counted("big-max", 0, 101)), TYPES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("big-max");
        assertThat(new DocumentRegistry(List.of(counted("edges", 0, 100)), TYPES).find("edges")).isPresent();
    }

    @Test
    void refusesMinSectionsAboveMax() {
        assertThatThrownBy(() -> new DocumentRegistry(List.of(counted("inverted", 2, 1)), TYPES))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("inverted");
    }

    @Test
    void findsARegisteredSlugAndNothingElse() {
        DocumentRegistry registry = new DocumentRegistry(List.of(def("terms", "richText")), TYPES);

        assertThat(registry.find("terms")).isPresent();
        assertThat(registry.find("no-such-doc")).isEmpty();
        assertThat(registry.find(null)).isEmpty();
    }

    @Test
    void keepsRegistrationOrder() {
        DocumentRegistry registry = new DocumentRegistry(
                List.of(def("zeta", "richText"), def("alpha", "media"), def("mid", "richText")), TYPES);

        assertThat(registry.all()).extracting(ContentDocumentDefinition::slug).containsExactly("zeta", "alpha", "mid");
    }

    @Test
    void acceptsObjectProviderAndRefusesNullSlug() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ContentDocumentDefinition> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenReturn(Stream.of(def("terms", "richText")));

        DocumentRegistry registry = new DocumentRegistry(provider, TYPES);
        assertThat(registry.find("terms")).isPresent();

        assertThatThrownBy(() -> new DocumentRegistry(List.of(def(null, "richText")), TYPES))
                .isInstanceOf(IllegalStateException.class);
    }
}
