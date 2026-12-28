package com.flowcortex.entity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.SpaceAssetFile;
import com.flowcortex.asset.api.SpaceAssets;
import com.flowcortex.entity.api.SavedCharacters.SavedCharacter;
import com.flowcortex.entity.infrastructure.EntityStore;
import com.flowcortex.entity.infrastructure.EntityStore.EntityRow;
import com.flowcortex.entity.infrastructure.EntityStore.PartRow;
import com.flowcortex.space.api.PersonalSpaces;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SavedCharactersImplTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID SPACE = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();
    private static final UUID PORTRAIT = UUID.randomUUID();

    private final EntityStore store = mock(EntityStore.class);
    private final SpaceAssets assets = mock(SpaceAssets.class);
    private final PersonalSpaces spaces = mock(PersonalSpaces.class);
    private final SavedCharactersImpl characters = new SavedCharactersImpl(store, assets, spaces);

    @BeforeEach
    void space() {
        when(spaces.personalSpaceOf(OWNER)).thenReturn(SPACE);
        when(assets.imageFile(SPACE, PORTRAIT)).thenReturn(Optional.of(new SpaceAssetFile("media", "drive/a")));
    }

    private void saved(String kind, Map<String, Object> fields, String role) {
        Instant now = Instant.now();
        when(store.findLive(ID, SPACE)).thenReturn(Optional.of(
                new EntityRow(ID, SPACE, kind, "linh", "Linh", fields, null, 1, OWNER, now, now)));
        when(store.partsOf(List.of(ID))).thenReturn(Map.of(ID, List.of(
                new PartRow(UUID.randomUUID(), UUID.randomUUID(), "style", null, 0, now),
                new PartRow(UUID.randomUUID(), PORTRAIT, role, null, 1, now))));
    }

    @Test
    void aCharacterOfTheOwnersPersonalSpaceComesWithItsPortrait() {
        saved("character", Map.of("description", "Short hair"), "portrait");
        assertThat(characters.find(OWNER, ID))
                .contains(new SavedCharacter("Linh", "Short hair", "media", "drive/a"));

        saved("character", Map.of(), "portrait");
        assertThat(characters.find(OWNER, ID)).get().extracting(SavedCharacter::description).isEqualTo("");
    }

    @Test
    void aPortraitThatIsInTheTrashGivesWayToTheNextAndAloneMakesTheCharacterNotFound() {
        saved("character", Map.of(), "portrait");
        PartRow trashed = new PartRow(UUID.randomUUID(), UUID.randomUUID(), "portrait", null, 0, Instant.now());
        PartRow live = new PartRow(UUID.randomUUID(), PORTRAIT, "portrait", null, 1, Instant.now());
        when(store.partsOf(List.of(ID))).thenReturn(Map.of(ID, List.of(trashed, live)), Map.of(ID, List.of(trashed)));

        assertThat(characters.find(OWNER, ID)).get().extracting(SavedCharacter::portraitKey).isEqualTo("drive/a");
        assertThat(characters.find(OWNER, ID)).isEmpty();
    }

    @Test
    void aCharacterOfAnotherSpaceWithoutAPortraitOrOfAnotherKindIsNotFound() {
        assertThat(characters.find(OWNER, ID)).isEmpty();

        saved("character", Map.of(), "style");
        assertThat(characters.find(OWNER, ID)).isEmpty();

        saved("product", Map.of(), "portrait");
        assertThat(characters.find(OWNER, ID)).isEmpty();
    }
}
