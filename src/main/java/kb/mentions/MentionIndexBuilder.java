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
package kb.mentions;

import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressSet;
import ghidra.program.model.address.AddressSetView;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Bookmark;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Data;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Listing;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolType;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.storage.KbTargets;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Program-facing half of the mentions feature: resolves every page's
 * kb-links to places in the binary (building a {@link MentionIndex}), and
 * describes a cursor location in the terms the index matches on.
 * Resolution goes through {@link KbTargets}, the same lookups a click on
 * the link uses, so the panel never disagrees with where a link jumps.
 */
public final class MentionIndexBuilder {

    private MentionIndexBuilder() {
    }

    /** What the index needs to know about a cursor location. */
    public record Cursor(Address address, Function function, Set<String> dataTypePaths) {

        /** Body of the containing function, or null outside any function. */
        public AddressSetView functionBody() {
            return function == null ? null : function.getBody();
        }
    }

    /** Resolves every page's links. Links that don't resolve (renamed or
     *  deleted targets) are left out; page-to-page links aren't places in
     *  the binary and are skipped. */
    public static MentionIndex build(Program program, List<KbPage> pages) {
        return buildFrom(program, linksOf(pages));
    }

    /** A page's links as they were when this was made. */
    record PageLinks(KbPage page, List<KbReference> refs) {
    }

    /** Copies out the pages' links (quick), so {@link #buildFrom} can go
     *  through them on another thread while pages are being edited. */
    static List<PageLinks> linksOf(List<KbPage> pages) {
        return pages.stream().map(p -> new PageLinks(p, List.copyOf(p.getReferences()))).toList();
    }

    static MentionIndex buildFrom(Program program, List<PageLinks> pages) {
        MentionIndex index = new MentionIndex();
        Listing listing = program.getListing();
        Map<String, AddressSet> bookmarkCategories = new HashMap<>();
        for (PageLinks links : pages) {
            KbPage page = links.page();
            for (KbReference ref : links.refs()) {
                switch (ref.getType()) {
                    case ADDRESS -> {
                        Address addr = KbTargets.parseAddress(program, ref.getTarget());
                        if (addr != null) {
                            addSpot(listing, index, page, ref, addr);
                        }
                    }
                    case FUNCTION -> {
                        Function fn = KbTargets.findFunction(program, ref.getTarget());
                        if (fn != null) {
                            addFunction(index, page, ref, fn);
                        }
                    }
                    case SYMBOL -> addSymbol(program, listing, index, page, ref);
                    case BOOKMARK -> index.addAddresses(page, ref,
                            bookmarkCategories.computeIfAbsent(ref.getTarget(),
                                    category -> bookmarkAddresses(program, category)),
                            false);
                    case DATATYPE -> {
                        DataType dt = KbTargets.findDataType(program, ref.getTarget());
                        index.addDataType(page, ref, dt != null ? dt.getPathName() : ref.getTarget().trim());
                    }
                    default -> {
                        // PAGE links point at other pages, not the binary.
                    }
                }
            }
        }
        index.finish();
        return index;
    }

    private static void addSpot(Listing listing, MentionIndex index, KbPage page, KbReference ref, Address addr) {
        AddressSet unit = codeUnitAt(listing, addr);
        index.addAddresses(page, ref, unit, false);
        index.addMark(unit.getMinAddress(), page, false);
    }

    /** Only the entry point gets an icon, not every line of the body. */
    private static void addFunction(MentionIndex index, KbPage page, KbReference ref, Function fn) {
        index.addAddresses(page, ref, fn.getBody(), true);
        index.addMark(fn.getEntryPoint(), page, true);
    }

    /** A symbol naming a function counts as a link to the whole function;
     *  any other symbol as a link to the code unit it labels. */
    private static void addSymbol(Program program, Listing listing, MentionIndex index, KbPage page,
            KbReference ref) {
        AddressSet spots = new AddressSet();
        for (Symbol sym : KbTargets.findSymbols(program, ref.getTarget())) {
            Function fn = sym.getSymbolType() == SymbolType.FUNCTION
                    ? program.getFunctionManager().getFunctionAt(sym.getAddress())
                    : null;
            if (fn != null) {
                addFunction(index, page, ref, fn);
            } else {
                AddressSet unit = codeUnitAt(listing, sym.getAddress());
                spots.add(unit);
                index.addMark(unit.getMinAddress(), page, false);
            }
        }
        index.addAddresses(page, ref, spots, false);
    }

    private static AddressSet bookmarkAddresses(Program program, String category) {
        AddressSet set = new AddressSet();
        for (Bookmark mark : KbTargets.findBookmarks(program, category)) {
            set.add(mark.getAddress());
        }
        return set;
    }

    /** The whole instruction or data item containing addr, so a link to
     *  any byte of it matches a cursor anywhere on it. */
    private static AddressSet codeUnitAt(Listing listing, Address addr) {
        CodeUnit cu = listing.getCodeUnitContaining(addr);
        return cu == null ? new AddressSet(addr) : new AddressSet(cu.getMinAddress(), cu.getMaxAddress());
    }

    /** Describes the cursor: its function, and the data types of the data
     *  under it -- the outermost item and each nested component down to
     *  the primitive at the cursor's byte (e.g. a struct and its field). */
    public static Cursor describe(Program program, Address addr) {
        Function fn = program.getFunctionManager().getFunctionContaining(addr);
        Set<String> types = new LinkedHashSet<>();
        Data outer = program.getListing().getDataContaining(addr);
        if (outer != null) {
            Data d = outer.getPrimitiveAt((int) addr.subtract(outer.getAddress()));
            if (d == null) {
                d = outer;
            }
            for (; d != null; d = d.getParent()) {
                DataType dt = d.getDataType();
                if (dt != null) {
                    types.add(dt.getPathName());
                }
            }
        }
        return new Cursor(addr, fn, types);
    }
}
