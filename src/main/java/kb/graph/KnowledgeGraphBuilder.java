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
package kb.graph;

import ghidra.program.model.address.Address;
import ghidra.program.model.data.BuiltInDataType;
import ghidra.program.model.data.Composite;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.DataTypeComponent;
import ghidra.program.model.listing.Bookmark;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Symbol;
import ghidra.program.model.symbol.SymbolType;
import ghidra.util.task.TaskMonitor;
import kb.discovery.DiscoveryService;
import kb.graph.GraphEdge.Relation;
import kb.graph.GraphNode.Kind;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.storage.KbTargets;
import kb.subsystem.MemberTargets;
import kb.subsystem.Subsystem;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;

import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the Knowledge Graph: every page, everything the pages link to,
 * every subsystem and its members -- and how those functions and types
 * relate in the program itself (calls, types used, types inside types).
 * Links that no longer resolve are left out.
 */
public final class KnowledgeGraphBuilder {

    /** The most callers, callees and types one expanded function adds. */
    static final int EXPAND_LIMIT = 40;

    private final Program program;
    private final TaskMonitor monitor;
    private final KnowledgeGraph.Builder graph = new KnowledgeGraph.Builder();
    private final Map<Address, Function> functions = new LinkedHashMap<>();
    private final Map<String, DataType> types = new LinkedHashMap<>();
    private final Map<String, Address> addresses = new LinkedHashMap<>();

    private KnowledgeGraphBuilder(Program program, TaskMonitor monitor) {
        this.program = program;
        this.monitor = monitor;
    }

    /**
     * @param expanded entry points of functions whose callers, callees and
     *        types should be in the graph even if nothing links to them
     */
    public static KnowledgeGraph build(Program program, List<KbPage> pages, List<Subsystem> subsystems,
            Collection<Address> expanded, TaskMonitor monitor) {
        KnowledgeGraphBuilder b = new KnowledgeGraphBuilder(program, monitor);
        b.addPages(pages);
        b.addSubsystems(subsystems);
        b.expand(expanded);
        b.relateProgram();
        return b.graph.build();
    }

    public static String pageId(String id) {
        return "page:" + id;
    }

    public static String functionId(Address entry) {
        return "function:" + entry;
    }

    public static String typeId(String path) {
        return "datatype:" + path;
    }

    public static String subsystemId(String id) {
        return "subsystem:" + id;
    }

    private void addPages(List<KbPage> pages) {
        for (KbPage p : pages) {
            graph.node(new GraphNode(pageId(p.getId()), Kind.PAGE, p.getTitle(), "Page",
                    new KbReference(KbReference.Type.PAGE, p.getId(), p.getTitle())));
        }
        PageLinks.Index index = new PageLinks.Index(pages);
        Map<String, Integer> bookmarks = null;
        for (KbPage p : pages) {
            if (monitor.isCancelled()) {
                return;
            }
            String from = pageId(p.getId());
            if (!p.isRoot()) {
                graph.edge(pageId(p.getParentId()), from, Relation.SUBPAGE);
            }
            for (KbReference ref : p.getReferences()) {
                String target = ref.getTarget();
                switch (ref.getType()) {
                    case PAGE -> {
                        KbPage to = index.find(target);
                        if (to != null) {
                            graph.edge(from, pageId(to.getId()), Relation.LINKS);
                        }
                    }
                    case FUNCTION -> {
                        Function f = KbTargets.findFunction(program, target);
                        if (f != null) {
                            graph.edge(from, function(f), Relation.LINKS);
                        }
                    }
                    case DATATYPE -> {
                        DataType dt = KbTargets.findDataType(program, target);
                        if (dt != null) {
                            graph.edge(from, type(dt), Relation.LINKS);
                        }
                    }
                    case SYMBOL -> {
                        for (Symbol s : KbTargets.findSymbols(program, target)) {
                            graph.edge(from, symbol(s), Relation.LINKS);
                        }
                    }
                    case ADDRESS -> {
                        Address a = KbTargets.parseAddress(program, target);
                        if (a != null) {
                            graph.edge(from, address(a), Relation.LINKS);
                        }
                    }
                    case BOOKMARK -> {
                        if (bookmarks == null) {
                            bookmarks = bookmarkCounts();
                        }
                        Integer n = bookmarks.get(target);
                        if (n != null) {
                            graph.edge(from, graph.node(new GraphNode("bookmark:" + target, Kind.BOOKMARK, target,
                                    n + (n == 1 ? " bookmark" : " bookmarks"),
                                    new KbReference(KbReference.Type.BOOKMARK, target, null))), Relation.LINKS);
                        }
                    }
                }
            }
        }
    }

    private void addSubsystems(List<Subsystem> subsystems) {
        for (Subsystem s : subsystems) {
            String id = graph.node(new GraphNode(subsystemId(s.id()), Kind.SUBSYSTEM, s.name(),
                    s.description().isBlank() ? "Subsystem" : s.description(), null));
            if (!s.pageId().isEmpty()) {
                graph.edge(pageId(s.pageId()), id, Relation.LINKS);
            }
            for (Member m : s.members()) {
                if (m.kind() == MemberKind.FUNCTION) {
                    Function f = MemberTargets.function(program, m);
                    if (f != null) {
                        graph.edge(id, function(f), Relation.MEMBER);
                    }
                } else {
                    DataType dt = MemberTargets.dataType(program, m);
                    if (dt != null) {
                        graph.edge(id, type(dt), Relation.MEMBER);
                    }
                }
            }
        }
    }

