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
package kb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.awt.Window;
import java.io.File;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.swing.JRadioButton;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import ghidra.util.task.TaskMonitor;
import kb.proposals.Proposal;
import kb.proposals.Proposals;
import kb.storage.CurrentUser;
import kb.subsystem.Subsystem;
import kb.subsystem.SubsystemService;

/**
 * Two people on a Ghidra Server with the same program checked out, both changing
 * its pages: what one checked in and what the other then checks in both have to
 * be there afterwards.
 */
public class MergeUiTest {

    private static GhidraSession ghidra;
    private static Process server;
    private static int port;
    private static Path folder;
    private static SharedProject alice;
    private static String file;

    @BeforeClass
    public static void startServer() throws Exception {
        folder = Files.createTempDirectory("kb-server");
        port = freePort();
        // Only reachable from this computer, and with a list of users instead
        // of passwords.
        Path repositories = Files.createDirectories(folder.resolve("repositories"));
        Files.writeString(repositories.resolve("users"), CurrentUser.get() + ":*:*\nbob:*:*\n");
        File log = folder.resolve("server.txt").toFile();
        server = SharedProject.java(log, Map.of("java.awt.headless", "true"), "ghidra.server.remote.GhidraServer",
                "-i", "127.0.0.1", "-ip", "127.0.0.1", "-p" + port, repositories.toString());
        Runtime.getRuntime().addShutdownHook(new Thread(server::destroyForcibly));
        ghidra = GhidraSession.get(); // starts while the server does
        long end = System.currentTimeMillis() + 90_000;
        while (!Files.readString(log.toPath()).contains("Registered Ghidra Server")) {
            if (!server.isAlive() || System.currentTimeMillis() > end) {
                throw new AssertionError("The server didn't start:\n" + Files.readString(log.toPath()));
            }
            Thread.sleep(100);
        }
        alice = new SharedProject(port, true);
    }

    @AfterClass
    public static void stopServer() throws Exception {
        if (alice != null) {
            alice.close();
        }
        if (server != null) {
            server.destroy();
            server.waitFor(10, TimeUnit.SECONDS);
        }
        ghidra.noErrors();
    }

    /** Different pages never get in each other's way: nothing is asked. */
    @Test
    public void differentPagesMergeByThemselves() throws Exception {
        start("different.bin");
        alice.change(program -> {
            PageService pages = new PageService(program);
            pages.saveBody(SharedProject.page(pages, "Boot"), "Boot, by Alice.", "alice");
            pages.createPage("Alice's", null, "alice", "Added by Alice");
            new SubsystemService(program).create(Subsystem.create("Loader", "", 1));
        });
        bob("Net", "Net, by Bob.", "Bob's");
        alice.checkIn("Alice's pages");

        alice.read(program -> {
            PageService pages = new PageService(program);
            assertEquals("Boot, by Alice.", SharedProject.page(pages, "Boot").getMarkdownBody());
            assertEquals("Net, by Bob.", SharedProject.page(pages, "Net").getMarkdownBody());
            assertNotNull(SharedProject.page(pages, "Alice's"));
            assertEquals("Added by bob", SharedProject.page(pages, "Bob's").getMarkdownBody());
            assertEquals(1, new SubsystemService(program).loadAll().size());
        });
    }

    /** Both changed the same page: Ghidra asks, and the answer is what's kept. */
    @Test
    public void theSamePageIsAskedAbout() throws Exception {
        start("same.bin");
        alice.change(program -> {
            PageService pages = new PageService(program);
            pages.saveBody(SharedProject.page(pages, "Boot"), "Mine.", "alice");
        });
        bob("Boot", "Theirs.", "Another");
        Throwable[] failed = new Throwable[1];
        Thread checkIn = new Thread(() -> {
            try {
                alice.checkIn("Mine");
            } catch (Throwable t) {
                failed[0] = t;
            }
        });
        checkIn.start();
        GhidraSession.until("Ghidra asks which to keep", () -> mine() != null);
        GhidraSession.answer("Merge Tool", d -> {
            mine().doClick();
            GhidraSession.press(d, "Apply");
        });
        checkIn.join(30_000);
        if (failed[0] != null) {
            throw new AssertionError(failed[0]);
        }
        alice.read(program -> {
            PageService pages = new PageService(program);
            assertEquals("Mine.", SharedProject.page(pages, "Boot").getMarkdownBody());
            assertNotNull("the rest of Bob's check-in", SharedProject.page(pages, "Another"));
            // Whichever is kept, neither text is lost, and how it was before
            // isn't there twice.
            assertEquals(List.of("Boot, first version.", "Mine.", "Theirs."),
                    pages.history(SharedProject.page(pages, "Boot").getId()).stream()
                            .map(v -> v.page().getMarkdownBody()).sorted().toList());
        });
    }

