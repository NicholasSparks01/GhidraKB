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
package kb.ui.graph;

import kb.ui.KbTheme;

import javax.swing.BorderFactory;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.function.BiConsumer;

/**
 * The panel beside a graph: HTML about what's selected, whose links are
 * {@code action:argument} pairs handed to the controller.
 */
public class DetailsPane extends JPanel {

    private final JEditorPane view = new JEditorPane();
    private String html = "";

    public DetailsPane(BiConsumer<String, String> onAction) {
        super(new BorderLayout());
        view.setEditable(false);
        view.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        view.addHyperlinkListener(e -> {
            String desc = e.getDescription();
            int colon = desc == null ? -1 : desc.indexOf(':');
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && colon > 0) {
                onAction.accept(desc.substring(0, colon), KbHtml.dec(desc.substring(colon + 1)));
            }
        });
        JScrollPane scroll = new JScrollPane(view);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(scroll, BorderLayout.CENTER);
        setPreferredSize(new Dimension(270, 300));
        setMinimumSize(new Dimension(120, 60));
        apply();
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (view != null) {
            apply();
        }
    }

    public void show(String newHtml) {
        if (newHtml.equals(html)) {
            return; // keep the scroll position
        }
        html = newHtml;
        apply();
    }

    private void apply() {
        HTMLEditorKit kit = new HTMLEditorKit();
        StyleSheet sheet = new StyleSheet();
        sheet.addRule(KbHtml.css());
        kit.setStyleSheet(sheet);
        view.setEditorKit(kit);
        view.setBackground(KbTheme.background());
        view.setText("<html><body>" + html + "</body></html>");
        view.setCaretPosition(0);
    }
}
