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

import ghidra.framework.Application;
import ghidra.util.Msg;
import kb.KbVersion;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.BindException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Agents' access to the Knowledge Base: whether it's on, at which port, with
 * what token, and the server. There's one for all of Ghidra, however many
 * CodeBrowsers are open, and it's off until someone turns it on.
 *
 * <p>The settings are in one file beside Ghidra's own settings folders, not in
 * one of them, so that agents don't have to be set up again after Ghidra is
 * updated. The token never goes into a program: those are shared.
 */
public final class AgentAccess {

    public static final int USUAL_PORT = 8417;
    private static final String FILE = "ghidrakb-agents.properties";
    private static final int REMEMBERED = 50;

    /** A CodeBrowser with the Knowledge Base in it. */
    public static final class Browser {
        private volatile OpenPrograms programs = OpenPrograms.NONE;
    }

    /** Something an agent asked. */
    public record Request(long at, String client, String tool, String arguments, boolean worked) {
    }

    private static AgentAccess instance;

    public static synchronized AgentAccess get() {
        if (instance == null) {
            File settings = Application.getUserSettingsDirectory();
            File beside = settings.getParentFile() == null ? settings : settings.getParentFile();
            instance = new AgentAccess(new File(beside, FILE).toPath());
        }
        return instance;
    }

    private final Path file;
    private final List<Browser> browsers = new CopyOnWriteArrayList<>(); // the one used last first
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final Deque<Request> requests = new ArrayDeque<>();

    private boolean enabled;
    private boolean proposing;
    private int port = USUAL_PORT;
    private String token;
    private McpServer server;
    private String problem;

    AgentAccess(Path file) {
        this.file = file;
        load();
    }

    // -- the CodeBrowsers

    public Browser open() {
        Browser b = new Browser();
        browsers.add(b);
        update();
        return b;
    }

    public void close(Browser b) {
        browsers.remove(b);
        update();
    }

    /** The programs open in it changed, or the one in front. */
    public void show(Browser b, OpenPrograms programs) {
        b.programs = programs;
        use(b);
    }

    /** The person did something in this one. */
    public synchronized void use(Browser b) {
        if (browsers.size() > 1 && browsers.get(0) != b && browsers.contains(b)) {
            browsers.remove(b);
            browsers.add(0, b);
        }
    }

    OpenPrograms programs() {
        List<ghidra.program.model.listing.Program> all = new ArrayList<>();
        ghidra.program.model.listing.Program current = null;
        for (Browser b : browsers) {
            OpenPrograms p = b.programs;
            p.all().stream().filter(x -> !all.contains(x)).forEach(all::add);
            if (current == null) {
                current = p.current();
            }
        }
        return new OpenPrograms(List.copyOf(all), current);
    }

    // -- the settings

    public synchronized boolean isEnabled() {
        return enabled;
    }

    /** Whether agents may propose changes too, for a person to decide on. */
    public synchronized boolean isProposing() {
        return enabled && proposing;
    }

    /** @throws IOException if that couldn't be saved; nothing changes then */
    public void setProposing(boolean may) throws IOException {
        synchronized (this) {
            if (token == null) {
                return; // it's never been on
            }
            save(enabled, may, port, token);
            proposing = may;
        }
        tell();
    }

    /** Whether agents can connect right now. */
    public synchronized boolean isRunning() {
        return server != null;
    }

    /** Why it isn't running though it's on; null if it's fine. */
    public synchronized String problem() {
        return problem;
    }

    public synchronized int port() {
        return port;
    }

    public synchronized String token() {
        return token;
    }

    public synchronized String url() {
        return McpServer.url(port);
    }

    /** Turns it on or off, or moves it to another port. Turning on what's
     *  already on tries again if it isn't running.
     *
     * @throws IOException if that couldn't be saved; nothing changes then */
    public void set(boolean on, int newPort) throws IOException {
        synchronized (this) {
            String t = token == null ? newSecret() : token;
            save(on, proposing, newPort, t);
            if (server != null && (port != newPort || !on)) {
                stop();
            }
            enabled = on;
            port = newPort;
            token = t;
        }
        update();
    }

