package es.ulpgc.urbanmove.analytics.overview;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Un servicio de mentira para los tests: un servidor HTTP del JDK que contesta siempre lo mismo (código, cuerpo y
 * espera) y apunta la cabecera Authorization de cada petición. Sin dependencias.
 */
final class FakeService implements AutoCloseable {

    private final HttpServer server;
    private final List<String> authorizations = new CopyOnWriteArrayList<>();
    private final List<String> paths = new CopyOnWriteArrayList<>();

    private FakeService(HttpServer server) {
        this.server = server;
    }

    /** Contesta con ese código y cuerpo, tras esperar delayMillis. */
    static FakeService answering(int status, String body, long delayMillis) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            FakeService fake = new FakeService(server);
            server.createContext("/", exchange -> {
                fake.authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
                fake.paths.add(exchange.getRequestURI().getPath());
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                try {
                    exchange.sendResponseHeaders(status, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } catch (IOException ignored) {
                    // El cliente se cansó de esperar y cerró la conexión
                } finally {
                    exchange.close();
                }
            });
            server.start();
            return fake;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static FakeService answering(int status, String body) {
        return answering(status, body, 0);
    }

    /** Un puerto en el que no escucha nadie: la conexión se rechaza al momento. */
    static int closedPort() {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    int port() {
        return server.getAddress().getPort();
    }

    List<String> authorizations() {
        return authorizations;
    }

    List<String> paths() {
        return paths;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
