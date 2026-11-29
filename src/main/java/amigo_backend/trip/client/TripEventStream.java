package amigo_backend.trip.client;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * An open server-sent-events stream from the ML trip planner, read line by
 * line. Lines end with CR, LF or CRLF (as in the SSE spec) and are capped in
 * length so a broken upstream cannot exhaust memory. Closing it closes the
 * HTTP connection to the ML service.
 */
public class TripEventStream implements Closeable {

    static final int MAX_LINE_CHARS = 64 * 1024;

    private final InputStream body;
    private final BufferedReader reader;
    private boolean skipLineFeed;

    public TripEventStream(InputStream body) {
        this.body = body;
        this.reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
    }

    /** The next line without its terminator, or null at the end of the stream. */
    public String readLine() throws IOException {

        StringBuilder line = null;

        while (true) {
            int c = reader.read();

            if (c == -1) {
                return line == null ? null : line.toString();
            }

            if (skipLineFeed) {
                skipLineFeed = false;
                if (c == '\n') {
                    continue;
                }
            }

            if (c == '\n') {
                return line == null ? "" : line.toString();
            }

            if (c == '\r') {
                skipLineFeed = true;
                return line == null ? "" : line.toString();
            }

            if (line == null) {
                line = new StringBuilder();
            }

            if (line.length() >= MAX_LINE_CHARS) {
                throw new IOException("Trip planner event line is longer than " + MAX_LINE_CHARS + " characters");
            }

            line.append((char) c);
        }
    }

    @Override
    public void close() {
        try {
            body.close();
        } catch (IOException ignored) {
            // Nothing more to do: the connection is being dropped either way.
        }
    }
}
