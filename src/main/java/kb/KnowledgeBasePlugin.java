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
import docking.action.DockingAction;
import docking.action.MenuData;
import ghidra.MiscellaneousPluginPackage;
import ghidra.app.context.ListingActionContext;
import ghidra.app.plugin.PluginCategoryNames;
import ghidra.app.plugin.ProgramPlugin;
import ghidra.app.plugin.core.decompile.DecompilerActionContext;
import ghidra.framework.plugintool.PluginInfo;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.plugintool.util.PluginStatus;
import ghidra.framework.model.DomainObject;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import resources.Icons;

/**
 * Top-level Ghidra plugin entry point for the Knowledge Base extension.
 *
 * Responsibilities are deliberately thin -- this class only:
 *   1. Owns the single {@link KnowledgeBaseProvider} docking panel.
 *   2. Forwards Program lifecycle events to it (open/activate/close), since
 *      the panel's data (pages) is read from whichever Program is currently
 *      active.
 *   3. Registers a tool-wide context action ("Add Knowledge Base Reference
 *      Here") that lets a user right-click in the Listing/Decompiler and
 *      drop a kb-link to that address straight into whatever page they're
 *      editing, without leaving their current view.
 */

// @PluginInfo.packageName must resolve to a real registered PluginPackage
@PluginInfo(
        status = PluginStatus.RELEASED,
        packageName = MiscellaneousPluginPackage.NAME,
        category = PluginCategoryNames.COMMON,
        shortDescription = "Collaborative Knowledge Base",
        description = "A shared, version-controlled wiki panel for documenting reverse "
                + "engineering findings directly inside the Program, with clickable links "
                + "to addresses, bookmarks, functions, symbols, and data types.",
        servicesRequired = {}
)

// ProgramPlugin base class handles common program events like Program Open/Close, Program Highlight, etc.
public class KnowledgeBasePlugin extends ProgramPlugin {

    private KnowledgeBaseProvider provider;

    public KnowledgeBasePlugin(PluginTool tool) {
        super(tool);
    }

    @Override
    protected void init() {
        provider = new KnowledgeBaseProvider(tool, currentProgram);
        createContextAction();
    }

    @Override
    protected void programOpened(Program program) {
        // A program can be "opened" (loaded into the tool) without yet being
        // the *active* one if multiple programs are open; we only swap the
        // panel's contents on activation, not on open, to avoid showing data
        // for a program the user hasn't actually switched to.
    }

    @Override
    protected void programActivated(Program program) {
        provider.programOpened(program);
    }

    @Override
    protected void programDeactivated(Program program) {
        provider.programClosed();
    }

    @Override
    protected void locationChanged(ProgramLocation loc) {
        provider.locationChanged(loc);
    }

    @Override
    protected void programClosed(Program program) {
        if (program == currentProgram || currentProgram == null) {
            provider.programClosed();
        }
    }

    /** Ghidra calls this on every plugin before closing a program (also when
     *  the whole tool closes), and before it asks whether to save the
     *  program -- so the page being edited is flushed here and included in
     *  that save. */
    @Override
    protected boolean canCloseDomainObject(DomainObject dObj) {
        if (dObj instanceof Program program) {
            return provider.canCloseProgram(program);
        }
        return true;
    }

    // ----------------------------------------------------------------
    // "Add reference here" action -- available from right-click context
    // menus in the Listing, Decompiler, and similar location-aware views.
    // ----------------------------------------------------------------

    private void createContextAction() {
        DockingAction addRefAction = new DockingAction("Add Knowledge Base Reference Here", getName()) {
            @Override
            public void actionPerformed(ActionContext context) {
                provider.insertAddressReferenceAtCursor(currentLocation);
                tool.showComponentProvider(provider, true);
            }

            // Only show "Add reference here" option to Listing and Decompiler Views
            @Override
            public boolean isAddToPopup(ActionContext context) {
                return context instanceof ListingActionContext
                        || context instanceof DecompilerActionContext;
            }

            @Override
            public boolean isEnabledForContext(ActionContext context) {
                return currentProgram != null && currentLocation != null;
            }
        };
        
        addRefAction.setPopupMenuData(new MenuData(
                new String[] { "Knowledge Base", "Add Reference Here" }, Icons.ADD_ICON));
        addRefAction.setDescription(
                "Insert a Knowledge Base link to this address into the page you're editing");
        addRefAction.setEnabled(true);
        tool.addAction(addRefAction);
    }
}
