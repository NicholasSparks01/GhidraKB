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
import ghidra.program.model.address.AddressRange;
import ghidra.program.model.address.AddressSet;
import ghidra.program.model.address.AddressSetView;
import kb.model.KbPage;
import kb.model.KbReference;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reverse index from places in the binary to the Knowledge Base pages whose
 * kb-links point at them -- the "which pages mention what I'm looking at"
 * half of the panel. Holds already-resolved targets (see
 * {@link MentionIndexBuilder}); matching here is pure, so it's unit tested
 * without a Program. Lookups are by binary search, however many links there
 * are; once built, an index only answers questions, so it can be built on one
 * thread and used on another.
 *
 * A cursor location is described by its address, the body of the function
 * containing it (if any), and the data type paths of the data under it.
 * A page matches in one of these ways, best first:
 * <ol>
 * <li>{@link Kind#AT_CURSOR} -- an address, symbol or bookmark link to the
 *     code unit under the cursor;</li>
 * <li>{@link Kind#FUNCTION} -- a link to the function containing the cursor;</li>
 * <li>{@link Kind#DATA_TYPE} -- a data type link to a type of the data under
 *     the cursor;</li>
 * <li>{@link Kind#IN_FUNCTION} -- an address, symbol or bookmark link to
 *     somewhere else inside the function containing the cursor.</li>
 * </ol>
 */
public final class MentionIndex {

    public enum Kind {
        AT_CURSOR("here"),
        FUNCTION("this function"),
        DATA_TYPE("data type here"),
        IN_FUNCTION("in this function");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        /** Short, lower-case description for the panel. */
        public String label() {
            return label;
        }
    }

    /** One page that mentions the cursor location: how closely (the best
     *  kind among its links), and which of its links matched. */
    public record Match(KbPage page, Kind kind, List<KbReference> refs) {
    }

    /** A page with a link to exactly this address, for the icons in the
     *  Listing's and Decompiler's margins.
     *
     * @param function the link is to the function that starts here
     */
    public record Mark(KbPage page, boolean function) {
    }

    /** @param order when it was added: matches are listed in this order */
    private record AddressMention(int order, KbPage page, KbReference ref, boolean functionWide) {
    }

    private record TypeMention(KbPage page, KbReference ref) {
    }

    private final RangeIndex<AddressMention> spots = new RangeIndex<>();
    private final RangeIndex<AddressMention> functions = new RangeIndex<>();
    private int added;
    private final Map<Address, List<Mark>> marks = new HashMap<>();
    private AddressSet marked;
    private final Map<String, List<TypeMention>> typeMentionsByPath = new HashMap<>();

    /**
     * Records that a page's link resolves to these addresses.
     *
     * @param functionWide true if the link names a whole function (its body
     *        is {@code where}); false for a specific spot such as an address
     *        or label
     */
    public void addAddresses(KbPage page, KbReference ref, AddressSetView where, boolean functionWide) {
        if (where != null && !where.isEmpty()) {
            AddressMention m = new AddressMention(added++, page, ref, functionWide);
            for (AddressRange r : where) {
                (functionWide ? functions : spots).add(r.getMinAddress(), r.getMaxAddress(), m);
            }
        }
    }

    /** Records that a margin icon belongs at this address for this page.
     *  Separate from {@link #addAddresses}, because not every place that
     *  counts as a mention gets an icon. */
    public void addMark(Address at, KbPage page, boolean function) {
        List<Mark> here = marks.computeIfAbsent(at, k -> new ArrayList<>(1));
        for (int i = 0; i < here.size(); i++) {
            if (here.get(i).page().getId().equals(page.getId())) {
                if (function) {
                    here.set(i, new Mark(page, true));
                }
                return;
            }
        }
        here.add(new Mark(page, function));
        marked = null;
    }

    /** The pages with a link to exactly this address, those about the
     *  function that starts here first, then by title. */
    public List<Mark> marksAt(Address at) {
        return marks.getOrDefault(at, List.of());
    }

    /** Every address with a margin icon. */
    public AddressSetView markedAddresses() {
        if (marked == null) {
            finish();
        }
        return marked;
    }

    /** Sorts everything for looking up. Done by itself when first needed;
     *  called where the index is built, so that doesn't fall to the Swing
     *  thread. */
    void finish() {
        spots.finish();
        functions.finish();
        AddressSet set = new AddressSet();
        for (Map.Entry<Address, List<Mark>> e : marks.entrySet()) {
            set.add(e.getKey());
            e.getValue().sort(Comparator.comparing((Mark m) -> !m.function())
                    .thenComparing(m -> m.page().getTitle() == null ? "" : m.page().getTitle(),
                            String.CASE_INSENSITIVE_ORDER));
        }
        marked = set;
    }

    /** Records that a page's link names the data type at this path. */
    public void addDataType(KbPage page, KbReference ref, String dataTypePath) {
        if (dataTypePath != null && !dataTypePath.isEmpty()) {
            typeMentionsByPath.computeIfAbsent(dataTypePath, k -> new ArrayList<>())
                    .add(new TypeMention(page, ref));
        }
    }

    public boolean isEmpty() {
        return spots.isEmpty() && functions.isEmpty() && typeMentionsByPath.isEmpty();
    }

    /**
     * Pages mentioning a cursor location, one entry per page, best match
     * first (then by title).
     *
     * @param cursor the cursor address; null finds nothing
     * @param functionBody body of the function containing the cursor, or null
     * @param dataTypePathsAtCursor data type paths of the data under the
     *        cursor (outermost and nested), possibly empty
     */
    public List<Match> find(Address cursor, AddressSetView functionBody,
            Collection<String> dataTypePathsAtCursor) {
        if (cursor == null) {
            return List.of();
        }
        Map<String, Builder> byPage = new LinkedHashMap<>();
        Map<AddressMention, Kind> hits = new TreeMap<>(Comparator.comparingInt(AddressMention::order));
        spots.containing(cursor, m -> hits.put(m, Kind.AT_CURSOR));
        functions.containing(cursor, m -> hits.put(m, Kind.FUNCTION));
        if (functionBody != null) {
            for (AddressRange r : functionBody) {
                spots.touching(r.getMinAddress(), r.getMaxAddress(), m -> hits.putIfAbsent(m, Kind.IN_FUNCTION));
            }
        }
        hits.forEach((m, kind) -> byPage.computeIfAbsent(m.page.getId(), k -> new Builder(m.page))
                .add(kind, m.ref));
        if (dataTypePathsAtCursor != null) {
            for (String path : dataTypePathsAtCursor) {
                for (TypeMention m : typeMentionsByPath.getOrDefault(path, List.of())) {
                    byPage.computeIfAbsent(m.page.getId(), k -> new Builder(m.page)).add(Kind.DATA_TYPE, m.ref);
                }
            }
        }
        List<Match> result = new ArrayList<>();
        for (Builder b : byPage.values()) {
            result.add(new Match(b.page, b.best, List.copyOf(b.refs)));
        }
        result.sort(Comparator.comparing(Match::kind)
                .thenComparing(m -> m.page().getTitle() == null ? "" : m.page().getTitle(),
                        String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    private static final class Builder {
        final KbPage page;
        Kind best;
        final List<KbReference> refs = new ArrayList<>();

        Builder(KbPage page) {
            this.page = page;
        }

        void add(Kind kind, KbReference ref) {
            if (best == null || kind.compareTo(best) < 0) {
                best = kind;
            }
            if (!refs.contains(ref)) {
                refs.add(ref);
            }
        }
    }
}
