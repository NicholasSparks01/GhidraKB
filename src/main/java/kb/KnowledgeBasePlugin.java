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
import ghidra.app.context.ProgramLocationActionContext;
import ghidra.app.decompiler.ClangToken;
import ghidra.app.plugin.PluginCategoryNames;
import ghidra.app.plugin.ProgramPlugin;
import ghidra.app.plugin.core.decompile.DecompilerActionContext;
import ghidra.framework.plugintool.PluginInfo;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.plugintool.util.PluginStatus;
import ghidra.framework.model.DomainObject;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import ghidra.util.Msg;
import kb.links.ReferenceCandidates;
import kb.model.KbReference;
import resources.Icons;

import java.util.List;

/**
 * Top-level Ghidra plugin entry point for the Knowledge Base extension.
 *
 * Responsibilities are deliberately thin -- this class only:
 *   1. Owns the single {@link KnowledgeBaseProvider} docking panel.
 *   2. Forwards Program lifecycle events to it (open/activate/close), since
 *      the panel's data (pages) is read from whichever Program is currently
 *      active.
 *   3. Registers the right-click "Knowledge Base > Link to ..." actions
 *      in the Listing/Decompiler, which drop a kb-link to the function,
 *      symbol, data type or address under the cursor straight into the
 *      page being edited, without leaving the current view.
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
    protected void dispose() {
        provider.dispose();
        super.dispose();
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
    // "Knowledge Base > Link to ..." actions -- in the right-click menu of
    // the Listing and Decompiler. One action per kind of link; each shows
    // only when the spot under the cursor offers that kind, named after
    // what it would link to (e.g. "Link to Function parse_header").
    // ----------------------------------------------------------------

    // Candidates for the last context asked about: Ghidra asks every action
    // about the same context in turn while building one popup menu.
    private ActionContext candidatesContext;
    private List<KbReference> candidates = List.of();

    private List<KbReference> candidatesFor(ActionContext context) {
        if (context != candidatesContext) {
            candidatesContext = context;
            candidates = List.of();
            if (context instanceof ProgramLocationActionContext plc
                    && (context instanceof ListingActionContext || context instanceof DecompilerActionContext)) {
                ClangToken token = context instanceof DecompilerActionContext dac ? dac.getTokenAtCursor() : null;
                try {
                    candidates = ReferenceCandidates.forLocation(plc.getProgram(), plc.getLocation(), token);
                } catch (RuntimeException e) {
                    Msg.debug(this, "Could not work out Knowledge Base link candidates", e);
                }
            }
        }
        return candidates;
    }

    private KbReference candidateOfType(ActionContext context, KbReference.Type type) {
        for (KbReference ref : candidatesFor(context)) {
            if (ref.getType() == type) {
                return ref;
            }
        }
        return null;
    }

    private void createContextAction() {
        // The address action keeps the original action's name, so a key
        // binding a user gave "Add Reference Here" carries over.
        createLinkAction("Add Knowledge Base Reference Here", KbReference.Type.ADDRESS, "4");
        createLinkAction("Add Knowledge Base Function Reference", KbReference.Type.FUNCTION, "1");
        createLinkAction("Add Knowledge Base Symbol Reference", KbReference.Type.SYMBOL, "2");
        createLinkAction("Add Knowledge Base Data Type Reference", KbReference.Type.DATATYPE, "3");
    }

    private void createLinkAction(String actionName, KbReference.Type type, String menuOrder) {
        DockingAction action = new DockingAction(actionName, getName()) {
            @Override
            public void actionPerformed(ActionContext context) {
                KbReference ref = candidateOfType(context, type);
                if (ref != null) {
                    provider.insertReference(ref);
                    tool.showComponentProvider(provider, true);
                }
            }

            @Override
            public boolean isAddToPopup(ActionContext context) {
                KbReference ref = candidateOfType(context, type);
                if (ref == null) {
                    return false;
                }
                getPopupMenuData().setMenuItemNamePlain(ReferenceCandidates.menuLabel(ref));
                return true;
            }

            @Override
            public boolean isEnabledForContext(ActionContext context) {
                return currentProgram != null && candidateOfType(context, type) != null;
            }
        };
        MenuData menu = new MenuData(new String[] { "Knowledge Base", "Link to " + type.name().toLowerCase() },
                type == KbReference.Type.ADDRESS ? Icons.ADD_ICON : null, "KnowledgeBase");
        menu.setMenuSubGroup(menuOrder);
        action.setPopupMenuData(menu);
        action.setDescription("Insert a Knowledge Base link to the " + type.name().toLowerCase()
                + " under the cursor into the page you're editing");
        tool.addAction(action);
    }
}
