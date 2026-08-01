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
package kb.storage;

import ghidra.app.services.DataTypeManagerService;
import ghidra.app.services.GoToService;
import ghidra.framework.plugintool.PluginTool;
import ghidra.program.model.address.Address;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.DataTypeManager;
import ghidra.program.model.listing.Bookmark;
import ghidra.program.model.listing.BookmarkManager;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.FunctionManager;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolTable;
import ghidra.util.Msg;
import kb.model.KbReference;

import javax.swing.JOptionPane;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Resolves a {@link KbReference} clicked in the page viewer into the
 * matching Ghidra navigation action -- jumping the Listing to an address,
 * jumping to (or choosing among) the bookmarks in a category, or selecting
 * a data type in the Data Type Manager.
 *
 * This is intentionally the single integration point with Ghidra's
 * navigation services so each reference type's quirks are handled in one
 * place.
 */
public class KbLinkResolver {

    private final PluginTool tool;
    private final Program program;

    public KbLinkResolver(PluginTool tool, Program program) {
        this.tool = tool;
        this.program = program;
    }

    /** Attempts to navigate to the target of the given reference. Returns
     *  true if navigation succeeded, false if the target could no longer
     *  be resolved (e.g. address renamed/removed since the link was made). */
    public boolean resolve(KbReference ref) {
        if (program == null || ref == null) {
            return false;
        }
        switch (ref.getType()) {
            case ADDRESS:
                return goToAddress(ref.getTarget());
            case BOOKMARK:
                return goToBookmark(ref.getTarget());
            case DATATYPE:
                return showDataType(ref.getTarget());
            case FUNCTION:
                return goToFunction(ref.getTarget());
            case SYMBOL:
                return goToSymbol(ref.getTarget());
            default:
                return false;
        }
    }

    private GoToService getGoToService() {
        GoToService svc = tool.getService(GoToService.class);
        if (svc == null) {
            Msg.showWarn(this, null, "Knowledge Base",
                    "GoToService is unavailable -- cannot navigate.");
        }
        return svc;
    }

    private boolean goToAddress(String addrString) {
        Address addr = program.getAddressFactory().getAddress(addrString);
        if (addr == null) {
            Msg.showWarn(this, null, "Knowledge Base",
                    "Could not parse address: " + addrString);
            return false;
        }
        GoToService svc = getGoToService();
        if (svc == null) {
            return false;
        }
        return svc.goTo(svc.getDefaultNavigatable(), program, addr, null);
    }

    private boolean goToFunction(String nameOrAddress) {
        FunctionManager fm = program.getFunctionManager();
        // Try as an address first (e.g. FUN_00401000 style targets store the addr)
        Address addr = program.getAddressFactory().getAddress(nameOrAddress);
        Function fn = null;
        if (addr != null) {
            fn = fm.getFunctionAt(addr);
        }
        if (fn == null) {
            // fall back to name match
            for (Function candidate : fm.getFunctions(true)) {
                if (candidate.getName().equals(nameOrAddress)) {
                    fn = candidate;
                    break;
                }
            }
        }
        if (fn == null) {
            Msg.showWarn(this, null, "Knowledge Base",
                    "Function not found: " + nameOrAddress);
            return false;
        }
        GoToService svc = getGoToService();
        if (svc == null) {
            return false;
        }
        return svc.goTo(svc.getDefaultNavigatable(), program, fn.getEntryPoint(), null);
    }

    private boolean goToSymbol(String name) {
        SymbolTable table = program.getSymbolTable();
        List<Symbol> matches = table.getGlobalSymbols(name);
        if (matches.isEmpty()) {
            Msg.showWarn(this, null, "Knowledge Base", "Symbol not found: " + name);
            return false;
        }
        GoToService svc = getGoToService();
        if (svc == null) {
            return false;
        }
        return svc.goTo(svc.getDefaultNavigatable(), program, matches.get(0).getAddress(), null);
    }

    /**
     * Resolves to every bookmark (of any bookmark type) whose category
     * matches the target string -- not a single bookmark at one address.
     * An address-anchored single bookmark is already exactly what an
     * ADDRESS reference does, so a bookmark reference earns its keep by
     * surfacing a whole category (e.g. all "Networking" bookmarks) instead
     * of duplicating that. A single match jumps straight there; multiple
     * matches prompt the user to pick which one to go to.
     */
    private boolean goToBookmark(String category) {
        BookmarkManager bm = program.getBookmarkManager();
        List<Bookmark> matches = new ArrayList<>();
        Iterator<Bookmark> it = bm.getBookmarksIterator();
        while (it.hasNext()) {
            Bookmark mark = it.next();
            if (category.equals(mark.getCategory())) {
                matches.add(mark);
            }
        }
        if (matches.isEmpty()) {
            Msg.showWarn(this, null, "Knowledge Base",
                    "No bookmarks found in category: " + category);
            return false;
        }
        Collections.sort(matches);

        Bookmark target = matches.get(0);
        if (matches.size() > 1) {
            BookmarkChoice[] choices =
                    matches.stream().map(BookmarkChoice::new).toArray(BookmarkChoice[]::new);
            BookmarkChoice picked = (BookmarkChoice) JOptionPane.showInputDialog(null,
                    matches.size() + " bookmarks in category \"" + category + "\" -- go to:",
                    "Knowledge Base", JOptionPane.QUESTION_MESSAGE, null, choices, choices[0]);
            if (picked == null) {
                return false;
            }
            target = picked.bookmark;
        }

        GoToService svc = getGoToService();
        if (svc == null) {
            return false;
        }
        return svc.goTo(svc.getDefaultNavigatable(), program, target.getAddress(), null);
    }

    /** Wraps a Bookmark with a readable label for the category disambiguation
     *  picker, so the picker can hand back the chosen Bookmark directly
     *  instead of re-matching against a display string. */
    private static class BookmarkChoice {
        final Bookmark bookmark;

        BookmarkChoice(Bookmark bookmark) {
            this.bookmark = bookmark;
        }

        @Override
        public String toString() {
            String comment = bookmark.getComment();
            String suffix = comment == null || comment.isEmpty() ? "" : " - " + comment;
            return bookmark.getAddress() + " [" + bookmark.getTypeString() + "]" + suffix;
        }
    }

    private boolean showDataType(String path) {
        DataTypeManager dtm = program.getDataTypeManager();
        DataType dt = dtm.getDataType(path);
        if (dt == null) {
            Msg.showWarn(this, null, "Knowledge Base", "Data type not found: " + path);
            return false;
        }
        DataTypeManagerService svc = tool.getService(DataTypeManagerService.class);
        if (svc == null) {
            Msg.showWarn(this, null, "Knowledge Base",
                    "Data Type Manager service is unavailable -- cannot navigate.");
            return false;
        }
        svc.setDataTypeSelected(dt);
        if (svc.isEditable(dt)) {
            svc.edit(dt);
        }
        return true;
    }
}