    /** What agents proposed stays with this user, whatever becomes of the
     *  checkout, and never reaches the others. */
    @Test
    public void proposalsOutliveTheCheckout() throws Exception {
        start("proposals.bin");
        alice.open(program -> new Proposals(program).add(Proposal.page("claude-code", "", List.of(), "CRC", null,
                "Text", List.of(), "")));
        waiting(1);
        alice.change(program -> new PageService(program).createPage("More", null, "alice", ""));
        waiting(1);
        alice.checkIn("More");
        alice.read(program -> {
            Proposals proposals = new Proposals(program);
            assertNotNull("not checked out", proposals.closed());
            assertThrows(Proposals.Refused.class, () -> proposals.add(Proposal.page("claude-code", "", List.of(),
                    "Another", null, "Text", List.of(), "")));
            for (String options : program.getOptionsNames()) {
                assertFalse("in the program", program.getOptions(options).getOptionNames().stream()
                        .anyMatch(n -> n.startsWith("kb.proposal")));
            }
        });
        assertTrue(alice.file().checkout(false, TaskMonitor.DUMMY));
        waiting(1);
        alice.file().undoCheckout(false);
        assertTrue(alice.file().checkout(false, TaskMonitor.DUMMY));
        waiting(1);
        alice.file().undoCheckout(false);
    }

    private static void waiting(int count) throws Exception {
        alice.open(program -> assertEquals(count, new Proposals(program).waiting().size()));
    }

    /** The choice for this user's own version, in the merge window. */
    private static JRadioButton mine() {
        for (Window w : Window.getWindows()) {
            JRadioButton found = !w.isShowing() ? null : GhidraSession.find(w, JRadioButton.class,
                    b -> b.isShowing() && b.getText().contains("Checked Out"));
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** Puts a program with two pages on the server, and checks it out. */
    private static void start(String name) throws Exception {
        file = name;
        alice.use(name);
        try (TestProgram t = new TestProgram()) {
            PageService pages = new PageService(t.program);
            pages.createPage("Boot", null, "alice", "Boot, first version.");
            pages.createPage("Net", null, "alice", "Net, first version.");
            alice.add(t.program);
        }
        alice.file().addToVersionControl("Pages", false, TaskMonitor.DUMMY);
        if (!alice.file().checkout(false, TaskMonitor.DUMMY)) {
            throw new AssertionError("Couldn't check it out");
        }
    }

    private static void bob(String page, String text, String added) throws Exception {
        File log = folder.resolve("bob.txt").toFile();
        Process bob = SharedProject.java(log, Map.of("user.name", "bob", "java.awt.headless", "true"),
                SharedProject.class.getName(), String.valueOf(port), file, page, text, added);
        if (!bob.waitFor(90, TimeUnit.SECONDS) || bob.exitValue() != 0) {
            bob.destroyForcibly();
            throw new AssertionError("Bob couldn't check in:\n" + Files.readString(log.toPath()));
        }
    }

    /** One with two free after it, which the server uses too. */
    private static int freePort() throws Exception {
        for (int p = 23100; p < 23900; p += 10) {
            int found = 0;
            for (int i = 0; i < 3; i++) {
                try (ServerSocket s = new ServerSocket(p + i, 1, InetAddress.getByName("127.0.0.1"))) {
                    found++;
                } catch (java.io.IOException e) {
                    break;
                }
            }
            if (found == 3) {
                return p;
            }
        }
        throw new AssertionError("No free ports");
    }
}
