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

import docking.ActionContext;
import docking.ComponentProvider;
import docking.DockingUtils;
import docking.WindowPosition;
import docking.action.DockingAction;
import docking.action.KeyBindingData;
import docking.action.MenuData;
import docking.action.ToggleDockingAction;
import docking.action.ToolBarData;
import help.Help;
import ghidra.framework.plugintool.PluginTool;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import kb.mcp.AgentAccess;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.subsystem.Subsystem.Member;
import kb.ui.AboutDialog;
import kb.ui.AgentDialog;
import kb.ui.KbArt;
import kb.ui.KbIcons;
import kb.ui.StatusBar;
import ghidra.util.HelpLocation;
import resources.Icons;
import resources.ResourceManager;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JSplitPane;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.List;

/**
 * Main docking panel for the Knowledge Base plugin.
 *
 * This class is intentionally thin -- it's the Ghidra glue (ComponentProvider
 * lifecycle, toolbar action registration) and nothing else. All the actual
 * behavior lives in:
 *   PageController    orchestrates every action, wires everything together
 *   PageService        persistence + page business logic (KbPageStore, transactions)
 *   SyncService         sync orchestration (kb.sync.*, the file watcher, debouncing)
 *   TreeController      the page tree + search/filter + drag-and-drop wiring
 *   GraphProvider       the Knowledge Graph and Subsystem Map window
 *   ProposalsProvider   the window to decide on what AI agents proposed
 *   EditorController    the breadcrumb/byline/tags/viewer/editor panel
 *
 * This split exists deliberately -- the panel used to be one 1000+ line
 * class doing UI, persistence, sync, navigation, and tree operations at once.
 */
public class KnowledgeBaseProvider extends ComponentProvider {

    private final PluginTool tool;
    private Program program;

    private JPanel mainPanel;
    private TreeController treeController;
    private EditorController editorController;
    private PageController pageController;
    private MentionsController mentionsController;
    private StatusBar statusBar;
    private KbOptions options;
    private GraphProvider graphs;
    private ProposalsProvider proposals;
    private AgentDialog agentDialog;
    private AboutDialog aboutDialog;
    private final Runnable agentsListener = () -> SwingUtilities.invokeLater(this::showAgents);

    public KnowledgeBaseProvider(PluginTool tool, Program program) {
        super(tool, "Knowledge Base", "KB");
        this.tool = tool;
        this.program = program;

        setIcon(KbArt.BOOK.icon(16));
        setHelpLocation(help("KnowledgeBase_Overview"));
        setDefaultWindowPosition(WindowPosition.RIGHT);

        initializeUI();
        initializeActions();
        loadKnowledgeBase();

        setVisible(true);
    }

    // ----------------------------------------------------------------
    // Program lifecycle (called from the plugin on program open/close/activate)
    // ----------------------------------------------------------------

    public void programOpened(Program newProgram) {
        this.program = newProgram;
        pageController.programOpened(newProgram);
    }

    /** The plugin is going away. */
    void dispose() {
        AgentAccess.get().removeListener(agentsListener);
        if (agentDialog != null) {
            agentDialog.close();
        }
        if (aboutDialog != null) {
            aboutDialog.close();
        }
        options.dispose();
        pageController.dispose();
        graphs.dispose();
        proposals.dispose();
        mentionsController.dispose();
        // Ghidra only does this itself for what's registered under the
        // plugin's own name, and the panel's is "KB".
        removeFromTool();
    }

    public void programClosed() {
        this.program = null;
        pageController.programClosed();
    }

    /** The Listing/Decompiler cursor moved (forwarded by the plugin). */
    public void locationChanged(ProgramLocation location) {
        mentionsController.locationChanged(location);
        pageController.setCursorLocation(location);
    }

    /** Opens a page from a margin icon, bringing the panel up if it's closed
     *  or behind another. */
    private void openFromMargin(KbPage page) {
        tool.showComponentProvider(this, true);
        toFront();
        pageController.onMentionSelected(page);
    }

    /** Asked by the plugin before Ghidra closes a program; flushes the
     *  page being edited. Returns false to cancel the close (never, today). */
    public boolean canCloseProgram(Program closing) {
        return pageController.canCloseProgram(closing);
    }

    /** Asks which subsystem to add these functions or types to. */
    void addToSubsystem(List<Member> members) {
        graphs.addToSubsystem(members);
    }

    /** Inserts a kb-link into the selected page's editor (opening it). */
    public void insertReference(KbReference ref) {
        pageController.insertReference(ref);
    }

