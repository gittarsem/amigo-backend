package amigo_backend.trip.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class TripLinkRewriterTest {

    private static final String TRIP_VIEW = """
            {
              "trip_id": "21aa3e2ba229",
              "items": [
                {
                  "item_id": "d97bf4324f",
                  "slot": "stay",
                  "book": [
                    {"provider": "booking", "label": "Booking.com",
                     "url": "https://www.booking.com/searchresults.html?ss=Bloom",
                     "tracked_url": "/v1/go?url=https%3A%2F%2Fwww.booking.com%2Fsearchresults.html&trip_id=21aa3e2ba229&item_id=d97bf4324f&provider=booking"},
                    {"provider": "evil", "label": "Click", "url": "javascript:alert(1)",
                     "tracked_url": "/v1/go?url=javascript%3Aalert(1)"},
                    {"provider": "maps", "label": "Map", "url": "https://www.google.com/maps/search/?api=1&query=1,2",
                     "tracked_url": "https://elsewhere.example/redirect"}
                  ],
                  "place": {"name": "Bloom Hotel", "maps_url": "https://www.google.com/maps/search/?api=1&query=19.0,72.8",
                            "photo": "http://insecure.example/photo.jpg"}
                },
                {"item_id": "1144b76ad2", "slot": "travel_in", "book": "not-a-list"}
              ]
            }
            """;

    @Test
    void trackedLinksBecomeAbsoluteWithTheViewer() {

        TripLinkRewriter rewriter = new TripLinkRewriter("https://ml.example.com/");

        JsonNode trip = rewriter.rewriteTripView(JsonMapper.shared().readTree(TRIP_VIEW), 7);
        JsonNode links = trip.path("items").path(0).path("book");

        assertThat(links.size()).isEqualTo(2);
        assertThat(links.path(0).path("tracked_url").asString()).isEqualTo(
                "https://ml.example.com/v1/go?url=https%3A%2F%2Fwww.booking.com%2Fsearchresults.html"
                        + "&trip_id=21aa3e2ba229&item_id=d97bf4324f&provider=booking&user_id=7");
        assertThat(links.path(0).path("url").asString()).startsWith("https://www.booking.com/");
    }

    @Test
    void linksThatAreNotHttpsAreDropped() {

        TripLinkRewriter rewriter = new TripLinkRewriter("https://ml.example.com");

        JsonNode trip = rewriter.rewriteTripView(JsonMapper.shared().readTree(TRIP_VIEW), 7);

        assertThat(trip.toString()).doesNotContain("javascript:");
        assertThat(trip.path("items").path(0).path("place").path("photo").isNull()).isTrue();
        assertThat(trip.path("items").path(0).path("place").path("maps_url").asString())
                .startsWith("https://www.google.com/maps/");
    }

    @Test
    void anUnexpectedTrackedLinkFallsBackToThePartnerLink() {

        TripLinkRewriter rewriter = new TripLinkRewriter("https://ml.example.com");

        JsonNode maps = rewriter.rewriteTripView(JsonMapper.shared().readTree(TRIP_VIEW), 7)
                .path("items").path(0).path("book").path(1);

        assertThat(maps.path("provider").asString()).isEqualTo("maps");
        assertThat(maps.path("tracked_url").asString()).isEqualTo(maps.path("url").asString());
    }

    @Test
    void withoutAPublicUrlTheBookButtonOpensThePartnerDirectly() {

        TripLinkRewriter rewriter = new TripLinkRewriter("");

        JsonNode link = rewriter.rewriteTripView(JsonMapper.shared().readTree(TRIP_VIEW), 7)
                .path("items").path(0).path("book").path(0);

        assertThat(link.path("tracked_url").asString())
                .isEqualTo("https://www.booking.com/searchresults.html?ss=Bloom");
    }

    @Test
    void responsesWrappingATripAreRewrittenToo() {

        TripLinkRewriter rewriter = new TripLinkRewriter("https://ml.example.com");
        JsonNode response = JsonMapper.shared().readTree("{\"result\": {\"ok\": true}, \"trip\": " + TRIP_VIEW + "}");

        rewriter.rewriteTripResponse(response, 9);

        assertThat(response.path("trip").path("items").path(0).path("book").path(0).path("tracked_url").asString())
                .endsWith("&user_id=9");
    }

    @Test
    void storedVersionsOnlyLoseUnsafeLinks() {

        TripLinkRewriter rewriter = new TripLinkRewriter("https://ml.example.com");
        JsonNode version = JsonMapper.shared().readTree("""
                {"version": 1, "items": [{"item_id": "a", "book": [
                    {"provider": "booking", "url": "https://www.booking.com/x"},
                    {"provider": "bad", "url": "data:text/html,hi"}]}]}
                """);

        rewriter.rewriteVersion(version);

        JsonNode links = version.path("items").path(0).path("book");
        assertThat(links.size()).isEqualTo(1);
        assertThat(links.path(0).has("tracked_url")).isFalse();
    }
}
