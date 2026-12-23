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
import static org.junit.Assert.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import ghidra.framework.model.DomainFile;
import ghidra.program.model.listing.Program;
import kb.model.KbPage;
import kb.proposals.Proposal;
import kb.proposals.Proposals;
import kb.storage.CurrentUser;

/** Deciding on what agents proposed, in a real CodeBrowser. */
public class ProposalsUiTest {

    private GhidraSession ghidra;
    private DomainFile file;
    private Program program;
    private KbPage boot;
    private KbPage net;

    @Before
    public void open() throws Exception {
        ghidra = GhidraSession.get();
        try (TestProgram t = new TestProgram()) {
            t.change(() -> t.program.getOptions(Program.PROGRAM_INFO).setBoolean("Analyzed", true));
            PageService pages = new PageService(t.program);
            boot = pages.createPage("Boot", null, "me", "Starts here.");
            net = pages.createPage("Net", null, "me", "Sends with [[function:uart_send]].");
            file = ghidra.store(t.program, "proposals.bin");
        }
        program = ghidra.open(file);
        GhidraSession.until("both pages are listed", () -> ghidra.pages().pages().size() == 2);
    }

    @After
    public void close() throws Exception {
        if (program != null && !program.isClosed()) {
            ghidra.discard(program);
        }
        GhidraSession.until("closed", () -> ghidra.pages().program() == null);
        ghidra.noErrors();
    }

    @Test
    public void proposalsAreDecidedOn() throws Exception {
        Proposals proposals = new Proposals(program);
        String undo = program.getUndoName();
        // From another thread, as they come
        CompletableFuture.runAsync(() -> propose(proposals, Proposal.edit("claude-code", "It was measured",
                List.of("[[function:uart_send]]"), net.getId(), "Net", List.of(new Proposal.Edit("Sends", "Transmits")),
                "At 115200 baud.", List.of("uart"), List.of(), ""))).join();
        propose(proposals, Proposal.page("codex", "", List.of(), "Crypto", boot.getId(), "Uses [[function:aes]].",
                List.of(), ""));
        JLabel count = (JLabel) GhidraSession.field(GhidraSession.field(ghidra.pages(), "statusBar"), "proposals");
        GhidraSession.until("the status bar says so", () -> count.isVisible() && count.getText().equals("2 to review"));
        assertEquals("nothing to undo", undo, program.getUndoName());

        JComponent window = proposals();
        GhidraSession.ui(() -> {
            assertTrue(text(window, "proposals.header").contains("It was measured"));
            JTabbedPane tabs = GhidraSession.find(window, JTabbedPane.class);
            tabs.setSelectedIndex(1);
            assertTrue(text(window, "proposals.preview").contains("Transmits with uart_send."));
            tabs.setSelectedIndex(0);
            press(window, "Accept");
        });
        GhidraSession.until("the page has it", () -> page("Net").getMarkdownBody()
                .equals("Transmits with [[function:uart_send]].\n\nAt 115200 baud."));
        assertEquals(List.of("uart"), page("Net").getTags());
        assertEquals(CurrentUser.get() + " via claude-code", page("Net").getLastModifiedBy());

        GhidraSession.until("the next one", () -> text(window, "proposals.header").contains("Crypto"));
        GhidraSession.ui(() -> {
            assertTrue(text(window, "proposals.header").contains("lead nowhere: aes"));
            press(window, "Edit\u2026");
            GhidraSession.find(window, JTextArea.class).setText("Uses AES.");
            press(window, "Accept as Edited");
        });
        GhidraSession.until("it's listed", () -> ghidra.pages().pages().size() == 3);
        assertEquals("Uses AES.", page("Crypto").getMarkdownBody());
        GhidraSession.until("none are left", () -> !count.isVisible());
        assertEquals(List.of(Proposal.State.EDITED, Proposal.State.ACCEPTED),
                proposals.all().stream().map(Proposal::state).toList());
    }

