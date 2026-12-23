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

import docking.widgets.filechooser.GhidraFileChooser;
import ghidra.app.decompiler.DecompileOptions;
import ghidra.app.decompiler.component.DecompilerUtils;
import ghidra.framework.model.DomainObjectChangeRecord;
import ghidra.framework.model.DomainObjectChangedEvent;
import ghidra.framework.model.DomainObjectEvent;
import ghidra.framework.model.DomainObjectListener;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.preferences.Preferences;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import ghidra.util.Msg;
import kb.embed.Embed;
import kb.embed.EmbedContent;
import kb.embed.EmbedLibrary;
import kb.embed.EmbedReader;
import kb.export.MarkdownReport;
import kb.export.ReportPages;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.storage.CurrentUser;
import kb.storage.KbLinkResolver;
import kb.storage.KbPageCodec;
import kb.storage.KbPageStore;
import kb.storage.PageHistory;
import kb.storage.PageHistory.Version;
import kb.storage.LinkChecker;
import kb.links.LinkCompletion;
import kb.links.LinkRewriter;
import kb.links.LinkSuggestions;
import kb.links.RenameEvents;
import kb.subsystem.SubsystemService;
import kb.sync.ExternalPage;
import kb.sync.MarkdownSyncEngine;
import kb.ui.ExportDialog;
import kb.ui.HistoryDialog;
import kb.ui.KbPageTransferHandler;
import kb.ui.MentionsPanel;
import kb.ui.StatusBar;
import kb.model.TaskLists;
import kb.model.PageStatus;
import kb.dashboard.DashboardStats;
import kb.discovery.Discovery;
import kb.discovery.DiscoveryService;
import kb.discovery.KnowledgeMap;
import kb.discovery.KnowledgeMapBuilder;
import kb.storage.KbTargets;
import kb.ui.DashboardRenderer;
import ghidra.util.exception.CancelledException;
import ghidra.util.filechooser.ExtensionFileFilter;
import ghidra.util.task.Task;
import ghidra.util.task.TaskLauncher;
import ghidra.util.task.TaskMonitor;
import javax.swing.SwingWorker;
import kb.model.PageTemplates;
import kb.model.UserTemplates;
import kb.ui.NewPageDialog;
import kb.ui.ProposalPanel;
import kb.ui.WelcomeRenderer;
import ghidra.program.model.listing.Function;
import java.time.LocalDate;

import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Component;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Orchestrates every user-facing action. Together with TreeController and
 * EditorController, drives PageService and SyncService, and owns the
 * JOptionPane/JFileChooser dialogs.
 */
