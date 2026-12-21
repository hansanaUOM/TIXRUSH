package com.tixrush.tixrush_backend.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * T026: provisioning a new {@link InventoryPool} (no database). The MySQL CHECK constraints behind the same rules are
 * proven in {@code InventoryPoolRepositoryIT}.
 */
class InventoryPoolTest {

    private static final Instant NOW = Instant.parse("2026-12-21T08:00:00.123456789Z");

    @ParameterizedTest
    @EnumSource(InventorySourceType.class)
    void newPoolIsActiveWithTheWholeSellableQuantityAvailable(InventorySourceType sourceType) {
        InventoryPool pool = new InventoryPool(sourceType, 42L, 100, NOW);

        assertThat(pool.getId()).isNull();
        assertThat(pool.getSourceType()).isEqualTo(sourceType);
        assertThat(pool.getSourceId()).isEqualTo(42L);
        assertThat(pool.getTotalQuantity()).isEqualTo(100);
        assertThat(pool.getAvailableQuantity()).isEqualTo(100);
        assertThat(pool.getHeldQuantity()).isZero();
        assertThat(pool.getSoldQuantity()).isZero();
        assertThat(pool.getStatus()).isEqualTo(InventoryPoolStatus.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 7, 50, Integer.MAX_VALUE})
    void newPoolSatisfiesTheInventoryInvariant(int sellableQuantity) {
        InventoryPool pool = new InventoryPool(InventorySourceType.SALE_PRODUCT, 1L, sellableQuantity, NOW);

        assertThat((long) pool.getAvailableQuantity() + pool.getHeldQuantity() + pool.getSoldQuantity())
                .isEqualTo(pool.getTotalQuantity());
        assertThat(pool.getAvailableQuantity()).isNotNegative();
        assertThat(pool.getHeldQuantity()).isNotNegative();
        assertThat(pool.getSoldQuantity()).isNotNegative();
        assertThat(pool.getTotalQuantity()).isEqualTo(sellableQuantity);
    }

    @Test
    void timestampsAreTruncatedToMicrosecondsAndEqualAtCreation() {
        InventoryPool pool = new InventoryPool(InventorySourceType.TICKET_CATEGORY, 1L, 1, NOW);

        assertThat(pool.getCreatedAt()).isEqualTo(Instant.parse("2026-12-21T08:00:00.123456Z"));
        assertThat(pool.getUpdatedAt()).isEqualTo(pool.getCreatedAt());
    }

    @Test
    void sourceTypeIsRequired() {
        assertThatThrownBy(() -> new InventoryPool(null, 1L, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("sourceType must not be null");
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, Long.MIN_VALUE})
    void sourceIdMustBePositive(long sourceId) {
        assertThatThrownBy(() -> new InventoryPool(InventorySourceType.TICKET_CATEGORY, sourceId, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("sourceId must be positive");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void sellableQuantityMustBePositive(int sellableQuantity) {
        assertThatThrownBy(() -> new InventoryPool(InventorySourceType.SALE_PRODUCT, 1L, sellableQuantity, NOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("sellableQuantity must be positive");
    }

    @Test
    void nowIsRequired() {
        assertThatThrownBy(() -> new InventoryPool(InventorySourceType.SALE_PRODUCT, 1L, 1, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("now must not be null");
    }

    @Test
    void hasNoPublicMutatorsBecauseCountersChangeOnlyThroughConditionalUpdates() {
        // D-13/T031: counters move only via single conditional UPDATEs; the entity must not offer a way around them.
        assertThat(Arrays.stream(InventoryPool.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .map(Method::getName))
                .allMatch(name -> name.startsWith("get") || name.equals("toString"));
    }

    @Test
    void enumConstantsAreExactlyTheValuesTheDatabaseAccepts() {
        // Stored by name; ck_inventory_pools_source_type / ck_inventory_pools_status accept exactly these values.
        assertThat(InventorySourceType.values()).extracting(Enum::name)
                .containsExactly("TICKET_CATEGORY", "SALE_PRODUCT");
        assertThat(InventoryPoolStatus.values()).extracting(Enum::name).containsExactly("ACTIVE", "CLOSED");
        assertThat(InventorySourceType.TICKET_CATEGORY.name()).hasSizeLessThanOrEqualTo(20);
    }

    @Test
    void unknownEnumNamesAreRejected() {
        assertThatThrownBy(() -> InventoryPoolStatus.valueOf("ACTIVE ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InventoryPoolStatus.valueOf("active")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InventorySourceType.valueOf("EVENT")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toStringShowsOnlyIdentityAndStatus() {
        assertThat(new InventoryPool(InventorySourceType.SALE_PRODUCT, 9L, 3, NOW))
                .hasToString("InventoryPool[id=null, source=SALE_PRODUCT:9, status=ACTIVE]");
    }
}
