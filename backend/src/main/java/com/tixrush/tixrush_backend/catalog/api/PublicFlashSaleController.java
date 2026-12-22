package com.tixrush.tixrush_backend.catalog.api;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tixrush.tixrush_backend.catalog.application.PublicFlashSaleCatalogueService;
import com.tixrush.tixrush_backend.catalog.application.PublicFlashSaleView;
import com.tixrush.tixrush_backend.catalog.domain.SaleStatus;
import com.tixrush.tixrush_backend.shared.api.PageResponse;

/**
 * The public flash-sale catalogue (T030, FR-08), the counterpart of {@link PublicEventController} with the same
 * conventions. {@code GET} only and public: no token needed (an invalid token is still rejected with {@code 401}, as
 * everywhere). Read-only.
 *
 * <ul>
 *   <li>{@code GET /api/v1/flash-sales?page&size&status} → {@code 200} {@link ListResponse}: PUBLISHED flash sales,
 *       oldest first, paginated by the database ({@code page} ≥ 0, default 0; {@code size}
 *       1–{@value PageResponse#MAX_SIZE}, default {@value PageResponse#DEFAULT_SIZE}), optionally filtered by the
 *       derived {@code saleStatus} ({@code UPCOMING}, {@code ON_SALE}, {@code SOLD_OUT}, {@code ENDED}; exact upper
 *       case), plus {@code serverTime}. Out-of-range page/size or an unsupported status → {@code 400
 *       VALIDATION_FAILED} with {@code errors[]}.</li>
 *   <li>{@code GET /api/v1/flash-sales/{id}} → {@code 200} {@link DetailResponse} for a PUBLISHED or CANCELLED flash
 *       sale; {@code 404 NOT_FOUND} "Flash sale not found." for a draft or a missing flash sale.</li>
 * </ul>
 */
@RestController
@RequestMapping(path = PublicFlashSaleController.FLASH_SALES, produces = MediaType.APPLICATION_JSON_VALUE)
public class PublicFlashSaleController {

    static final String FLASH_SALES = "/api/v1/flash-sales";

    private final PublicFlashSaleCatalogueService catalogueService;

    public PublicFlashSaleController(PublicFlashSaleCatalogueService catalogueService) {
        this.catalogueService = catalogueService;
    }

    @GetMapping
    public ListResponse list(
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "" + PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size,
            @RequestParam(name = "status", required = false)
            @Pattern(regexp = PublicEventController.STATUS_FILTER,
                    message = "must be one of UPCOMING, ON_SALE, SOLD_OUT, ENDED")
            String status) {
        PublicFlashSaleView.PageResult result = catalogueService.list(
                status == null ? null : SaleStatus.valueOf(status), page, size);
        PageResponse<PublicFlashSaleResponse> flashSales =
                PageResponse.from(result.flashSales(), PublicFlashSaleResponse::from);
        return new ListResponse(flashSales.content(), flashSales.page(), flashSales.size(),
                flashSales.totalElements(), flashSales.totalPages(), result.serverTime());
    }

    @GetMapping("/{id}")
    public DetailResponse get(@PathVariable long id) {
        PublicFlashSaleView.Detail detail = catalogueService.get(id);
        return DetailResponse.from(PublicFlashSaleResponse.from(detail.flashSale()), detail.serverTime());
    }

    /**
     * The {@link PageResponse} envelope (decision D-04) plus {@code serverTime}: the server's UTC time at which every
     * {@code saleStatus} was derived, for client countdowns that do not trust the browser clock.
     */
    public record ListResponse(List<PublicFlashSaleResponse> content, int page, int size, long totalElements,
            int totalPages, Instant serverTime) {

        public ListResponse {
            content = List.copyOf(content);
        }
    }

    /** {@link PublicFlashSaleResponse}'s fields plus {@code serverTime} (see {@link ListResponse}). */
    public record DetailResponse(long id, String title, String description, Instant saleStartsAt, Instant saleEndsAt,
            String status, String saleStatus, List<PublicFlashSaleResponse.PublicSaleProductResponse> products,
            Instant serverTime) {

        static DetailResponse from(PublicFlashSaleResponse flashSale, Instant serverTime) {
            return new DetailResponse(flashSale.id(), flashSale.title(), flashSale.description(),
                    flashSale.saleStartsAt(), flashSale.saleEndsAt(), flashSale.status(), flashSale.saleStatus(),
                    flashSale.products(), serverTime);
        }
    }
}
