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
package kb.subsystem;

import ghidra.program.model.address.Address;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.FunctionIterator;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.ReferenceManager;
import ghidra.util.task.TaskMonitor;
import kb.discovery.DiscoveryService;
import kb.discovery.KnowledgeMap;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the Subsystem Map shows, worked out from the program: each
 * subsystem's members, how subsystems depend on each other (one's
 * functions calling another's, or using its data types), and functions
 * that look like they belong to one but aren't in any.
 *
 * @param unassigned functions in no subsystem (thunks not counted)
 * @param functions functions in the program (thunks not counted)
 */
public record SubsystemAnalysis(List<Group> groups, List<Link> links, int unassigned, int functions) {

    /** A member as it is now. {@code name} is its last known one if
     *  {@code missing}; {@code address} is null for a type. */
    public record Item(Member member, String name, Address address, boolean missing, boolean documented) {
    }

    /** A function that calls, or is called by, {@code links} of the members. */
    public record Suggestion(Address entry, String name, int links) {
    }

    public record Group(Subsystem subsystem, List<Item> items, List<Suggestion> suggestions) {
        public int documented() {
            return (int) items.stream().filter(Item::documented).count();
        }
    }

    /** One function calling another, or using a type, across a boundary. */
    public record Use(String from, String to, Address at, boolean call) {
    }

    /** Why one subsystem depends on another. */
    public record Link(String fromId, String toId, List<Use> uses) {
        public int calls() {
            return (int) uses.stream().filter(Use::call).count();
        }

        public int types() {
            return uses.size() - calls();
        }
    }

    public static final SubsystemAnalysis EMPTY = new SubsystemAnalysis(List.of(), List.of(), 0, 0);

    private static final int SUGGESTIONS = 8;

    public static SubsystemAnalysis compute(Program program, List<Subsystem> subsystems, KnowledgeMap map,
            TaskMonitor monitor) {
        Map<Address, Set<String>> functionIn = new HashMap<>();
        Map<String, Set<String>> typeIn = new HashMap<>();
        Map<String, List<Item>> items = new LinkedHashMap<>();
        for (Subsystem s : subsystems) {
            List<Item> list = new ArrayList<>();
            for (Member m : s.members()) {
                if (m.kind() == MemberKind.FUNCTION) {
                    Function f = MemberTargets.function(program, m);
                    if (f == null) {
                        list.add(new Item(m, m.name(), null, true, false));
                    } else {
                        Address entry = f.getEntryPoint();
                        list.add(new Item(m, f.getName(), entry, false, map.hasPages(entry)));
                        functionIn.computeIfAbsent(entry, k -> new LinkedHashSet<>()).add(s.id());
                    }
                } else {
                    DataType dt = MemberTargets.dataType(program, m);
                    if (dt == null) {
                        list.add(new Item(m, m.name(), null, true, false));
                    } else {
                        list.add(new Item(m, dt.getName(), null, false,
                                !map.pagesForType(dt.getPathName()).isEmpty()));
                        typeIn.computeIfAbsent(dt.getPathName(), k -> new LinkedHashSet<>()).add(s.id());
                    }
                }
            }
            list.sort(Comparator.comparing((Item i) -> i.member().kind())
                    .thenComparing(Item::name, String.CASE_INSENSITIVE_ORDER));
            items.put(s.id(), list);
        }

        Map<List<String>, List<Use>> uses = new LinkedHashMap<>();
        Map<String, Map<Function, Set<Address>>> outside = new HashMap<>();
        for (Address entry : functionIn.keySet()) {
            if (monitor.isCancelled()) {
                return EMPTY;
            }
            Function f = program.getFunctionManager().getFunctionAt(entry);
            Set<String> mine = functionIn.get(entry);
            for (Function called : distinct(f.getCalledFunctions(monitor), f)) {
                Set<String> theirs = functionIn.getOrDefault(called.getEntryPoint(), Set.of());
                connect(mine, theirs, new Use(f.getName(), called.getName(), entry, true), uses);
                if (theirs.isEmpty()) {
                    mine.forEach(id -> note(outside, id, called, entry));
                }
            }
            for (Function caller : distinct(f.getCallingFunctions(monitor), f)) {
                if (!functionIn.containsKey(caller.getEntryPoint())) {
                    mine.forEach(id -> note(outside, id, caller, entry));
                }
            }
            for (DataType dt : DiscoveryService.typesUsedBy(f)) {
                connect(mine, typeIn.getOrDefault(dt.getPathName(), Set.of()),
                        new Use(f.getName(), dt.getName(), entry, false), uses);
            }
        }

        List<Group> groups = new ArrayList<>();
        for (Subsystem s : subsystems) {
            groups.add(new Group(s, items.get(s.id()),
                    suggest(program.getReferenceManager(), outside.getOrDefault(s.id(), Map.of()))));
        }
        List<Link> links = new ArrayList<>();
        uses.forEach((ends, list) -> {
            list.sort(Comparator.comparing(Use::from).thenComparing(Use::to));
            links.add(new Link(ends.get(0), ends.get(1), List.copyOf(list)));
        });
        int functions = 0;
        int unassigned = 0;
        FunctionIterator it = program.getFunctionManager().getFunctions(true);
        while (it.hasNext() && !monitor.isCancelled()) {
            Function f = it.next();
            if (!f.isThunk()) {
                functions++;
                if (!functionIn.containsKey(f.getEntryPoint())) {
                    unassigned++;
                }
            }
        }
        return new SubsystemAnalysis(groups, links, unassigned, functions);
    }

    /** Real functions behind these, without {@code self}. */
    private static Set<Function> distinct(Set<Function> functions, Function self) {
        Set<Function> result = new LinkedHashSet<>();
        for (Function f : functions) {
            Function real = DiscoveryService.resolve(f);
            if (real != null && !real.getEntryPoint().equals(self.getEntryPoint())) {
                result.add(real);
            }
        }
        return result;
    }

    /** A use crosses from each subsystem of its user to each of the used
     *  one's -- unless they share a subsystem, where it's internal. */
    private static void connect(Set<String> from, Set<String> to, Use use, Map<List<String>, List<Use>> uses) {
        for (String a : from) {
            if (to.contains(a)) {
                return;
            }
        }
        for (String a : from) {
            for (String b : to) {
                uses.computeIfAbsent(List.of(a, b), k -> new ArrayList<>()).add(use);
            }
        }
    }

    private static void note(Map<String, Map<Function, Set<Address>>> outside, String id, Function f,
            Address member) {
        outside.computeIfAbsent(id, k -> new LinkedHashMap<>()).computeIfAbsent(f, k -> new HashSet<>()).add(member);
    }

    /** Functions tied to the most members first, held back by how much the
     *  rest of the program uses them: a memcpy belongs to nobody. */
    private static List<Suggestion> suggest(ReferenceManager refs, Map<Function, Set<Address>> outside) {
        record Scored(Suggestion suggestion, double score) {
        }
        List<Scored> scored = new ArrayList<>();
        outside.forEach((f, members) -> {
            int n = members.size();
            scored.add(new Scored(new Suggestion(f.getEntryPoint(), f.getName(), n),
                    n / Math.sqrt(1.0 + refs.getReferenceCountTo(f.getEntryPoint()))));
        });
        scored.sort(Comparator.comparingDouble((Scored s) -> -s.score())
                .thenComparing(s -> s.suggestion().entry()));
        return scored.stream().limit(SUGGESTIONS).map(Scored::suggestion).toList();
    }

    public Group group(String id) {
        return groups.stream().filter(g -> g.subsystem().id().equals(id)).findFirst().orElse(null);
    }
}
