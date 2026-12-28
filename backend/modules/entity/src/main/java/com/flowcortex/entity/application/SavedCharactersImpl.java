package com.flowcortex.entity.application;

import com.flowcortex.asset.api.SpaceAssetFile;
import com.flowcortex.asset.api.SpaceAssets;
import com.flowcortex.entity.api.SavedCharacters;
import com.flowcortex.entity.domain.EntityKind;
import com.flowcortex.entity.infrastructure.EntityStore;
import com.flowcortex.entity.infrastructure.EntityStore.EntityRow;
import com.flowcortex.space.api.PersonalSpaces;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class SavedCharactersImpl implements SavedCharacters {

    private static final String PORTRAIT = "portrait";
    private static final String DESCRIPTION = "description";

    private final EntityStore store;
    private final SpaceAssets assets;
    private final PersonalSpaces personalSpaces;

    SavedCharactersImpl(EntityStore store, SpaceAssets assets, PersonalSpaces personalSpaces) {
        this.store = store;
        this.assets = assets;
        this.personalSpaces = personalSpaces;
    }

    @Override
    public Optional<SavedCharacter> find(UUID ownerId, UUID id) {
        UUID space = personalSpaces.personalSpaceOf(ownerId);
        return store.findLive(id, space)
                .filter(row -> EntityKind.CHARACTER.wire().equals(row.kind()))
                .flatMap(row -> portrait(space, id).map(file -> character(row, file)));
    }

    private Optional<SpaceAssetFile> portrait(UUID space, UUID id) {
        return store.partsOf(List.of(id)).getOrDefault(id, List.of()).stream()
                .filter(part -> PORTRAIT.equals(part.role()))
                .flatMap(part -> assets.imageFile(space, part.assetId()).stream())
                .findFirst();
    }

    private static SavedCharacter character(EntityRow row, SpaceAssetFile portrait) {
        return new SavedCharacter(row.name(), row.fields().get(DESCRIPTION) instanceof String text ? text : "",
                portrait.bucket(), portrait.objectKey());
    }
}
