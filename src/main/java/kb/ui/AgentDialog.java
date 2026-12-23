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

import docking.DialogComponentProvider;
import ghidra.util.HelpLocation;
import ghidra.util.Msg;
import kb.mcp.AgentAccess;
import kb.mcp.ClientSetup;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

/** Where agents' access is turned on, how to connect one, and what they've
 *  asked. */
public final class AgentDialog extends DialogComponentProvider {

    public static final String TITLE = "AI Agent Access";

    private final AgentAccess access;
    private final Runnable listener = () -> SwingUtilities.invokeLater(this::update);

    private final JCheckBox enabled = new JCheckBox("Let AI agents on this computer read the Knowledge Base");
    private final JCheckBox propose = new JCheckBox("Let them propose changes");
    private final JTextField port = new JTextField(6);
    private final JButton apply = new JButton("Apply");
    private final JLabel state = new JLabel(" ");
    private final JComboBox<ClientSetup> client = new JComboBox<>(ClientSetup.values());
    private final JLabel how = new JLabel(" ");
    private final JTextArea setup = new JTextArea(9, 60);
    private final JButton copy = new JButton("Copy");
    private final JButton newToken = new JButton("New Token\u2026");
    private final Requests requests = new Requests();

    public AgentDialog(AgentAccess access) {
        super(TITLE, false, true, true, false);
        this.access = access;
        setHelpLocation(new HelpLocation("KnowledgeBasePlugin", "AI_Agents"));
        addWorkPanel(build());
        addDismissButton();
        dismissButton.setText("Close");
        port.setText(String.valueOf(access.port()));
        update();
        access.addListener(listener);
    }

    @Override
    protected void dialogClosed() {
        access.removeListener(listener);
    }

