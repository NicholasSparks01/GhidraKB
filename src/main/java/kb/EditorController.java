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
import java.awt.geom.Rectangle2D;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * Has ownership of the right panel: breadcrumb, last-edited, tag chips, and the 
 * view/edit card markdown viewer/editor. A clicked kb-link is parsed into a KbReference
 * and handed to the Listener instead of being resolved directly.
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
    private JTextArea editorArea;
    private JPopupMenu insertReferenceMenu;
    private JPanel contentCardPanel;
    private String currentCard = VIEW_CARD;

    public EditorController(Listener listener) {
        this.listener = listener;
        build();
    }

    public JComponent getComponent() {
        return component;
    }

    public void showPage(KbPage page, List<KbPage> allPages) {
        breadcrumbLabel.setText(buildBreadcrumb(page, allPages));
        lastModifiedLabel.setText(buildLastModifiedText(page));
        tagsPanel.setTags(page.getTags());
        viewerPane.setText(renderer.render(page.getMarkdownBody(),
                buildBacklinksHtml(page, allPages)));
        viewerPane.setCaretPosition(0);
        showCard(VIEW_CARD);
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
        breadcrumbLabel.setText(" ");
        lastModifiedLabel.setText(" ");
        tagsPanel.setTags(List.of());
        viewerPane.setText("<html><body style='font-family:sans-serif;color:#666;padding:12px;'>"
                + message.replace("\n", "<br>") + "</body></html>");
        showCard(VIEW_CARD);
    }

    public void enterEditMode(String markdownBody) {
        editorArea.setText(markdownBody);
        showCard(EDIT_CARD);
    }

    public String getEditedText() {
        return editorArea.getText();
    }

    public boolean isEditing() {
        return currentCard.equals(EDIT_CARD);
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

    private void showCard(String cardName) {
        currentCard = cardName;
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
        if (e.getEventType() != HyperlinkEvent.EventType.ACTIVATED) {
            return;
        }
        String desc = e.getDescription();
        if (desc == null || !desc.startsWith("kb://")) {
            return;
        }
        // kb://<type>/<target>
        String rest = desc.substring("kb://".length());
        int slash = rest.indexOf('/');
        if (slash < 0) {
            return;
        }
        String type = rest.substring(0, slash);
        String target = java.net.URLDecoder.decode(rest.substring(slash + 1), java.nio.charset.StandardCharsets.UTF_8);

        try {
            KbReference.Type refType = KbReference.Type.valueOf(type.toUpperCase());
            listener.onLinkActivated(new KbReference(refType, target, null));
        } catch (IllegalArgumentException ex) {
            Msg.showWarn(this, component, "Knowledge Base", "Unknown link type: " + type);
        }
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
        JScrollPane viewerScroll = new JScrollPane(viewerPane);

        editorArea = new JTextArea();
        editorArea.setLineWrap(true);
        editorArea.setWrapStyleWord(true);
        editorArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        buildInsertReferenceMenu();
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
                if (!e.isTemporary()) {
                    listener.onEditorFocusLost();
                }
            }
        });
        editorArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                listener.onContentChanged(editorArea.getText());
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                listener.onContentChanged(editorArea.getText());
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                listener.onContentChanged(editorArea.getText());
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