public class PageController implements TreeController.SelectionListener, KbPageTransferHandler.Callback,
        EditorController.Listener, MarkdownSyncEngine.ConflictResolver, TreeController.ContextMenuListener,
        MentionsPanel.Listener, kb.ui.DiscoveryPanel.Listener, GraphHost, ProposalPanel.Host {

    /** How long to wait after the last keystroke before autosaving the body
     *  to the Program -- long enough to not fire mid-word on every
     *  keystroke, short enough that a crash or panel close loses at most a
     *  fraction of a second of typing. */
    private static final int AUTOSAVE_DELAY_MS = 700;

    private static final String EXPORT_DIR_PREF = "KnowledgeBase.exportFolder";
    private static final String SHOW_TEMPLATES_PREF = "KnowledgeBase.showTemplates";

    private static final String NO_PROGRAM =
            "No program open\n\nOpen a program in the CodeBrowser to see its Knowledge Base.";

    private final PluginTool tool;
    private final Component dialogParent;
    // Not final: TreeController/EditorController NEED this controller as
    // their selection-listener/callback at *their* construction time, so
    // this controller has to exist first with these two filled in just
    // after, via wire() -- see KnowledgeBaseProvider.initializeUI().
    private TreeController treeController;
    private EditorController editorController;
    private MentionsController mentionsController;
    private StatusBar statusBar;
    private KbOptions options;
    private GraphProvider graphs;
    private ProposalsProvider proposals;
    private Runnable openAgents = () -> { };
    private Runnable openGuide = () -> { };
    /** Brings the Knowledge Base panel to the front. */
    private Runnable showPanel = () -> {
    };

    // Dashboard figures that walk the program, and the knowledge map they
    // (and Knowledge Discovery) are built from; see showDashboard().
    private DashboardRenderer.ProgramFacts dashboardFacts;
    private long dashboardFactsKey = -1;
    private Program dashboardFactsProgram;
    private boolean dashboardFactsDiscovery;
    private SwingWorker<DashboardRenderer.ProgramFacts, Void> dashboardWorker;
    private long dashboardWorkerKey = -1;
    private Program dashboardWorkerProgram;
    private final Object knowledgeLock = new Object();
    private KnowledgeMap knowledge;
    private Program knowledgeProgram;
    private long knowledgeKey = -1;

    private Program program;
    private SyncService syncService;
    /** The sync pass running in the background, if any. */
    private SwingWorker<Boolean, Void> syncWorker;
    /** Another pass was asked for while one was running. */
    private boolean syncAgain;
    /** The Program and its modification number when the last pass ended:
     *  refresh() skips the folder scan while they're unchanged. */
    private Program syncedProgram;
    private long syncedModification = -1;
    /** The Knowledge Base's pages: everything stored except templates. */
    private List<KbPage> allPages = List.of();
    /** The templates folder and what's in it (see UserTemplates). */
    private List<KbPage> templatePages = List.of();
    private boolean showTemplates = Boolean.parseBoolean(
            Preferences.getProperty(SHOW_TEMPLATES_PREF, "false"));

    // [[ completion lists for the open program, and the Listing/Decompiler
    // cursor (offered first for address links).
    private LinkSuggestions linkSuggestions;
    private Address cursorAddress;

    /** What the pages' embeds show, read in the background. */
    private final EmbedLibrary embeds;

    // Debounced autosave for the page currently open in the editor -- see
    // onContentChanged/persistNow/onEditorFocusLost below.
    private Timer autosaveTimer;

    // Coalesces Program changes (floods of them during auto-analysis) into
    // at most one broken-link re-check of the shown page per second.
    private final Timer linkStatusTimer = newOneShotTimer(1000, () -> editorController.refreshLinkStatus());

    private static Timer newOneShotTimer(int delayMs, Runnable action) {
        Timer t = new Timer(delayMs, e -> action.run());
        t.setRepeats(false);
        return t;
    }
    private boolean dirty;

    // The current editing session: what its autosaves are recorded under in the
    // page's history, and the page as it was (what Discard goes back to).
    private String editSession;
    private KbPage beforeEditing;

    // Reloads the panel when the Program's Knowledge Base data changes
    // underneath it: undo/redo, merges, scripts, or any other writer.
    private final DomainObjectListener programListener = this::onProgramChanged;
    private boolean reloadQueued;

    public PageController(PluginTool tool, Component dialogParent) {
        this.tool = tool;
        this.dialogParent = dialogParent;
        embeds = new EmbedLibrary(p -> DecompilerUtils.getDecompileOptions(tool, p),
                () -> editorController.embedsChanged());
        embeds.onStale(() -> embeds.refresh(editorController.shownEmbeds()));
    }

    void wire(TreeController treeController, EditorController editorController,
            MentionsController mentionsController, StatusBar statusBar) {
        this.treeController = treeController;
        this.editorController = editorController;
        this.mentionsController = mentionsController;
        this.statusBar = statusBar;
    }

    // -------------------------------
    // Program lifecycle
    // -------------------------------

    public void programOpened(Program newProgram) {
        if (newProgram != program) {
            detachProgramListener();
            this.program = newProgram;
            if (program != null) {
                program.addListener(programListener);
            }
            embeds.setProgram(program);
            mentionsController.setProgram(program);
            linkSuggestions = null;
            cursorAddress = null;
            allPages = List.of();
            templatePages = List.of();
            if (graphs != null) {
                graphs.programChanged();
            }
            if (proposals != null) {
                proposals.programChanged();
            }
        }
        refresh();
    }

    private void detachProgramListener() {
        if (program != null) {
            program.removeListener(programListener);
        }
    }

    /**
     * Undo/redo arrives as RESTORED ("assume everything is stale"); any write
     * to a Knowledge Base option -- ours included -- as PROPERTY_CHANGED
     * naming that option. Bursts are coalesced into one deferred check, which
     * only reloads if the stored pages actually differ from what's shown, so
     * the panel's own saves (autosave included) don't trigger extra reloads.
     */
    private void onProgramChanged(DomainObjectChangedEvent ev) {
        // Any change (a rename, a new function, a bookmark) can change what
        // links resolve to, so the mentions panel re-resolves lazily and the
        // shown page re-checks which of its links are broken.
        mentionsController.programContentChanged();
        if (graphs != null) {
            graphs.programContentChanged();
        }
        if (!linkStatusTimer.isRunning()) {
            linkStatusTimer.start();
        }
        followRenames(ev);
        if (changesMoreThanPages(ev)) {
            embeds.programChanged();
        }

        boolean relevant = ev.contains(DomainObjectEvent.RESTORED);
        if (!relevant && ev.contains(DomainObjectEvent.PROPERTY_CHANGED)) {
            for (DomainObjectChangeRecord rec : ev) {
                // For PROPERTY_CHANGED, Ghidra puts the option name in oldValue.
                if (rec.getEventType() == DomainObjectEvent.PROPERTY_CHANGED
                        && KbPageStore.isKnowledgeBaseOption(rec.getOldValue())) {
                    relevant = true;
                    break;
                }
            }
        }
        if (!relevant || reloadQueued) {
            return;
        }
        reloadQueued = true;
        SwingUtilities.invokeLater(() -> {
            reloadQueued = false;
            reloadIfChanged();
        });
    }

    /** Whether anything but the Knowledge Base's own data changed: saving a
     *  page (which autosave does all the time) can't change what embeds
     *  show, so it isn't worth decompiling everything again. */
    private static boolean changesMoreThanPages(DomainObjectChangedEvent ev) {
        for (DomainObjectChangeRecord rec : ev) {
            if (rec.getEventType() != DomainObjectEvent.PROPERTY_CHANGED
                    || !KbPageStore.isKnowledgeBaseOption(rec.getOldValue())) {
                return true;
            }
        }
        return false;
    }

    /** Keeps links working across renames: a function, label, data type or
     *  category renamed in Ghidra gets the links that named it rewritten
     *  (as their own undoable step, after the rename's). Undo/redo brings
     *  no rename records, so it never triggers a rewrite. */
    private void followRenames(DomainObjectChangedEvent ev) {
        if (program == null || ev.contains(DomainObjectEvent.RESTORED)) {
            return;
        }
        List<LinkRewriter.Retarget> retargets = RenameEvents.retargets(program, ev);
        if (retargets.isEmpty()) {
            return;
        }
        Program renamedIn = program;
        SwingUtilities.invokeLater(() -> {
            if (program != renamedIn || program.isClosed()) {
                return;
            }
            // Save any typing first, so the rewrite applies to it and the
            // editor then shows the rewritten text (see onPageSelected).
            persistNow();
            if (beforeEditing != null) {
                beforeEditing.setMarkdownBody(LinkRewriter.rewrite(beforeEditing.getMarkdownBody(), retargets));
            }
            new SubsystemService(program).retarget(retargets);
            if (new PageService(program).retargetLinks(retargets, CurrentUser.get()) > 0) {
                refresh();
            }
        });
    }

    private void reloadIfChanged() {
        if (program == null || program.isClosed()) {
            return;
        }
        if (snapshot(new PageService(program).loadAll()).equals(snapshot(storedPages()))) {
            return;
        }
        refresh();
    }

    /** Every page's stored form, by id: equal snapshots mean nothing a user
     *  could see has changed. */
    private static Map<String, String> snapshot(List<KbPage> pages) {
        Map<String, String> result = new HashMap<>();
        for (KbPage p : pages) {
            result.put(p.getId(), KbPageCodec.encode(p));
        }
        return result;
    }

    /** Refresh (F5): reload, and sync with the folder even if nothing
     *  seems to have changed. */
    public void refreshAndSync() {
        syncedProgram = null;
        refresh();
    }

    /**
     * Runs a sync pass in the background (reading the folder, writing files
     * and pages there; questions are asked on the Swing thread, with no
     * transaction open). One pass at a time: asking during a pass queues
     * one more after it. When a pass changed pages, the panel reloads.
     */
    void requestSync() {
        if (program == null || syncService == null || !syncService.isConfigured()) {
            return;
        }
        if (syncWorker != null) {
            syncAgain = true;
            return;
        }
        Program p = program;
        SyncService s = syncService;
        long startModification = p.getModificationNumber();
        statusBar.setSyncing(true);
        syncWorker = new SwingWorker<>() {
            @Override
            protected Boolean doInBackground() {
                return s.reconcile(PageController.this);
            }

            @Override
            protected void done() {
                syncWorker = null;
                statusBar.setSyncing(false);
                boolean changed = false;
                try {
                    changed = get();
                } catch (Exception e) {
                    // The program closed mid-pass, say; the engine logs its
                    // own I/O problems.
                    Msg.debug(PageController.this, "Knowledge Base sync pass failed", e);
                }
                if (p != program || p.isClosed()) {
                    return;
                }
                long now = p.getModificationNumber();
                syncedProgram = p;
                syncedModification = now;
                // Edits made while the pass ran may not have been synced; a
                // follow-up pass is quiet if there were none.
                if (syncAgain || now != startModification) {
                    syncAgain = false;
                    requestSync();
                }
                if (changed) {
                    refresh();
                }
            }
        };
        syncWorker.execute();
    }

    public void programClosed() {
        // Normally already flushed by canCloseProgram(); switching between
        // open programs deactivates this one without that call, though.
        closeEditor();
        detachProgramListener();
        mentionsController.setProgram(null);
        embeds.setProgram(null);
        linkSuggestions = null;
        cursorAddress = null;
        if (syncService != null) {
            syncService.stopWatching();
        }
        this.program = null;
        this.syncService = null;
        allPages = List.of();
        templatePages = List.of();
        if (graphs != null) {
            graphs.programChanged();
        }
        treeController.clear();
        statusBar.setNoProgram();
        editorController.showEmptyState(NO_PROGRAM);
        if (proposals != null) {
            proposals.programChanged();
        }
    }

    /** Reloads pages from the program and refreshes the tree (starting a
     *  background sync pass first if the program changed since the last
     *  one), restoring whatever page was
     *  selected before the reload so the viewer/breadcrumb/tags panels
     *  pick up anything that changed (e.g. an external sync edit to the
     *  page that's currently open). */
    void refresh() {
        if (program == null) {
            statusBar.setNoProgram();
            editorController.showEmptyState(NO_PROGRAM);
            return;
        }

        if (syncService == null) {
            syncService = new SyncService(program);
        }
        syncService.ensureWatching(this::requestSync);
        if (syncService.isConfigured()
                && (syncedProgram != program || program.getModificationNumber() != syncedModification)) {
            requestSync();
        }

        KbPage previouslySelected = treeController.getSelectedPage();
        String previouslySelectedId = previouslySelected == null ? null : previouslySelected.getId();

        UserTemplates.Split stored = UserTemplates.split(new PageService(program).loadAll());
        allPages = stored.pages();
        templatePages = stored.templates();
        List<KbPage> listed = showTemplates ? storedPages() : allPages;
        treeController.setPages(listed);
        mentionsController.pagesChanged(allPages);
        if (graphs != null) {
            graphs.pagesChanged();
        }
        if (proposals != null) {
            proposals.pagesChanged();
        }
        statusBar.setPageCount(allPages.size());
        statusBar.setNewerPages(new PageService(program).countNewer());
        statusBar.setSyncFolder(syncService.isConfigured() ? syncService.getFolderPath() : null);

        boolean selectedStillThere = previouslySelectedId != null
                && listed.stream().anyMatch(p -> p.getId().equals(previouslySelectedId));
        if (allPages.isEmpty() && !selectedStillThere) {
            editorController.showWelcome(templateContext(cursorAddress).functionName());
        } else if (previouslySelectedId == null) {
            showDashboard();
        } else if (selectedStillThere) {
            // selectedPage is otherwise a stale snapshot from the load
            // before this one -- re-selecting re-fires the tree selection
            // listener, which re-renders the viewer/breadcrumb/tags panels
            // from the freshly-loaded data.
            treeController.selectPage(previouslySelectedId);
        } else {
            editorController.showEmptyState("This page no longer exists\n\nIt was deleted or undone. Pick another page on the left.");
        }
    }

    // --------------------------------------
    // Page CRUD actions (toolbar)
    // --------------------------------------

    public void createPage(String parentId) {
        createPage(parentId, cursorAddress, null);
    }

    @Override
    public void onStart(WelcomeRenderer.Way way) {
        switch (way) {
            case FUNCTION -> createPage(null, cursorAddress, PageTemplates.FUNCTION.name());
            case PAGE -> createPage(null);
            case FOLDER -> configureSyncFolder();
            case AGENT -> openAgents.run();
            case HELP -> openGuide.run();
        }
    }

    /** What the welcome's last two links do. */
    void setStartActions(Runnable openAgents, Runnable openGuide) {
        this.openAgents = openAgents;
        this.openGuide = openGuide;
    }

    /** Creates a page, with templates filled in for the function at
     *  {@code at} (null: none) and the dialog starting on the template
     *  called {@code template} (null: the last one used). A page made in
     *  the templates folder is a template itself, so starting it from
     *  another keeps that one's placeholders. */
    private void createPage(String parentId, Address at, String template) {
        if (program == null) {
            Msg.showWarn(this, dialogParent, "Knowledge Base", "Open a program first.");
            return;
        }
        KbPage parent = parentId == null ? null : findPage(parentId);
        boolean asTemplate = isTemplate(parent);
        NewPageDialog.Choice choice = NewPageDialog.show(dialogParent,
                asTemplate ? "New Template" : parent == null ? "New Page" : "New Sub-Page",
                parent == null ? null : parent.getTitle(),
                asTemplate ? templateContext(null) : templateContext(at),
                UserTemplates.choices(templatePages), asTemplate ? PageTemplates.BLANK.name() : template);
        if (choice == null) {
            return;
        }

        PageTemplates.Context context = asTemplate ? UserTemplates.placeholders()
                : templateContext(at).withTitle(choice.title());
        KbPage page = new PageService(program).createPage(choice.title(), parentId, CurrentUser.get(),
                choice.template().render(context), choice.template().tags());

        refresh();
        // Reveal, not just select: an active search or reference-type
        // filter would otherwise hide the page that was just created.
        treeController.revealPage(page.getId());
        enterEditMode();
    }

    /** What a template can fill in: the function at the cursor and its
     *  address (if the cursor is in this program), and today's date. */
    private PageTemplates.Context templateContext(Address at) {
        String functionName = null;
        String address = null;
        if (program != null && at != null) {
            address = at.toString();
            Function f = program.getFunctionManager().getFunctionContaining(at);
            if (f != null) {
                functionName = f.getName(true);
            }
        }
        return new PageTemplates.Context(functionName, address, LocalDate.now().toString(), "",
                program == null ? "" : program.getName(), CurrentUser.get());
    }

    private boolean isTemplate(KbPage page) {
        return page != null && templatePages.contains(page);
    }

    /** Every stored page: the Knowledge Base's own first (so a link by title
     *  prefers one), then the templates. */
    private List<KbPage> storedPages() {
        if (templatePages.isEmpty()) {
            return allPages;
        }
        List<KbPage> all = new ArrayList<>(allPages);
        all.addAll(templatePages);
        return all;
    }

    // ----------------------------------------------------------------
    // The user's own templates
    // ----------------------------------------------------------------

    boolean isShowingTemplates() {
        return showTemplates;
    }

    /** Lists the templates folder in the page tree (creating it the first
     *  time), or hides it again. */
    void setShowTemplates(boolean show) {
        showTemplates = show;
        Preferences.setProperty(SHOW_TEMPLATES_PREF, String.valueOf(show));
        Preferences.store();
        if (program == null) {
            return;
        }
        if (show) {
            new PageService(program).ensureTemplatesFolder();
        } else if (isTemplate(treeController.getSelectedPage())) {
            closeEditor();
            treeController.clearSelection();
        }
        refresh();
        if (show) {
            treeController.revealPage(UserTemplates.FOLDER_ID);
        }
    }

    /** Keeps the selected page's text and tags as a template. */
    void saveAsTemplate() {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null || program == null || isTemplate(selected)) {
            Msg.showInfo(this, dialogParent, "Knowledge Base", "Select the page to make a template of first.");
            return;
        }
        String answer = (String) JOptionPane.showInputDialog(dialogParent,
                "Template name (a built-in template's name replaces that one):", "Save as Template",
                JOptionPane.PLAIN_MESSAGE, null, null, selected.getTitle());
        String name = answer == null ? "" : answer.trim();
        if (name.isEmpty()) {
            return;
        }
        KbPage existing = templatePages.stream()
                .filter(p -> !UserTemplates.FOLDER_ID.equals(p.getId()) && name.equalsIgnoreCase(p.getTitle()))
                .findFirst().orElse(null);
        if (existing != null && JOptionPane.showConfirmDialog(dialogParent,
                "Replace the template \u201c" + existing.getTitle() + "\u201d?", "Save as Template",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        persistNow();
        new PageService(program).saveAsTemplate(selected, name, existing, CurrentUser.get());
        refresh();
        if (!showTemplates) {
            Msg.showInfo(this, dialogParent, "Save as Template", "\u201c" + name
                    + "\u201d is now offered for new pages.\n\nTo edit it, turn on Show Templates in the "
                    + "Knowledge Base panel's menu.");
        }
    }

    // ----------------------------------------------------------------
    // Export
    // ----------------------------------------------------------------

    /** Asks what to export and where to, and writes it as one markdown
     *  file. */
    public void exportReport() {
        if (program == null || allPages.isEmpty()) {
            Msg.showInfo(this, dialogParent, "Export Report", program == null ? "Open a program first."
                    : "There are no pages to export yet.");
            return;
        }
        persistNow(); // with the last of what's been typed
        KbPage selected = treeController.getSelectedPage();
        if (selected != null) {
            KbPage page = findPage(selected.getId());
            selected = isTemplate(page) ? null : page;
        }
        ExportDialog.Choice choice = ExportDialog.show(dialogParent, allPages, selected, workflow());
        if (choice == null) {
            return;
        }
        String title = choice.selection().rootId() == null ? "Knowledge Base" : selected.getTitle();
        File file = chooseReportFile(program.getName() + " - " + title);
        if (file != null) {
            new TaskLauncher(reportTask(choice, title, file), dialogParent);
        }
    }

    private File chooseReportFile(String name) {
        GhidraFileChooser chooser = new GhidraFileChooser(dialogParent);
        try {
            chooser.setTitle("Export Report");
            chooser.setApproveButtonText("Export");
            chooser.setFileFilter(new ExtensionFileFilter("md", "Markdown"));
            chooser.setLastDirectoryPreference(EXPORT_DIR_PREF);
            chooser.setSelectedFile(new File(chooser.getCurrentDirectory(),
                    name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_") + ".md"));
            File file = chooser.getSelectedFile();
            if (file == null) {
                return null;
            }
            if (!file.getName().toLowerCase(Locale.ROOT).matches(".*\\.(md|markdown|txt)")) {
                file = new File(file.getParentFile(), file.getName() + ".md");
            }
            if (file.exists() && JOptionPane.showConfirmDialog(dialogParent,
                    "Replace " + file.getName() + "?", "Export Report", JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) {
                return null;
            }
            return file;
        } finally {
            chooser.dispose();
        }
    }

    /** To run in the background, behind a progress dialog that keeps the
     *  pages from being edited meanwhile. The file is only touched once the
     *  whole report is ready. */
    Task reportTask(ExportDialog.Choice choice, String title, File file) {
        Program p = program;
        List<KbPage> pages = List.copyOf(allPages);
        List<ReportPages.Entry> entries = ReportPages.select(pages, choice.selection());
        PageStatus.Workflow workflow = workflow();
        DecompileOptions decompileOptions = DecompilerUtils.getDecompileOptions(tool, p);
        MarkdownReport.Header header = new MarkdownReport.Header(title, choice.filter(), LocalDate.now());
        return new Task("Export Report", true, true, true) {
            @Override
            public void run(TaskMonitor monitor) throws CancelledException {
                try (EmbedReader reader = new EmbedReader(p, decompileOptions)) {
                    Files.writeString(file.toPath(),
                            new MarkdownReport(p, entries, pages, workflow, reader, monitor).write(header));
                } catch (IOException e) {
                    Msg.showError(PageController.this, dialogParent, "Export Report",
                            "The report couldn't be saved to " + file + ".", e);
                    return;
                }
                int count = ReportPages.count(entries);
                tool.setStatusInfo("Exported " + count + (count == 1 ? " page to " : " pages to ") + file);
            }
        };
    }

    private PageStatus.Workflow workflow() {
        return options == null ? PageStatus.Workflow.parse(null) : options.workflow();
    }

    public void createSubPage() {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null) {
            Msg.showInfo(this, dialogParent, "Knowledge Base", "Select a parent page first.");
            return;
        }
        createPage(selected.getId());
    }

    public void renamePage() {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null || program == null) {
            Msg.showInfo(this, dialogParent, "Knowledge Base", "Select a page first.");
            return;
        }
        String newTitle = (String) JOptionPane.showInputDialog(dialogParent, "New title:",
                "Rename Page", JOptionPane.PLAIN_MESSAGE, null, null, selected.getTitle());
        if (newTitle == null) {
            return;
        }
        String trimmed = newTitle.trim();
        if (trimmed.isEmpty() || trimmed.equals(selected.getTitle())) {
            return;
        }

        persistNow(); // so links in the text being typed are updated too
        new PageService(program).rename(selected, trimmed, CurrentUser.get(), storedPages());

        refresh();
        treeController.selectPage(selected.getId());
    }

    /** Ctrl+E: start editing the selected page, or finish editing it. */
    public void toggleEditMode() {
        if (editorController.isEditing()) {
            onEditorFocusLost();
            editorController.focusViewer();
        } else {
            enterEditMode();
        }
    }

    public void enterEditMode() {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null) {
            return;
        }
        if (selected.getId().equals(editorController.getEditingPageId())) {
            return; // already open -- never reset what's been typed
        }
        closeEditor();
        dirty = false;
        editSession = PageHistory.newSession();
        beforeEditing = new KbPage();
        KbPageCodec.decode(beforeEditing, KbPageCodec.encode(selected));
        editorController.enterEditMode(selected);
    }

    /** Stops editing and puts the text back as it was. What was typed stays in
     *  the page's history, and Edit -> Undo brings it back too. */
    @Override
    public void onDiscardEdits() {
        String id = editorController.getEditingPageId();
        KbPage before = beforeEditing;
        if (id == null || before == null || program == null) {
            return;
        }
        closeEditor();
        KbPage page = findPage(id);
        if (page != null && !before.getMarkdownBody().equals(page.getMarkdownBody())) {
            new PageService(program).discardEdits(page, before);
            tool.setStatusInfo("Edits discarded. They're still in the page's history.");
        }
        refresh();
    }

    /** Shows the selected page's earlier versions, and goes back to one if
     *  asked to. */
    @Override
    public void onShowHistory() {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null || program == null) {
            Msg.showInfo(this, dialogParent, "Knowledge Base", "Select a page first.");
            return;
        }
        if (closeEditor()) {
            refresh();
        }
        Program p = program;
        PageService pages = new PageService(p);
        KbPage page = findPage(selected.getId());
        if (page == null) {
            return;
        }
        Version version = HistoryDialog.show(dialogParent, page, pages.history(page.getId()));
        page = findPage(selected.getId()); // it may have changed meanwhile
        if (version == null || page == null || p != program || p.isClosed()) {
            return;
        }
        pages.restore(page, version, CurrentUser.get());
        refresh();
        treeController.selectPage(page.getId());
    }

    // ----------------------------------------------------------------
    // Keyboard shortcuts (Bold/Italic/Insert Reference) -- default
    // keybindings are registered in KnowledgeBaseProvider and are
    // user-rebindable via Ghidra's own Edit -> Tool Options -> Key
    // Bindings, so there's nothing to configure here.
    // ----------------------------------------------------------------

    public void toggleBold() {
        ensureEditingThenRun(editorController::toggleBoldAtSelection);
    }

    public void toggleItalic() {
        ensureEditingThenRun(editorController::toggleItalicAtSelection);
    }

    public void showInsertReferenceMenu() {
        ensureEditingThenRun(editorController::showInsertReferenceMenuAtCaret);
    }

    /** Shared guard for the shortcut actions above: a page has to be
     *  selected, and if the viewer is showing (not already mid-edit) this
     *  switches into edit mode first -- mirrors how the "Add Knowledge
     *  Base Reference Here" Listing/Decompiler action already behaves. */
    private void ensureEditingThenRun(Runnable textOp) {
        if (treeController.getSelectedPage() == null) {
            Msg.showInfo(this, dialogParent, "Knowledge Base", "Select a page first.");
            return;
        }
        if (!editorController.isEditing()) {
            enterEditMode();
        }
        textOp.run();
    }

    public void deleteSelectedPage() {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null || program == null) {
            return;
        }
        PageService pageService = new PageService(program);
        List<KbPage> doomed = PageService.subtree(selected, storedPages());
        int under = doomed.size() - 1;
        String message = under == 0
                ? "Delete \u201c" + selected.getTitle() + "\u201d?"
                : "Delete \u201c" + selected.getTitle() + "\u201d and the " + under
                        + (under == 1 ? " page" : " pages") + " under it?";
        int confirm = JOptionPane.showConfirmDialog(dialogParent,
                message + "\n\nEdit \u2192 Undo in the CodeBrowser brings "
                        + (under == 0 ? "it" : "them") + " back.",
                under == 0 ? "Delete Page" : "Delete " + doomed.size() + " Pages",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.OK_OPTION) {
            return;
        }

        String editingId = editorController.getEditingPageId();
        if (editingId != null && doomed.stream().anyMatch(p -> p.getId().equals(editingId))) {
            // Being deleted anyway: drop the pending autosave rather than
            // writing it to a page that's about to disappear.
            stopAutosave();
            dirty = false;
            editorController.exitEditMode();
        }
        if (syncService != null) {
            // Children first, so each emptied sub-folder can go with them.
            for (KbPage p : doomed) {
                syncService.notifyPageDeleted(p);
            }
        }
        pageService.deleteAll(doomed);

        treeController.clearSelection();
        refresh();
    }

    /** Called externally (by KnowledgeBasePlugin's "Add Knowledge Base
     *  Reference Here" context action) to insert a kb-link for the
     *  program's current cursor location into the page currently open in
     *  the editor. */
    /** Inserts a kb-link at the editor's caret, opening the selected page
     *  in the editor first if it isn't already. */
    public void insertReference(KbReference ref) {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null) {
            Msg.showWarn(this, dialogParent, "Knowledge Base",
                    "Open or create a page first, then add a reference to it.");
            return;
        }
        if (ref == null) {
            return;
        }
        String snippet = ref.toMarkdown();
        // No-op if this page is already open in the editor.
        enterEditMode();
        editorController.insertSnippetAtCursor(snippet);
    }

    // ----------------------------------------------------------------
    // TreeController.SelectionListener
    // ----------------------------------------------------------------

    @Override
    public void onPageSelected(KbPage page) {
        String editingId = editorController.getEditingPageId();
        if (editingId != null && !editingId.equals(page.getId())) {
            // Switching pages mid-edit. The tree selection has already moved
            // (the editor's focus-lost event arrives after this), so the
            // editor must be flushed *now*, to the page it was opened on --
            // otherwise the pending autosave would land on this new page.
            if (closeEditor()) {
                // Deferred: don't rebuild the tree from inside its own
                // selection event. Picks up the saved page in the tree,
                // backlinks and sync folder.
                SwingUtilities.invokeLater(this::refresh);
            }
        }
        // Keeps the editor open if this is the page being edited (e.g. the
        // re-select every refresh() does).
        editorController.showPage(page, isTemplate(page) ? storedPages() : allPages);

        // The page being edited changed underneath the editor (undo/redo, or
        // a sync pull). With no typing waiting to be autosaved, show the new
        // text; with typing pending, the user's text wins and is saved next.
        if (page.getId().equals(editorController.getEditingPageId()) && !dirty) {
            String body = page.getMarkdownBody() == null ? "" : page.getMarkdownBody();
            if (!body.equals(editorController.getEditedText())) {
                editorController.reloadEditorText(body);
            }
        }
    }

    // ----------------------------------------------------------------
    // TreeController.ContextMenuListener (tree right-click menu)
    // ----------------------------------------------------------------

    @Override
    public void onCreateNote(String parentId) {
        createPage(parentId);
    }

    @Override
    public void onSaveAsTemplate() {
        saveAsTemplate();
    }

    @Override
    public void onRenameNote() {
        renamePage();
    }

    @Override
    public void onDeleteNote() {
        deleteSelectedPage();
    }

    // ----------------------------------------------------------------
    // EditorController.Listener (tags + kb-link clicks)
    // ----------------------------------------------------------------

    /** Also accepts a comma-separated batch (e.g. "a, b, c") so typing
     *  several tags at once still works. */
    @Override
    public void onAddTag(String rawInput) {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null || program == null) {
            Msg.showInfo(this, dialogParent, "Knowledge Base", "Select a page first.");
            return;
        }
        List<String> newTags = new ArrayList<>(selected.getTags());
        boolean changed = false;
        for (String tag : rawInput.split(",")) {
            String trimmed = tag.trim();
            if (!trimmed.isEmpty() && !newTags.contains(trimmed)) {
                newTags.add(trimmed);
                changed = true;
            }
        }
        if (changed) {
            saveTags(selected, newTags);
        }
    }

    @Override
    public void onRemoveTag(String tag) {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null || program == null) {
            return;
        }
        List<String> newTags = new ArrayList<>(selected.getTags());
        if (newTags.remove(tag)) {
            saveTags(selected, newTags);
        }
    }

    private void saveTags(KbPage page, List<String> newTags) {
        new PageService(program).setTags(page, newTags, CurrentUser.get());
        refresh();
        treeController.selectPage(page.getId());
    }

    @Override
    public void onLinkActivated(KbReference ref) {
        if (ref.getType() == KbReference.Type.PAGE) {
            KbPage target = PageLinks.findByRef(allPages, ref.getTarget());
            if (target == null) {
                Msg.showInfo(this, dialogParent, "Knowledge Base",
                        "No page matches this link: " + ref.getTarget());
                return;
            }
            treeController.revealPage(target.getId());
            return;
        }
        if (program == null) {
            Msg.showWarn(this, dialogParent, "Knowledge Base", "No program is open to navigate in.");
            return;
        }
        new KbLinkResolver(tool, program).resolve(ref);
    }

    // ----------------------------------------------------------------
    // MentionsPanel.Listener ("Mentioned here" list)
    // ----------------------------------------------------------------

    @Override
    public void onMentionSelected(KbPage page) {
        treeController.revealPage(page.getId());
    }

    @Override
    public List<LinkCompletion.Candidate> suggestLinks(KbReference.Type type, String query, int limit) {
        if (program == null || program.isClosed()) {
            return List.of();
        }
        if (linkSuggestions == null || linkSuggestions.program() != program) {
            linkSuggestions = new LinkSuggestions(program, () -> allPages, () -> cursorAddress);
        }
        return linkSuggestions.suggest(type, query, limit);
    }

    @Override
    public EmbedContent readEmbed(Embed embed) {
        return embeds.get(embed);
    }

    /** The panel is going away, perhaps with a program still open. */
    void dispose() {
        programClosed();
        embeds.dispose();
    }

    @Override
    public void linkSuggestionsDone() {
        if (linkSuggestions != null) {
            linkSuggestions.endSession();
        }
    }

    /** The Listing/Decompiler cursor moved (forwarded by the provider). */
    public void setCursorLocation(ProgramLocation loc) {
        if (loc != null && loc.getProgram() == program && loc.getAddress() != null) {
            cursorAddress = loc.getAddress();
            if (editorController.isShowingWelcome()) {
                editorController.showWelcome(templateContext(cursorAddress).functionName());
            }
        }
    }

    @Override
    public void onTaskToggled(int line) {
        KbPage page = treeController.getSelectedPage();
        if (page == null || program == null) {
            return;
        }
        String body = page.getMarkdownBody();
        String toggled = TaskLists.toggle(body, line);
        if (toggled.equals(body)) {
            return; // the page changed since it was rendered
        }
        new PageService(program).saveBody(page, toggled, CurrentUser.get());
        refresh();
    }

    @Override
    public void onStatusChosen(String slug) {
        KbPage selected = treeController.getSelectedPage();
        if (selected == null || program == null) {
            return;
        }
        List<String> tags = PageStatus.withStatus(selected.getTags(), slug);
        if (!tags.equals(selected.getTags())) {
            saveTags(selected, tags);
        }
    }

    @Override
    public void onEditStatuses() {
        if (options != null) {
            options.show(KbOptions.STATUSES);
        }
    }

    /** Settings (Tool Options) to use; call {@link #optionsChanged} after. */
    void setOptions(KbOptions options) {
        this.options = options;
    }

    /** Tool Options changed: re-apply them everywhere. */
    void optionsChanged() {
        if (options == null) {
            return;
        }
        editorController.setWorkflow(options.workflow());
        editorController.setMermaidEnabled(options.mermaidEnabled());
        editorController.setEmbedsEnabled(options.embedsEnabled());
        mentionsController.setDiscoveryEnabled(options.discoveryEnabled());
        mentionsController.setMarginIconsEnabled(options.marginIconsEnabled());
        treeController.setWorkflow(options.workflow());
        refresh();
    }

    @Override
    public void onStatusFilter(String slug) {
        treeController.filterByStatus(slug);
    }

    @Override
    public void onDocumentFunction(String address) {
        Address at = program == null ? null : KbTargets.parseAddress(program, address);
        if (at != null) {
            createPage(null, at, PageTemplates.FUNCTION.name());
        }
    }

    @Override
    public void onDashboardStale() {
        if (editorController.isShowingDashboard()) {
            showDashboard();
        }
    }

    // ----------------------------------------------------------------
    // Dashboard
    // ----------------------------------------------------------------

    /** Shows the dashboard: figures from the pages at once; coverage and
     *  suggestions (which walk the program) from the background, cached
     *  until the program next changes. */
    public void showDashboard() {
        if (program == null || allPages.isEmpty()) {
            refresh();
            return;
        }
        if (editorController.isEditing()) {
            closeEditor();
        }
        treeController.clearSelection();
        boolean discovery = options == null || options.discoveryEnabled();
        long key = program.getModificationNumber();
        DashboardRenderer.ProgramFacts facts = DashboardRenderer.ProgramFacts.PENDING;
        if (dashboardFacts != null && dashboardFactsProgram == program && dashboardFactsKey == key
                && dashboardFactsDiscovery == discovery) {
            facts = dashboardFacts;
        } else {
            computeDashboardFacts(key, discovery);
        }
        PageStatus.Workflow workflow = workflow();
        DashboardStats stats = DashboardStats.compute(allPages, workflow, newLinkChecker(allPages));
        editorController.showDashboard(DashboardRenderer.render(stats, facts, discovery, System.currentTimeMillis()),
                program.getName());
    }

    private void computeDashboardFacts(long key, boolean discovery) {
        if (dashboardWorker != null && dashboardWorkerKey == key && dashboardWorkerProgram == program) {
            return; // already on it
        }
        Program p = program;
        List<KbPage> pages = allPages;
        dashboardWorkerKey = key;
        dashboardWorkerProgram = p;
        SwingWorker<DashboardRenderer.ProgramFacts, Void> worker = new SwingWorker<>() {
            @Override
            protected DashboardRenderer.ProgramFacts doInBackground() {
                KnowledgeMap map = knowledgeMap(p, pages);
                DiscoveryService.Coverage coverage = DiscoveryService.coverage(p, map, TaskMonitor.DUMMY);
                List<Discovery.Suggestion> next = discovery
                        ? DiscoveryService.next(p, map, 10, TaskMonitor.DUMMY)
                        : List.of();
                return new DashboardRenderer.ProgramFacts(coverage, next);
            }

            @Override
            protected void done() {
                if (dashboardWorker != this) {
                    return;
                }
                dashboardWorker = null;
                try {
                    dashboardFacts = get();
                    dashboardFactsKey = key;
                    dashboardFactsProgram = p;
                    dashboardFactsDiscovery = discovery;
                } catch (Exception e) {
                    // The program changed or closed underneath: try again on
                    // the next refresh rather than showing an error.
                    Msg.debug(PageController.this, "Could not compute dashboard figures", e);
                    return;
                }
                if (program == p && editorController.isShowingDashboard()) {
                    showDashboard();
                }
            }
        };
        dashboardWorker = worker;
        worker.execute();
    }

    // ----------------------------------------------------------------
    // GraphHost (the Knowledge Graph and Subsystem Map window)
    // ----------------------------------------------------------------

    void setGraphs(GraphProvider graphs, Runnable showPanel) {
        this.graphs = graphs;
        this.showPanel = showPanel;
    }

    void setProposals(ProposalsProvider proposals) {
        this.proposals = proposals;
    }

    @Override
    public boolean isEditing(String pageId) {
        return pageId.equals(editorController.getEditingPageId());
    }

    @Override
    public String reviewer() {
        return CurrentUser.get();
    }

    /** Opens the Knowledge Graph, at the selected page if there is one. */
    void showKnowledgeGraph() {
        KbPage selected = treeController.getSelectedPage();
        graphs.showGraph(selected == null ? null : selected.getId());
    }

    @Override
    public Program program() {
        return program;
    }

    @Override
    public List<KbPage> pages() {
        return allPages;
    }

    @Override
    public void openReference(KbReference ref) {
        if (ref.getType() == KbReference.Type.PAGE) {
            showPanel.run();
        }
        onLinkActivated(ref);
    }

    @Override
    public void pagesChangedElsewhere() {
        refresh();
    }

    /** Which functions and types the pages cover, cached per program
     *  modification (page edits change it too). Safe from any thread. */
    @Override
    public KnowledgeMap knowledgeMap(Program p, List<KbPage> pages) {
        long key = p.getModificationNumber();
        synchronized (knowledgeLock) {
            if (knowledge != null && knowledgeProgram == p && knowledgeKey == key) {
                return knowledge;
            }
        }
        KnowledgeMap built = KnowledgeMapBuilder.build(p, pages);
        synchronized (knowledgeLock) {
            knowledge = built;
            knowledgeProgram = p;
            knowledgeKey = key;
        }
        return built;
    }

    @Override
    public void onTagClicked(String tag) {
        treeController.filterByTag(tag);
    }

    @Override
    public LinkChecker newLinkChecker(List<KbPage> pages) {
        return program == null || program.isClosed() ? null : new LinkChecker(program, pages);
    }

    @Override
    public void onEditRequested() {
        enterEditMode();
    }

    @Override
    public void onContentChanged(String newMarkdown) {
        if (!editorController.isEditing() || program == null) {
            return;
        }
        dirty = true;
        if (autosaveTimer == null) {
            autosaveTimer = new Timer(AUTOSAVE_DELAY_MS, e -> persistNow());
            autosaveTimer.setRepeats(false);
        }
        autosaveTimer.restart();
    }

    /** Persists whatever's currently in the edit box straight to the
     *  Program, without the tree rebuild / sync-folder push / re-render
     *  that a full refresh() does -- so continuous typing stays smooth.
     *  Those heavier steps happen once, in onEditorFocusLost, when the
     *  user actually stops editing this page. */
    private boolean persistNow() {
        if (!dirty || program == null) {
            return false;
        }
        // Always the page the editor was opened on, never the current tree
        // selection -- the two differ for a moment whenever the user clicks
        // another page while an autosave is pending.
        KbPage page = findPage(editorController.getEditingPageId());
        if (page == null) {
            return false;
        }
        dirty = false;
        String text = editorController.getEditedText();
        if (text.equals(page.getMarkdownBody())) {
            return false; // e.g. typed and then undid it -- nothing to stamp
        }
        new PageService(program).saveBody(page, text, CurrentUser.get(), editSession);
        return true;
    }

    /** Flushes any pending autosave to the page being edited, then closes
     *  the editor. Returns true if something was written. Safe to call when
     *  nothing is being edited. */
    private boolean closeEditor() {
        if (!editorController.isEditing()) {
            return false;
        }
        stopAutosave();
        boolean saved = false;
        try {
            saved = persistNow();
        } catch (RuntimeException e) {
            Msg.showError(this, dialogParent, "Knowledge Base",
                    "Could not save the page you were editing.", e);
        }
        editorController.exitEditMode();
        editSession = null;
        beforeEditing = null;
        return saved;
    }

    private void stopAutosave() {
        if (autosaveTimer != null) {
            autosaveTimer.stop();
        }
    }

    /** Called (via the plugin) before Ghidra closes a program -- and before
     *  it asks whether to save it -- so the last fraction of a second of
     *  typing, still waiting on the autosave timer, is part of that save. */
    public boolean canCloseProgram(Program closing) {
        if (closing != null && closing == program) {
            closeEditor();
        }
        return true;
    }

    private KbPage findPage(String id) {
        if (id == null) {
            return null;
        }
        for (KbPage p : storedPages()) {
            if (id.equals(p.getId())) {
                return p;
            }
        }
        return null;
    }

    @Override
    public void onEditorFocusLost() {
        // Leaving the editor commits and returns to the rendered view.
        // (When the focus left because another page was clicked,
        // onPageSelected has already closed the editor and this does nothing.)
        if (!editorController.isEditing()) {
            return;
        }
        closeEditor();
        refresh();
    }

    // ----------------------------------------------------------------
    // KbPageTransferHandler.Callback (drag-and-drop)
    // ----------------------------------------------------------------

    @Override
    public boolean canMove(KbPage dragged, KbPage targetParentOrNull) {
        if (program == null) {
            return false;
        }
        return new PageService(program).canMove(dragged, targetParentOrNull, storedPages());
    }

    @Override
    public void movePage(KbPage dragged, KbPage targetParentOrNull, int dropIndex) {
        if (program == null || !canMove(dragged, targetParentOrNull)) {
            return;
        }
        new PageService(program).move(dragged, targetParentOrNull, dropIndex, storedPages());

        // Deferred: this runs from inside TransferHandler.importData(),
        // still nested inside Swing's drop handling. Rebuilding the tree
        // model here would yank away the TreePath the drop machinery
        // captured before the drop, so its post-drop cleanup (clearing the
        // drop-line indicator) resolves stale nodes and NPEs inside
        // BasicTreeUI/FlatTreeUI. Letting the drop finish unwinding first
        // avoids that.
        String draggedId = dragged.getId();
        SwingUtilities.invokeLater(() -> {
            refresh();
            treeController.selectPage(draggedId);
        });
    }

    // -------------------------------
    // Markdown folder sync
    // -------------------------------

    public void configureSyncFolder() {
        if (program == null) {
            Msg.showWarn(this, dialogParent, "Knowledge Base", "Open a program first.");
            return;
        }
        if (syncService == null) {
            syncService = new SyncService(program);
        }
        String current = syncService.getFolderPath();

        Object[] options = current == null
                ? new Object[] {"Choose Folder...", "Cancel"}
                : new Object[] {"Change Folder...", "Disable Sync", "Cancel"};
        int choice = JOptionPane.showOptionDialog(dialogParent,
                current == null ? "This Knowledge Base isn't syncing to a markdown folder yet."
                        : "Currently syncing with:\n" + current,
                "Knowledge Base Sync", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE,
                null, options, options[0]);
        if (choice < 0 || "Cancel".equals(options[choice])) {
            return;
        }
        if ("Disable Sync".equals(options[choice])) {
            syncService.disable();
            refresh();
            return;
        }

        JFileChooser chooser = new JFileChooser(current);
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Choose Sync Folder");
        if (chooser.showOpenDialog(dialogParent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        String chosenPath = chooser.getSelectedFile().getAbsolutePath();

        try {
            int unrecognized = syncService.countUnrecognizedFiles(storedPages(), chosenPath);
            if (unrecognized > 0) {
                int confirm = JOptionPane.showConfirmDialog(dialogParent,
                        "This folder has " + unrecognized + " existing note(s) that will be imported as "
                                + "new Knowledge Base pages, and this KB's " + storedPages().size()
                                + " existing page(s) will be written here as new files.\n\nContinue?",
                        "Knowledge Base Sync", JOptionPane.YES_NO_OPTION);
                if (confirm != JOptionPane.YES_OPTION) {
                    return;
                }
            }
        } catch (IOException e) {
            Msg.showError(this, dialogParent, "Knowledge Base", "Could not read that folder.", e);
            return;
        }

        syncService.setFolderPath(chosenPath);
        refreshAndSync();
    }

    /** Asked from the sync pass's thread; shown on the Swing thread. */
    @Override
    public MarkdownSyncEngine.Resolution resolveConflict(KbPage internalPage, ExternalPage externalPage) {
        return ghidra.util.Swing.runNow(() -> kb.ui.ConflictDialog.ask(dialogParent, internalPage, externalPage));
    }

    /** Asked from the sync pass's thread; shown on the Swing thread. */
    @Override
    public boolean confirmDeleted(KbPage internalPage) {
        return ghidra.util.Swing.runNow(() -> askDeleted(internalPage));
    }

    private boolean askDeleted(KbPage internalPage) {
        int confirm = JOptionPane.showConfirmDialog(dialogParent,
                "The synced markdown file for \"" + internalPage.getTitle() + "\" is missing -- "
                        + "delete this page from the Knowledge Base too?",
                "Knowledge Base Sync", JOptionPane.YES_NO_OPTION);
        return confirm == JOptionPane.YES_OPTION;
    }
}
