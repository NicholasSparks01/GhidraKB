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

import docking.options.OptionsService;
import ghidra.framework.options.OptionsChangeListener;
import ghidra.framework.options.ToolOptions;
import ghidra.framework.plugintool.PluginTool;
import ghidra.util.HelpLocation;
import kb.model.PageStatus;

/**
 * The Knowledge Base's settings, under Edit -> Tool Options -> Knowledge
 * Base. They're per user (tool), not per program.
 */
public final class KbOptions implements OptionsChangeListener {

    public static final String CATEGORY = "Knowledge Base";
    public static final String STATUSES = "Page Statuses";
    public static final String DISCOVERY = "Knowledge Discovery";
    public static final String MERMAID = "Render Mermaid Diagrams";
    public static final String EMBEDS = "Live Embeds";
    public static final String MARGIN_ICONS = "Margin Icons";

    private final PluginTool tool;
    private final ToolOptions options;
    private final Runnable onChange;

    private PageStatus.Workflow workflow;
    private boolean discovery;
    private boolean mermaid;
    private boolean embeds;
    private boolean marginIcons;

    public KbOptions(PluginTool tool, Runnable onChange) {
        this.tool = tool;
        this.onChange = onChange;
        options = tool.getOptions(CATEGORY);
        HelpLocation help = new HelpLocation("KnowledgeBasePlugin", "Options");
        options.registerOption(STATUSES, PageStatus.Workflow.DEFAULT, help,
                "The statuses a page can have, in order, comma-separated. End a name with * to count it as "
                        + "finished (otherwise the last one is). Stored on pages as status/<name> tags.");
        options.registerOption(DISCOVERY, true, help,
                "Suggest related pages and undocumented functions as you move around the program: what the "
                        + "current function calls, what calls it, the documented types it uses, and on the "
                        + "dashboard, the functions most worth documenting next.");
        options.registerOption(MERMAID, true, help,
                "Draw ```mermaid code blocks (flowcharts and sequence diagrams) as diagrams.");
        options.registerOption(EMBEDS, true, help,
                "Show what ![[decompile:...]], ![[disasm:...]] and ![[struct:...]] name in the page, read from "
                        + "the program and kept up to date. Off, they're shown as links.");
        options.registerOption(MARGIN_ICONS, true, help,
                "Mark the addresses and functions that pages link to with a small page icon in the margins of the "
                        + "Listing and the Decompiler.");
        read();
        options.addOptionsChangeListener(this);
    }

    private void read() {
        workflow = PageStatus.Workflow.parse(options.getString(STATUSES, PageStatus.Workflow.DEFAULT));
        discovery = options.getBoolean(DISCOVERY, true);
        mermaid = options.getBoolean(MERMAID, true);
        embeds = options.getBoolean(EMBEDS, true);
        marginIcons = options.getBoolean(MARGIN_ICONS, true);
    }

    @Override
    public void optionsChanged(ToolOptions changed, String name, Object oldValue, Object newValue) {
        read();
        onChange.run();
    }

    public PageStatus.Workflow workflow() {
        return workflow;
    }

    public boolean discoveryEnabled() {
        return discovery;
    }

    public boolean embedsEnabled() {
        return embeds;
    }

    public boolean marginIconsEnabled() {
        return marginIcons;
    }

    public boolean mermaidEnabled() {
        return mermaid;
    }

    /** Opens Tool Options at this category, filtered to {@code option}. */
    public void show(String option) {
        OptionsService service = tool.getService(OptionsService.class);
        if (service != null) {
            service.showOptionsDialog(CATEGORY, option == null ? "" : option);
        }
    }

    public void dispose() {
        options.removeOptionsChangeListener(this);
    }
}
