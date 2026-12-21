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

import kb.mentions.MentionIndex;
import kb.model.KbPage;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.AbstractAction;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

/**
 * The "Mentioned here" list under the page tree: the pages whose kb-links
 * point at the Listing/Decompiler cursor location, best match first.
 * Clicking one (or pressing Enter) opens it. Display only -- what to show
 * comes from MentionsController.
 */
public class MentionsPanel extends JPanel {

    public interface Listener {
        void onMentionSelected(KbPage page);
    }

    private static final String LIST_CARD = "list";
    private static final String MESSAGE_CARD = "message";

    private final SectionHeader header = new SectionHeader("Mentioned here");
    private final DefaultListModel<MentionIndex.Match> model = new DefaultListModel<>();
    private final JList<MentionIndex.Match> list = new JList<>(model);
    private final JLabel messageLabel = new JLabel(" ");
    private final JPanel cards = new JPanel(new CardLayout());

    public MentionsPanel(Listener listener) {
        super(new BorderLayout());

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index,
                    boolean isSelected, boolean cellHasFocus) {
                MentionIndex.Match m = (MentionIndex.Match) value;
                String title = escape(m.page().getTitle());
                String text = "<html>" + title + " <font color='" + KbTheme.hex(KbTheme.muted()) + "'>&ndash; " + m.kind().label()
                        + "</font></html>";
                JLabel label = (JLabel) super.getListCellRendererComponent(l, text, index, isSelected,
                        cellHasFocus);
                label.setIcon(KbIcons.PAGE);
                label.setIconTextGap(6);
                label.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 6));
                label.setToolTipText(m.refs().size() + " matching link(s): "
                        + String.join(", ", m.refs().stream().map(r -> r.toMarkdown()).toList()));
                return label;
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (i >= 0 && list.getCellBounds(i, i).contains(e.getPoint())) {
                    listener.onMentionSelected(model.get(i).page());
                }
            }
        });
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open");
        list.getActionMap().put("open", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                MentionIndex.Match m = list.getSelectedValue();
                if (m != null) {
                    listener.onMentionSelected(m.page());
                }
            }
        });

        messageLabel.setBorder(BorderFactory.createEmptyBorder(2, 10, 6, 10));
        messageLabel.setVerticalAlignment(JLabel.TOP);

        JScrollPane listScroll = new JScrollPane(list);
        listScroll.setBorder(BorderFactory.createEmptyBorder());
        cards.add(listScroll, LIST_CARD);
        cards.add(messageLabel, MESSAGE_CARD);

        add(header, BorderLayout.NORTH);
        add(cards, BorderLayout.CENTER);
        // Starts compact under the tree; the split pane divider resizes it.
        setPreferredSize(new Dimension(200, 150));
        showMessage(null, "Move the cursor in the Listing or Decompiler to see the pages that mention it.");
    }

    @Override
    public void updateUI() {
        super.updateUI();
        setBorder(KbThemeBorders.topLine());
    }

    /** Shows the pages mentioning the location described by context. */
    public void showMatches(String context, List<MentionIndex.Match> matches) {
        if (matches.isEmpty()) {
            showMessage(context, "No pages mention this location.");
            return;
        }
        header.setNote(context);
        model.clear();
        model.addAll(matches);
        ((CardLayout) cards.getLayout()).show(cards, LIST_CARD);
    }

    /** Replaces the list with a short explanation (no program, no cursor...). */
    public void showMessage(String context, String message) {
        header.setNote(context);
        model.clear();
        messageLabel.setForeground(KbTheme.muted());
        messageLabel.setText("<html>" + escape(message) + "</html>");
        ((CardLayout) cards.getLayout()).show(cards, MESSAGE_CARD);
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
