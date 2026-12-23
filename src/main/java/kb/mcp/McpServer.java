/*
 * Copyright 2026 GhidraKB contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package kb.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ghidra.util.Msg;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Serves {@link McpProtocol} at {@code http://127.0.0.1:<port>/mcp}, to programs
 * on this computer that have the token.
 *
 * <p>Any web page can send requests to this computer too, from the browser of
 * whoever opens it. Those carry the page's address as {@code Origin}, or, with a
 * domain that was pointed here, as {@code Host}: both are turned away before
 * anything else is looked at.
 */
public final class McpServer implements AutoCloseable {

    static final String PATH = "/mcp";
    static final int MAX_BODY = 1024 * 1024;

    private static final Set<String> HERE = Set.of("127.0.0.1", "localhost", "[::1]");
    private static final int THREADS = 4;
    private static final int WAITING = 32;

    private final HttpServer http;
    private final ExecutorService threads;
    private final McpProtocol protocol;
    private final byte[] authorization;

    private McpServer(HttpServer http, ExecutorService threads, String token, McpProtocol protocol) {
        this.http = http;
        this.threads = threads;
        this.protocol = protocol;
        this.authorization = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
    }

    /** @param port 0 for any that's free
     *  @throws IOException if the port is taken */
    public static McpServer start(int port, String token, McpProtocol protocol) throws IOException {
        if (token == null || token.length() < 16) {
            throw new IllegalArgumentException("It needs a token");
        }
        InetAddress loopback = InetAddress.getByAddress("127.0.0.1", new byte[] { 127, 0, 0, 1 });
        HttpServer http = HttpServer.create(new InetSocketAddress(loopback, port), 0);
        AtomicInteger n = new AtomicInteger();
        ThreadPoolExecutor threads = new ThreadPoolExecutor(THREADS, THREADS, 1, TimeUnit.MINUTES,
                new LinkedBlockingQueue<>(WAITING), work -> {
                    Thread t = new Thread(work, "Knowledge Base MCP " + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        threads.allowCoreThreadTimeOut(true);
        McpServer server = new McpServer(http, threads, token, protocol);
        http.setExecutor(threads);
        http.createContext("/", server::handle);
        http.start();
        return server;
    }

    public int port() {
        return http.getAddress().getPort();
    }

    public String url() {
        return url(port());
    }

    static String url(int port) {
        return "http://127.0.0.1:" + port + PATH;
    }

    @Override
    public void close() {
        http.stop(0);
        threads.shutdownNow();
    }

    private void handle(HttpExchange exchange) {
        try (exchange) {
            answer(exchange);
        } catch (IOException e) {
            Msg.debug(this, "An agent's connection ended early", e);
        } catch (RuntimeException e) {
            Msg.error(this, "Knowledge Base: an agent's request failed", e);
        }
    }

    private void answer(HttpExchange exchange) throws IOException {
        if (!isHere(host(header(exchange, "Host"))) || !fromHere(header(exchange, "Origin"))) {
            send(exchange, 403, null);
        } else if (!exchange.getRequestURI().getPath().equals(PATH)) {
            send(exchange, 404, null);
        } else if (!authorized(header(exchange, "Authorization"))) {
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"GhidraKB\"");
            send(exchange, 401, null);
        } else if (!exchange.getRequestMethod().equals("POST")) {
            exchange.getResponseHeaders().set("Allow", "POST");
            send(exchange, 405, null);
        } else if (!isJson(header(exchange, "Content-Type"))) {
            send(exchange, 415, null);
        } else {
            byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) {
                send(exchange, 413, null);
                return;
            }
            McpProtocol.Reply reply = protocol.post(name -> header(exchange, name),
                    new String(body, StandardCharsets.UTF_8));
            send(exchange, reply.status(), reply.body());
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        if (body == null) {
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static String header(HttpExchange exchange, String name) {
        return exchange.getRequestHeaders().getFirst(name);
    }

    private boolean authorized(String header) {
        if (header == null) {
            return false;
        }
        // "Bearer" is the same in any case; the token isn't.
        String h = header.trim();
        String given = h.regionMatches(true, 0, "Bearer ", 0, 7) ? "Bearer " + h.substring(7).trim() : h;
        return MessageDigest.isEqual(authorization, given.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isJson(String type) {
        return type != null && type.split(";")[0].trim().equalsIgnoreCase("application/json");
    }

    /** Without the port. */
    private static String host(String header) {
        return header == null ? null : header.trim().replaceFirst(":\\d+$", "");
    }

    private static boolean isHere(String host) {
        return host != null && HERE.contains(host.toLowerCase(Locale.ROOT));
    }

    /** Programs send no origin; a page served by this computer is as good. */
    private static boolean fromHere(String origin) {
        if (origin == null) {
            return true;
        }
        try {
            URI uri = URI.create(origin.trim());
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && isHere(uri.getHost());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
