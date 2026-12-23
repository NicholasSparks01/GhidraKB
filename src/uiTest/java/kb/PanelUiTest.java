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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.Component;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import javax.swing.JCheckBox;
import java.util.List;
import java.util.stream.Stream;

import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JRadioButton;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.HyperlinkEvent;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import generic.theme.GTheme;
import generic.theme.ThemeManager;
import generic.theme.builtin.FlatDarkTheme;
import ghidra.app.services.CodeViewerService;
import ghidra.app.services.MarkerService;
import ghidra.app.services.MarkerSet;
import ghidra.framework.model.DomainFile;
import ghidra.framework.preferences.Preferences;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.SourceType;
import ghidra.util.task.TaskMonitor;
import kb.mcp.AgentAccess;
import kb.model.KbPage;
import kb.ui.KbTheme;

/** The panel, its dialogs and its margin icons, in a real CodeBrowser. */
public class PanelUiTest {

    private static final String BODY = """
            # Boot

            Starts at [[function:add_five]] and reads [[symbol:g_config]]. See [[page:Net]].

            ![[decompile:add_five]]

            ![[struct:/FwHeader]]

            ![[disasm:00403003|4]]

            """ + "More.\n\n".repeat(60);

    private GhidraSession ghidra;
    private DomainFile file;
    private Program program;
    private KbPage boot;
    private KbPage net;

    @Before
    public void open() throws Exception {
        ghidra = GhidraSession.get();
        // Saved and read back, like any program a person opens.
        try (TestProgram t = new TestProgram()) {
            t.withCode();
            t.change(() -> t.program.getOptions(Program.PROGRAM_INFO).setBoolean("Analyzed", true));
            PageService pages = new PageService(t.program);
            boot = pages.createPage("Boot", null, "me", BODY);
            net = pages.createPage("Net", null, "me", "Sends with [[function:uart_send]].");
            file = ghidra.store(t.program, "firmware.bin");
        }
        program = ghidra.open(file);
        GhidraSession.until("both pages are listed", () -> ghidra.pages().pages().size() == 2);
    }

    @After
    public void close() throws Exception {
        if (ghidra == null) {
            return;
        }
        if (program != null && !program.isClosed()) {
            ghidra.discard(program);
        }
        GhidraSession.until("closed", () -> ghidra.pages().program() == null);
        ghidra.noErrors();
    }

    @Test
    public void everyActionIsThere() {
        for (String name : List.of("Dashboard", "Knowledge Graph", "Subsystem Map", "New Page", "New Sub-Page",
                "Edit Page", "Discard Edits", "Page History", "Rename Page", "Delete Page", "Sync Folder", "Refresh", "Show Templates",
                "Save as Template", "Export Report", "AI Agent Access",
                "Agent Proposals", "About GhidraKB", "Bold", "Italic", "Insert Reference")) {
            assertNotNull(name, ghidra.action(name));
        }
    }

    @Test
    public void aProgramWithoutPagesSaysHowToStart() throws Exception {
        PageService pages = new PageService(program);
        GhidraSession.ui(() -> pages.deleteAll(pages.loadAll()));
        GhidraSession.until("the welcome is shown", () -> text().contains("Start your Knowledge Base"));
        ghidra.tool.getService(ghidra.app.services.GoToService.class).goTo(function("add_five").getEntryPoint());
        GhidraSession.until("it offers the function at the cursor", () -> text().contains("Write about add_five"));

        GhidraSession.answer(() -> follow("kb-start://AGENT"), "AI Agent Access", d -> GhidraSession.press(d, "Close"));
        GhidraSession.answer(() -> follow("kb-start://FUNCTION"), "New Page", d -> GhidraSession.press(d, "OK"));
        GhidraSession.until("the page is being written", () -> ghidra.editor().isEditing());
        assertTrue(ghidra.pages().pages().get(0).getMarkdownBody().contains("[[function:add_five]]"));
        ghidra.run("Edit Page");
        GhidraSession.until("the welcome is gone", () -> !text().contains("Start your Knowledge Base"));
    }

