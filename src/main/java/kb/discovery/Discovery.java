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
package kb.discovery;

import ghidra.program.model.address.Address;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ranks the functions most worth documenting next: undocumented ones next
 * to documented ones (what they call, what calls them), weighted by how
 * often the program references them; topped up with the most-referenced
 * undocumented functions when that's not enough (e.g. nothing is
 * documented yet). Pure: the call graph and counts come from the caller.
 */
public final class Discovery {

    /** A function: entry point and display name. */
    public record Fn(Address entry, String name) {
    }

    /** One call edge. */
    public record Call(Fn caller, Fn callee) {
    }

    /** A suggestion, with the documented functions that make it one. */
    public record Suggestion(Fn fn, List<String> calledBy, List<String> calls, int xrefs) {

        /** Links to documented functions count most; how often the program
         *  references it only breaks ties (capped, so a memcpy called from
         *  everywhere doesn't outrank a function next to your work). */
        public double score() {
            double refs = Math.min(3.0, Math.log(1 + xrefs) / Math.log(2));
            return 3.0 * calledBy.size() + 2.0 * calls.size() + 0.5 * refs;
        }

        /** "Called by parse_header and 2 more documented functions · ..." */
        public String reason() {
            List<String> parts = new ArrayList<>();
            if (!calledBy.isEmpty()) {
                parts.add("called by " + names(calledBy));
            }
            if (!calls.isEmpty()) {
                parts.add("calls " + names(calls));
            }
            if (parts.isEmpty()) {
                parts.add("referenced " + xrefs + (xrefs == 1 ? " time" : " times"));
            }
            String s = String.join(" \u00b7 ", parts);
            return Character.toUpperCase(s.charAt(0)) + s.substring(1);
        }

        private static String names(List<String> names) {
            if (names.size() <= 2) {
                return String.join(" and ", names);
            }
            return names.get(0) + ", " + names.get(1) + " and " + (names.size() - 2) + " more";
        }
    }

    private Discovery() {
    }

    /**
     * @param documented     entry points of functions that have pages
     * @param calls          call edges into and out of those functions
     * @param xrefs          reference counts, by entry point (missing: 0)
     * @param mostReferenced undocumented functions, most referenced first,
     *                       used to fill up the list
     */
    public static List<Suggestion> next(Set<Address> documented, Collection<Call> calls,
            Map<Address, Integer> xrefs, List<Fn> mostReferenced, int limit) {
        Map<Address, Fn> fns = new LinkedHashMap<>();
        Map<Address, Set<String>> calledBy = new LinkedHashMap<>();
        Map<Address, Set<String>> callsDocumented = new LinkedHashMap<>();
        for (Call c : calls) {
            boolean callerDoc = documented.contains(c.caller().entry());
            boolean calleeDoc = documented.contains(c.callee().entry());
            if (callerDoc && !calleeDoc) {
                fns.putIfAbsent(c.callee().entry(), c.callee());
                calledBy.computeIfAbsent(c.callee().entry(), a -> new LinkedHashSet<>()).add(c.caller().name());
            }
            if (calleeDoc && !callerDoc) {
                fns.putIfAbsent(c.caller().entry(), c.caller());
                callsDocumented.computeIfAbsent(c.caller().entry(), a -> new LinkedHashSet<>())
                        .add(c.callee().name());
            }
        }
        List<Suggestion> result = new ArrayList<>();
        for (Fn fn : fns.values()) {
            result.add(new Suggestion(fn,
                    List.copyOf(calledBy.getOrDefault(fn.entry(), Set.of())),
                    List.copyOf(callsDocumented.getOrDefault(fn.entry(), Set.of())),
                    xrefs.getOrDefault(fn.entry(), 0)));
        }
        result.sort(Comparator.comparingDouble(Suggestion::score).reversed()
                .thenComparing(s -> s.fn().name()));
        if (result.size() > limit) {
            return List.copyOf(result.subList(0, limit));
        }
        for (Fn fn : mostReferenced) {
            if (result.size() >= limit) {
                break;
            }
            if (!documented.contains(fn.entry()) && !fns.containsKey(fn.entry())) {
                fns.put(fn.entry(), fn);
                result.add(new Suggestion(fn, List.of(), List.of(), xrefs.getOrDefault(fn.entry(), 0)));
            }
        }
        return List.copyOf(result);
    }
}
