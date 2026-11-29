package amigo_backend.trip.client;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TripEventStreamTest {

    @Test
    void splitsOnLineFeedCarriageReturnAndBoth() throws IOException {

        assertThat(lines("a\nb\r\nc\rd\n\n")).containsExactly("a", "b", "c", "d", "");
    }

    @Test
    void keepsUtf8Text() throws IOException {

        assertThat(lines("data: {\"text\": \"मुझे सिर्फ veg खाना चाहिए ₹\"}\n"))
                .containsExactly("data: {\"text\": \"मुझे सिर्फ veg खाना चाहिए ₹\"}");
    }

    @Test
    void returnsAnUnfinishedLastLine() throws IOException {

        assertThat(lines("id: 1\ndata: partial")).containsExactly("id: 1", "data: partial");
    }

    @Test
    void refusesEndlessLines() {

        String endless = "data: " + "x".repeat(TripEventStream.MAX_LINE_CHARS + 10);

        assertThatThrownBy(() -> lines(endless)).isInstanceOf(IOException.class);
    }

    private static List<String> lines(String text) throws IOException {

        List<String> lines = new ArrayList<>();

        try (TripEventStream stream = new TripEventStream(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))) {
            String line;
            while ((line = stream.readLine()) != null) {
                lines.add(line);
            }
        }

        return lines;
    }
}
