package com.tixrush.tixrush_backend.shared.api;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

/**
 * One page of a list endpoint (decision D-04, first used in T019). Spring Data's {@link Page} is never serialised
 * directly: its JSON shape is not a stable contract.
 *
 * <p>Conventions for every paginated endpoint: query parameters {@code page} (0-based, default 0, at least 0) and
 * {@code size} (default {@value #DEFAULT_SIZE}, between 1 and {@value #MAX_SIZE}); out-of-range values are rejected
 * with {@code 400 VALIDATION_FAILED}, not silently clamped. A page past the end returns empty {@code content} with the
 * correct totals.
 *
 * @param content       the items of this page
 * @param page          0-based page number
 * @param size          requested page size
 * @param totalElements number of items across all pages
 * @param totalPages    number of pages
 */
public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public PageResponse {
        content = List.copyOf(content);
    }

    /** Converts a Spring Data page, mapping each item (e.g. an application result to an API DTO). */
    public static <S, T> PageResponse<T> from(Page<S> page, Function<? super S, ? extends T> mapper) {
        List<T> items = page.getContent().stream().<T>map(mapper).toList();
        return new PageResponse<>(items, page.getNumber(), page.getSize(), page.getTotalElements(),
                page.getTotalPages());
    }
}
