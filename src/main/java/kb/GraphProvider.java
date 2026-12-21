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

import docking.ActionContext;
import docking.ComponentProvider;
import docking.WindowPosition;
import docking.action.DockingAction;
import docking.action.ToolBarData;
import ghidra.framework.plugintool.PluginTool;
import ghidra.util.HelpLocation;
import kb.subsystem.Subsystem.Member;
import kb.ui.KbIcons;
import resources.Icons;

import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JTabbedPane;
import javax.swing.Timer;
import java.awt.event.HierarchyEvent;
import java.util.List;

/**
 * The window with the Knowledge Graph and the Subsystem Map, a tab each.
 * Separate from the main panel because both want room; closed until asked
 * for. Nothing is worked out while it isn't on screen.
 */
class GraphProvider extends ComponentProvider {

    /** Program changes come in floods (auto-analysis): at most one update
     *  in this long. */
    private static final int PROGRAM_CHANGE_DELAY_MS = 800;

    private final KnowledgeGraphController graph;
    private final SubsystemMapController map;
    private final JTabbedPane tabs = new JTabbedPane();
    private final Timer changeTimer;

    GraphProvider(PluginTool tool, GraphHost host) {
        super(tool, "Knowledge Base Graphs", "KB");
        setTitle("Knowledge Base Graphs");
        setIcon(KbIcons.GRAPH);
        setHelpLocation(new HelpLocation("KnowledgeBasePlugin", "Knowledge_Graph"));
        setDefaultWindowPosition(WindowPosition.WINDOW);
        map = new SubsystemMapController(host);
        graph = new KnowledgeGraphController(host, this::showSubsystem, map::addToSubsystem);
        tabs.addTab("Knowledge Graph", KbIcons.GRAPH, graph.component());
        tabs.addTab("Subsystem Map", KbIcons.SUBSYSTEMS, map.component());
        tabs.addChangeListener(e -> {
            shown();
            contextChanged();
        });
        tabs.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && tabs.isShowing()) {
                shown();
            }
        });
        changeTimer = new Timer(PROGRAM_CHANGE_DELAY_MS, e -> pagesChanged());
        changeTimer.setRepeats(false);

        action("Fit to Window", KbIcons.FIT, "1", "Bring everything into view", "Knowledge_Graph", false, () -> {
            if (onMap()) {
                map.view().fit();
            } else {
                graph.view().fit();
            }
        });
        action("Zoom In", Icons.ADD_ICON, "1", "Zoom in (or use the mouse wheel)", "Knowledge_Graph", false, () -> {
            if (onMap()) {
                map.view().zoomIn();
            } else {
                graph.view().zoomIn();
            }
        });
        action("New Subsystem", KbIcons.NEW_SUBSYSTEM, "2", "Make a new subsystem", "Subsystem_Map", true,
                map::createSubsystem);
        action("Arrange Automatically", KbIcons.ARRANGE, "2",
                "Forget where boxes were dragged to and arrange them automatically", "Subsystem_Map", true,
                map::arrangeAutomatically);
        addToTool();
    }

    private boolean onMap() {
        return tabs.getSelectedIndex() == 1;
    }

    private void action(String name, Icon icon, String group, String description, String help, boolean mapOnly,
            Runnable run) {
        DockingAction a = new DockingAction(name, getOwner()) {
            @Override
            public void actionPerformed(ActionContext context) {
                run.run();
            }

            @Override
            public boolean isEnabledForContext(ActionContext context) {
                return !mapOnly || onMap();
            }
        };
        a.setToolBarData(new ToolBarData(icon, group));
        a.setDescription(description);
        a.setHelpLocation(new HelpLocation("KnowledgeBasePlugin", help));
        addLocalAction(a);
    }

    @Override
    public JComponent getComponent() {
        return tabs;
    }

    private void shown() {
        if (onMap()) {
            map.shown();
        } else {
            graph.shown();
        }
    }

    // ---- told by the rest of the Knowledge Base ----

    /** Opens on the Knowledge Graph, at this page if there is one. */
    void showGraph(String pageId) {
        tabs.setSelectedIndex(0);
        open();
        if (pageId != null) {
            graph.revealPage(pageId);
        }
    }

    /** Opens on the Subsystem Map, at this subsystem if there is one. */
    void showSubsystem(String id) {
        tabs.setSelectedIndex(1);
        open();
        if (id != null) {
            map.reveal(id);
        }
    }

    private void open() {
        setVisible(true);
        toFront();
    }

    /** Asks which subsystem to add these to, then shows it if the map is
     *  open. */
    void addToSubsystem(List<Member> members) {
        String id = map.addToSubsystem(members);
        if (id != null && isVisible()) {
            showSubsystem(id);
        }
    }

    void programChanged() {
        changeTimer.stop();
        graph.programChanged();
        map.programChanged();
    }

    /** The list of pages was reloaded. */
    void pagesChanged() {
        graph.invalidate();
        map.invalidate();
    }

    /** Something in the program changed. */
    void programContentChanged() {
        if (!changeTimer.isRunning()) {
            changeTimer.start();
        }
    }

    void dispose() {
        changeTimer.stop();
        removeFromTool();
    }
}
