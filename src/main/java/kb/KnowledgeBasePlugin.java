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
import docking.widgets.tree.GTreeNode;
import ghidra.app.context.FunctionSupplierContext;
import ghidra.app.context.ListingActionContext;
import ghidra.app.context.ProgramLocationActionContext;
import ghidra.app.decompiler.ClangToken;
import ghidra.app.plugin.PluginCategoryNames;
import ghidra.app.plugin.ProgramPlugin;
import ghidra.app.plugin.core.datamgr.DataTypesActionContext;
import ghidra.app.plugin.core.datamgr.tree.DataTypeNode;
import ghidra.app.plugin.core.decompile.DecompilerActionContext;
import ghidra.framework.plugintool.PluginInfo;
import ghidra.framework.plugintool.PluginTool;
import ghidra.framework.plugintool.util.PluginStatus;
import ghidra.framework.model.DomainObject;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.program.util.ProgramLocation;
import ghidra.util.HelpLocation;
import ghidra.util.Msg;
import ghidra.app.services.ProgramManager;
import kb.mcp.AgentAccess;
import kb.mcp.OpenPrograms;
import kb.discovery.DiscoveryService;
import kb.links.ReferenceCandidates;
import kb.model.KbReference;
import kb.storage.KbTargets;
import kb.subsystem.MemberTargets;
import kb.subsystem.Subsystem.Member;
import resources.Icons;

import java.util.ArrayList;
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
    private AgentAccess.Browser browser; // what agents can read here

    public KnowledgeBasePlugin(PluginTool tool) {
        super(tool);
    }

    @Override
    protected void init() {
        provider = new KnowledgeBaseProvider(tool, currentProgram);
        createContextAction();
        browser = AgentAccess.get().open();
        showPrograms(null);
    }

    @Override
    protected void dispose() {
        AgentAccess.get().close(browser);
        functionsContext = null;
        candidatesContext = null;
        provider.dispose();
        super.dispose();
    }

    @Override
    protected void programOpened(Program program) {
        // A program can be "opened" (loaded into the tool) without yet being
        // the *active* one if multiple programs are open; we only swap the
        // panel's contents on activation, not on open, to avoid showing data
        // for a program the user hasn't actually switched to.
        showPrograms(null);
    }

    @Override
    protected void programActivated(Program program) {
        provider.programOpened(program);
        showPrograms(null);
    }

    @Override
    protected void programDeactivated(Program program) {
        provider.programClosed();
    }

    @Override
    protected void locationChanged(ProgramLocation loc) {
        provider.locationChanged(loc);
        AgentAccess.get().use(browser);
    }

    @Override
    protected void programClosed(Program program) {
        if (program == currentProgram || currentProgram == null) {
            provider.programClosed();
        }
        showPrograms(program);
    }

    /** Tells agents' access which programs are open.
     *
     * @param closing one that's on its way out; or null */
    private void showPrograms(Program closing) {
        if (browser == null) {
            return; // still starting
        }
        ProgramManager manager = tool.getService(ProgramManager.class);
        List<Program> open = new ArrayList<>(manager == null
                ? currentProgram == null ? List.of() : List.of(currentProgram)
                : List.of(manager.getAllOpenPrograms()));
        open.remove(closing);
        Program current = currentProgram == closing || !open.contains(currentProgram) ? null : currentProgram;
        AgentAccess.get().show(browser, new OpenPrograms(List.copyOf(open), current));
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
        createSubsystemAction("Add Functions to Subsystem", "functions", this::functionsOf, "5");
        createSubsystemAction("Add Data Types to Subsystem", "data types", this::typesOf, "6");
    }

    // ----------------------------------------------------------------
    // "Knowledge Base > Add ... to Subsystem" -- anywhere Ghidra offers
    // functions (Listing, Decompiler, Functions window; a selection adds
    // every function in it) or data types (Listing, Data Type Manager).
    // ----------------------------------------------------------------

    // Asked several times while one menu opens, and a selection can hold
    // thousands of functions.
    private ActionContext functionsContext;
    private List<Member> functions = List.of();

    private List<Member> functionsOf(ActionContext context) {
        if (context == functionsContext) {
            return functions;
        }
        List<Member> members = new ArrayList<>();
        if (context instanceof FunctionSupplierContext fc && fc.hasFunctions()) {
            for (Function f : fc.getFunctions()) {
                Function real = DiscoveryService.resolve(f);
                if (real != null) {
                    members.add(MemberTargets.of(real));
                }
            }
        }
        functionsContext = context;
        functions = members;
        return members;
    }

    private List<Member> typesOf(ActionContext context) {
        List<Member> members = new ArrayList<>();
        if (context instanceof DataTypesActionContext types) {
            for (GTreeNode node : types.getSelectedNodes()) {
                // Only the program's own types: another archive's aren't in it.
                if (node instanceof DataTypeNode dt && currentProgram != null
                        && dt.getDataType().getDataTypeManager() == currentProgram.getDataTypeManager()) {
                    members.add(MemberTargets.of(dt.getDataType()));
                }
            }
            return members;
        }
        KbReference ref = candidateOfType(context, KbReference.Type.DATATYPE);
        DataType dt = ref == null || currentProgram == null ? null
                : KbTargets.findDataType(currentProgram, ref.getTarget());
        if (dt != null) {
            members.add(MemberTargets.of(dt));
        }
        return members;
    }

    private void createSubsystemAction(String actionName, String plural,
            java.util.function.Function<ActionContext, List<Member>> members, String menuOrder) {
        DockingAction action = new DockingAction(actionName, getName()) {
            @Override
            public void actionPerformed(ActionContext context) {
                provider.addToSubsystem(members.apply(context));
            }

            @Override
            public boolean isAddToPopup(ActionContext context) {
                List<Member> found = members.apply(context);
                if (found.isEmpty()) {
                    return false;
                }
                getPopupMenuData().setMenuItemNamePlain("Add "
                        + (found.size() == 1 ? found.get(0).name() : found.size() + " " + plural)
                        + " to Subsystem\u2026");
                return true;
            }

            @Override
            public boolean isEnabledForContext(ActionContext context) {
                return currentProgram != null && !members.apply(context).isEmpty();
            }
        };
        MenuData menu = new MenuData(new String[] { "Knowledge Base", "Add to Subsystem\u2026" }, null, "KnowledgeBase");
        menu.setMenuSubGroup(menuOrder);
        action.setPopupMenuData(menu);
        action.setDescription("Add the " + plural + " here to a subsystem on the Subsystem Map");
        action.setHelpLocation(new HelpLocation("KnowledgeBasePlugin", "Subsystem_Map"));
        tool.addAction(action);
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
