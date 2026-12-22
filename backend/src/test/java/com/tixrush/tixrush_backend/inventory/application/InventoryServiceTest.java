package com.tixrush.tixrush_backend.inventory.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.sql.SQLIntegrityConstraintViolationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.tixrush.tixrush_backend.inventory.domain.InventoryPool;
import com.tixrush.tixrush_backend.inventory.domain.InventoryPoolStatus;
import com.tixrush.tixrush_backend.inventory.domain.InventorySourceType;
import com.tixrush.tixrush_backend.inventory.infrastructure.InventoryPoolRepository;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

/**
 * T026: {@link InventoryService#createPool} with a mocked repository and a fixed clock. The real insert, the unique
 * key and the race between two creators run against MySQL in {@code InventoryServiceIT}.
 */
class InventoryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-21T09:00:00.000000500Z");

    private final InventoryPoolRepository repository = mock(InventoryPoolRepository.class);
    private final InventoryService service = new InventoryService(repository, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void createsAnActivePoolWithTheSellableQuantityAvailableAndReturnsItsDetails() {
        given(repository.saveAndFlush(any(InventoryPool.class))).willAnswer(invocation -> {
            InventoryPool pool = invocation.getArgument(0);
            ReflectionTestUtils.setField(pool, "id", 31L);
            return pool;
        });

        InventoryPoolDetails details = service.createPool(
                new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 7L, 100));

        assertThat(details).isEqualTo(new InventoryPoolDetails(31L, InventorySourceType.TICKET_CATEGORY, 7L, 100, 100,
                0, 0, InventoryPoolStatus.ACTIVE, Instant.parse("2026-12-21T09:00:00Z"),
                Instant.parse("2026-12-21T09:00:00Z")));
        ArgumentCaptor<InventoryPool> saved = ArgumentCaptor.forClass(InventoryPool.class);
        verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getSourceId()).isEqualTo(7L);
        verifyNoMoreInteractions(repository); // no read-before-insert: the unique key decides
    }

    @Test
    void aViolationOfTheSourceUniqueKeyBecomesInventoryPoolAlreadyExists() {
        given(repository.saveAndFlush(any(InventoryPool.class))).willThrow(duplicate(
                "Duplicate entry 'SALE_PRODUCT-7' for key 'inventory_pools.uk_inventory_pools_source'"));

        assertThatThrownBy(() -> service.createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 5)))
                .isInstanceOfSatisfying(InventoryPoolAlreadyExistsException.class, ex -> {
                    assertThat(ex).isInstanceOf(ConflictException.class);
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
                    assertThat(ex.status().value()).isEqualTo(409);
                    assertThat(ex).hasMessage("Inventory has already been provisioned for this item.");
                });
    }

    @Test
    void otherIntegrityFailuresAreRethrownUnchanged() {
        DataIntegrityViolationException other = duplicate("Duplicate entry '5' for key 'inventory_pools.PRIMARY'");
        given(repository.saveAndFlush(any(InventoryPool.class))).willThrow(other);

        assertThatThrownBy(() -> service.createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 7L, 5)))
                .isSameAs(other);
    }

    @Test
    void invalidCommandsAreRejectedBeforeAnythingIsSaved() {
        assertThatThrownBy(() -> service.createPool(null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("command must not be null");
        assertThatThrownBy(() -> service.createPool(new NewInventoryPool(null, 1L, 1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("sourceType must not be null");
        assertThatThrownBy(() -> service.createPool(new NewInventoryPool(InventorySourceType.SALE_PRODUCT, 0L, 1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("sourceId must be positive");
        assertThatThrownBy(() -> service.createPool(
                new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 1L, 0)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("sellableQuantity must be positive");
        assertThatThrownBy(() -> service.createPool(
                new NewInventoryPool(InventorySourceType.TICKET_CATEGORY, 1L, -5)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("sellableQuantity must be positive");

        verify(repository, never()).saveAndFlush(any());
    }

    // --- findPools (T029) --------------------------------------------------------------------------------------------

    @Test
    void findPoolsReadsAllRequestedPoolsOfOneSourceTypeInOneQueryKeyedBySourceId() {
        InventoryPool first = new InventoryPool(InventorySourceType.TICKET_CATEGORY, 11L, 100, NOW);
        InventoryPool second = new InventoryPool(InventorySourceType.TICKET_CATEGORY, 12L, 20, NOW);
        ReflectionTestUtils.setField(first, "id", 1L);
        ReflectionTestUtils.setField(second, "id", 2L);
        given(repository.findBySourceTypeAndSourceIdIn(InventorySourceType.TICKET_CATEGORY, Set.of(11L, 12L, 13L)))
                .willReturn(List.of(first, second));

        Map<Long, InventoryPoolDetails> pools = service.findPools(InventorySourceType.TICKET_CATEGORY,
                List.of(11L, 12L, 13L, 11L));

        assertThat(pools).containsOnlyKeys(11L, 12L); // 13 has no pool: absent, not invented
        assertThat(pools.get(12L).availableQuantity()).isEqualTo(20);
        verify(repository).findBySourceTypeAndSourceIdIn(InventorySourceType.TICKET_CATEGORY, Set.of(11L, 12L, 13L));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void findPoolsWithNoIdsRunsNoQuery() {
        assertThat(service.findPools(InventorySourceType.SALE_PRODUCT, List.of())).isEmpty();
        assertThatThrownBy(() -> service.findPools(null, List.of(1L))).isInstanceOf(IllegalArgumentException.class);
        verifyNoMoreInteractions(repository);
    }

    // --- closePools (T027) -------------------------------------------------------------------------------------------

    @Test
    void closePoolsIssuesOneConditionalUpdateForTheDistinctIdsOfOneSourceType() {
        given(repository.closeActivePools(any(), anyCollection(), any(), any(), any())).willReturn(2);

        int closed = service.closePools(InventorySourceType.TICKET_CATEGORY, List.of(11L, 12L, 11L));

        assertThat(closed).isEqualTo(2);
        verify(repository).closeActivePools(InventorySourceType.TICKET_CATEGORY, Set.of(11L, 12L),
                Instant.parse("2026-12-21T09:00:00Z"), InventoryPoolStatus.ACTIVE, InventoryPoolStatus.CLOSED);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void closePoolsWithNoIdsDoesNothing() {
        assertThat(service.closePools(InventorySourceType.SALE_PRODUCT, List.of())).isZero();
        verifyNoMoreInteractions(repository);
    }

    @Test
    void closePoolsFailsLoudlyWhenAPoolIsMissingOrAlreadyClosed() {
        given(repository.closeActivePools(any(), anyCollection(), any(), any(), any())).willReturn(1);

        assertThatThrownBy(() -> service.closePools(InventorySourceType.TICKET_CATEGORY, List.of(11L, 12L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Expected 2 ACTIVE inventory pools of TICKET_CATEGORY but closed 1");
    }

    @Test
    void closePoolsRejectsInvalidArguments() {
        assertThatThrownBy(() -> service.closePools(null, List.of(1L))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.closePools(InventorySourceType.SALE_PRODUCT, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.closePools(InventorySourceType.SALE_PRODUCT, List.of(1L, 0L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.closePools(InventorySourceType.SALE_PRODUCT, Arrays.asList(1L, null)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoMoreInteractions(repository);
    }

    private static DataIntegrityViolationException duplicate(String mysqlMessage) {
        return new DataIntegrityViolationException("could not execute statement",
                new SQLIntegrityConstraintViolationException(mysqlMessage, "23000", 1062));
    }
}
