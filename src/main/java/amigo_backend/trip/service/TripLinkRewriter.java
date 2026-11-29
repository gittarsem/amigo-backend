package amigo_backend.trip.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.util.Locale;

/**
 * Prepares the links in a Trip view for the app (API reference 7.0, 7.23).
 * <ul>
 *     <li>{@code book[].tracked_url} comes back relative ({@code /v1/go?...}). It is
 *     made absolute with the ML service's public URL, and {@code &user_id=} is
 *     added, so the Book button can open it directly. Without a public URL the
 *     direct partner {@code url} is used instead.</li>
 *     <li>Booking links, map links and photos that are not {@code https} are
 *     dropped, so an unexpected value can never become a {@code javascript:}
 *     link in the app.</li>
 * </ul>
 */
@Slf4j
@Component
public class TripLinkRewriter {

    private static final String TRACKED_PREFIX = "/v1/go?";

    private final String publicBaseUrl;

    public TripLinkRewriter(
            @Value("${ml.trips.public-base-url:${ml.service.base-url:}}") String publicBaseUrl
    ) {
        this.publicBaseUrl = normalizeBaseUrl(publicBaseUrl);
    }

    /** A Trip view (7.2). Changed in place and returned. */
    public JsonNode rewriteTripView(JsonNode trip, long viewerId) {

        if (trip == null || !trip.isObject()) {
            return trip;
        }

        for (JsonNode item : trip.path("items")) {

            if (!(item instanceof ObjectNode itemObject)) {
                continue;
            }

            rewriteBookingLinks(itemObject, viewerId, true);

            if (itemObject.get("place") instanceof ObjectNode place) {
                keepHttpsOrNull(place, "maps_url");
                keepHttpsOrNull(place, "photo");
            }
        }

        return trip;
    }

    /** A response holding a Trip view under {@code trip}: 7.1 and every card action. */
    public JsonNode rewriteTripResponse(JsonNode response, long viewerId) {

        if (response != null && response.isObject()) {
            rewriteTripView(response.get("trip"), viewerId);
        }

        return response;
    }

    /** A stored version (7.3): items as stored, without tracked links. */
    public JsonNode rewriteVersion(JsonNode version) {

        if (version == null || !version.isObject()) {
            return version;
        }

        for (JsonNode item : version.path("items")) {
            if (item instanceof ObjectNode itemObject) {
                rewriteBookingLinks(itemObject, null, false);
            }
        }

        return version;
    }

    private void rewriteBookingLinks(ObjectNode item, Long viewerId, boolean addTrackedUrl) {

        if (!(item.get("book") instanceof ArrayNode links)) {
            return;
        }

        for (int index = links.size() - 1; index >= 0; index--) {

            if (!(links.get(index) instanceof ObjectNode link)) {
                links.remove(index);
                continue;
            }

            String url = textOrNull(link.get("url"));

            if (!isHttps(url)) {
                links.remove(index);
                continue;
            }

            if (addTrackedUrl) {
                link.put("tracked_url", trackedUrl(textOrNull(link.get("tracked_url")), url, viewerId));
            }
        }
    }

    private String trackedUrl(String relative, String directUrl, Long viewerId) {

        if (publicBaseUrl == null || relative == null || !relative.startsWith(TRACKED_PREFIX)) {
            return directUrl;
        }

        return publicBaseUrl + relative + "&user_id=" + viewerId;
    }

    private static void keepHttpsOrNull(ObjectNode node, String field) {

        JsonNode value = node.get(field);

        if (value != null && !value.isNull() && !isHttps(textOrNull(value))) {
            node.putNull(field);
        }
    }

    private static boolean isHttps(String url) {

        if (url == null) {
            return false;
        }

        try {
            URI uri = URI.create(url.strip());
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isString() ? node.asString() : null;
    }

    private static String normalizeBaseUrl(String raw) {

        if (raw == null || raw.isBlank()) {
            log.warn("No public ML URL (ml.trips.public-base-url): Book buttons will open partner sites directly, without click tracking");
            return null;
        }

        String url = raw.strip();

        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }

        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);

            if (!scheme.equals("https") && !scheme.equals("http") || uri.getHost() == null) {
                throw new IllegalArgumentException("not an http(s) URL");
            }

        } catch (IllegalArgumentException exception) {
            log.warn("ml.trips.public-base-url is not a valid URL: Book buttons will open partner sites directly");
            return null;
        }

        return url;
    }
}