    /** Where agents' access is turned on or off. */
    private void openAgentAccess() {
        if (agentDialog != null && agentDialog.isVisible()) {
            agentDialog.toFront();
            return;
        }
        agentDialog = new AgentDialog(AgentAccess.get());
        tool.showDialog(agentDialog, this);
    }

    private void openAbout() {
        if (aboutDialog != null && aboutDialog.isVisible()) {
            aboutDialog.toFront();
            return;
        }
        aboutDialog = new AboutDialog(this::openGuide);
        tool.showDialog(aboutDialog, this);
    }

    private void openGuide() {
        Help.getHelpService().showHelp(help("Getting_Started"), false, mainPanel);
    }

    private void showAgents() {
        AgentAccess access = AgentAccess.get();
        statusBar.setAgents(!access.isEnabled() ? null : !access.isRunning() ? "Agents can't connect"
                : access.isProposing() ? "Agents can propose" : "Agents can read", access.problem());
    }

    // ----------------------------------------------------------------
    // Construction
    // ----------------------------------------------------------------

    private void initializeUI() {
        mainPanel = new JPanel(new BorderLayout());

        // PageController needs to exist before TreeController/EditorController
        // can be given it as their selection-listener/callback, but it needs
        // both of *them* to actually do anything -- broken by constructing
        // it first (it does nothing until a user interacts with the UI,
        // which can't happen before this method returns) and wiring the
        // other two in once they exist.
        pageController = new PageController(tool, mainPanel);
        treeController = new TreeController(pageController, pageController, pageController);
        editorController = new EditorController(pageController);
        mentionsController = new MentionsController(pageController, pageController, pageController::knowledgeMap,
                new MarginIcons(tool, this::openFromMargin));
        statusBar = new StatusBar(this::openAgentAccess, () -> proposals.open(), this::openAbout);
        AgentAccess.get().addListener(agentsListener);
        showAgents();
        pageController.wire(treeController, editorController, mentionsController, statusBar);
        options = new KbOptions(tool, pageController::optionsChanged);
        pageController.setOptions(options);
        graphs = new GraphProvider(tool, pageController);
        pageController.setGraphs(graphs, () -> tool.showComponentProvider(this, true));
        proposals = new ProposalsProvider(tool, pageController, statusBar::setProposals);
        pageController.setProposals(proposals);
        pageController.setStartActions(this::openAgentAccess, this::openGuide);
        editorController.setWorkflow(options.workflow());
        editorController.setMermaidEnabled(options.mermaidEnabled());
        editorController.setEmbedsEnabled(options.embedsEnabled());
        mentionsController.setDiscoveryEnabled(options.discoveryEnabled());
        mentionsController.setMarginIconsEnabled(options.marginIconsEnabled());
        treeController.setWorkflow(options.workflow());

        // Left side: the page tree, with the "Mentioned here" list under it.
        JSplitPane leftPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                treeController.getComponent(), mentionsController.getComponent());
        leftPane.setResizeWeight(0.7); // extra height goes mostly to the tree

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                leftPane, editorController.getComponent());
        splitPane.setDividerLocation(240);
        splitPane.setResizeWeight(0.0);
        splitPane.setBorder(BorderFactory.createEmptyBorder());
        leftPane.setBorder(BorderFactory.createEmptyBorder());

        mainPanel.add(splitPane, BorderLayout.CENTER);
        mainPanel.add(statusBar, BorderLayout.SOUTH);
    }

    /** A section of the help page (src/main/help/.../KnowledgeBase.html). */
    private static HelpLocation help(String anchor) {
        return new HelpLocation("KnowledgeBasePlugin", anchor);
    }

    private void initializeActions() {
        String pageGroup = "1_page";
        String syncGroup = "2_sync";

        DockingAction dashboardAction = new DockingAction("Dashboard", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.showDashboard();
            }
        };
        dashboardAction.setToolBarData(new ToolBarData(KbIcons.DASHBOARD, "0_home"));
        dashboardAction.setDescription("Show the dashboard: statuses, tags, tasks, coverage and suggestions");
        dashboardAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_D,
                DockingUtils.CONTROL_KEY_MODIFIER_MASK | InputEvent.SHIFT_DOWN_MASK));
        dashboardAction.setHelpLocation(help("Dashboard"));
        addLocalAction(dashboardAction);

        DockingAction graphAction = new DockingAction("Knowledge Graph", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.showKnowledgeGraph();
            }
        };
        graphAction.setToolBarData(new ToolBarData(KbIcons.GRAPH, "0_home"));
        graphAction.setDescription("Show how pages, functions, data types and subsystems are related");
        graphAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_G,
                DockingUtils.CONTROL_KEY_MODIFIER_MASK | InputEvent.SHIFT_DOWN_MASK));
        graphAction.setHelpLocation(help("Knowledge_Graph"));
        addLocalAction(graphAction);

        DockingAction mapAction = new DockingAction("Subsystem Map", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                graphs.showSubsystem(null);
            }
        };
        mapAction.setToolBarData(new ToolBarData(KbIcons.SUBSYSTEMS, "0_home"));
        mapAction.setDescription("Group functions and data types into subsystems, and see how those depend on each other");
        mapAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_M,
                DockingUtils.CONTROL_KEY_MODIFIER_MASK | InputEvent.SHIFT_DOWN_MASK));
        mapAction.setHelpLocation(help("Subsystem_Map"));
        addLocalAction(mapAction);

        DockingAction newPageAction = new DockingAction("New Page", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.createPage(null);
            }
        };
        newPageAction.setToolBarData(new ToolBarData(KbIcons.NEW_PAGE, pageGroup));
        newPageAction.setDescription("Create a new top-level page");
        newPageAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_N,
                DockingUtils.CONTROL_KEY_MODIFIER_MASK | InputEvent.SHIFT_DOWN_MASK));
        newPageAction.setHelpLocation(help("New_Page"));
        addLocalAction(newPageAction);

        DockingAction newSubPageAction = new DockingAction("New Sub-Page", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.createSubPage();
            }
        };
        newSubPageAction.setToolBarData(new ToolBarData(KbIcons.NEW_SUB_PAGE, pageGroup));
        newSubPageAction.setDescription("Create a sub-page under the selected page");
        newSubPageAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_N,
                DockingUtils.CONTROL_KEY_MODIFIER_MASK | InputEvent.ALT_DOWN_MASK));
        newSubPageAction.setHelpLocation(help("New_Sub_Page"));
        addLocalAction(newSubPageAction);

        DockingAction editAction = new DockingAction("Edit Page", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.toggleEditMode();
            }
        };
        editAction.setDescription("Start or finish editing the selected page");
        editAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_E, DockingUtils.CONTROL_KEY_MODIFIER_MASK));
        editAction.setHelpLocation(help("Edit_Page"));
        addLocalAction(editAction);

        DockingAction discardAction = new DockingAction("Discard Edits", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.onDiscardEdits();
            }
        };
        discardAction.setDescription("Stop editing and put the page's text back as it was");
        discardAction.setHelpLocation(help("Edit_Page"));
        addLocalAction(discardAction);

        DockingAction historyAction = new DockingAction("Page History", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.onShowHistory();
            }
        };
        historyAction.setMenuBarData(new MenuData(new String[] { "Page History\u2026" }, null, "history"));
        historyAction.setDescription("Compare the selected page with its earlier versions, or go back to one");
        historyAction.setHelpLocation(help("Page_History"));
        addLocalAction(historyAction);

        DockingAction renameAction = new DockingAction("Rename Page", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.renamePage();
            }
        };
        renameAction.setToolBarData(
                new ToolBarData(ResourceManager.loadImage("images/textfield_rename.png"), pageGroup));
        renameAction.setDescription("Rename the selected page");
        renameAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_F2, 0));
        renameAction.setHelpLocation(help("Rename_Page"));
        addLocalAction(renameAction);

        DockingAction deleteAction = new DockingAction("Delete Page", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.deleteSelectedPage();
            }
        };
        deleteAction.setToolBarData(new ToolBarData(Icons.DELETE_ICON, pageGroup));
        deleteAction.setDescription("Delete the selected page (and its sub-pages)");
        deleteAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_DELETE, 0));
        deleteAction.setHelpLocation(help("Delete_Page"));
        addLocalAction(deleteAction);

        DockingAction syncFolderAction = new DockingAction("Sync Folder", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.configureSyncFolder();
            }
        };
        syncFolderAction.setToolBarData(
                new ToolBarData(ResourceManager.loadImage("images/sync_enabled.png"), syncGroup));
        syncFolderAction.setDescription(
                "Sync this Knowledge Base with a folder of markdown files (e.g. an Obsidian vault)");
        syncFolderAction.setHelpLocation(help("Sync_Folder"));
        addLocalAction(syncFolderAction);

        DockingAction refreshAction = new DockingAction("Refresh", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.refreshAndSync();
            }
        };
        refreshAction.setToolBarData(new ToolBarData(Icons.REFRESH_ICON, syncGroup));
        refreshAction.setDescription("Reload pages from the program (and the sync folder)");
        refreshAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_F5, 0));
        refreshAction.setHelpLocation(help("Refresh"));
        addLocalAction(refreshAction);

        // In the panel's own menu: templates are for now and then.
        ToggleDockingAction showTemplatesAction = new ToggleDockingAction("Show Templates", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.setShowTemplates(isSelected());
            }
        };
        showTemplatesAction.setMenuBarData(new MenuData(new String[] { "Show Templates" }, null, "templates"));
        showTemplatesAction.setDescription("List your own page templates under the pages, to edit or add to them");
        showTemplatesAction.setSelected(pageController.isShowingTemplates());
        showTemplatesAction.setHelpLocation(help("Templates"));
        addLocalAction(showTemplatesAction);

        DockingAction saveTemplateAction = new DockingAction("Save as Template", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.saveAsTemplate();
            }
        };
        saveTemplateAction.setMenuBarData(
                new MenuData(new String[] { "Save as Template\u2026" }, null, "templates"));
        saveTemplateAction.setDescription("Offer the selected page's text and tags as a template for new pages");
        saveTemplateAction.setHelpLocation(help("Templates"));
        addLocalAction(saveTemplateAction);

        DockingAction exportAction = new DockingAction("Export Report", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.exportReport();
            }
        };
        exportAction.setMenuBarData(new MenuData(new String[] { "Export Report\u2026" }, null, "export"));
        exportAction.setDescription("Write pages to one markdown file that can be read without Ghidra");
        exportAction.setHelpLocation(help("Export"));
        addLocalAction(exportAction);

        DockingAction agentsAction = new DockingAction("AI Agent Access", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                openAgentAccess();
            }
        };
        agentsAction.setMenuBarData(new MenuData(new String[] { "AI Agent Access\u2026" }, null, "zz_agents"));
        agentsAction.setDescription("Let AI agents on this computer read the Knowledge Base or propose changes, and see what they ask");
        agentsAction.setHelpLocation(help("AI_Agents"));
        addLocalAction(agentsAction);

        DockingAction proposalsAction = new DockingAction("Agent Proposals", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                proposals.open();
            }
        };
        proposalsAction.setMenuBarData(new MenuData(new String[] { "Agent Proposals" }, null, "zz_agents"));
        proposalsAction.setDescription("Accept, edit or reject what AI agents propose");
        proposalsAction.setHelpLocation(help("Agent_Proposals"));
        addLocalAction(proposalsAction);

        DockingAction aboutAction = new DockingAction("About GhidraKB", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                openAbout();
            }
        };
        aboutAction.setMenuBarData(new MenuData(new String[] { "About GhidraKB" }, null, "zzz_about"));
        aboutAction.setDescription("Which version this is, what's new, and where to report a problem");
        aboutAction.setHelpLocation(help("About"));
        addLocalAction(aboutAction);

        // Keyboard-only editing shortcuts -- no toolbar/menu presence, just
        // a default keybinding. Like every other local action here, the
        // binding is user-rebindable via Ghidra's own Edit -> Tool Options
        // -> Key Bindings screen (search "Knowledge Base").
        DockingAction boldAction = new DockingAction("Bold", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.toggleBold();
            }
        };
        boldAction.setDescription("Wrap the selection in the editor with **bold**");
        boldAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_B, DockingUtils.CONTROL_KEY_MODIFIER_MASK));
        boldAction.setHelpLocation(help("Writing"));
        addLocalAction(boldAction);

        DockingAction italicAction = new DockingAction("Italic", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.toggleItalic();
            }
        };
        italicAction.setDescription("Wrap the selection in the editor with *italics*");
        italicAction.setKeyBindingData(new KeyBindingData(KeyEvent.VK_I, DockingUtils.CONTROL_KEY_MODIFIER_MASK));
        italicAction.setHelpLocation(help("Writing"));
        addLocalAction(italicAction);

        DockingAction insertReferenceAction = new DockingAction("Insert Reference", getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                pageController.showInsertReferenceMenu();
            }
        };
        insertReferenceAction.setDescription(
                "Open the Insert Reference menu (address/function/bookmark/symbol/data type/page) at the cursor");
        insertReferenceAction.setKeyBindingData(
                new KeyBindingData(KeyEvent.VK_K, DockingUtils.CONTROL_KEY_MODIFIER_MASK));
        insertReferenceAction.setHelpLocation(help("Links"));
        addLocalAction(insertReferenceAction);
    }

    private void loadKnowledgeBase() {
        pageController.programOpened(program);
    }

    @Override
    public JComponent getComponent() {
        return mainPanel;
    }
}