    /** Makes a new token: whoever has the one before is out. */
    public void newToken() throws IOException {
        synchronized (this) {
            String t = newSecret();
            save(enabled, proposing, port, t);
            token = t;
            stop();
        }
        update();
    }

    private void update() {
        synchronized (this) {
            boolean wanted = enabled && !browsers.isEmpty();
            if (!wanted) {
                stop();
                problem = null;
            } else if (server == null) {
                try {
                    server = McpServer.start(port, token, new McpProtocol(KbVersion.get(),
                            () -> KbTools.instructions(isProposing()), KbTools.of(this::programs, this::isProposing),
                            this::called));
                    problem = null;
                    Msg.info(this, "Knowledge Base: agents can read it at " + url());
                } catch (BindException e) {
                    problem = "Port " + port + " is taken, perhaps by another Ghidra. Close that, or use another port.";
                } catch (IOException | RuntimeException e) {
                    problem = "It couldn't start: " + e.getMessage();
                    Msg.warn(this, "Knowledge Base: the server for agents couldn't start", e);
                }
            }
        }
        tell();
    }

    private void stop() {
        if (server != null) {
            server.close();
            server = null;
        }
    }

    // -- what they asked

    /** Newest first. */
    public List<Request> requests() {
        synchronized (requests) {
            return List.copyOf(requests);
        }
    }

    private void called(String client, String tool, com.google.gson.JsonObject arguments, boolean worked) {
        List<String> given = new ArrayList<>();
        arguments.entrySet().forEach(e -> given.add(e.getValue().isJsonPrimitive() ? e.getValue().getAsString()
                : e.getValue().toString()));
        String line = String.join(", ", given).replaceAll("\\s+", " ");
        synchronized (requests) {
            requests.addFirst(new Request(System.currentTimeMillis(), client, tool,
                    line.length() > 100 ? line.substring(0, 100) + "\u2026" : line, worked));
            while (requests.size() > REMEMBERED) {
                requests.removeLast();
            }
        }
        tell();
    }

    /** @param listener run on whatever thread something changes on */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private void tell() {
        listeners.forEach(Runnable::run);
    }

    // -- the file

    private void load() {
        Properties p = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(in);
            } catch (IOException | IllegalArgumentException e) {
                Msg.warn(this, "Couldn't read " + file + ", so agents have no access until it's turned on again", e);
                return;
            }
        }
        token = p.getProperty("token");
        if (token != null && token.length() < 16) {
            token = null;
        }
        enabled = token != null && Boolean.parseBoolean(p.getProperty("enabled"));
        proposing = Boolean.parseBoolean(p.getProperty("propose")); // not in files from before 0.14
        try {
            int n = Integer.parseInt(p.getProperty("port", "" + USUAL_PORT).trim());
            port = isPort(n) ? n : USUAL_PORT;
        } catch (NumberFormatException e) {
            port = USUAL_PORT;
        }
    }

    public static boolean isPort(int n) {
        return n >= 1024 && n <= 65535;
    }

    /** Where only the person can read it: whoever has the token can read the
     *  Knowledge Base. (On Windows, their user folder is already like that.) */
    private void save(boolean on, boolean propose, int newPort, String secret) throws IOException {
        Properties p = new Properties();
        p.setProperty("enabled", String.valueOf(on));
        p.setProperty("propose", String.valueOf(propose));
        p.setProperty("port", String.valueOf(newPort));
        p.setProperty("token", secret);
        FileAttribute<?>[] mine = FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
                ? new FileAttribute<?>[] { PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rw-------")) }
                : new FileAttribute<?>[0];
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), FILE, null, mine);
        try {
            try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                p.store(out, "GhidraKB: access for AI agents. Keep the token to yourself.");
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String newSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return "kb_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
