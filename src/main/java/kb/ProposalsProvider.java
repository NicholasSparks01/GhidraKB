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

import docking.ComponentProvider;
import docking.WindowPosition;
import ghidra.framework.plugintool.PluginTool;
import ghidra.program.model.listing.Program;
import ghidra.util.HelpLocation;
import kb.proposals.Proposals;
import kb.ui.KbIcons;
import kb.ui.ProposalPanel;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.util.function.IntConsumer;

/** The window where a person decides on what AI agents proposed. Closed until
 *  it's asked for: a proposal only shows as a number in the status bar. */
class ProposalsProvider extends ComponentProvider {

    private final ProposalPanel.Host host;
    private final IntConsumer count;
    private final ProposalPanel panel;
    private final Runnable listener = () -> SwingUtilities.invokeLater(this::programChanged);

    /** @param count told how many are waiting */
    ProposalsProvider(PluginTool tool, ProposalPanel.Host host, IntConsumer count) {
        super(tool, "Agent Proposals", "KB");
        this.host = host;
        this.count = count;
        panel = new ProposalPanel(host);
        setIcon(KbIcons.DONE);
        setHelpLocation(new HelpLocation("KnowledgeBasePlugin", "Agent_Proposals"));
        setDefaultWindowPosition(WindowPosition.WINDOW);
        Proposals.addListener(listener);
        addToTool();
    }

    @Override
    public JComponent getComponent() {
        return panel;
    }

    void open() {
        panel.update();
        setVisible(true);
        toFront();
    }

    @Override
    public void componentShown() {
        panel.update();
    }

    /** Another program, or other proposals. */
    void programChanged() {
        Program program = host.program();
        count.accept(program == null || program.isClosed() ? 0 : new Proposals(program).waiting().size());
        pagesChanged();
    }

    /** What they would change may be different now. */
    void pagesChanged() {
        if (isVisible()) {
            panel.update();
        }
    }

    void dispose() {
        Proposals.removeListener(listener);
        removeFromTool();
    }
}
