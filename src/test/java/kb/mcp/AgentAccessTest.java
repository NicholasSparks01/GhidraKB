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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Who gets in, over a real connection; and turning access on and off. */
public class AgentAccessTest {

    private static final String TOKEN = "kb_0123456789abcdef";
    private static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final HttpClient http = HttpClient.newHttpClient();

    private static McpServer server() throws IOException {
        return McpServer.start(0, TOKEN, new McpProtocol("v9", () -> "", List.of(), null));
    }

    private HttpRequest.Builder ping(String url, String token) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(PING));
        return token == null ? b : b.header("Authorization", "Bearer " + token);
    }

    private int status(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    public void onlyWithTheToken() throws Exception {
        try (McpServer s = server()) {
            HttpResponse<String> r = http.send(ping(s.url(), TOKEN).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, r.statusCode());
            assertEquals("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}", r.body());
            assertEquals("no-store", r.headers().firstValue("Cache-Control").orElse(""));
            for (String wrong : new String[] { null, "x", TOKEN + "x", TOKEN.substring(1), TOKEN.toUpperCase() }) {
                r = http.send(ping(s.url(), wrong).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(401, r.statusCode());
                assertEquals("", r.body());
                assertTrue(r.headers().firstValue("WWW-Authenticate").orElse("").startsWith("Bearer"));
            }
            assertEquals(401, status(ping(s.url() + "?token=" + TOKEN, null)));
        }
        assertThrows(IllegalArgumentException.class, () -> McpServer.start(0, "", null));
        assertThrows(IllegalArgumentException.class, () -> McpServer.start(0, null, null));
    }

    /** Web pages can send requests to this computer: not even the token would
     *  let them in. */
    @Test
    public void notFromWebPages() throws Exception {
        try (McpServer s = server()) {
            for (String origin : List.of("https://example.com", "http://127.0.0.1.example.com", "null", "file://",
                    "http://localhost.example.com:80", "not a url")) {
                assertEquals(origin, 403, status(ping(s.url(), TOKEN).header("Origin", origin)));
            }
            assertEquals(200, status(ping(s.url(), TOKEN).header("Origin", "http://localhost:6274")));
            assertEquals("a domain that was pointed here", 403, raw(s.port(), "rebound.example.com:" + s.port()));
            assertEquals(403, raw(s.port(), "127.0.0.1.example.com"));
            assertEquals(200, raw(s.port(), "LocalHost:" + s.port()));
        }
    }

    private static int raw(int port, String host) throws IOException {
        try (Socket socket = new Socket(InetAddress.getByName("127.0.0.1"), port)) {
            socket.getOutputStream().write(("POST /mcp HTTP/1.1\r\nHost: " + host + "\r\nAuthorization: Bearer " + TOKEN
                    + "\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: " + PING.length()
                    + "\r\n\r\n" + PING).getBytes(StandardCharsets.US_ASCII));
            String answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return Integer.parseInt(answer.split(" ")[1]);
        }
    }

    @Test
    public void otherRequests() throws Exception {
        try (McpServer s = server()) {
            assertEquals(405, status(ping(s.url(), TOKEN).GET()));
            assertEquals(405, status(ping(s.url(), TOKEN).DELETE()));
            assertEquals(404, status(ping(s.url().replace("/mcp", "/.well-known/oauth-protected-resource"), null)));
            assertEquals(404, status(ping(s.url() + "/more", TOKEN)));
            assertEquals(415, status(HttpRequest.newBuilder(URI.create(s.url())).header("Authorization",
                    "Bearer " + TOKEN).POST(HttpRequest.BodyPublishers.ofString(PING))));
            assertEquals(413, status(ping(s.url(), TOKEN).POST(HttpRequest.BodyPublishers.ofString(
                    " ".repeat(McpServer.MAX_BODY) + PING))));
            assertEquals(200, status(ping(s.url(), TOKEN)));
        }
    }

    @Test
    public void onlyFromThisComputer() throws Exception {
        try (McpServer s = server()) {
            InetAddress outside = java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces()).stream()
                    .flatMap(n -> n.inetAddresses()).filter(a -> a instanceof java.net.Inet4Address
                            && !a.isLoopbackAddress() && !a.isLinkLocalAddress()).findFirst().orElse(null);
            org.junit.Assume.assumeNotNull(outside);
            assertThrows(IOException.class, () -> {
                try (Socket socket = new Socket()) {
                    socket.connect(new java.net.InetSocketAddress(outside, s.port()), 3000);
                }
            });
        }
    }

    // -- turning it on and off

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return s.getLocalPort();
        }
    }

    @Test
    public void offUntilTurnedOn() throws Exception {
        Path file = folder.getRoot().toPath().resolve("new/agents.properties");
        AgentAccess access = new AgentAccess(file);
        AtomicInteger told = new AtomicInteger();
        access.addListener(told::incrementAndGet);
        AgentAccess.Browser first = access.open();
        assertFalse(access.isEnabled());
        assertFalse(access.isRunning());
        assertNull(access.token());
        assertFalse(Files.exists(file));

        int port = freePort();
        access.set(true, port);
        assertTrue(access.isRunning());
        assertNull(access.problem());
        assertTrue(told.get() >= 2);
        assertEquals(200, status(ping(access.url(), access.token())));
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        }
        try (var files = Files.list(file.getParent())) {
            assertEquals("no leftovers", 1, files.count());
        }

        // Another CodeBrowser, and the first closes
        AgentAccess.Browser second = access.open();
        access.close(first);
        assertTrue(access.isRunning());
        access.close(second);
        assertFalse("no CodeBrowser, no access", access.isRunning());
        assertTrue(access.isEnabled());

        // Ghidra is started again
        AgentAccess again = new AgentAccess(file);
        assertFalse(again.isRunning());
        AgentAccess.Browser b = again.open();
        assertTrue(again.isRunning());
        assertEquals(access.token(), again.token());
        String before = again.token();
        assertEquals(200, status(ping(again.url(), before)));
        again.newToken();
        assertNotEquals(before, again.token());
        assertEquals(401, status(ping(again.url(), before)));
        assertEquals(200, status(ping(again.url(), again.token())));
        again.set(false, port);
        assertFalse(again.isRunning());
        assertThrows(ConnectException.class, () -> status(ping(again.url(), again.token())));
        assertFalse(new AgentAccess(file).isEnabled());
        again.close(b);
    }

    /** Whoever allowed reading, before there were proposals, hasn't allowed
     *  those. */
    @Test
    public void proposingIsAskedForSeparately() throws Exception {
        Path file = folder.getRoot().toPath().resolve("agents.properties");
        Files.writeString(file, "enabled=true\nport=" + freePort() + "\ntoken=" + TOKEN + "\n");
        AgentAccess access = new AgentAccess(file);
        AgentAccess.Browser browser = access.open();
        try {
            assertTrue(access.isRunning());
            assertFalse(access.isProposing());
            assertFalse(tools(access).contains("kb_propose_page"));
            access.setProposing(true);
            assertTrue(tools(access).contains("kb_propose_page"));
            assertTrue(new AgentAccess(file).isProposing());
            access.set(false, access.port());
            assertFalse("neither without the other", access.isProposing());
            access.set(true, access.port());
            access.setProposing(false);
            assertFalse(tools(access).contains("kb_propose_page"));
            assertFalse(new AgentAccess(file).isProposing());
        } finally {
            access.close(browser);
        }
    }

    private String tools(AgentAccess access) throws Exception {
        return http.send(ping(access.url(), TOKEN).POST(HttpRequest.BodyPublishers.ofString(
                PING.replace("ping", "tools/list"))).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    @Test
    public void aTakenPortIsSaid() throws Exception {
        AgentAccess access = new AgentAccess(folder.getRoot().toPath().resolve("agents.properties"));
        AgentAccess.Browser b = access.open();
        try (McpServer other = server()) {
            access.set(true, other.port());
            assertFalse(access.isRunning());
            assertNotNull(access.problem());
            assertTrue(access.problem(), access.problem().startsWith("Port " + other.port() + " is taken"));
            assertEquals("the other one's token still counts", 200, status(ping(other.url(), TOKEN)));
        }
        access.set(true, access.port()); // try again
        assertTrue(access.isRunning());
        assertNull(access.problem());
        access.set(true, freePort());
        assertEquals(200, status(ping(access.url(), access.token())));
        access.close(b);
    }

    @Test
    public void aDamagedFileMeansOff() throws Exception {
        Path file = folder.getRoot().toPath().resolve("agents.properties");
        Files.writeString(file, "enabled=true\nport=99999999999\n");
        AgentAccess access = new AgentAccess(file);
        assertFalse("without a token", access.isEnabled());
        assertEquals(AgentAccess.USUAL_PORT, access.port());
        Files.writeString(file, "enabled=true\ntoken=\\u12\n");
        assertFalse(new AgentAccess(file).isEnabled());
        Files.writeString(file, "enabled=true\nport=80\ntoken=short\n");
        assertFalse(new AgentAccess(file).isEnabled());
    }
}
