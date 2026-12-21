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

import ghidra.util.Msg;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.links.LinkCompletion;
import kb.storage.LinkChecker;
import kb.ui.LinkCompletionPopup;
import kb.ui.MarkdownRenderer;
import kb.ui.TagsPanel;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.BadLocationException;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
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

        void onLinkActivated(KbReference ref);

        /** Double-clicked the rendered view -- switch to editing this page. */
        void onEditRequested();

        /** The edit box lost focus for real (not a transient popup) --
         *  commit and switch back to the rendered view. */
        void onEditorFocusLost();

        /** Fired on every keystroke in the edit box with the box's current
         *  full text, for debounced autosave. */
        void onContentChanged(String newMarkdown);

        /** A fresh broken-link check against the open program and these
         *  pages, or null when no program is open (nothing shown broken). */
        LinkChecker newLinkChecker(List<KbPage> allPages);

        /** [[ completion: suggestions for a link type's target, or (type
         *  null) for the type itself. Empty when no program is open. */
        List<LinkCompletion.Candidate> suggestLinks(KbReference.Type type, String query, int limit);

        /** The completion popup closed. */
        void linkSuggestionsDone();
    }

    private static final String VIEW_CARD = "view";
    private static final String EDIT_CARD = "edit";
    private static final DateFormat LAST_MODIFIED_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm");

    private final Listener listener;
    private final MarkdownRenderer renderer = new MarkdownRenderer();

    private JPanel component;
    private JLabel breadcrumbLabel;
    private JLabel lastModifiedLabel;
    private TagsPanel tagsPanel;
    private JEditorPane viewerPane;
    private JScrollPane viewerScroll;
    private JTextArea editorArea;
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
        breadcrumbLabel.setText(buildBreadcrumb(page, allPages));
        lastModifiedLabel.setText(buildLastModifiedText(page));
        tagsPanel.setTags(page.getTags());
        shownPage = page;
        shownAllPages = allPages;
        renderViewer();
        viewerPane.setCaretPosition(0);
        if (isEditing() && page.getId().equals(editingPageId)) {
            return;
        }
        // Switching to a different page: the caller has already flushed the
        // editor (see PageController.closeEditor).
        exitEditMode();
    }

    private void renderViewer() {
        linkChecker = listener.newLinkChecker(shownAllPages);
        shownBrokenLinks = brokenLinks(shownPage, linkChecker);
        viewerPane.setText(renderer.render(shownPage.getMarkdownBody(),
                buildBacklinksHtml(shownPage, shownAllPages), linkChecker));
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
        Point scroll = viewerScroll.getViewport().getViewPosition();
        renderViewer();
        javax.swing.SwingUtilities.invokeLater(() -> viewerScroll.getViewport().setViewPosition(scroll));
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
            sb.append("<li><a class='kb-link' href='").append(href).append("'>")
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

    public void showEmptyState(String message) {
        shownPage = null;
        linkChecker = null;
        shownBrokenLinks = Set.of();
        breadcrumbLabel.setText(" ");
        lastModifiedLabel.setText(" ");
        tagsPanel.setTags(List.of());
        viewerPane.setText("<html><body style='font-family:sans-serif;color:#666;padding:12px;'>"
                + message.replace("\n", "<br>") + "</body></html>");
        exitEditMode();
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
        editorArea.requestFocusInWindow();
    }

    /** Closes the editor without saving anything; the caller flushes first.
     *  The text is cleared so nothing from this session can later be read
     *  back by {@link #getEditedText} and saved onto another page. */
    public void exitEditMode() {
        editingPageId = null;
        setEditorText("");
        showCard(VIEW_CARD);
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
            item.addActionListener(e -> insertReferenceTemplate(type));
            insertReferenceMenu.add(item);
        }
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

    /** Inserts a bare "[[type:]]" template at the caret and leaves the
     *  caret positioned between the colon and the closing brackets. */
    private void insertReferenceTemplate(KbReference.Type type) {
        String prefix = "[[" + type.name().toLowerCase() + ":";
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
        }
    }

    private void showCard(String cardName) {
        ((CardLayout) contentCardPanel.getLayout()).show(contentCardPanel, cardName);
    }

    private String buildLastModifiedText(KbPage page) {
        String who = page.getLastModifiedBy() == null ? "unknown" : page.getLastModifiedBy();
        if (page.getLastModifiedAt() <= 0) {
            return "Last edited by " + who;
        }
        String when = LAST_MODIFIED_FORMAT.format(new Date(page.getLastModifiedAt()));
        return "Last edited by " + who + " on " + when;
    }

    private String buildBreadcrumb(KbPage page, List<KbPage> allPages) {
        StringBuilder sb = new StringBuilder();
        Deque<String> chain = new ArrayDeque<>();
        KbPage current = page;
        Map<String, KbPage> byId = KbPage.indexById(allPages);
        int guard = 0;
        while (current != null && guard++ < 50) {
            chain.push(current.getTitle());
            current = current.isRoot() ? null : byId.get(current.getParentId());
        }
        sb.append("Knowledge Base");
        for (String title : chain) {
            sb.append("  ›  ").append(title);
        }
        return sb.toString();
    }

    private void onHyperlinkEvent(HyperlinkEvent e) {
        String desc = e.getDescription();
        if (desc == null || !desc.startsWith("kb://")) {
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
            viewerPane.setToolTipText(linkTooltip(refType, type, target));
            return;
        }
        if (e.getEventType() == HyperlinkEvent.EventType.EXITED) {
            viewerPane.setToolTipText(null);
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
        breadcrumbLabel.setBorder(BorderFactory.createEmptyBorder(4, 8, 0, 8));
        breadcrumbLabel.setFont(breadcrumbLabel.getFont().deriveFont(Font.ITALIC));

        lastModifiedLabel = new JLabel(" ");
        lastModifiedLabel.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        lastModifiedLabel.setFont(lastModifiedLabel.getFont().deriveFont(Font.PLAIN, 11f));
        lastModifiedLabel.setForeground(Color.GRAY);

        tagsPanel = new TagsPanel(new TagsPanel.Listener() {
            @Override
            public void onAddTag(String tag) {
                listener.onAddTag(tag);
            }

            @Override
            public void onRemoveTag(String tag) {
                listener.onRemoveTag(tag);
            }
        });
        tagsPanel.setBorder(BorderFactory.createEmptyBorder(2, 6, 4, 6));

        JPanel headerPanel = new JPanel();
        headerPanel.setLayout(new BoxLayout(headerPanel, BoxLayout.Y_AXIS));
        headerPanel.add(breadcrumbLabel);
        headerPanel.add(lastModifiedLabel);
        headerPanel.add(tagsPanel);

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

        editorArea = new JTextArea();
        editorArea.setLineWrap(true);
        editorArea.setWrapStyleWord(true);
        editorArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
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
                if (!e.isTemporary() && isEditing()) {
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
        JScrollPane editorScroll = new JScrollPane(editorArea);

        contentCardPanel = new JPanel(new CardLayout());
        contentCardPanel.add(viewerScroll, VIEW_CARD);
        contentCardPanel.add(editorScroll, EDIT_CARD);

        component = new JPanel(new BorderLayout());
        component.add(headerPanel, BorderLayout.NORTH);
        component.add(contentCardPanel, BorderLayout.CENTER);
        component.setBorder(BorderFactory.createTitledBorder("Page"));
    }
}
