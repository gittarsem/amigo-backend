package amigo_backend.trip;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A stand-in for the ML service in tests: records each request and answers
 * with whatever the test configured. Listens on the loopback interface only,
 * on a free port.
 */
public final class FakeMlServer implements AutoCloseable {

    /** One request as the ML service would have received it. */
    public record Recorded(String method, String path, String query, Headers headers, byte[] body) {

        public String header(String name) {
            return headers.getFirst(name);
        }

        public String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    @FunctionalInterface
    public interface Responder {
        void respond(HttpExchange exchange, Recorded request) throws IOException;
    }

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private volatile Responder responder = json(200, "{}");

    public FakeMlServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            try {
                Recorded request = new Recorded(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().getRawPath(),
                        exchange.getRequestURI().getRawQuery(),
                        new Headers(exchange.getRequestHeaders()),
                        exchange.getRequestBody().readAllBytes()
                );
                requests.add(request);
                responder.respond(exchange, request);
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void respondWith(Responder responder) {
        this.responder = responder;
    }

    public Recorded lastRequest() {
        if (requests.isEmpty()) {
            throw new AssertionError("The fake ML service received no request");
        }
        return requests.get(requests.size() - 1);
    }

    public List<Recorded> requests() {
        return List.copyOf(requests);
    }

    /** Answers with a JSON body and the given status. */
    public static Responder json(int status, String body) {
        return (exchange, request) -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        };
    }

    /** Answers 200 with a server-sent-events body, then closes the stream. */
    public static Responder eventStream(String body) {
        return (exchange, request) -> {
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        };
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
