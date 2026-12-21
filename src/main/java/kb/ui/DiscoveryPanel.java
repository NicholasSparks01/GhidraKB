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

import kb.model.KbReference;

import javax.swing.BorderFactory;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.UIManager;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * The "Around this function" section under "Mentioned here": Knowledge
 * Discovery for the function at the cursor. Display only -- what to show
 * comes from MentionsController, rendered by {@link DiscoveryRenderer}.
 */
public class DiscoveryPanel extends JPanel {

    public interface Listener {
        /** A function, data type or page link was clicked. */
        void onLinkActivated(KbReference ref);

        /** "Document it" / "+ Page": start a page about the function at
         *  this address. */
        void onDocumentFunction(String address);
    }

    private final SectionHeader header = new SectionHeader("Around this function");
    private final JEditorPane view = new JEditorPane();
    private String bodyHtml = "";
    private boolean message = true;

    public DiscoveryPanel(Listener listener) {
        super(new BorderLayout());
        view.setEditable(false);
        view.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        view.addHyperlinkListener(e -> {
            String desc = e.getDescription();
            if (desc == null) {
                return;
            }
            if (e.getEventType() == HyperlinkEvent.EventType.ENTERED) {
                view.setToolTipText(tooltip(desc));
            } else if (e.getEventType() == HyperlinkEvent.EventType.EXITED) {
                view.setToolTipText(null);
            } else if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED) {
                activate(listener, desc);
            }
        });
        JScrollPane scroll = new JScrollPane(view);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(header, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        setPreferredSize(new Dimension(200, 200));
        applyTheme();
        showMessage(null, "Put the cursor in a function to see what's documented around it.");
    }

    private static void activate(Listener listener, String desc) {
        if (desc.startsWith("kb-new://")) {
            listener.onDocumentFunction(decode(desc.substring("kb-new://".length())));
            return;
        }
        if (!desc.startsWith("kb://")) {
            return;
        }
        String rest = desc.substring("kb://".length());
        int slash = rest.indexOf('/');
        if (slash < 0) {
            return;
        }
        try {
            KbReference.Type type = KbReference.Type.valueOf(rest.substring(0, slash).toUpperCase());
            listener.onLinkActivated(new KbReference(type, decode(rest.substring(slash + 1)), null));
        } catch (IllegalArgumentException e) {
            // not a link type this panel makes
        }
    }

    private static String tooltip(String desc) {
        if (desc.startsWith("kb-new://")) {
            return "Create a Function analysis page for it";
        }
        if (desc.startsWith("kb://page/")) {
            return "Open the page";
        }
        if (desc.startsWith("kb://datatype/")) {
            return "Show the data type";
        }
        return "Go to " + decode(desc.substring(desc.lastIndexOf('/') + 1));
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    @Override
    public void updateUI() {
        super.updateUI();
        setBorder(KbThemeBorders.topLine());
        applyTheme();
    }

    private void applyTheme() {
        if (view == null) {
            return; // called from the JPanel constructor
        }
        HTMLEditorKit kit = new HTMLEditorKit();
        StyleSheet sheet = new StyleSheet();
        sheet.addRule(DiscoveryRenderer.css());
        kit.setStyleSheet(sheet);
        view.setEditorKit(kit);
        java.awt.Color bg = UIManager.getColor("List.background");
        view.setBackground(bg != null ? bg : KbTheme.background());
        view.setText("<html><body>" + (message ? "<div class='muted'>" + bodyHtml + "</div>" : bodyHtml)
                + "</body></html>");
        view.setCaretPosition(0);
    }

    /** Shows Knowledge Discovery HTML (from DiscoveryRenderer). */
    public void showInsight(String context, String html) {
        header.setNote(context);
        if (!message && html.equals(bodyHtml)) {
            return; // keep the scroll position
        }
        bodyHtml = html;
        message = false;
        applyTheme();
    }

    /** Shows a short explanation instead (no function at the cursor...). */
    public void showMessage(String context, String text) {
        header.setNote(context);
        bodyHtml = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        message = true;
        applyTheme();
    }
}
