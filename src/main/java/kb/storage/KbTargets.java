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

import ghidra.program.model.address.Address;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Bookmark;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolIterator;
import ghidra.program.model.symbol.SymbolType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Looks up what a kb-link's target text names in a Program. Shared by
 * {@link KbLinkResolver} (clicking a link) and the mentions index (which
 * pages mention the cursor location), so both agree on what a link points
 * at. No UI, no navigation; every method returns null / empty when the
 * target doesn't resolve (e.g. renamed or deleted since the link was made).
 */
public final class KbTargets {

    private KbTargets() {
    }

    /** Parses an address as Ghidra would (e.g. "00401000", "ram:00401000"). */
    public static Address parseAddress(Program program, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return program.getAddressFactory().getAddress(text.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A function by entry address, or else by name (including default
     *  names such as FUN_00401000). Name lookup uses the symbol table's
     *  name index, so it doesn't scan every function. */
    public static Function findFunction(Program program, String nameOrAddress) {
        if (nameOrAddress == null || nameOrAddress.isBlank()) {
            return null;
        }
        Address addr = parseAddress(program, nameOrAddress);
        if (addr != null) {
            Function fn = program.getFunctionManager().getFunctionAt(addr);
            if (fn != null) {
                return fn;
            }
        }
        SymbolIterator it = program.getSymbolTable().getSymbols(nameOrAddress.trim());
        while (it != null && it.hasNext()) {
            Symbol sym = it.next();
            if (sym.getSymbolType() == SymbolType.FUNCTION) {
                Function fn = program.getFunctionManager().getFunctionAt(sym.getAddress());
                if (fn != null) {
                    return fn;
                }
            }
        }
        return null;
    }

    /** Global-namespace symbols with this name. */
    public static List<Symbol> findSymbols(Program program, String name) {
        if (name == null || name.isBlank()) {
            return List.of();
        }
        return program.getSymbolTable().getGlobalSymbols(name.trim());
    }

    /** Every bookmark (of any type) in this category, sorted by address. */
    public static List<Bookmark> findBookmarks(Program program, String category) {
        List<Bookmark> matches = new ArrayList<>();
        if (category == null) {
            return matches;
        }
        Iterator<Bookmark> it = program.getBookmarkManager().getBookmarksIterator();
        while (it.hasNext()) {
            Bookmark mark = it.next();
            if (category.equals(mark.getCategory())) {
                matches.add(mark);
            }
        }
        Collections.sort(matches);
        return matches;
    }

    /** A data type by its full path, e.g. "/Category/StructName". */
    public static DataType findDataType(Program program, String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        return program.getDataTypeManager().getDataType(path.trim());
    }
}
