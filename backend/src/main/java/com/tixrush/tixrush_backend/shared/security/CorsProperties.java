package com.tixrush.tixrush_backend.shared.security;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Browser origins allowed to call the API cross-origin, bound from {@code tixrush.cors.allowed-origins}, which
 * {@code application.properties} fills from the {@code CORS_ALLOWED_ORIGINS} environment variable (plan §5.2).
 *
 * <p>The value is a comma-separated list of exact origins such as
 * {@code http://localhost:3000, https://tixrush.example}. Whitespace around each entry is trimmed. Every entry must be
 * a plain {@code http}/{@code https} origin (scheme, host and optional port; no path, query, wildcard or
 * credentials); anything else fails startup (decision D-25). There is no "allow every origin" setting. An empty list
 * is allowed and means no cross-origin browser access at all.
 *
 * @param allowedOrigins exact allowed origins, normalised (trimmed, lower-case scheme and host, no trailing slash)
 */
@ConfigurationProperties(prefix = "tixrush.cors")
public record CorsProperties(@DefaultValue(CorsProperties.DEFAULT_ALLOWED_ORIGIN) List<String> allowedOrigins) {

    /** Default when {@code CORS_ALLOWED_ORIGINS} is not set: the local Next.js dev server. */
    public static final String DEFAULT_ALLOWED_ORIGIN = "http://localhost:3000";

    public CorsProperties {
        List<String> normalised = new ArrayList<>();
        for (String origin : allowedOrigins == null ? List.<String>of() : allowedOrigins) {
            normalised.add(normaliseOrigin(origin));
        }
        allowedOrigins = List.copyOf(normalised);
    }

    private static String normaliseOrigin(String raw) {
        String origin = raw == null ? "" : raw.strip();
        if (origin.isEmpty()) {
            throw invalid("an entry is blank (check for doubled or trailing commas)");
        }
        if (origin.contains("*")) {
            throw invalid("wildcards are not allowed; list each origin explicitly");
        }
        if (origin.endsWith("/")) {
            origin = origin.substring(0, origin.length() - 1);
        }
        URI uri;
        try {
            uri = new URI(origin);
        } catch (URISyntaxException ex) {
            throw invalid("'" + origin + "' is not a valid origin");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean plainOrigin = (scheme.equals("http") || scheme.equals("https"))
                && uri.getHost() != null
                && uri.getRawUserInfo() == null
                && (uri.getRawPath() == null || uri.getRawPath().isEmpty())
                && uri.getRawQuery() == null
                && uri.getRawFragment() == null;
        if (!plainOrigin) {
            throw invalid("'" + origin + "' must look like http(s)://host[:port] without a path");
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return scheme + "://" + host + (uri.getPort() == -1 ? "" : ":" + uri.getPort());
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException("Invalid tixrush.cors.allowed-origins (CORS_ALLOWED_ORIGINS): " + reason);
    }
}
