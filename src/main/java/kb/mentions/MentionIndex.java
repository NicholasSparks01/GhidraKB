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

/**
 * Reverse index from places in the binary to the Knowledge Base pages whose
 * kb-links point at them -- the "which pages mention what I'm looking at"
 * half of the panel. Holds already-resolved targets (see
 * {@link MentionIndexBuilder}); matching here is pure, so it's unit tested
 * without a Program.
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

    private record AddressMention(KbPage page, KbReference ref, AddressSetView where, boolean functionWide) {
    }

    private record TypeMention(KbPage page, KbReference ref) {
    }

    private final List<AddressMention> addressMentions = new ArrayList<>();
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
            addressMentions.add(new AddressMention(page, ref, where, functionWide));
        }
    }

    /** Records that a page's link names the data type at this path. */
    public void addDataType(KbPage page, KbReference ref, String dataTypePath) {
        if (dataTypePath != null && !dataTypePath.isEmpty()) {
            typeMentionsByPath.computeIfAbsent(dataTypePath, k -> new ArrayList<>())
                    .add(new TypeMention(page, ref));
        }
    }

    public boolean isEmpty() {
        return addressMentions.isEmpty() && typeMentionsByPath.isEmpty();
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
        for (AddressMention m : addressMentions) {
            Kind kind = null;
            if (m.where.contains(cursor)) {
                kind = m.functionWide ? Kind.FUNCTION : Kind.AT_CURSOR;
            } else if (!m.functionWide && functionBody != null && m.where.intersects(functionBody)) {
                kind = Kind.IN_FUNCTION;
            }
            if (kind != null) {
                byPage.computeIfAbsent(m.page.getId(), k -> new Builder(m.page)).add(kind, m.ref);
            }
        }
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