    @Test
    public void aboutSaysWhichVersionThisIs() throws Exception {
        ghidra.dialog("About GhidraKB", "About GhidraKB", d -> {
            assertEquals(KbVersion.label(), GhidraSession.find(d, JLabel.class,
                    l -> "about.version".equals(l.getName())).getText());
            GhidraSession.press(d, "Copy Details");
            GhidraSession.press(d, "Close");
        });
    }

    @Test
    public void aNewPageIsWrittenSavedAndReopened() throws Exception {
        ghidra.dialog("New Page", "New Page", d -> {
            JComboBox<?> template = GhidraSession.find(d, JComboBox.class);
            template.setSelectedIndex(0);
            GhidraSession.find(d, JTextField.class).setText("Crypto");
            GhidraSession.press(d, "OK");
        });
        GhidraSession.until("its editor opens", () -> ghidra.editor().isEditing());
        type("AES keys are in **flash**.");
        GhidraSession.ui(() -> {
            if (ghidra.editor().isEditing()) { // or it lost the focus, which ends editing too
                ghidra.pages().toggleEditMode();
            }
        });
        GhidraSession.until("it's shown", () -> text().contains("AES keys are in flash."));

        file.save(TaskMonitor.DUMMY);
        ghidra.discard(program);
        GhidraSession.until("the panel is empty", () -> ghidra.pages().program() == null);
        program = ghidra.open(file);
        KbPage again = page("Crypto");
        assertEquals("AES keys are in **flash**.", again.getMarkdownBody().trim());
    }

    /** As a dialog closes, Ghidra may give the focus back to another panel,
     *  just after the editor got it. That mustn't close the editor again. */
    @Test
    public void onlyThePersonLeavesTheEditor() throws Exception {
        select(net);
        ghidra.run("Edit Page");
        JTextArea area = (JTextArea) GhidraSession.field(ghidra.editor(), "editorArea");
        GhidraSession.ui(() -> {
            loseFocus(area);
            assertTrue("still open", ghidra.editor().isEditing());
        });
        type("Kept. ");
        GhidraSession.ui(() -> {
            // A click somewhere else
            Component elsewhere = SwingUtilities.getWindowAncestor(area);
            elsewhere.dispatchEvent(new MouseEvent(elsewhere, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                    0, 1, 1, 1, false, MouseEvent.BUTTON1));
            loseFocus(area);
            assertFalse("closed", ghidra.editor().isEditing());
        });
        GhidraSession.until("it's saved", () -> page("Net").getMarkdownBody().contains("Kept."));
    }

    private static void loseFocus(JTextArea area) {
        FocusEvent lost = new FocusEvent(area, FocusEvent.FOCUS_LOST, false, null);
        for (FocusListener l : area.getFocusListeners()) {
            if (l.getClass().getName().startsWith("kb.")) {
                l.focusLost(lost);
            }
        }
    }

    @Test
    public void textBeingTypedIsKeptWhenTheProgramCloses() throws Exception {
        select(net);
        ghidra.run("Edit Page");
        type("Not saved by hand. ");
        GhidraSession.ui(() -> assertTrue(ghidra.panel().canCloseProgram(program)));
        assertTrue(new PageService(program).loadAll().stream()
                .anyMatch(p -> p.getMarkdownBody().contains("Not saved by hand.")));
    }

    @Test
    public void aPageIsRenamedAndDeletedAndUndoBringsItBack() throws Exception {
        select(net);
        ghidra.dialog("Rename Page", "Rename Page", d -> {
            GhidraSession.find(d, JTextField.class).setText("Network");
            GhidraSession.press(d, "OK");
        });
        GhidraSession.until("renamed", () -> page("Network") != null);
        assertTrue("links follow", page("Boot").getMarkdownBody().contains("[[page:Network"));

        select(page("Network"));
        ghidra.dialog("Delete Page", "Delete", d -> GhidraSession.press(d, "OK"));
        GhidraSession.until("deleted", () -> ghidra.pages().pages().size() == 1);
        GhidraSession.ui(() -> program.undo());
        GhidraSession.until("back after undo", () -> page("Network") != null);
    }

