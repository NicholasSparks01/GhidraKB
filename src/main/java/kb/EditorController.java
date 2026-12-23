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

import generic.theme.ThemeListener;
import ghidra.util.Msg;
import kb.model.KbPage;
import kb.embed.Embed;
import kb.embed.EmbedContent;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.links.LinkCompletion;
import kb.storage.LinkChecker;
import kb.ui.LinkCompletionPopup;
import kb.ui.KbIcons;
import kb.ui.KbTheme;
import kb.ui.MarkdownRenderer;
import kb.ui.TagsPanel;
import kb.ui.WebLinks;
import kb.ui.WelcomeRenderer;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JButton;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JViewport;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.HyperlinkEvent;
import kb.model.TaskLists;
import kb.model.PageStatus;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultCaret;
import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.Point;
import java.awt.geom.Rectangle2D;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Has ownership of the right panel: breadcrumb, last-edited, tag chips, and the 
 * view/edit card markdown viewer/editor. A clicked kb-link is parsed into a KbReference
 * and handed to the Listener instead of being resolved directly.
 *
 * EDIT STATE: while the editor card is showing, this class remembers which
 * page it was opened on ({@link #getEditingPageId}). Autosave writes to that
 * page, never to whatever the tree happens to have selected when the timer
 * fires. Re-showing the page being edited (as every refresh does -- sync,
 * tag edits, renames, file-watcher events) only updates the header and
 * leaves the editor and its text alone. Leaving edit mode is always an
 * explicit {@link #exitEditMode} call by the caller, after it has flushed
 * any pending autosave.
 */
public class EditorController {

    public interface Listener {
        void onAddTag(String tag);

        void onRemoveTag(String tag);

        /** A task checkbox was clicked in the rendered (not edited) page;
         *  {@code line} is the 0-based source line to tick or untick. */
        void onTaskToggled(int line);

        /** A status was picked in the page header (null: none). */
        void onStatusChosen(String slug);

        /** "Edit statuses..." was picked in the status menu. */
        void onEditStatuses();

        /** A status was clicked on the dashboard (show its pages). */
        void onStatusFilter(String slug);

        /** "+ Page" was clicked for a function on the dashboard. */
        void onDocumentFunction(String address);

        /** One of the ways to start was picked in the welcome. */
        void onStart(WelcomeRenderer.Way way);

        /** The dashboard needs drawing again (e.g. the theme changed). */
        void onDashboardStale();

        void onLinkActivated(KbReference ref);

        /** Double-clicked the rendered view -- switch to editing this page. */
        void onEditRequested();

        /** The edit box lost focus for real (not a transient popup) --
         *  commit and switch back to the rendered view. */
        void onEditorFocusLost();

        /** "Discard" was pressed: put the text back as it was before editing. */
        void onDiscardEdits();

        /** "History" was pressed. */
        void onShowHistory();

        /** Fired on every keystroke in the edit box with the box's current
         *  full text, for debounced autosave. */
        void onContentChanged(String newMarkdown);

        /** A fresh broken-link check against the open program and these
         *  pages, or null when no program is open (nothing shown broken). */
        LinkChecker newLinkChecker(List<KbPage> allPages);

        /** What an embed shows, or a placeholder until that's been read
         *  (then {@link EditorController#embedsChanged} is called). */
        EmbedContent readEmbed(Embed embed);

        /** [[ completion: suggestions for a link type's target, or (type
         *  null) for the type itself. Empty when no program is open. */
        List<LinkCompletion.Candidate> suggestLinks(KbReference.Type type, String query, int limit);

        /** The completion popup closed. */
        void linkSuggestionsDone();

        /** A tag chip was clicked: show the pages with this tag. */
        void onTagClicked(String tag);
    }

    private static final String VIEW_CARD = "view";
    private static final String EDIT_CARD = "edit";
    private static final DateFormat LAST_MODIFIED_FORMAT = new SimpleDateFormat("MMM d, yyyy 'at' HH:mm");
    private static final String PREVIEW_PREF = "KnowledgeBase.livePreview";
    private static final int PREVIEW_DELAY_MS = 250;

    private final Listener listener;
    private final MarkdownRenderer renderer = new MarkdownRenderer();

    private JPanel component;
    /** Kept here since Ghidra holds on to it only weakly. */
    private final ThemeListener themeListener = e -> SwingUtilities.invokeLater(this::onThemeChanged);

    private JPanel headerPanel;
    private JLabel breadcrumbLabel;
    private JLabel titleLabel;
    private JLabel lastModifiedLabel;
    private TagsPanel tagsPanel;
    private JButton editButton;
    private JToggleButton previewButton;
    private JButton discardButton;
    private JButton historyButton;
    private JEditorPane viewerPane;
    private JScrollPane viewerScroll;
    private boolean dashboardShown;
    private JTextArea editorArea;
    private JScrollPane editorScroll;
    private JEditorPane previewPane;
    private JScrollPane previewScroll;
    private JSplitPane editSplit;
    private Timer previewTimer;
    private String shownMessage;
    private LinkCompletionPopup linkCompletion;
    private JPopupMenu insertReferenceMenu;
    private JPanel contentCardPanel;

    // Non-null exactly while the editor card is showing.
    private String editingPageId;
    // True while this class itself replaces the editor's text, so that
    // loading or clearing it isn't reported as a user edit (which would
    // autosave an unchanged page and stamp it as modified).
    private boolean settingTextProgrammatically;

    // The page the viewer is rendering, and the broken links it was
    // rendered with -- so a Program change (a function deleted, a type
    // renamed) can re-render only when a link's status actually changed.
    private KbPage shownPage;
    private List<KbPage> shownAllPages = List.of();
    private LinkChecker linkChecker;
    private Set<String> shownBrokenLinks = Set.of();
    // The embeds drawn in the page and in the preview, last time each was.
    private final Set<Embed> viewerEmbeds = new LinkedHashSet<>();
    private final Set<Embed> previewEmbeds = new LinkedHashSet<>();
    private boolean embedsEnabled = true;
    private boolean welcomeShown;
    private String welcomeFunction;

    public EditorController(Listener listener) {
        this.listener = listener;
        build();
    }

    public JComponent getComponent() {
        return component;
    }

    /** Shows a page. If it's the page currently open in the editor, only the
     *  header (breadcrumb, byline, tags) and the hidden viewer are updated --
     *  the editor stays open with its text untouched. */
    public void showPage(KbPage page, List<KbPage> allPages) {
        setDashboardMode(false);
        breadcrumbLabel.setText(buildBreadcrumb(page, allPages));
        titleLabel.setText(page.getTitle());
        lastModifiedLabel.setText(buildLastModifiedText(page));
        tagsPanel.setKnownTags(allTags(allPages));
        tagsPanel.setTags(page.getTags(), true);
        setHeaderVisible(true);
        boolean again = shownMessage == null && shownPage != null && shownPage.getId().equals(page.getId());
        shownMessage = null;
        shownPage = page;
        shownAllPages = allPages;
        if (again) {
            renderViewerInPlace(); // a refresh: don't lose the reader's place
        } else {
            renderViewerAt(new Point(0, 0));
        }
        if (isEditing() && page.getId().equals(editingPageId)) {
            return;
        }
        // Switching to a different page: the caller has already flushed the
        // editor (see PageController.closeEditor).
        exitEditMode();
    }

    /** Whether ```mermaid blocks are drawn (Tool Options); re-renders. */
    public void setMermaidEnabled(boolean enabled) {
        renderer.setMermaidEnabled(enabled);
        if (shownPage != null) {
            renderViewer();
            if (isEditing()) {
                renderPreview();
            }
        }
    }

    /** The statuses offered in the page header (from Tool Options). */
    public void setWorkflow(PageStatus.Workflow workflow) {
        tagsPanel.setWorkflow(workflow);
    }

    private static List<String> allTags(List<KbPage> pages) {
        java.util.TreeSet<String> tags = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (KbPage p : pages) {
            tags.addAll(PageStatus.withoutStatus(p.getTags()));
        }
        return List.copyOf(tags);
    }

    private void renderViewer() {
        linkChecker = listener.newLinkChecker(shownAllPages);
        shownBrokenLinks = brokenLinks(shownPage, linkChecker);
        collectEmbedsIn(viewerEmbeds);
        viewerPane.setText(renderer.render(shownPage.getMarkdownBody(),
                buildBacklinksHtml(shownPage, shownAllPages), linkChecker));
    }

    /** Where the reader was when the page last got too short for it (an
     *  embed being read again is only a line), and where that left them:
     *  if they're still there when it grows back, they go back too. */
    private Point outOfReach;
    private Point stoppedAt;
    private int caretsHeld;

    private void renderViewerInPlace() {
        Point now = viewerScroll.getViewport().getViewPosition();
        renderViewerAt(outOfReach != null && now.equals(stoppedAt) ? outOfReach : now);
    }

    /** Draws the page and scrolls it there, all at once: put off until later,
     *  that would undo any scrolling the reader did in between. */
    private void renderViewerAt(Point position) {
        holdCaret();
        renderViewer();
        viewerPane.setCaretPosition(0);
        viewerScroll.validate(); // for the new text's height
        JViewport port = viewerScroll.getViewport();
        int lowest = Math.max(0, port.getViewSize().height - port.getExtentSize().height);
        Point reachable = new Point(position.x, Math.min(position.y, lowest));
        port.setViewPosition(reachable);
        outOfReach = reachable.equals(position) ? null : position;
        stoppedAt = reachable;
    }

    /** The caret scrolls itself into view when it's moved, in events of its
     *  own that come later. Keeps it from doing that until those are over. */
    private void holdCaret() {
        if (!(viewerPane.getCaret() instanceof DefaultCaret caret)) {
            return;
        }
        caretsHeld++;
        caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        SwingUtilities.invokeLater(() -> SwingUtilities.invokeLater(() -> {
            if (--caretsHeld == 0) {
                caret.setUpdatePolicy(DefaultCaret.UPDATE_WHEN_ON_EDT);
            }
        }));
    }

    private void collectEmbedsIn(Set<Embed> drawn) {
        drawn.clear();
        renderer.setEmbeds(!embedsEnabled ? null : embed -> {
            drawn.add(embed);
            return listener.readEmbed(embed);
        });
    }

    /** Whether embeds show what they name in place (Tool Options), or are
     *  just links; re-renders. */
    public void setEmbedsEnabled(boolean enabled) {
        if (enabled != embedsEnabled) {
            embedsEnabled = enabled;
            viewerEmbeds.clear();
            previewEmbeds.clear();
            if (shownPage != null) {
                renderViewerInPlace();
                renderPreview();
            }
        }
    }

    /** The embeds on show now. */
    public Set<Embed> shownEmbeds() {
        Set<Embed> all = new LinkedHashSet<>();
        if (shownPage != null) {
            all.addAll(viewerEmbeds);
            if (isEditing() && previewButton.isSelected()) {
                all.addAll(previewEmbeds);
            }
        }
        return all;
    }

    /** What some embed shows was read, or has changed. */
    public void embedsChanged() {
        if (shownPage != null && !viewerEmbeds.isEmpty()) {
            renderViewerInPlace();
        }
        if (!previewEmbeds.isEmpty()) {
            renderPreview();
        }
    }

    private static Set<String> brokenLinks(KbPage page, LinkChecker checker) {
        Set<String> broken = new LinkedHashSet<>();
        if (checker != null) {
            for (KbReference ref : page.getReferences()) {
                if (checker.test(ref)) {
                    broken.add(ref.getType() + ":" + ref.getTarget());
                }
            }
        }
        return broken;
    }

    /** Re-checks the shown page's links against the Program (which may
     *  have changed underneath them) and re-renders, keeping the scroll
     *  position, only if some link became broken or was fixed. */
    public void refreshLinkStatus() {
        if (shownPage == null) {
            return;
        }
        LinkChecker checker = listener.newLinkChecker(shownAllPages);
        if (brokenLinks(shownPage, checker).equals(shownBrokenLinks)) {
            linkChecker = checker;
            return;
        }
        renderViewerInPlace();
    }

    /** Renders the "Linked from" section listing every other page that has a
     *  {@code [[page:...]]} link resolving to this one. Returns null when
     *  there are none, so no empty section is shown. */
    private String buildBacklinksHtml(KbPage page, List<KbPage> allPages) {
        List<KbPage> sources = PageLinks.backlinksTo(page, allPages);
        if (sources.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<hr><div class='backlinks'>");
        sb.append("<div class='backlinks-title'>Linked from</div><ul>");
        for (KbPage source : sources) {
            String href = "kb://page/"
                    + URLEncoder.encode(source.getId(), StandardCharsets.UTF_8);
            sb.append("<li><a class='kb-page' href='").append(href).append("'>")
                    .append(escapeHtml(source.getTitle())).append("</a></li>");
        }
        sb.append("</ul></div>");
        return sb.toString();
    }

    private static String escapeHtml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * Shows the dashboard (already-rendered body HTML) under a "Dashboard"
     * header. Showing it again keeps the scroll position, so figures filled
     * in from the background don't jump the view.
     */
    public void showDashboard(String bodyHtml, String subtitle) {
        boolean again = dashboardShown;
        exitEditMode();
        shownPage = null;
        shownMessage = null;
        linkChecker = null;
        shownBrokenLinks = Set.of();
        setDashboardMode(true);
        breadcrumbLabel.setText("Knowledge Base");
        titleLabel.setText("Dashboard");
        lastModifiedLabel.setText(subtitle);
        setHeaderVisible(true);
        Point scroll = viewerScroll.getViewport().getViewPosition();
        viewerPane.setText(renderer.renderHtml(bodyHtml));
        if (again) {
            SwingUtilities.invokeLater(() -> viewerScroll.getViewport().setViewPosition(scroll));
        } else {
            viewerPane.setCaretPosition(0);
        }
    }

    public boolean isShowingDashboard() {
        return dashboardShown;
    }

    private void setDashboardMode(boolean on) {
        dashboardShown = on;
        welcomeShown = false;
        tagsPanel.setVisible(!on);
        editButton.setVisible(!on);
        if (on) {
            previewButton.setVisible(false);
            discardButton.setVisible(false);
        }
        historyButton.setVisible(!on && !isEditing());
    }

    /** Shows how to start, for a program without pages.
     *
     *  @param function the one at the cursor, or null */
    void showWelcome(String function) {
        if (welcomeShown && Objects.equals(welcomeFunction, function)) {
            return;
        }
        boolean again = welcomeShown;
        showEmptyState("");
        welcomeShown = true;
        welcomeFunction = function;
        Point scroll = viewerScroll.getViewport().getViewPosition();
        renderMessage();
        if (again) {
            SwingUtilities.invokeLater(() -> viewerScroll.getViewport().setViewPosition(scroll));
        } else {
            viewerPane.setCaretPosition(0);
        }
    }

    boolean isShowingWelcome() {
        return welcomeShown;
    }

    /** Shows a message instead of a page. The text before the first blank
     *  line is its title; anything after is a hint under it. */
    public void showEmptyState(String message) {
        setDashboardMode(false);
        shownPage = null;
        linkChecker = null;
        shownBrokenLinks = Set.of();
        shownMessage = message;
        breadcrumbLabel.setText(" ");
        titleLabel.setText(" ");
        lastModifiedLabel.setText(" ");
        tagsPanel.setTags(List.of());
        setHeaderVisible(false);
        renderMessage();
        exitEditMode();
    }

    private void renderMessage() {
        if (welcomeShown) {
            viewerPane.setText(renderer.renderHtml(WelcomeRenderer.html(welcomeFunction)));
            return;
        }
        int split = shownMessage.indexOf("\n\n");
        String title = split < 0 ? shownMessage : shownMessage.substring(0, split);
        String hint = split < 0 ? null : shownMessage.substring(split + 2);
        viewerPane.setText(renderer.renderMessage(title, hint));
    }

    private void setHeaderVisible(boolean visible) {
        headerPanel.setVisible(visible);
    }

    /** The theme changed: re-render with its colors (painted parts --
     *  icons, chips -- pick them up on their own). */
    private void onThemeChanged() {
        applyThemeColors();
        if (shownPage != null) {
            renderViewer();
            if (isEditing()) {
                renderPreview();
            }
        } else if (shownMessage != null) {
            renderMessage();
        } else if (dashboardShown) {
            listener.onDashboardStale();
        }
    }

    private void applyThemeColors() {
        breadcrumbLabel.setForeground(KbTheme.muted());
        lastModifiedLabel.setForeground(KbTheme.muted());
        titleLabel.setForeground(KbTheme.foreground());
        headerPanel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, KbTheme.border()),
                BorderFactory.createEmptyBorder(10, 14, 8, 10)));
    }

    /** Opens the editor on a page. A no-op if that page is already open in
     *  it, so a second double-click (or a Link to ... menu item, or a formatting
     *  shortcut) never resets text the user has typed. */
    public void enterEditMode(KbPage page) {
        if (isEditing() && page.getId().equals(editingPageId)) {
            return;
        }
        editingPageId = page.getId();
        setEditorText(page.getMarkdownBody() == null ? "" : page.getMarkdownBody());
        editorArea.setCaretPosition(0);
        showCard(EDIT_CARD);
        updateEditControls();
        renderPreview();
        holdFocus();
        editorArea.requestFocusInWindow();
    }

    /** Set from the editor opening until a key or mouse button is pressed.
     *  Losing the focus before that is nobody leaving the editor: as a dialog
     *  closes, Ghidra may give the focus back to the panel that had it. */
    private AWTEventListener untouched;

    private void holdFocus() {
        letGoOfFocus();
        untouched = e -> {
            if (e.getID() == MouseEvent.MOUSE_PRESSED || e.getID() == KeyEvent.KEY_PRESSED) {
                letGoOfFocus();
            }
        };
        Toolkit.getDefaultToolkit().addAWTEventListener(untouched,
                AWTEvent.MOUSE_EVENT_MASK | AWTEvent.KEY_EVENT_MASK);
    }

    private void letGoOfFocus() {
        if (untouched != null) {
            Toolkit.getDefaultToolkit().removeAWTEventListener(untouched);
            untouched = null;
        }
    }

    /** Closes the editor without saving anything; the caller flushes first.
     *  The text is cleared so nothing from this session can later be read
     *  back by {@link #getEditedText} and saved onto another page. */
    public void exitEditMode() {
        letGoOfFocus();
        editingPageId = null;
        setEditorText("");
        previewTimer.stop();
        showCard(VIEW_CARD);
        updateEditControls();
    }

    /** Moves the focus to the page shown. After the editor closes, it would
     *  otherwise go to some other panel of Ghidra's. */
    public void focusViewer() {
        viewerPane.requestFocusInWindow();
    }

    private void updateEditControls() {
        boolean editing = isEditing();
        editButton.setText(editing ? "Done" : "Edit");
        editButton.setIcon(editing ? KbIcons.DONE : KbIcons.EDIT);
        editButton.setToolTipText(editing ? "Finish editing and show the rendered page"
                : "Edit this page (or double-click it)");
        previewButton.setVisible(editing);
        discardButton.setVisible(editing);
        historyButton.setVisible(!editing);
        layoutEditCard();
    }

    // ----------------------------------------------------------------
    // Live preview: the rendered page beside the editor, updated a moment
    // after typing pauses.
    // ----------------------------------------------------------------

    private void layoutEditCard() {
        boolean show = isEditing() && previewButton.isSelected();
        if (show && previewScroll.getParent() != editSplit) {
            editSplit.setRightComponent(previewScroll);
            editSplit.setDividerSize(UIManagerInt("SplitPane.dividerSize", 7));
            SwingUtilities.invokeLater(() -> editSplit.setDividerLocation(0.5));
        } else if (!show && previewScroll.getParent() == editSplit) {
            editSplit.remove(previewScroll);
            editSplit.setDividerSize(0);
        }
    }

    private static int UIManagerInt(String key, int fallback) {
        Object v = javax.swing.UIManager.get(key);
        return v instanceof Integer i ? i : fallback;
    }

    private void renderPreview() {
        if (!isEditing() || !previewButton.isSelected() || shownPage == null) {
            return;
        }
        // Keep the reader's place: restore the same relative scroll position.
        javax.swing.JScrollBar bar = previewScroll.getVerticalScrollBar();
        int range = bar.getMaximum() - bar.getVisibleAmount();
        double ratio = range <= 0 ? 0 : bar.getValue() / (double) range;
        collectEmbedsIn(previewEmbeds);
        previewPane.setText(renderer.render(editorArea.getText(), null, linkChecker));
        SwingUtilities.invokeLater(() -> {
            int r = bar.getMaximum() - bar.getVisibleAmount();
            bar.setValue((int) Math.round(ratio * Math.max(0, r)));
        });
    }

    private static boolean previewPreference() {
        try {
            String v = ghidra.framework.preferences.Preferences.getProperty(PREVIEW_PREF);
            return v == null || Boolean.parseBoolean(v);
        } catch (Throwable t) {
            return true;
        }
    }

    private static void savePreviewPreference(boolean on) {
        try {
            ghidra.framework.preferences.Preferences.setProperty(PREVIEW_PREF, Boolean.toString(on));
            ghidra.framework.preferences.Preferences.store();
        } catch (Throwable t) {
            // Not fatal: the choice just isn't remembered.
        }
    }

    /** Replaces the open editor's text (e.g. after an undo changed the page
     *  underneath it), keeping the caret as close to where it was as the
     *  new text allows. Not reported as a user edit. */
    public void reloadEditorText(String text) {
        if (!isEditing()) {
            return;
        }
        int caret = editorArea.getCaretPosition();
        setEditorText(text == null ? "" : text);
        editorArea.setCaretPosition(Math.min(caret, editorArea.getDocument().getLength()));
    }

    private void setEditorText(String text) {
        settingTextProgrammatically = true;
        try {
            editorArea.setText(text);
        } finally {
            settingTextProgrammatically = false;
        }
        linkCompletion.hide();
    }

    public String getEditedText() {
        return editorArea.getText();
    }

    public boolean isEditing() {
        return editingPageId != null;
    }

    /** Id of the page open in the editor, or null when not editing. */
    public String getEditingPageId() {
        return editingPageId;
    }

    public void insertSnippetAtCursor(String snippet) {
        editorArea.insert(snippet, editorArea.getCaretPosition());
    }

    // ----------------------------------------------------------------
    // Right-click "Insert Reference" menu
    // ----------------------------------------------------------------

    /** Builds the flat right-click menu offering a bare kb-link template
     *  for each KbReference.Type -- e.g. picking "Function" drops in
     *  "[[function:]]" with the caret left between the colon and the
     *  closing brackets, ready for the user to type the target by hand. */
    private void buildInsertReferenceMenu() {
        insertReferenceMenu = new JPopupMenu();
        for (KbReference.Type type : KbReference.Type.values()) {
            JMenuItem item = new JMenuItem("Insert " + referenceTypeLabel(type) + " Reference");
            item.addActionListener(e -> insertTemplate("[[" + type.name().toLowerCase() + ":"));
            insertReferenceMenu.add(item);
        }
        insertReferenceMenu.addSeparator();
        for (Embed.Kind kind : Embed.Kind.values()) {
            JMenuItem item = new JMenuItem(switch (kind) {
                case DECOMPILE -> "Embed Decompiled Function";
                case DISASM -> "Embed Disassembly";
                case STRUCT -> "Embed Data Type";
            });
            item.addActionListener(e -> insertTemplate((atLineStart() ? "" : "\n") + "![[" + kind.tag() + ":"));
            insertReferenceMenu.add(item);
        }
    }

    private boolean atLineStart() {
        int caret = editorArea.getCaretPosition();
        return caret == 0 || editorArea.getText().charAt(caret - 1) == '\n';
    }

    private static String referenceTypeLabel(KbReference.Type type) {
        if (type == KbReference.Type.DATATYPE) {
            return "Data Type";
        }
        String name = type.name();
        return name.charAt(0) + name.substring(1).toLowerCase();
    }

    /** Right-clicking in the editor first moves the caret to the click
     *  point (so the template lands where the user clicked, not wherever
     *  it last happened to be), then shows the menu. */
    private void maybeShowInsertReferenceMenu(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        int pos = editorArea.viewToModel2D(e.getPoint());
        if (pos >= 0) {
            editorArea.setCaretPosition(pos);
        }
        insertReferenceMenu.show(editorArea, e.getX(), e.getY());
    }

    /** Inserts a bare "[[type:]]" template at the caret, given its start,
     *  and leaves the caret between the colon and the closing brackets. */
    private void insertTemplate(String prefix) {
        String suffix = "]]";
        int pos = editorArea.getCaretPosition();
        editorArea.insert(prefix + suffix, pos);
        editorArea.setCaretPosition(pos + prefix.length());
        editorArea.requestFocusInWindow();
    }

    // ----------------------------------------------------------------
    // Keyboard-shortcut entry points (Bold/Italic/Insert Reference) --
    // called by PageController once it's confirmed the editor is open;
    // see KnowledgeBaseProvider for the DockingAction/KeyBindingData that
    // trigger these (Ctrl+B / Ctrl+I / Ctrl+K by default, user-rebindable
    // via Ghidra's own Edit -> Tool Options -> Key Bindings).
    // ----------------------------------------------------------------

    public void toggleBoldAtSelection() {
        wrapSelection("**", "**");
    }

    public void toggleItalicAtSelection() {
        wrapSelection("*", "*");
    }

    /** Wraps the current selection in the given markers, or -- if nothing's
     *  selected -- inserts an empty pair of them with the caret left in
     *  the middle, ready to type. */
    private void wrapSelection(String left, String right) {
        int start = editorArea.getSelectionStart();
        String selected = editorArea.getSelectedText();
        if (selected == null || selected.isEmpty()) {
            editorArea.insert(left + right, start);
            editorArea.setCaretPosition(start + left.length());
        } else {
            editorArea.replaceSelection(left + selected + right);
            editorArea.setCaretPosition(start + left.length() + selected.length() + right.length());
        }
        editorArea.requestFocusInWindow();
    }

    /** Shows the same "Insert Reference" menu the right-click handler
     *  shows, anchored under the caret instead of a click point -- for the
     *  keyboard-shortcut entry point, where there's no mouse position. */
    public void showInsertReferenceMenuAtCaret() {
        Rectangle2D caretShape;
        try {
            caretShape = editorArea.modelToView2D(editorArea.getCaretPosition());
        } catch (BadLocationException e) {
            return;
        }
        if (caretShape == null) {
            return;
        }
        insertReferenceMenu.show(editorArea, (int) caretShape.getX(), (int) (caretShape.getY() + caretShape.getHeight()));
    }

    private void fireContentChanged() {
        if (!settingTextProgrammatically && isEditing()) {
            listener.onContentChanged(editorArea.getText());
            if (previewButton.isSelected()) {
                previewTimer.restart();
            }
        }
    }

    private void showCard(String cardName) {
        ((CardLayout) contentCardPanel.getLayout()).show(contentCardPanel, cardName);
    }

    private String buildLastModifiedText(KbPage page) {
        String who = page.getLastModifiedBy() == null ? "unknown" : page.getLastModifiedBy();
        if (page.getLastModifiedAt() <= 0) {
            return "Edited by " + who;
        }
        String when = LAST_MODIFIED_FORMAT.format(new Date(page.getLastModifiedAt()));
        return "Edited by " + who + "  \u00b7  " + when;
    }

    /** "Knowledge Base › Parent › ..." -- the page's ancestors; its own
     *  title is the heading under it. */
    private String buildBreadcrumb(KbPage page, List<KbPage> allPages) {
        StringBuilder sb = new StringBuilder("Knowledge Base");
        Deque<String> chain = new ArrayDeque<>();
        Map<String, KbPage> byId = KbPage.indexById(allPages);
        KbPage current = page.isRoot() ? null : byId.get(page.getParentId());
        int guard = 0;
        while (current != null && guard++ < 50) {
            chain.push(current.getTitle());
            current = current.isRoot() ? null : byId.get(current.getParentId());
        }
        for (String title : chain) {
            sb.append("  \u203a  ").append(title);
        }
        return sb.toString();
    }

    private void onHyperlinkEvent(HyperlinkEvent e) {
        String desc = e.getDescription();
        if (desc == null) {
            return;
        }
        JComponent source = (JComponent) e.getSource();
        if (desc.startsWith("kb-task://")) {
            onTaskLinkEvent(e, source, desc);
            return;
        }
        if (desc.startsWith("kb-tag://") || desc.startsWith("kb-status://") || desc.startsWith("kb-new://")) {
            onDashboardLinkEvent(e, source, desc);
            return;
        }
        if (desc.startsWith(WelcomeRenderer.SCHEME)) {
            if (welcomeShown && e.getEventType() == HyperlinkEvent.EventType.ACTIVATED) {
                listener.onStart(WelcomeRenderer.Way.valueOf(desc.substring(WelcomeRenderer.SCHEME.length())));
            }
            return;
        }
        if (desc.startsWith("https://") || desc.startsWith("http://") || desc.startsWith("mailto:")) {
            onWebLinkEvent(e, source, desc);
            return;
        }
        if (!desc.startsWith("kb://")) {
            return;
        }
        // kb://<type>/<url-encoded target>
        String rest = desc.substring("kb://".length());
        int slash = rest.indexOf('/');
        if (slash < 0) {
            return;
        }
        String type = rest.substring(0, slash);
        String target = java.net.URLDecoder.decode(rest.substring(slash + 1), java.nio.charset.StandardCharsets.UTF_8);
        KbReference.Type refType;
        try {
            refType = KbReference.Type.valueOf(type.toUpperCase());
        } catch (IllegalArgumentException ex) {
            refType = null;
        }

        if (e.getEventType() == HyperlinkEvent.EventType.ENTERED) {
            source.setToolTipText(linkTooltip(refType, type, target));
            return;
        }
        if (e.getEventType() == HyperlinkEvent.EventType.EXITED) {
            source.setToolTipText(null);
            return;
        }
        if (e.getEventType() != HyperlinkEvent.EventType.ACTIVATED) {
            return;
        }
        if (refType == null) {
            Msg.showWarn(this, component, "Knowledge Base", "Unknown link type: " + type);
            return;
        }
        listener.onLinkActivated(new KbReference(refType, target, null));
    }

    /** A task's checkbox: ticks or unticks that line of the page. While
     *  editing (clicked in the preview) the edit box's text changes, as an
     *  ordinary undoable edit that autosaves; otherwise the page is saved
     *  straight away. */
    private void onTaskLinkEvent(HyperlinkEvent e, JComponent source, String desc) {
        if (e.getEventType() == HyperlinkEvent.EventType.ENTERED) {
            source.setToolTipText("Click to tick or untick this task");
            return;
        }
        if (e.getEventType() == HyperlinkEvent.EventType.EXITED) {
            source.setToolTipText(null);
            return;
        }
        if (e.getEventType() != HyperlinkEvent.EventType.ACTIVATED) {
            return;
        }
        int line;
        try {
            line = Integer.parseInt(desc.substring("kb-task://".length()));
        } catch (NumberFormatException ex) {
            return;
        }
        if (!isEditing()) {
            listener.onTaskToggled(line);
            return;
        }
        String before = editorArea.getText();
        String after = TaskLists.toggle(before, line);
        int at = 0;
        while (at < before.length() && before.charAt(at) == after.charAt(at)) {
            at++;
        }
        if (at < before.length()) {
            editorArea.replaceRange(String.valueOf(after.charAt(at)), at, at + 1);
        }
    }

    /** The dashboard's own links: show a tag's or status's pages, or
     *  document a function. */
    private void onDashboardLinkEvent(HyperlinkEvent e, JComponent source, String desc) {
        int colon = desc.indexOf("://");
        String scheme = desc.substring(0, colon);
        String value = java.net.URLDecoder.decode(desc.substring(colon + 3), java.nio.charset.StandardCharsets.UTF_8);
        if (e.getEventType() == HyperlinkEvent.EventType.ENTERED) {
            source.setToolTipText(switch (scheme) {
                case "kb-tag" -> "Show the pages tagged \u201c" + value + "\u201d";
                case "kb-status" -> "Show the pages with this status";
                default -> "Create a page about this function";
            });
            return;
        }
        if (e.getEventType() == HyperlinkEvent.EventType.EXITED) {
            source.setToolTipText(null);
            return;
        }
        if (e.getEventType() != HyperlinkEvent.EventType.ACTIVATED) {
            return;
        }
        switch (scheme) {
            case "kb-tag" -> listener.onTagClicked(value);
            case "kb-status" -> listener.onStatusFilter(value);
            default -> listener.onDocumentFunction(value);
        }
    }

    /** A [text](https://...) link: opens in the system browser. */
    private void onWebLinkEvent(HyperlinkEvent e, JComponent source, String desc) {
        if (e.getEventType() == HyperlinkEvent.EventType.ENTERED) {
            source.setToolTipText(desc);
            return;
        }
        if (e.getEventType() == HyperlinkEvent.EventType.EXITED) {
            source.setToolTipText(null);
            return;
        }
        if (e.getEventType() != HyperlinkEvent.EventType.ACTIVATED) {
            return;
        }
        WebLinks.open(component, desc);
    }

    private String linkTooltip(KbReference.Type refType, String type, String target) {
        if (refType == null) {
            return "Unknown link type: " + type;
        }
        KbReference ref = new KbReference(refType, target, null);
        if (linkChecker != null && linkChecker.test(ref)) {
            return "Broken link. " + LinkChecker.describeBroken(ref);
        }
        return type + ": " + target;
    }

    // ----------------------------------------------------------------
    // UI construction
    // ----------------------------------------------------------------

    private void build() {
        breadcrumbLabel = new JLabel(" ");
        breadcrumbLabel.setFont(KbTheme.uiFont().deriveFont(Font.PLAIN, KbTheme.uiFont().getSize2D() - 1f));

        titleLabel = new JLabel(" ");
        titleLabel.setFont(KbTheme.uiFont().deriveFont(Font.BOLD, KbTheme.uiFont().getSize2D() + 5f));
        titleLabel.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 0));

        lastModifiedLabel = new JLabel(" ");
        lastModifiedLabel.setFont(KbTheme.uiFont().deriveFont(Font.PLAIN, KbTheme.uiFont().getSize2D() - 1f));

        tagsPanel = new TagsPanel(new TagsPanel.Listener() {
            @Override
            public void onAddTag(String tag) {
                listener.onAddTag(tag);
            }

            @Override
            public void onRemoveTag(String tag) {
                listener.onRemoveTag(tag);
            }

            @Override
            public void onTagClicked(String tag) {
                listener.onTagClicked(tag);
            }

            @Override
            public void onStatusChosen(String slug) {
                listener.onStatusChosen(slug);
            }

            @Override
            public void onEditStatuses() {
                listener.onEditStatuses();
            }
        });

        JPanel textColumn = new JPanel();
        textColumn.setOpaque(false);
        textColumn.setLayout(new BoxLayout(textColumn, BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[] { breadcrumbLabel, titleLabel, lastModifiedLabel, tagsPanel }) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            textColumn.add(c);
        }
        textColumn.add(javax.swing.Box.createVerticalStrut(0));

        // Only the main button has a word on it: the title needs the room when
        // the panel is narrow.
        // Header buttons never take focus: clicking "Done" must not first
        // fire the editor's focus-lost commit.
        editButton = new JButton("Edit", KbIcons.EDIT);
        editButton.setFocusable(false);
        editButton.putClientProperty("JButton.buttonType", "toolBarButton");
        editButton.addActionListener(e -> {
            if (isEditing()) {
                listener.onEditorFocusLost();
                focusViewer();
            } else {
                listener.onEditRequested();
            }
        });
        previewButton = new JToggleButton(KbIcons.PREVIEW, previewPreference());
        previewButton.getAccessibleContext().setAccessibleName("Preview");
        previewButton.setFocusable(false);
        previewButton.putClientProperty("JButton.buttonType", "toolBarButton");
        previewButton.setToolTipText("Preview: show the rendered page beside the editor while you type");
        previewButton.addActionListener(e -> {
            savePreviewPreference(previewButton.isSelected());
            layoutEditCard();
            renderPreview();
        });

        discardButton = new JButton(KbIcons.DISCARD);
        discardButton.getAccessibleContext().setAccessibleName("Discard");
        discardButton.setFocusable(false);
        discardButton.putClientProperty("JButton.buttonType", "toolBarButton");
        discardButton.setToolTipText("Discard edits: put the text back as it was. What you typed stays in the "
                + "page's history.");
        discardButton.addActionListener(e -> {
            listener.onDiscardEdits();
            focusViewer();
        });
        historyButton = new JButton(KbIcons.HISTORY);
        historyButton.getAccessibleContext().setAccessibleName("History");
        historyButton.setFocusable(false);
        historyButton.putClientProperty("JButton.buttonType", "toolBarButton");
        historyButton.setToolTipText("Page history: compare with earlier versions, or go back to one");
        historyButton.addActionListener(e -> listener.onShowHistory());

        JPanel buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 2, 0));
        buttons.setOpaque(false);
        buttons.add(previewButton);
        buttons.add(historyButton);
        buttons.add(discardButton);
        buttons.add(editButton);
        JPanel buttonColumn = new JPanel(new BorderLayout());
        buttonColumn.setOpaque(false);
        buttonColumn.add(buttons, BorderLayout.NORTH);

        headerPanel = new JPanel(new BorderLayout(8, 0));
        headerPanel.add(textColumn, BorderLayout.CENTER);
        headerPanel.add(buttonColumn, BorderLayout.EAST);

        viewerPane = new JEditorPane();
        viewerPane.setContentType("text/html");
        viewerPane.setEditable(false);
        viewerPane.addHyperlinkListener(this::onHyperlinkEvent);
        viewerPane.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    listener.onEditRequested();
                }
            }
        });
        viewerScroll = new JScrollPane(viewerPane);
        viewerScroll.setBorder(BorderFactory.createEmptyBorder());

        editorArea = new JTextArea();
        editorArea.setLineWrap(true);
        editorArea.setWrapStyleWord(true);
        editorArea.setFont(KbTheme.monoFont());
        editorArea.setMargin(new java.awt.Insets(10, 12, 10, 12));
        editorArea.setTabSize(4);
        buildInsertReferenceMenu();
        linkCompletion = new LinkCompletionPopup(editorArea, new LinkCompletionPopup.Source() {
            @Override
            public List<LinkCompletion.Candidate> suggest(KbReference.Type type, String query, int limit) {
                return listener.suggestLinks(type, query, limit);
            }

            @Override
            public void sessionEnded() {
                listener.linkSuggestionsDone();
            }
        });
        editorArea.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                maybeShowInsertReferenceMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                maybeShowInsertReferenceMenu(e);
            }
        });
        // isTemporary() filters out focus passing to the right-click "Insert
        // Reference" popup menu -- only a real "clicked elsewhere" should
        // commit and switch back to the rendered view.
        editorArea.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                if (e.isTemporary() || !isEditing()) {
                    return;
                }
                if (untouched != null && editorArea.isShowing()) {
                    editorArea.requestFocusInWindow();
                } else {
                    listener.onEditorFocusLost();
                }
            }
        });
        editorArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                fireContentChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                fireContentChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                fireContentChanged();
            }
        });
        editorScroll = new JScrollPane(editorArea);
        editorScroll.setBorder(BorderFactory.createEmptyBorder());

        // The preview can't take focus, so clicking it (e.g. to follow a
        // link) never commits and closes the editor.
        previewPane = new JEditorPane();
        previewPane.setContentType("text/html");
        previewPane.setEditable(false);
        previewPane.setFocusable(false);
        previewPane.addHyperlinkListener(this::onHyperlinkEvent);
        previewScroll = new JScrollPane(previewPane);
        previewScroll.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, KbTheme.border()));
        previewTimer = new Timer(PREVIEW_DELAY_MS, e -> renderPreview());
        previewTimer.setRepeats(false);

        editSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        editSplit.setLeftComponent(editorScroll);
        editSplit.setResizeWeight(0.5);
        editSplit.setBorder(BorderFactory.createEmptyBorder());
        editSplit.setDividerSize(0);

        contentCardPanel = new JPanel(new CardLayout());
        contentCardPanel.add(viewerScroll, VIEW_CARD);
        contentCardPanel.add(editSplit, EDIT_CARD);

        component = new JPanel(new BorderLayout());
        component.add(headerPanel, BorderLayout.NORTH);
        component.add(contentCardPanel, BorderLayout.CENTER);
        applyThemeColors();
        updateEditControls();
        try {
            generic.theme.Gui.addThemeListener(themeListener);
        } catch (Throwable t) {
            // No Ghidra theme manager (unit tests): nothing to follow.
        }
    }
}
