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
package kb.ui;

import kb.links.LinkCompletion;
import kb.links.LinkCompletion.Candidate;
import kb.links.LinkCompletion.Context;
import kb.links.LinkCompletion.Edit;
import kb.model.KbReference;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JWindow;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.util.List;

/**
 * The {@code [[} completion popup for the page editor. Typing {@code [[}
 * lists the link types; picking one (or typing "function:") lists that
 * type's targets, filtered as you type. Up/Down choose, Enter or Tab
 * accept, Escape closes; Ctrl+Space opens it on demand (starting a link if
 * the caret isn't in one).
 *
 * The popup is a non-focusable window, so the editor keeps keyboard focus
 * the whole time (its focus-lost commit never fires because of it), and
 * the keys above are bound on the editor itself -- passing through to
 * their normal editor behaviour whenever the popup is closed.
 */
public final class LinkCompletionPopup {

    /** Where suggestions come from. */
    public interface Source {
        /** Suggestions for the type's targets, or (type null) for types. */
        List<Candidate> suggest(KbReference.Type type, String query, int limit);

        /** The popup closed; cached suggestion lists can be dropped. */
        void sessionEnded();
    }

    private static final int LIMIT = 50;
    private static final String ESCAPE_KEY = "kb.completion.escape";

    private final JTextArea area;
    private final Source source;
    private final DefaultListModel<Candidate> model = new DefaultListModel<>();
    private final JList<Candidate> list = new JList<>(model);
    private final JScrollPane scroll = new JScrollPane(list);

    private JWindow window;
    private Context context;
    private boolean updateQueued;

