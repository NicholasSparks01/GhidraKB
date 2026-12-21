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
package kb.links;

import ghidra.framework.model.DomainObjectChangeRecord;
import ghidra.framework.model.DomainObjectChangedEvent;
import ghidra.program.model.data.Category;
import ghidra.program.model.data.CategoryPath;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.DataTypePath;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolType;
import ghidra.program.util.ProgramChangeRecord;
import ghidra.program.util.ProgramEvent;
import ghidra.util.Msg;
import kb.links.LinkRewriter.Retarget;
import kb.model.KbReference;
import kb.storage.KbTargets;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns Program change events into link retargets: a renamed function or
 * label, a renamed or moved data type, a renamed or moved data type
 * category. Applied with {@link LinkRewriter}, these keep kb-links pointing
 * at the same thing after it's renamed.
 *
 * A rename is only followed when the old name no longer resolves -- if
 * another function still has it, links by that name still work (and
 * may well mean the other one), so they're left alone.
 */
public final class RenameEvents {

    private RenameEvents() {
    }

    /** Retargets for the renames in this event, in event order; empty if
     *  there are none. */
    public static List<Retarget> retargets(Program program, DomainObjectChangedEvent ev) {
        List<Retarget> result = new ArrayList<>();
        for (DomainObjectChangeRecord rec : ev) {
            if (!(rec instanceof ProgramChangeRecord pcr)) {
                continue;
            }
            try {
                if (rec.getEventType() == ProgramEvent.SYMBOL_RENAMED) {
                    symbolRenamed(program, pcr, result);
                } else if (rec.getEventType() == ProgramEvent.DATA_TYPE_RENAMED) {
                    DataType dt = (DataType) pcr.getNewValue();
                    String oldPath = new DataTypePath(dt.getCategoryPath(), (String) pcr.getOldValue()).getPath();
                    typeMoved(program, oldPath, dt.getPathName(), result);
                } else if (rec.getEventType() == ProgramEvent.DATA_TYPE_MOVED) {
                    DataType dt = (DataType) pcr.getNewValue();
                    Category oldCategory = (Category) pcr.getOldValue();
                    String oldPath = new DataTypePath(oldCategory.getCategoryPath(), dt.getName()).getPath();
                    typeMoved(program, oldPath, dt.getPathName(), result);
                } else if (rec.getEventType() == ProgramEvent.DATA_TYPE_CATEGORY_RENAMED) {
                    Category category = (Category) pcr.getNewValue();
                    CategoryPath parent = category.getCategoryPath().getParent();
                    if (parent != null) {
                        CategoryPath old = new CategoryPath(parent, (String) pcr.getOldValue());
                        result.add(Retarget.movePathPrefix(old.getPath(), category.getCategoryPath().getPath()));
                    }
                } else if (rec.getEventType() == ProgramEvent.DATA_TYPE_CATEGORY_MOVED) {
                    Category category = (Category) pcr.getNewValue();
                    CategoryPath old = new CategoryPath((CategoryPath) pcr.getOldValue(), category.getName());
                    result.add(Retarget.movePathPrefix(old.getPath(), category.getCategoryPath().getPath()));
                }
            } catch (RuntimeException e) {
                // An event shaped differently than expected (another Ghidra
                // version): skip it rather than break the listener.
                Msg.debug(RenameEvents.class, "Skipping unexpected rename event " + rec, e);
            }
        }
        return result;
    }

    private static void symbolRenamed(Program program, ProgramChangeRecord pcr, List<Retarget> result) {
        Symbol sym = (Symbol) pcr.getObject();
        String oldName = (String) pcr.getOldValue();
        String newName = sym.getName();
        if (oldName == null || oldName.equals(newName)) {
            return;
        }
        if (sym.getSymbolType() == SymbolType.FUNCTION && KbTargets.findFunction(program, oldName) == null) {
            result.add(Retarget.rename(KbReference.Type.FUNCTION, oldName, newName));
        }
        boolean global = sym.getParentNamespace() != null && sym.getParentNamespace().isGlobal();
        if (global && (sym.getSymbolType() == SymbolType.FUNCTION || sym.getSymbolType() == SymbolType.LABEL)
                && KbTargets.findSymbols(program, oldName).isEmpty()) {
            result.add(Retarget.rename(KbReference.Type.SYMBOL, oldName, newName));
        }
    }

    private static void typeMoved(Program program, String oldPath, String newPath, List<Retarget> result) {
        if (!oldPath.equals(newPath) && KbTargets.findDataType(program, oldPath) == null) {
            result.add(Retarget.rename(KbReference.Type.DATATYPE, oldPath, newPath));
        }
    }
}