    private JComponent build() {
        JPanel all = new JPanel();
        all.setLayout(new BoxLayout(all, BoxLayout.Y_AXIS));
        all.setBorder(BorderFactory.createEmptyBorder(12, 14, 6, 14));

        enabled.setName("agents.enabled");
        enabled.addActionListener(e -> set(enabled.isSelected()));
        add(all, enabled);
        add(all, note("An agent, such as Claude Code, can then read the pages and subsystems of every program open in "
                + "Ghidra, and the names of the functions and types around them.<br><br>"
                + "<b>What it reads is sent to the AI service it uses.</b> Leave this off while a program is open whose "
                + "notes have to stay on this computer."));
        gap(all, 6);
        propose.setName("agents.propose");
        propose.addActionListener(e -> propose(propose.isSelected()));
        add(all, propose);
        add(all, note("Agents can then suggest new pages, edits and subsystems. Nothing they suggest changes anything "
                + "until you accept it, in the window <b>Agent Proposals</b>. An agent that's connected already may "
                + "have to connect again."));
        gap(all, 10);

        port.setName("agents.port");
        port.addActionListener(e -> set(access.isEnabled()));
        apply.setToolTipText("Use this port. Agents that are set up already need the new address.");
        apply.addActionListener(e -> set(access.isEnabled()));
        state.setName("agents.state");
        add(all, row(new JLabel("Port:"), port, apply, state));
        gap(all, 12);

        add(all, new SectionHeader("Connect an agent"));
        gap(all, 4);
        client.addActionListener(e -> update());
        copy.setToolTipText("Copy this, with the token in it");
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                new StringSelection(chosen().text(access.url(), access.token())), null));
        newToken.setToolTipText("Shut out everyone who has the token there is now");
        newToken.addActionListener(e -> replaceToken());
        add(all, row(client, copy, newToken));
        how.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
        add(all, how);
        gap(all, 4);
        setup.setName("agents.setup");
        setup.setEditable(false);
        setup.setLineWrap(true);
        setup.setFont(KbTheme.monoFont());
        setup.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        JScrollPane text = new JScrollPane(setup);
        text.setBorder(BorderFactory.createLineBorder(KbTheme.border()));
        add(all, text);
        gap(all, 12);

        add(all, new SectionHeader("Asked lately"));
        gap(all, 4);
        JTable table = new JTable(requests);
        table.setFillsViewportHeight(true);
        table.setShowGrid(false);
        table.getColumnModel().getColumn(0).setPreferredWidth(70);
        table.getColumnModel().getColumn(1).setPreferredWidth(110);
        table.getColumnModel().getColumn(2).setPreferredWidth(120);
        table.getColumnModel().getColumn(3).setPreferredWidth(320);
        JScrollPane list = new JScrollPane(table);
        list.setPreferredSize(new Dimension(620, 130));
        list.setBorder(BorderFactory.createLineBorder(KbTheme.border()));
        add(all, list);
        return all;
    }

    private static void add(JPanel all, JComponent c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        all.add(c);
    }

    private static void gap(JPanel all, int height) {
        all.add(Box.createVerticalStrut(height));
    }

    private static JPanel row(Component... parts) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2)) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        for (Component c : parts) {
            row.add(c);
        }
        return row;
    }

    private static JPanel note(String html) {
        JLabel label = new JLabel("<html><div width='560'>" + html + "</div></html>");
        label.setFont(label.getFont().deriveFont(Font.PLAIN));
        JPanel p = new JPanel(new BorderLayout());
        p.setBorder(BorderFactory.createEmptyBorder(4, 24, 0, 0));
        p.add(label, BorderLayout.WEST);
        return p;
    }

    private ClientSetup chosen() {
        return (ClientSetup) client.getSelectedItem();
    }

    private void set(boolean on) {
        int number;
        try {
            number = Integer.parseInt(port.getText().trim());
        } catch (NumberFormatException e) {
            number = 0;
        }
        if (!AgentAccess.isPort(number)) {
            setStatusText("The port has to be a number from 1024 to 65535.");
            enabled.setSelected(access.isEnabled());
            return;
        }
        clearStatusText();
        try {
            access.set(on, number);
        } catch (IOException e) {
            Msg.showError(this, getComponent(), TITLE, "That couldn't be saved, so nothing has changed.", e);
        }
        update();
    }

    private void propose(boolean may) {
        try {
            access.setProposing(may);
        } catch (IOException e) {
            Msg.showError(this, getComponent(), TITLE, "That couldn't be saved, so nothing has changed.", e);
        }
        update();
    }

    private void replaceToken() {
        int answer = JOptionPane.showConfirmDialog(getComponent(), "Agents that are set up now can't connect any more "
                + "until you give them the new token.\n\nMake a new one?", "New Token", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            access.newToken();
        } catch (IOException e) {
            Msg.showError(this, getComponent(), TITLE, "That couldn't be saved, so the token is still the same.", e);
        }
        update();
    }

    private void update() {
        boolean on = access.isEnabled();
        enabled.setSelected(on);
        propose.setEnabled(on);
        propose.setSelected(access.isProposing());
        state.setText(!on ? "Off" : access.isRunning() ? "On, at " + access.url() : "On, but not running");
        if (on && access.problem() != null) {
            setStatusText(access.problem());
        }
        client.setEnabled(on);
        copy.setEnabled(on);
        newToken.setEnabled(on);
        setup.setEnabled(on);
        how.setText(on ? chosen().how() : "Turn it on first.");
        // Without the token: someone may be looking on.
        setup.setText(on ? chosen().text(access.url(), "\u2022".repeat(12)) : "");
        setup.setCaretPosition(0);
        requests.show(access.requests());
    }

    private static final class Requests extends AbstractTableModel {
        private static final String[] COLUMNS = { "Time", "Agent", "Tool", "For" };
        private final SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss");
        private List<AgentAccess.Request> rows = List.of();

        void show(List<AgentAccess.Request> now) {
            if (!now.equals(rows)) {
                rows = now;
                fireTableDataChanged();
            }
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            AgentAccess.Request r = rows.get(row);
            return switch (column) {
                case 0 -> time.format(new Date(r.at()));
                case 1 -> r.client();
                case 2 -> r.tool();
                default -> r.worked() ? r.arguments() : r.arguments() + " (didn't work)";
            };
        }
    }
}