    public LinkCompletionPopup(JTextArea area, Source source) {
        this.area = area;
        this.source = source;

        list.setFocusable(false);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index,
                    boolean isSelected, boolean cellHasFocus) {
                Candidate c = (Candidate) value;
                String text = "<html>" + escape(c.insert())
                        + (c.detail() == null || c.detail().isEmpty() ? ""
                                : " <font color='" + KbTheme.hex(KbTheme.muted()) + "'>&nbsp;" + escape(c.detail()) + "</font>")
                        + "</html>";
                return super.getListCellRendererComponent(l, text, index, isSelected, cellHasFocus);
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (i >= 0) {
                    list.setSelectedIndex(i);
                    accept();
                }
            }
        });
        scroll.setFocusable(false);
        scroll.getVerticalScrollBar().setFocusable(false);

        area.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                scheduleUpdate();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                scheduleUpdate();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                // attribute changes only
            }
        });
        area.addCaretListener(e -> {
            if (isShowing()) {
                scheduleUpdate();
            }
        });
        area.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                hide();
            }
        });
        area.addAncestorListener(new AncestorListener() {
            @Override
            public void ancestorAdded(AncestorEvent event) {
            }

            @Override
            public void ancestorRemoved(AncestorEvent event) {
                hide();
            }

            @Override
            public void ancestorMoved(AncestorEvent event) {
                hide();
            }
        });
        installKeys();
    }

    public boolean isShowing() {
        return window != null && window.isVisible();
    }

    public void hide() {
        if (isShowing()) {
            window.setVisible(false);
            area.getInputMap(JComponent.WHEN_FOCUSED).remove(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0));
        }
        context = null;
        source.sessionEnded();
    }

    /** Ctrl+Space: complete at the caret, first starting a link ("[[") if
     *  the caret isn't in one. */
    public void showNow() {
        if (!area.isEditable()) {
            return;
        }
        int caret = area.getCaretPosition();
        if (LinkCompletion.at(area.getText(), caret) == null) {
            area.insert("[[", caret);
            area.setCaretPosition(caret + 2);
        }
        scheduleUpdate();
    }

    private void scheduleUpdate() {
        if (updateQueued) {
            return;
        }
        updateQueued = true;
        SwingUtilities.invokeLater(() -> {
            updateQueued = false;
            update();
        });
    }

    private void update() {
        if (!area.isShowing() || !area.isEditable() || !area.isFocusOwner()) {
            hide();
            return;
        }
        Context ctx = LinkCompletion.at(area.getText(), area.getCaretPosition());
        if (ctx == null) {
            hide();
            return;
        }
        List<Candidate> items;
        try {
            items = source.suggest(ctx.type(), ctx.query(), LIMIT);
        } catch (RuntimeException e) {
            items = List.of();
        }
        if (items.isEmpty()) {
            hide();
            return;
        }
        context = ctx;
        model.clear();
        model.addAll(items);
        list.setSelectedIndex(0);
        list.ensureIndexIsVisible(0);
        list.setVisibleRowCount(Math.min(10, items.size()));
        show(ctx.replaceStart());
    }

    private void show(int anchorOffset) {
        Window owner = SwingUtilities.getWindowAncestor(area);
        if (window == null || window.getOwner() != owner) {
            if (window != null) {
                window.dispose();
            }
            window = new JWindow(owner);
            window.setFocusableWindowState(false);
            window.setType(Window.Type.POPUP);
            window.getContentPane().add(scroll);
        }
        Point p;
        try {
            Rectangle2D r = area.modelToView2D(anchorOffset);
            p = new Point((int) r.getX(), (int) (r.getY() + r.getHeight()));
        } catch (BadLocationException | NullPointerException e) {
            p = new Point(0, 0);
        }
        SwingUtilities.convertPointToScreen(p, area);
        window.pack();
        Dimension size = window.getSize();
        window.setSize(new Dimension(Math.max(260, Math.min(size.width + 20, 640)), size.height));
        window.setLocation(p);
        if (!window.isVisible()) {
            window.setVisible(true);
            area.getInputMap(JComponent.WHEN_FOCUSED)
                    .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), ESCAPE_KEY);
        }
    }

    private void accept() {
        Candidate chosen = list.getSelectedValue();
        if (chosen == null || context == null) {
            hide();
            return;
        }
        Edit edit = LinkCompletion.accept(area.getText(), context, chosen.insert());
        area.replaceRange(edit.replacement(), edit.start(), edit.end());
        area.setCaretPosition(Math.min(edit.caretAfter(), area.getDocument().getLength()));
        if (edit.continueCompleting()) {
            scheduleUpdate();
        } else {
            hide();
        }
    }

    private void move(int delta) {
        int n = model.getSize();
        if (n == 0) {
            return;
        }
        int i = Math.max(0, Math.min(n - 1, list.getSelectedIndex() + delta));
        list.setSelectedIndex(i);
        list.ensureIndexIsVisible(i);
    }

    // ----------------------------------------------------------------
    // Keys. Bound in the editor's own input map, so Ghidra's key dispatch
    // leaves them to the editor; each falls back to the editor's normal
    // action for that key when the popup isn't showing.
    // ----------------------------------------------------------------

    private void installKeys() {
        bindPopupKey(KeyEvent.VK_UP, 0, "up", () -> move(-1));
        bindPopupKey(KeyEvent.VK_DOWN, 0, "down", () -> move(1));
        bindPopupKey(KeyEvent.VK_PAGE_UP, 0, "pageUp", () -> move(-9));
        bindPopupKey(KeyEvent.VK_PAGE_DOWN, 0, "pageDown", () -> move(9));
        bindPopupKey(KeyEvent.VK_ENTER, 0, "accept", this::accept);
        bindPopupKey(KeyEvent.VK_TAB, 0, "acceptTab", this::accept);
        // Escape is only bound while the popup shows (see show/hide).
        area.getActionMap().put(ESCAPE_KEY, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                hide();
            }
        });
        KeyStroke ctrlSpace = KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, InputEvent.CTRL_DOWN_MASK);
        area.getInputMap(JComponent.WHEN_FOCUSED).put(ctrlSpace, "kb.completion.open");
        area.getActionMap().put("kb.completion.open", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                showNow();
            }
        });
    }

    private void bindPopupKey(int keyCode, int modifiers, String name, Runnable whenShowing) {
        KeyStroke ks = KeyStroke.getKeyStroke(keyCode, modifiers);
        InputMap inputMap = area.getInputMap(JComponent.WHEN_FOCUSED);
        Object previousKey = inputMap.get(ks);
        Action previous = previousKey == null ? null : area.getActionMap().get(previousKey);
        String key = "kb.completion." + name;
        inputMap.put(ks, key);
        area.getActionMap().put(key, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (isShowing()) {
                    whenShowing.run();
                } else if (previous != null) {
                    previous.actionPerformed(e);
                }
            }
        });
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