    @Test
    public void anEarlierVersionIsComparedAndRestored() throws Exception {
        select(net);
        edit("Second. ");
        GhidraSession.until("it's shown", () -> text().contains("Second."));
        edit("Third. ");
        GhidraSession.until("it's shown", () -> text().contains("Third."));
        ghidra.dialog("Page History", "Page History", d -> {
            JList<?> versions = GhidraSession.find(d, JList.class);
            assertEquals("the ones before now", 2, versions.getModel().getSize());
            versions.setSelectedIndex(1);
            String diff = shownIn(d);
            assertTrue(diff, diff.contains("+ Third. Second. Sends with"));
            assertTrue(diff, diff.contains("\u2212 Sends with"));
            GhidraSession.press(d, "Restore This Version");
        });
        GhidraSession.until("it's as it was", () -> page("Net").getMarkdownBody().startsWith("Sends with"));
        GhidraSession.until("and shown", () -> text().contains("Sends with") && !text().contains("Second."));
        ghidra.dialog("Page History", "Page History", d -> {
            assertEquals("nothing was lost", 3, GhidraSession.find(d, JList.class).getModel().getSize());
            GhidraSession.press(d, "Close");
        });
    }

    private static String shownIn(Component dialog) throws Exception {
        JEditorPane pane = GhidraSession.find(dialog, JEditorPane.class);
        return pane.getDocument().getText(0, pane.getDocument().getLength()).replace('\u00a0', ' ');
    }

    /** Edits the page shown, and finishes. */
    private void edit(String added) throws Exception {
        ghidra.run("Edit Page");
        type(added);
        ghidra.run("Edit Page");
    }

    @Test
    public void editsCanBeDiscarded() throws Exception {
        select(net);
        ghidra.run("Edit Page");
        type("A mistake. ");
        GhidraSession.until("it's autosaved", () -> page("Net").getMarkdownBody().contains("A mistake."));
        type("Another. ");
        ghidra.run("Discard Edits");
        GhidraSession.ui(() -> assertFalse(ghidra.editor().isEditing()));
        KbPage now = page("Net");
        assertEquals(net.getMarkdownBody(), now.getMarkdownBody());
        assertEquals("as if it wasn't edited", net.getLastModifiedAt(), now.getLastModifiedAt());
        GhidraSession.until("it's shown", () -> !text().contains("mistake"));
        assertTrue("but it's still there", new PageService(program).history(net.getId()).stream()
                .anyMatch(v -> v.page().getMarkdownBody().startsWith("A mistake. Another. ")));
    }

