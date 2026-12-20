package com.tixrush.tixrush_backend.shared.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class PageResponseTest {

    @Test
    void mapsItemsAndCopiesPagingFacts() {
        var page = new PageImpl<>(List.of(1, 2), PageRequest.of(1, 2), 5);

        PageResponse<String> response = PageResponse.from(page, i -> "item" + i);

        assertThat(response.content()).containsExactly("item1", "item2");
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(2);
        assertThat(response.totalElements()).isEqualTo(5);
        assertThat(response.totalPages()).isEqualTo(3);
    }

    @Test
    void pagePastTheEndHasEmptyContentButCorrectTotals() {
        var page = new PageImpl<Integer>(List.of(), PageRequest.of(9, 20), 3);

        PageResponse<Integer> response = PageResponse.from(page, i -> i);

        assertThat(response.content()).isEmpty();
        assertThat(response.page()).isEqualTo(9);
        assertThat(response.totalElements()).isEqualTo(3);
        assertThat(response.totalPages()).isEqualTo(1);
    }

    @Test
    void contentIsAnImmutableCopy() {
        List<String> items = new ArrayList<>(List.of("a"));
        PageResponse<String> response = new PageResponse<>(items, 0, 20, 1, 1);
        items.add("b");

        assertThat(response.content()).containsExactly("a");
        assertThatThrownBy(() -> response.content().add("c")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void boundsAreTheDocumentedDefaults() {
        assertThat(PageResponse.DEFAULT_SIZE).isEqualTo(20);
        assertThat(PageResponse.MAX_SIZE).isEqualTo(100);
    }
}