    private void expand(Collection<Address> expanded) {
        for (Address entry : expanded) {
            Function f = program.getFunctionManager().getFunctionAt(entry);
            if (f == null || monitor.isCancelled()) {
                continue;
            }
            function(f);
            int added = 0;
            Set<Function> around = new java.util.LinkedHashSet<>(
                    DiscoveryService.inOrder(f.getCalledFunctions(monitor)));
            around.addAll(DiscoveryService.inOrder(f.getCallingFunctions(monitor)));
            for (Function other : around) {
                Function real = DiscoveryService.resolve(other);
                if (real != null && added < EXPAND_LIMIT) {
                    added++;
                    function(real);
                }
            }
            for (DataType dt : DiscoveryService.typesUsedBy(f)) {
                if (!(dt instanceof BuiltInDataType) && dt != DataType.DEFAULT
                        && dt.getDataTypeManager() != null && added < EXPAND_LIMIT) {
                    added++;
                    type(dt);
                }
            }
        }
    }

    /** Calls, type uses and nesting among what's in the graph by now. */
    private void relateProgram() {
        for (Function f : List.copyOf(functions.values())) {
            if (monitor.isCancelled()) {
                return;
            }
            String from = functionId(f.getEntryPoint());
            for (Function called : f.getCalledFunctions(monitor)) {
                Function real = DiscoveryService.resolve(called);
                if (real != null && functions.containsKey(real.getEntryPoint())) {
                    graph.edge(from, functionId(real.getEntryPoint()), Relation.CALLS);
                }
            }
            if (!types.isEmpty()) {
                for (DataType dt : DiscoveryService.typesUsedBy(f)) {
                    if (types.containsKey(dt.getPathName())) {
                        graph.edge(from, typeId(dt.getPathName()), Relation.USES);
                    }
                }
            }
        }
        for (DataType dt : types.values()) {
            for (String part : partsOf(dt)) {
                if (types.containsKey(part)) {
                    graph.edge(typeId(dt.getPathName()), typeId(part), Relation.CONTAINS);
                }
            }
        }
        addresses.forEach((id, a) -> {
            Function f = program.getFunctionManager().getFunctionContaining(a);
            if (f != null && functions.containsKey(f.getEntryPoint())) {
                graph.edge(functionId(f.getEntryPoint()), id, Relation.CONTAINS);
            }
        });
    }

    /** Paths of the types a struct or union's fields have. */
    private static Set<String> partsOf(DataType dt) {
        Set<String> paths = new HashSet<>();
        if (dt instanceof Composite c) {
            for (DataTypeComponent field : c.getDefinedComponents()) {
                for (DataType t : DiscoveryService.unwrap(field.getDataType())) {
                    paths.add(t.getPathName());
                }
            }
        }
        return paths;
    }

    private String function(Function f) {
        Address entry = f.getEntryPoint();
        functions.putIfAbsent(entry, f);
        return graph.node(new GraphNode(functionId(entry), Kind.FUNCTION, f.getName(), "Function at " + entry,
                new KbReference(KbReference.Type.FUNCTION, entry.toString(), f.getName())));
    }

    private String type(DataType dt) {
        types.putIfAbsent(dt.getPathName(), dt);
        return graph.node(new GraphNode(typeId(dt.getPathName()), Kind.DATATYPE, dt.getName(),
                "Data type " + dt.getPathName(),
                new KbReference(KbReference.Type.DATATYPE, dt.getPathName(), dt.getName())));
    }

    private String symbol(Symbol s) {
        if (s.getSymbolType() == SymbolType.FUNCTION) {
            Function f = program.getFunctionManager().getFunctionAt(s.getAddress());
            if (f != null) {
                return function(f);
            }
        }
        String id = "symbol:" + s.getAddress() + ":" + s.getName();
        addresses.putIfAbsent(id, s.getAddress());
        return graph.node(new GraphNode(id, Kind.SYMBOL, s.getName(), "Symbol at " + s.getAddress(),
                new KbReference(KbReference.Type.SYMBOL, s.getName(), null)));
    }

    /** A function's entry point stands for the function. */
    private String address(Address a) {
        Function f = program.getFunctionManager().getFunctionAt(a);
        if (f != null) {
            return function(f);
        }
        String id = "address:" + a;
        addresses.putIfAbsent(id, a);
        return graph.node(new GraphNode(id, Kind.ADDRESS, a.toString(), "Address",
                new KbReference(KbReference.Type.ADDRESS, a.toString(), null)));
    }

    private Map<String, Integer> bookmarkCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Iterator<Bookmark> it = program.getBookmarkManager().getBookmarksIterator();
        while (it.hasNext()) {
            String category = it.next().getCategory();
            if (category != null) {
                counts.merge(category, 1, Integer::sum);
            }
        }
        return counts;
    }
}
