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

import ghidra.program.model.address.Address;
import ghidra.program.model.data.Array;
import ghidra.program.model.data.BuiltInDataType;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.Pointer;
import ghidra.program.model.listing.Bookmark;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolIterator;
import ghidra.program.model.symbol.SymbolType;
import kb.links.LinkCompletion.Candidate;
import kb.model.KbPage;
import kb.model.KbReference;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * What {@code [[} completion offers for each link type, read from the
 * Program (functions, labels, data types, bookmark categories) and the
 * Knowledge Base (page titles).
 *
 * Lists are built once per completion session -- from the popup opening
 * to it closing -- and then only ranked per keystroke, so typing stays
 * fast in large programs; {@link #endSession()} drops them so the next
 * session sees anything added since. Each list stops at
 * {@value #MAX_ENTRIES} entries.
 */
public final class LinkSuggestions {

    private static final int MAX_ENTRIES = 200_000;

    private final Program program;
    private final Supplier<List<KbPage>> pages;
    private final Supplier<Address> cursor;
    private final Map<KbReference.Type, List<Candidate>> cache = new EnumMap<>(KbReference.Type.class);

    public LinkSuggestions(Program program, Supplier<List<KbPage>> pages, Supplier<Address> cursor) {
        this.program = program;
        this.pages = pages;
        this.cursor = cursor;
    }

    public Program program() {
        return program;
    }

    /** Suggestions for a link type's target, or (type null) for the type
     *  itself, best first. */
    public List<Candidate> suggest(KbReference.Type type, String query, int limit) {
        if (type == null) {
            return LinkCompletion.rank(typeCandidates(), query, limit);
        }
        if (type == KbReference.Type.ADDRESS) {
            return addressSuggestions(query, limit);
        }
        return LinkCompletion.rank(candidates(type), query, limit);
    }

    public void endSession() {
        cache.clear();
    }

    private List<Candidate> candidates(KbReference.Type type) {
        if (type == KbReference.Type.PAGE) {
            return pageCandidates(); // cheap, and changes as pages are added
        }
        return cache.computeIfAbsent(type, t -> switch (t) {
            case FUNCTION -> functionCandidates(false);
            case SYMBOL -> symbolCandidates();
            case DATATYPE -> dataTypeCandidates();
            case BOOKMARK -> bookmarkCandidates();
            default -> List.of();
        });
    }

    private static List<Candidate> typeCandidates() {
        List<Candidate> result = new ArrayList<>();
        for (KbReference.Type t : KbReference.Type.values()) {
            String detail = switch (t) {
                case ADDRESS -> "an address (the cursor's, or a function's entry)";
                case FUNCTION -> "a function, by name";
                case SYMBOL -> "a global label";
                case DATATYPE -> "a data type, by path";
                case BOOKMARK -> "a bookmark category";
                case PAGE -> "another Knowledge Base page";
            };
            result.add(new Candidate(t.name().toLowerCase(), t.name(), detail));
        }
        result.add(new Candidate("decompile", "decompile", "shows a function's C code in the page"));
        result.add(new Candidate("disasm", "disasm", "shows a function's or address's instructions"));
        result.add(new Candidate("struct", "struct", "shows a data type's fields"));
        return result;
    }

    /** The cursor's address first, then functions by name (inserting their
     *  entry address). */
    private List<Candidate> addressSuggestions(String query, int limit) {
        List<Candidate> result = new ArrayList<>();
        Address here = cursor.get();
        String q = query == null ? "" : query.trim();
        if (here != null && here.toString().toLowerCase().startsWith(q.toLowerCase())) {
            result.add(new Candidate(here.toString(), here.toString(), "cursor"));
        }
        List<Candidate> byFunction = cache.computeIfAbsent(KbReference.Type.ADDRESS, t -> functionCandidates(true));
        result.addAll(LinkCompletion.rank(byFunction, q, limit - result.size()));
        return result;
    }

    private List<Candidate> pageCandidates() {
        List<Candidate> result = new ArrayList<>();
        for (KbPage p : pages.get()) {
            if (p.getTitle() != null && !p.getTitle().isBlank()) {
                result.add(new Candidate(p.getTitle(), p.getTitle(), "page"));
            }
        }
        return result;
    }

    /** @param byAddress insert the entry address (for address links)
     *        rather than the name */
    private List<Candidate> functionCandidates(boolean byAddress) {
        List<Candidate> result = new ArrayList<>();
        for (Function fn : program.getFunctionManager().getFunctions(true)) {
            String name = fn.getName();
            String entry = fn.getEntryPoint().toString();
            result.add(byAddress ? new Candidate(name, entry, name) : new Candidate(name, name, entry));
            if (result.size() >= MAX_ENTRIES) {
                break;
            }
        }
        return result;
    }

    private List<Candidate> symbolCandidates() {
        List<Candidate> result = new ArrayList<>();
        SymbolIterator it = program.getSymbolTable().getAllSymbols(false);
        while (it.hasNext() && result.size() < MAX_ENTRIES) {
            Symbol s = it.next();
            if (s.getSymbolType() == SymbolType.LABEL && !s.isExternal()
                    && s.getParentNamespace() != null && s.getParentNamespace().isGlobal()) {
                result.add(new Candidate(s.getName(), s.getName(), s.getAddress().toString()));
            }
        }
        return result;
    }

    private List<Candidate> dataTypeCandidates() {
        List<Candidate> result = new ArrayList<>();
        Iterator<DataType> it = program.getDataTypeManager().getAllDataTypes();
        while (it.hasNext() && result.size() < MAX_ENTRIES) {
            DataType dt = it.next();
            if (dt instanceof Pointer || dt instanceof Array || dt instanceof BuiltInDataType) {
                continue;
            }
            result.add(new Candidate(dt.getName(), dt.getPathName(), dt.getCategoryPath().getPath()));
        }
        return result;
    }

    private List<Candidate> bookmarkCandidates() {
        Map<String, Integer> counts = new TreeMap<>();
        Iterator<Bookmark> it = program.getBookmarkManager().getBookmarksIterator();
        while (it.hasNext()) {
            String category = it.next().getCategory();
            if (category != null && !category.isBlank()) {
                counts.merge(category, 1, Integer::sum);
            }
        }
        List<Candidate> result = new ArrayList<>();
        counts.forEach((category, n) -> result.add(
                new Candidate(category, category, n + (n == 1 ? " bookmark" : " bookmarks"))));
        return result;
    }
}
