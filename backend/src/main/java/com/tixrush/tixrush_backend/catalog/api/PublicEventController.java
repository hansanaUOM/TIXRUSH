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

import com.tixrush.tixrush_backend.catalog.application.PublicEventCatalogueService;
import com.tixrush.tixrush_backend.catalog.application.PublicEventView;
import com.tixrush.tixrush_backend.catalog.domain.SaleStatus;
import com.tixrush.tixrush_backend.shared.api.PageResponse;

/**
 * The public event catalogue (T029, FR-08). {@code GET} only and public: no token needed (an invalid token is still
 * rejected with {@code 401}, as everywhere). Read-only.
 *
 * <ul>
 *   <li>{@code GET /api/v1/events?page&size&status} → {@code 200} {@link ListResponse}: PUBLISHED events, oldest first,
 *       paginated by the database ({@code page} ≥ 0, default 0; {@code size} 1–{@value PageResponse#MAX_SIZE},
 *       default {@value PageResponse#DEFAULT_SIZE}), optionally filtered by the derived {@code saleStatus}
 *       ({@code UPCOMING}, {@code ON_SALE}, {@code SOLD_OUT}, {@code ENDED}; exact upper case), plus
 *       {@code serverTime}. Out-of-range page/size or an unsupported status → {@code 400 VALIDATION_FAILED} with
 *       {@code errors[]}.</li>
 *   <li>{@code GET /api/v1/events/{id}} → {@code 200} {@link DetailResponse} for a PUBLISHED or CANCELLED event;
 *       {@code 404 NOT_FOUND} "Event not found." for a draft or a missing event.</li>
 * </ul>
 */
@RestController
@RequestMapping(path = PublicEventController.EVENTS, produces = MediaType.APPLICATION_JSON_VALUE)
public class PublicEventController {

    static final String EVENTS = "/api/v1/events";
    static final String STATUS_FILTER = "UPCOMING|ON_SALE|SOLD_OUT|ENDED";

    private final PublicEventCatalogueService catalogueService;

    public PublicEventController(PublicEventCatalogueService catalogueService) {
        this.catalogueService = catalogueService;
    }

    @GetMapping
    public ListResponse list(
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "" + PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size,
            @RequestParam(name = "status", required = false)
            @Pattern(regexp = STATUS_FILTER, message = "must be one of UPCOMING, ON_SALE, SOLD_OUT, ENDED")
            String status) {
        PublicEventView.PageResult result = catalogueService.list(status == null ? null : SaleStatus.valueOf(status),
                page, size);
        PageResponse<PublicEventResponse> events = PageResponse.from(result.events(), PublicEventResponse::from);
        return new ListResponse(events.content(), events.page(), events.size(), events.totalElements(),
                events.totalPages(), result.serverTime());
    }

    @GetMapping("/{id}")
    public DetailResponse get(@PathVariable long id) {
        PublicEventView.Detail detail = catalogueService.get(id);
        return DetailResponse.from(PublicEventResponse.from(detail.event()), detail.serverTime());
    }

    /**
     * The {@link PageResponse} envelope (decision D-04) plus {@code serverTime}: the server's UTC time at which every
     * {@code saleStatus} was derived, for client countdowns that do not trust the browser clock.
     */
    public record ListResponse(List<PublicEventResponse> content, int page, int size, long totalElements,
            int totalPages, Instant serverTime) {

        public ListResponse {
            content = List.copyOf(content);
        }
    }

    /** {@link PublicEventResponse}'s fields plus {@code serverTime} (see {@link ListResponse}). */
    public record DetailResponse(long id, String title, String description, String venue, Instant eventStartsAt,
            Instant saleStartsAt, Instant saleEndsAt, String status, String saleStatus,
            List<PublicEventResponse.PublicTicketCategoryResponse> ticketCategories, Instant serverTime) {

        static DetailResponse from(PublicEventResponse event, Instant serverTime) {
            return new DetailResponse(event.id(), event.title(), event.description(), event.venue(),
                    event.eventStartsAt(), event.saleStartsAt(), event.saleEndsAt(), event.status(),
                    event.saleStatus(), event.ticketCategories(), serverTime);
        }
    }
}