    /** Turned on in the dialog, asked by a program with the token, and turned
     *  off again. */
    @Test
    public void agentsReadOnlyWhenTheyMay() throws Exception {
        AgentAccess access = AgentAccess.get();
        assertFalse("off to begin with", access.isEnabled());
        assertFalse(agentsNote().isVisible());
        int free;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
            free = s.getLocalPort();
        }
        HttpClient http = HttpClient.newHttpClient();
        ghidra.dialog("AI Agent Access", "AI Agent Access", d -> {
            JTextField port = GhidraSession.find(d, JTextField.class, f -> "agents.port".equals(f.getName()));
            JCheckBox on = GhidraSession.find(d, JCheckBox.class, c -> "agents.enabled".equals(c.getName()));
            JTextArea setup = GhidraSession.find(d, JTextArea.class, a -> "agents.setup".equals(a.getName()));
            port.setText("80");
            on.doClick();
            assertFalse("not at that port", access.isEnabled() || on.isSelected());
            port.setText("" + free);
            on.doClick();
            assertTrue(access.problem(), access.isRunning());
            assertTrue(setup.getText(), setup.getText().contains(access.url())
                    && !setup.getText().contains(access.token()));
            assertTrue("ticked", on.isSelected());
            GhidraSession.press(d, "Close");
        });
        try {
            GhidraSession.until("the panel says so", () -> agentsNote().isVisible()
                    && agentsNote().getText().equals("Agents can read"));
            String page = ask(http, access, "kb_read_page", "{\"page\":\"Net\"}");
            assertTrue(page, page.contains("Sends with [[function:uart_send]]."));
            // Typed, and not left yet
            select(net);
            ghidra.run("Edit Page");
            type("More to come. ");
            GhidraSession.until("what's autosaved is there too", () -> ask(http, access, "kb_read_page",
                    "{\"page\":\"Net\"}").contains("More to come."));
            assertEquals("kb_read_page", access.requests().get(0).tool());

            String proposal = "{\"title\":\"Crypto\",\"text\":\"AES\",\"reason\":\"It's missing\"}";
            assertTrue(ask(http, access, "kb_propose_page", proposal).contains("turned proposing off"));
            ghidra.dialog("AI Agent Access", "AI Agent Access", d -> {
                JCheckBox may = GhidraSession.find(d, JCheckBox.class, c -> "agents.propose".equals(c.getName()));
                assertFalse("not unless it's asked for", may.isSelected());
                may.doClick();
                assertTrue(access.isProposing() && may.isSelected());
                GhidraSession.press(d, "Close");
            });
            GhidraSession.until("the panel says so", () -> agentsNote().getText().equals("Agents can propose"));
            // While the page above is still being written
            assertTrue(ask(http, access, "kb_propose_page", proposal).contains("Nothing has changed yet"));
            javax.swing.JLabel count = (javax.swing.JLabel) GhidraSession.field(GhidraSession.field(ghidra.panel(),
                    "statusBar"), "proposals");
            GhidraSession.until("and that there's one", () -> count.isVisible());
            assertNull("only proposed", page("Crypto"));
            ghidra.discard(program);
            GhidraSession.until("a closed program is out of reach", () -> ask(http, access, "kb_overview", "{}")
                    .contains("No program is open in Ghidra."));
        } finally {
            access.setProposing(false);
            access.set(false, AgentAccess.USUAL_PORT);
        }
        GhidraSession.until("the note is gone", () -> !agentsNote().isVisible());
    }

    private static String ask(HttpClient http, AgentAccess access, String tool, String arguments) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(access.url())).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + access.token()).POST(HttpRequest.BodyPublishers.ofString(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
                                + "\",\"arguments\":" + arguments + "}}")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }

    private javax.swing.JLabel agentsNote() throws Exception {
        return (javax.swing.JLabel) GhidraSession.field(GhidraSession.field(ghidra.panel(), "statusBar"), "agents");
    }


    @Test
    public void pagesFromANewerGhidraKBAreLeftAlone() throws Exception {
        String key = "kb.page." + net.getId() + ".body";
        change(() -> program.getOptions("Knowledge Base").setString(key, "\u00012\0later"));
        GhidraSession.until("it says so", () -> ((javax.swing.JLabel) GhidraSession.field(
                GhidraSession.field(ghidra.panel(), "statusBar"), "left")).getText()
                        .equals("1 page, and 1 that needs a newer GhidraKB"));
        select(boot);
        edit("Still works. ");
        assertEquals("\u00012\0later", program.getOptions("Knowledge Base").getString(key, null));
    }

    @Test
    public void embedsAreDrawnAndFollowTheProgram() throws Exception {
        select(boot);
        GhidraSession.until("code, structure and disassembly", () -> text().contains("log_msg(")
                && text().contains("version") && text().contains("ADD"));
        JScrollBar bar = ((JScrollPane) GhidraSession.field(ghidra.editor(), "viewerScroll")).getVerticalScrollBar();
        GhidraSession.ui(() -> bar.setValue(100));
        change(() -> function("log_msg").setName("log_line", SourceType.USER_DEFINED));
        GhidraSession.until("a callee's new name", () -> text().contains("log_line(") && !text().contains("log_msg("));
        GhidraSession.until("it stays where it was scrolled to", () -> bar.getValue() == 100);
        change(() -> function("add_five").setName("bump", SourceType.USER_DEFINED));
        GhidraSession.until("its own new name", () -> text().contains("bump(") && !text().contains("add_five"));
    }

    /** Embeds are read in the background, so a page can be drawn again at any
     *  moment: also while someone is scrolling. */
    @Test
    public void scrollingWhileAPageIsDrawnAgainIsKept() throws Exception {
        select(boot);
        GhidraSession.until("embeds are read", () -> text().contains("log_msg(") && text().contains("ADD"));
        Thread.sleep(500);
        JScrollBar bar = ((JScrollPane) GhidraSession.field(ghidra.editor(), "viewerScroll")).getVerticalScrollBar();
        GhidraSession.ui(() -> bar.setValue(40));
        GhidraSession.ui(() -> {
            ghidra.editor().embedsChanged();
            bar.setValue(100);
        });
        Thread.sleep(300);
        GhidraSession.ui(() -> assertEquals("where they scrolled to", 100, bar.getValue()));
        GhidraSession.ui(() -> ghidra.editor().embedsChanged());
        Thread.sleep(300);
        GhidraSession.ui(() -> assertEquals("and drawing it again keeps that", 100, bar.getValue()));
    }

    @Test
    public void aLinkGoesToTheListing() throws Exception {
        select(boot);
        GhidraSession.ui(() -> follow("function:add_five"));
        GhidraSession.until("the Listing is there", () -> address(0x403000)
                .equals(ghidra.tool.getService(CodeViewerService.class).getCurrentLocation().getAddress()));
        GhidraSession.ui(() -> follow("page:Net"));
        GhidraSession.until("the page opens", () -> shown("Net"));
    }

    @Test
    public void marginIconsOpenPages() throws Exception {
        MarkerService markers = ghidra.tool.getService(MarkerService.class);
        GhidraSession.until("an icon in the Listing", () -> {
            MarkerSet set = markers.getMarkerSet("Knowledge Base", program);
            return set != null && set.contains(address(0x403000));
        });
        GhidraSession.ui(() -> ghidra.tool.getService(ghidra.app.services.GoToService.class)
                .goTo(address(0x403000)));
        JComponent[] margin = new JComponent[1];
        GhidraSession.until("an icon in the Decompiler", () -> {
            Object icons = GhidraSession.field(GhidraSession.field(ghidra.panel(), "mentionsController"), "margins");
            margin[0] = (JComponent) GhidraSession.field(icons, "decompilerMargin");
            return margin[0] != null && margin[0].isShowing() && iconAt(margin[0]) >= 0;
        });
        GhidraSession.ui(() -> doubleClick(margin[0], iconAt(margin[0])));
        GhidraSession.until("its page opens", () -> shown("Boot"));
    }

    @Test
    public void aPageBecomesATemplate() throws Exception {
        select(net);
        ghidra.dialog("Save as Template", "Save as Template", d -> {
            GhidraSession.find(d, JTextField.class).setText("Driver");
            GhidraSession.press(d, "OK");
        });
        assertEquals("templates aren't pages", 2, ghidra.pages().pages().size());
        ghidra.dialog("New Page", "New Page", d -> {
            JComboBox<?> template = GhidraSession.find(d, JComboBox.class);
            for (int i = 0; i < template.getItemCount(); i++) {
                if (template.getItemAt(i).toString().contains("Driver")) {
                    template.setSelectedIndex(i);
                }
            }
            GhidraSession.find(d, JTextField.class).setText("SPI");
            GhidraSession.press(d, "OK");
        });
        assertEquals("Sends with [[function:uart_send]].", page("SPI").getMarkdownBody().trim());
        ghidra.run("Show Templates");
        GhidraSession.until("the folder is shown", () -> ghidra.tree().getSelectedPage() != null
                && ghidra.tree().getSelectedPage().getId().equals(kb.model.UserTemplates.FOLDER_ID));
        ghidra.run("Show Templates");
    }

    @Test
    public void aReportIsExported() throws Exception {
        Path folder = Files.createTempDirectory("kb-report");
        Path report = folder.resolve("firmware.bin - Boot.md");
        Preferences.setProperty("KnowledgeBase.exportFolder", folder.toString());
        select(boot);
        GhidraSession.answer(() -> {
            // The file chooser opens inside the same action, after the dialog.
            Thread chooser = new Thread(() -> choose(report));
            chooser.start();
            ghidra.action("Export Report").actionPerformed(new docking.DefaultActionContext(ghidra.panel()));
        }, "Export Report", d -> {
            GhidraSession.find(d, JRadioButton.class, b -> b.getText().contains("Boot")).doClick();
            GhidraSession.press(d, "Export\u2026");
        });
        GhidraSession.until("the file is written", () -> Files.exists(report) && Files.size(report) > 0);
        String text = Files.readString(report);
        assertTrue(text, text.contains("log_msg()") && text.contains("FwHeader"));
        assertFalse("only the chosen page", text.contains("Sends with"));
    }

    /** Accepts the name the file chooser suggests, once it's there. */
    private static void choose(Path report) {
        try {
            GhidraSession.until("the file chooser", () -> {
                JTextField name = fileName();
                return name != null && name.getText().equals(report.getFileName().toString());
            });
            GhidraSession.ui(() -> GhidraSession.press(SwingUtilities.getWindowAncestor(fileName()), "Export"));
        } catch (Throwable t) {
            t.printStackTrace(System.out);
        }
    }

    private static JTextField fileName() {
        for (java.awt.Window w : java.awt.Window.getWindows()) {
            JTextField name = !w.isShowing() ? null
                    : GhidraSession.find(w, JTextField.class, f -> "filenameTextField".equals(f.getName()));
            if (name != null) {
                return name;
            }
        }
        return null;
    }

    @Test
    public void graphMapAndDashboardOpen() throws Exception {
        ghidra.run("Knowledge Graph");
        GhidraSession.until("the graph's window", () -> ghidra.window("Knowledge Base Graphs") != null
                && ghidra.window("Knowledge Base Graphs").getComponent().isShowing());
        ghidra.run("Subsystem Map");
        Thread.sleep(300);
        ghidra.run("Dashboard");
        GhidraSession.until("the dashboard", () -> ghidra.editor().isShowingDashboard() && !text().isBlank());
        GhidraSession.ui(() -> ghidra.window("Knowledge Base Graphs").setVisible(false));
    }

    @Test
    public void pagesAndAFolderKeepUpWithEachOther() throws Exception {
        Path folder = Files.createTempDirectory("kb-sync");
        GhidraSession.ui(() -> new SyncService(program).setFolderPath(folder.toString()));
        ghidra.run("Refresh");
        GhidraSession.until("a file for each page", () -> files(folder).size() == 2);
        Path file = files(folder).stream().filter(p -> p.getFileName().toString().startsWith("Net")).findFirst().get();
        Thread.sleep(1500); // past the moment in which a write could be our own
        Files.writeString(file, Files.readString(file) + "\nAdded in another editor.\n");
        GhidraSession.until("the edit comes in by itself",
                () -> page("Net").getMarkdownBody().contains("Added in another editor."));
        GhidraSession.ui(() -> new PageService(program).saveBody(page("Net"), "From Ghidra.", "me"));
        GhidraSession.until("and goes out", () -> Files.readString(file).contains("From Ghidra."));
        GhidraSession.ui(() -> new SyncService(program).disable());
    }

    @Test
    public void followsTheThemeWhileAPageIsOpen() throws Exception {
        select(net);
        JLabel title = (JLabel) GhidraSession.field(ghidra.editor(), "titleLabel");
        System.gc(); // Ghidra doesn't hold on to who listens
        ThemeManager themes = ThemeManager.getInstance();
        GTheme before = themes.getActiveTheme();
        java.awt.Color light = title.getForeground();
        GhidraSession.ui(() -> themes.setTheme(new FlatDarkTheme()));
        try {
            GhidraSession.until("the page is in the new colors", () -> KbTheme.isDark()
                    && !title.getForeground().equals(light)
                    && title.getForeground().equals(KbTheme.foreground()));
        } finally {
            GhidraSession.ui(() -> themes.setTheme(before));
        }
        GhidraSession.until("and back", () -> title.getForeground().equals(light));
    }

    @Test
    public void optionsTakeEffectAtOnce() throws Exception {
        MarkerService markers = ghidra.tool.getService(MarkerService.class);
        GhidraSession.until("icons", () -> markers.getMarkerSet("Knowledge Base", program) != null);
        var options = ghidra.tool.getOptions(KbOptions.CATEGORY);
        GhidraSession.ui(() -> options.setBoolean(KbOptions.MARGIN_ICONS, false));
        GhidraSession.until("no icons", () -> markers.getMarkerSet("Knowledge Base", program) == null);
        GhidraSession.ui(() -> options.setBoolean(KbOptions.MARGIN_ICONS, true));
        GhidraSession.until("icons again", () -> markers.getMarkerSet("Knowledge Base", program) != null);
    }

    @Test
    public void thePluginCanBeRemovedAndAddedAgain() throws Exception {
        GhidraSession.ui(() -> ghidra.tool.removePlugins(List.of(ghidra.plugin())));
        GhidraSession.ui(() -> {
            assertNull("the panel goes", ghidra.window("Knowledge Base"));
            assertNull("the graphs go", ghidra.window("Knowledge Base Graphs"));
            assertTrue("the actions go",
                    ghidra.tool.getAllActions().stream().noneMatch(a -> a.getOwner().equals("KB")));
        });
        GhidraSession.ui(() -> assertNull(ghidra.tool.getService(MarkerService.class)
                .getMarkerSet("Knowledge Base", program)));
        GhidraSession.ui(() -> ghidra.tool.addPlugins(List.of(KnowledgeBasePlugin.class.getName())));
        GhidraSession.until("the pages are back", () -> ghidra.pages().pages().size() == 2);
    }

    // ----------------------------------------------------------------

    private void select(KbPage page) throws Exception {
        GhidraSession.ui(() -> ghidra.tree().selectPage(page.getId()));
        GhidraSession.until(page.getTitle() + " is shown", () -> shown(page.getTitle()));
    }

    private boolean shown(String title) throws Exception {
        KbPage page = (KbPage) GhidraSession.field(ghidra.editor(), "shownPage");
        return page != null && page.getTitle().equals(title) && !ghidra.editor().isShowingDashboard();
    }

    private KbPage page(String title) throws Exception {
        return new PageService(program).loadAll().stream().filter(p -> p.getTitle().equals(title)).findFirst()
                .orElse(null);
    }

    private void type(String text) throws Exception {
        GhidraSession.ui(() -> ((JTextArea) GhidraSession.field(ghidra.editor(), "editorArea"))
                .replaceSelection(text));
    }

    private String text() throws Exception {
        JEditorPane pane = (JEditorPane) GhidraSession.field(ghidra.editor(), "viewerPane");
        return pane.getDocument().getText(0, pane.getDocument().getLength());
    }

    /** Clicks the first link to this target in the page shown. */
    private void follow(String target) throws Exception {
        JEditorPane pane = (JEditorPane) GhidraSession.field(ghidra.editor(), "viewerPane");
        var links = ((javax.swing.text.html.HTMLDocument) pane.getDocument())
                .getIterator(javax.swing.text.html.HTML.Tag.A);
        for (; links.isValid(); links.next()) {
            String href = (String) links.getAttributes().getAttribute(javax.swing.text.html.HTML.Attribute.HREF);
            if (href != null && href.contains(target.substring(target.indexOf(':') + 1))) {
                pane.fireHyperlinkUpdate(new HyperlinkEvent(pane, HyperlinkEvent.EventType.ACTIVATED, null, href));
                return;
            }
        }
        throw new AssertionError("No link to " + target);
    }


    private Address address(long offset) {
        return program.getAddressFactory().getDefaultAddressSpace().getAddress(offset);
    }

    private ghidra.program.model.listing.Function function(String name) {
        return kb.storage.KbTargets.findFunction(program, name);
    }

    private void change(TestProgram.Work work) throws Exception {
        GhidraSession.ui(() -> {
            int tx = program.startTransaction("test");
            try {
                work.run();
            } finally {
                program.endTransaction(tx, true);
            }
        });
    }

    private static List<Path> files(Path folder) throws Exception {
        try (Stream<Path> all = Files.walk(folder)) {
            return all.filter(p -> p.toString().endsWith(".md")).toList();
        }
    }

    /** Where the margin's first icon is; -1 if it has none. */
    private static int iconAt(JComponent margin) {
        for (int y = 0; y < margin.getHeight(); y += 2) {
            if (margin.getToolTipText(new MouseEvent(margin, 0, 0, 0, 3, y, 0, false)) != null) {
                return y;
            }
        }
        return -1;
    }

    private static void doubleClick(Component c, int y) {
        MouseEvent e = new MouseEvent(c, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
                InputEvent.BUTTON1_DOWN_MASK, 5, y, 2, false, MouseEvent.BUTTON1);
        for (MouseListener l : c.getMouseListeners()) {
            l.mouseClicked(e);
        }
    }
}
