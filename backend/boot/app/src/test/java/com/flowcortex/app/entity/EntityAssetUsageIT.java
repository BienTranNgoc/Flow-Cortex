package com.flowcortex.app.entity;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.asset.api.AssetUsage;
import com.flowcortex.asset.api.AssetUser;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Which entities of a space name a library asset, asked through the asset module's port. Every seeded row rolls
 * back.
 */
@Testcontainers
@SpringBootTest
@Transactional
class EntityAssetUsageIT extends AbstractPostgresBootTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AssetUsage usage;

    @Test
    void liveAndTrashedEntitiesBothUseTheirPartAssets() {
        UUID space = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID brand = entity(space, "brand", "nodi", "Nodi", false);
        UUID product = entity(space, "product", "ao-thun", "Áo thun", true);
        part(brand, a1, "logo", 0);
        part(product, a1, "image", 0);

        Map<UUID, List<AssetUser>> users = usage.usersOf(space, List.of(a1, a2));

        assertThat(users).containsOnlyKeys(a1);
        assertThat(users.get(a1)).containsExactly(new AssetUser(brand, "nodi", "Nodi"),
                new AssetUser(product, "ao-thun", "Áo thun"));
    }

    @Test
    void anotherSpacesEntityDoesNotCount() {
        UUID space = UUID.randomUUID();
        UUID asset = UUID.randomUUID();
        UUID foreign = entity(UUID.randomUUID(), "brand", "nodi", "Nodi", false);
        part(foreign, asset, "logo", 0);

        assertThat(usage.usersOf(space, List.of(asset))).isEmpty();
    }

    @Test
    void noIdsIsAnEmptyMap() {
        assertThat(usage.usersOf(UUID.randomUUID(), List.of())).isEmpty();
    }

    private UUID entity(UUID space, String kind, String handle, String name, boolean trashed) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
                INSERT INTO space_entity (id, space_id, kind, handle, name, search_key, version, created_by,
                    created_at, updated_at, deleted_at, deleted_by)
                VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?, ?)""",
                id, space, kind, handle, name, name.toLowerCase(), UUID.randomUUID(), now, now,
                trashed ? now : null, trashed ? UUID.randomUUID() : null);
        return id;
    }

    private void part(UUID entity, UUID asset, String role, int sort) {
        jdbc.update("""
                INSERT INTO space_entity_part (id, entity_id, asset_id, role, sort, created_at)
                VALUES (?, ?, ?, ?, ?, ?)""",
                UUID.randomUUID(), entity, asset, role, sort, Timestamp.from(Instant.now()));
    }
}