    @Test
    public void whatChangedMeanwhileIsNotLost() throws Exception {
        Proposals proposals = new Proposals(program);
        Proposal p = propose(proposals, Proposal.edit("codex", "", List.of(), net.getId(), "Net",
                List.of(new Proposal.Edit("Sends", "Transmits")), "", List.of(), List.of(), ""));
        JComponent window = proposals();
        GhidraSession.ui(() -> press(window, "Edit\u2026"));
        String mine = "Sends with [[function:uart_send]]. Mine.";
        GhidraSession.ui(() -> new PageService(program).saveBody(page("Net"), mine, "ann"));
        GhidraSession.until("the panel has it", () -> ghidra.pages().pages().stream()
                .anyMatch(x -> mine.equals(x.getMarkdownBody())));
        GhidraSession.ui(() -> press(window, "Accept as Edited"));
        assertEquals("not without asking", mine, page("Net").getMarkdownBody());
        assertTrue(proposals.find(p.id()).isWaiting());
        GhidraSession.ui(() -> press(window, "Cancel"));
        GhidraSession.ui(() -> press(window, "Accept"));
        assertEquals("Transmits with [[function:uart_send]]. Mine.", page("Net").getMarkdownBody());
    }

    @Test
    public void proposalsAreRejectedAndPutBack() throws Exception {
        Proposals proposals = new Proposals(program);
        for (String title : List.of("One", "Two")) {
            propose(proposals, Proposal.page("codex", "", List.of(), title, null, "Text", List.of(), ""));
        }
        JComponent window = proposals();
        JList<?> waiting = GhidraSession.find(window, JList.class, l -> "proposals.waiting".equals(l.getName()));
        GhidraSession.answer(() -> {
            waiting.setSelectionInterval(0, 1);
            press(window, "Reject\u2026");
        }, "Reject", d -> {
            GhidraSession.find(d, JTextField.class).setText("Too short");
            GhidraSession.press(d, "OK");
        });
        assertEquals(List.of("Too short", "Too short"), proposals.all().stream().map(Proposal::note).toList());
        JList<?> decided = GhidraSession.find(window, JList.class, l -> "proposals.decided".equals(l.getName()));
        GhidraSession.until("both are listed", () -> decided.getModel().getSize() == 2);
        GhidraSession.ui(() -> {
            decided.setSelectedIndex(1);
            press(window, "Put Back");
        });
        GhidraSession.until("one is back", () -> waiting.getModel().getSize() == 1);
        assertEquals(2, new PageService(program).loadAll().size());
    }

    @Test
    public void theyAreStillThereAfterClosingWithoutSaving() throws Exception {
        propose(new Proposals(program), Proposal.page("codex", "", List.of(), "Crypto", null, "Text", List.of(), ""));
        ghidra.discard(program);
        program = ghidra.open(file);
        assertEquals("Crypto", new Proposals(program).waiting().get(0).title());
        JLabel count = (JLabel) GhidraSession.field(GhidraSession.field(ghidra.pages(), "statusBar"), "proposals");
        GhidraSession.until("the status bar says so", count::isVisible);
    }

    // ----------------------------------------------------------------

    private KbPage page(String title) {
        return new PageService(program).loadAll().stream().filter(p -> p.getTitle().equals(title)).findFirst()
                .orElse(null);
    }

    private static Proposal propose(Proposals proposals, Proposal p) {
        try {
            return proposals.add(p);
        } catch (Proposals.Refused e) {
            throw new AssertionError(e);
        }
    }

    /** Opens the window to review them in. */
    private JComponent proposals() throws Exception {
        ghidra.run("Agent Proposals");
        JComponent window = ghidra.window("Agent Proposals").getComponent();
        GhidraSession.until("it's open", window::isShowing);
        return window;
    }

    private static void press(JComponent in, String button) {
        JButton b = GhidraSession.find(in, JButton.class, x -> x.getText().equals(button));
        assertTrue(button + " can be pressed", b.isVisible() && b.isEnabled());
        b.doClick();
    }

    private static String text(JComponent in, String name) throws Exception {
        JEditorPane pane = GhidraSession.find(in, JEditorPane.class, p -> name.equals(p.getName()));
        return pane.getDocument().getText(0, pane.getDocument().getLength());
    }
}
