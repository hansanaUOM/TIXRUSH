package com.tixrush.tixrush_backend.catalog.infrastructure;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.tixrush.tixrush_backend.catalog.domain.FlashSale;

/**
 * Persistence for {@link FlashSale} (T024), with the same ownership conventions as {@link EventRepository}. Internal to
 * the catalog module: other modules use catalog's application services, never this repository (decision D-03).
 */
public interface FlashSaleRepository extends JpaRepository<FlashSale, Long> {

    /**
     * A flash sale only if it belongs to the given organiser. Ownership is part of the query, so a flash sale of another
     * organiser is indistinguishable from a missing one (404, existence not revealed; T025).
     */
    Optional<FlashSale> findByIdAndOrganiserId(long id, long organiserId);

    /**
     * Like {@link #findByIdAndOrganiserId}, and locks the row until the transaction ends ({@code SELECT ... FOR
     * UPDATE}); requires an active transaction. For T025's edits and product mutations and T028's publish/cancel, for
     * the reason given at {@link EventRepository#findByIdAndOrganiserIdForUpdate}: changes to one flash sale and its
     * products are serialised with its lifecycle changes, so each sees the committed status.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM FlashSale s WHERE s.id = :id AND s.organiserId = :organiserId")
    Optional<FlashSale> findByIdAndOrganiserIdForUpdate(@Param("id") long id, @Param("organiserId") long organiserId);

    /**
     * One organiser's flash sales, paginated by MySQL in a deterministic order (oldest first, plan §5.1); served by
     * {@code idx_flash_sales_organiser_id}. Callers should pass an unsorted pageable.
     */
    Page<FlashSale> findByOrganiserIdOrderByIdAsc(long organiserId, Pageable pageable);
}
