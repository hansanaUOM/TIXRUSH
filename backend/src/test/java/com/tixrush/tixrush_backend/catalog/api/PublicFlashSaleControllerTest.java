package com.tixrush.tixrush_backend.catalog.api;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.tixrush.tixrush_backend.catalog.application.PublicFlashSaleCatalogueService;
import com.tixrush.tixrush_backend.catalog.application.PublicFlashSaleView;
import com.tixrush.tixrush_backend.catalog.domain.FlashSaleStatus;
import com.tixrush.tixrush_backend.catalog.domain.SaleStatus;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;

/**
 * T030 MVC slice test (no database) of {@link PublicFlashSaleController} behind the real security chain: public
 * access, response shape, parameter validation and error mapping. Service mocked; end to end in
 * {@code PublicFlashSaleCatalogueIT}.
 */
@WebMvcTest(controllers = PublicFlashSaleController.class)
@Import(SecurityConfiguration.class)
class PublicFlashSaleControllerTest {

    private static final Instant SERVER_TIME = Instant.parse("2030-02-01T00:00:00.123456Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PublicFlashSaleCatalogueService catalogueService;

    private static PublicFlashSaleView view(FlashSaleStatus status, SaleStatus saleStatus) {
        return new PublicFlashSaleView(42L, "Merch Drop", null, Instant.parse("2030-01-15T00:00:00Z"),
                Instant.parse("2030-02-15T00:00:00Z"), status, saleStatus,
                List.of(new PublicFlashSaleView.Product(7L, "Hoodie", "Black, unisex", new BigDecimal("4500.50"), 2,
                        20)));
    }

    @Test
    void listIsPublicAndReturnsThePageEnvelopeWithServerTime() throws Exception {
        given(catalogueService.list(null, 0, 20)).willReturn(new PublicFlashSaleView.PageResult(
                new PageImpl<>(List.of(view(FlashSaleStatus.PUBLISHED, SaleStatus.ON_SALE)), PageRequest.of(0, 20),
                        1), SERVER_TIME));

        mockMvc.perform(get("/api/v1/flash-sales"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.serverTime").value("2030-02-01T00:00:00.123456Z"))
                .andExpect(jsonPath("$.content[0].length()").value(8))
                .andExpect(jsonPath("$.content[0].id").value(42))
                .andExpect(jsonPath("$.content[0].title").value("Merch Drop"))
                .andExpect(jsonPath("$.content[0].status").value("PUBLISHED"))
                .andExpect(jsonPath("$.content[0].saleStatus").value("ON_SALE"))
                .andExpect(jsonPath("$.content[0].saleStartsAt").value("2030-01-15T00:00:00Z"))
                .andExpect(jsonPath("$.content[0].saleEndsAt").value("2030-02-15T00:00:00Z"))
                .andExpect(jsonPath("$.content[0].description").isEmpty())
                .andExpect(jsonPath("$.content[0].organiserId").doesNotExist())
                .andExpect(jsonPath("$.content[0].createdAt").doesNotExist())
                .andExpect(jsonPath("$.content[0].products[0].length()").value(6))
                .andExpect(jsonPath("$.content[0].products[0].id").value(7))
                .andExpect(jsonPath("$.content[0].products[0].name").value("Hoodie"))
                .andExpect(jsonPath("$.content[0].products[0].description").value("Black, unisex"))
                .andExpect(jsonPath("$.content[0].products[0].perUserLimit").value(2))
                .andExpect(jsonPath("$.content[0].products[0].availableQuantity").value(20))
                .andExpect(jsonPath("$.content[0].products[0].sellableQuantity").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"price\":4500.50")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UPCOMING", "ON_SALE", "SOLD_OUT", "ENDED"})
    void eachSupportedStatusIsPassedAsAFilter(String status) throws Exception {
        given(catalogueService.list(SaleStatus.valueOf(status), 2, 5)).willReturn(new PublicFlashSaleView.PageResult(
                new PageImpl<>(List.of(), PageRequest.of(2, 5), 0), SERVER_TIME));

        mockMvc.perform(get("/api/v1/flash-sales").param("status", status).param("page", "2").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(5));
        verify(catalogueService).list(SaleStatus.valueOf(status), 2, 5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELLED", "on_sale", "SOLDOUT", "", "ON_SALE,ENDED", " ENDED", "DRAFT"})
    void unsupportedStatusValuesAreRejectedPerField(String status) throws Exception {
        mockMvc.perform(get("/api/v1/flash-sales").param("status", status))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("status")));
        verifyNoInteractions(catalogueService);
    }

    @Test
    void pageAndSizeAreValidatedLikeEveryListEndpoint() throws Exception {
        for (String[] params : new String[][] {{"page", "-1"}, {"size", "0"}, {"size", "101"}}) {
            mockMvc.perform(get("/api/v1/flash-sales").param(params[0], params[1]))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[*].field").value(hasItem(params[0])));
        }
        mockMvc.perform(get("/api/v1/flash-sales").param("size", "x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(catalogueService);
        given(catalogueService.list(null, 0, 100)).willReturn(new PublicFlashSaleView.PageResult(
                new PageImpl<>(List.of(), PageRequest.of(0, 100), 0), SERVER_TIME));
        mockMvc.perform(get("/api/v1/flash-sales").param("size", "100")).andExpect(status().isOk());
    }

    @Test
    void detailIsPublicAndIncludesServerTime() throws Exception {
        given(catalogueService.get(42L)).willReturn(new PublicFlashSaleView.Detail(
                view(FlashSaleStatus.CANCELLED, SaleStatus.CANCELLED), SERVER_TIME));

        mockMvc.perform(get("/api/v1/flash-sales/42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(9))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.saleStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.serverTime").value("2030-02-01T00:00:00.123456Z"))
                .andExpect(jsonPath("$.products[0].id").value(7))
                .andExpect(jsonPath("$.organiserId").doesNotExist());
    }

    @Test
    void missingOrDraftDetailIs404AndANonNumericIdIs400() throws Exception {
        given(catalogueService.get(anyLong())).willThrow(new NotFoundException("Flash sale not found."));

        mockMvc.perform(get("/api/v1/flash-sales/5"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Flash sale not found."));
        mockMvc.perform(get("/api/v1/flash-sales/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void onlyGetIsPublic() throws Exception {
        mockMvc.perform(post("/api/v1/flash-sales"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(put("/api/v1/flash-sales/42")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/flash-sales/42")).andExpect(status().isUnauthorized());
        verifyNoInteractions(catalogueService);
    }

    @Test
    void aMalformedTokenIsStillRejectedOnPublicRoutes() throws Exception {
        mockMvc.perform(get("/api/v1/flash-sales").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get("/api/v1/flash-sales/42").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(catalogueService);
    }
}
