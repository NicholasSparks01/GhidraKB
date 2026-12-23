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
import ghidra.program.model.data.Array;
import ghidra.program.model.data.DataType;
import ghidra.program.model.data.Pointer;
import ghidra.program.model.data.TypeDef;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.FunctionIterator;
import ghidra.program.model.listing.Program;
import ghidra.program.model.listing.Variable;
import ghidra.program.model.symbol.ReferenceManager;
import ghidra.util.task.TaskMonitor;
import kb.model.KbPage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Knowledge Discovery against a program: how much of it the Knowledge Base
 * covers, what to document next, and what's known around one function.
 * Thunks and external functions are left out throughout; a call through a
 * thunk counts as a call to the function it forwards to.
 */
public final class DiscoveryService {

    /** Functions in the program, and how many have pages. */
    public record Coverage(int functions, int withPages) {
        public int percent() {
            return functions == 0 ? 0 : (int) Math.round(100.0 * withPages / functions);
        }
    }

    /** A function and the pages about it. */
    public record Related(Discovery.Fn fn, List<KbPage> pages) {
    }

    /** A data type the function uses that pages document. */
    public record TypeUse(String path, String name, List<KbPage> pages) {
    }

    /** What the Knowledge Base knows around one function. */
    public record FunctionInsight(Discovery.Fn fn, List<KbPage> pages, List<Related> documentedCallees,
            List<Related> documentedCallers, List<Discovery.Fn> undocumentedCallees,
            List<TypeUse> documentedTypes) {

        public boolean hasPages() {
            return !pages.isEmpty();
        }
    }

    public static final int LIST_LIMIT = 8;

    private DiscoveryService() {
    }

    public static Coverage coverage(Program program, KnowledgeMap map, TaskMonitor monitor) {
        int total = 0;
        int withPages = 0;
        FunctionIterator it = program.getFunctionManager().getFunctions(true);
        while (it.hasNext() && !monitor.isCancelled()) {
            Function f = it.next();
            if (f.isThunk()) {
                continue;
            }
            total++;
            if (map.hasPages(f.getEntryPoint())) {
                withPages++;
            }
        }
        return new Coverage(total, withPages);
    }

    public static List<Discovery.Suggestion> next(Program program, KnowledgeMap map, int limit,
            TaskMonitor monitor) {
        Set<Address> documented = map.functionsWithPages();
        List<Discovery.Call> calls = new ArrayList<>();
        for (Address entry : documented) {
            if (monitor.isCancelled()) {
                return List.of();
            }
            Function f = program.getFunctionManager().getFunctionAt(entry);
            if (f == null) {
                continue;
            }
            Discovery.Fn self = fn(f);
            for (Function callee : f.getCalledFunctions(monitor)) {
                Function target = resolve(callee);
                if (target != null) {
                    calls.add(new Discovery.Call(self, fn(target)));
                }
            }
            for (Function caller : f.getCallingFunctions(monitor)) {
                Function source = resolve(caller);
                if (source != null) {
                    calls.add(new Discovery.Call(fn(source), self));
                }
            }
        }
        ReferenceManager refs = program.getReferenceManager();
        Map<Address, Integer> xrefs = new HashMap<>();
        for (Discovery.Call c : calls) {
            for (Discovery.Fn f : List.of(c.caller(), c.callee())) {
                xrefs.computeIfAbsent(f.entry(), refs::getReferenceCountTo);
            }
        }
        List<Discovery.Suggestion> result = Discovery.next(documented, calls, xrefs, List.of(), limit);
        if (result.size() >= limit || monitor.isCancelled()) {
            return result;
        }
        // Not enough neighbours (e.g. nothing documented yet): top up with
        // the functions the program references most.
        PriorityQueue<Map.Entry<Discovery.Fn, Integer>> top =
                new PriorityQueue<>(Comparator.comparingInt(Map.Entry::getValue));
        FunctionIterator it = program.getFunctionManager().getFunctions(true);
        while (it.hasNext() && !monitor.isCancelled()) {
            Function f = it.next();
            if (f.isThunk() || documented.contains(f.getEntryPoint())) {
                continue;
            }
            int n = refs.getReferenceCountTo(f.getEntryPoint());
            if (n == 0) {
                continue;
            }
            top.add(Map.entry(fn(f), n));
            if (top.size() > 2 * limit) {
                top.poll();
            }
        }
        List<Map.Entry<Discovery.Fn, Integer>> sorted = new ArrayList<>(top);
        sorted.sort(Map.Entry.<Discovery.Fn, Integer> comparingByValue().reversed());
        List<Discovery.Fn> mostReferenced = new ArrayList<>();
        for (Map.Entry<Discovery.Fn, Integer> e : sorted) {
            mostReferenced.add(e.getKey());
            xrefs.put(e.getKey().entry(), e.getValue());
        }
        return Discovery.next(documented, calls, xrefs, mostReferenced, limit);
    }

    public static FunctionInsight insight(Program program, KnowledgeMap map, Function function,
            TaskMonitor monitor) {
        Map<Address, Function> callees = new LinkedHashMap<>();
        for (Function callee : inOrder(function.getCalledFunctions(monitor))) {
            Function target = resolve(callee);
            if (target != null && !target.equals(function)) {
                callees.putIfAbsent(target.getEntryPoint(), target);
            }
        }
        List<Related> documentedCallees = new ArrayList<>();
        List<Discovery.Fn> undocumentedCallees = new ArrayList<>();
        for (Function callee : callees.values()) {
            if (map.hasPages(callee.getEntryPoint())) {
                documentedCallees.add(new Related(fn(callee), map.pagesFor(callee.getEntryPoint())));
            } else {
                undocumentedCallees.add(fn(callee));
            }
        }
        List<Related> documentedCallers = new ArrayList<>();
        Set<Address> seen = new LinkedHashSet<>();
        for (Function caller : inOrder(function.getCallingFunctions(monitor))) {
            Function source = resolve(caller);
            if (source != null && !source.equals(function) && seen.add(source.getEntryPoint())
                    && map.hasPages(source.getEntryPoint())) {
                documentedCallers.add(new Related(fn(source), map.pagesFor(source.getEntryPoint())));
            }
        }
        List<TypeUse> types = new ArrayList<>();
        for (DataType dt : typesUsedBy(function)) {
            List<KbPage> pages = map.pagesForType(dt.getPathName());
            if (!pages.isEmpty()) {
                types.add(new TypeUse(dt.getPathName(), dt.getName(), pages));
            }
        }
        return new FunctionInsight(fn(function), map.pagesFor(function.getEntryPoint()),
                limit(documentedCallees), limit(documentedCallers), limit(undocumentedCallees), limit(types));
    }

    /** The data types in a function's signature and variables, with
     *  pointers, arrays and typedefs unwrapped (a typedef counts too). */
    public static Set<DataType> typesUsedBy(Function function) {
        Set<DataType> types = new LinkedHashSet<>();
        addType(function.getReturnType(), types);
        for (Variable v : function.getAllVariables()) {
            addType(v.getDataType(), types);
        }
        return types;
    }

    /** What a field or variable's type is made of: itself, with pointers,
     *  arrays and typedefs unwrapped (typedefs kept too). */
    public static Set<DataType> unwrap(DataType dt) {
        Set<DataType> types = new LinkedHashSet<>();
        addType(dt, types);
        return types;
    }

    private static void addType(DataType dt, Set<DataType> out) {
        for (int depth = 0; dt != null && depth < 8; depth++) {
            if (dt instanceof Pointer p) {
                dt = p.getDataType();
            } else if (dt instanceof Array a) {
                dt = a.getDataType();
            } else if (dt instanceof TypeDef t) {
                out.add(t);
                dt = t.getDataType();
            } else {
                out.add(dt);
                return;
            }
        }
    }

    /** The real function behind a call: thunks followed, externals and
     *  unresolvable thunks dropped. */
    public static Function resolve(Function f) {
        Function target = f.isThunk() ? f.getThunkedFunction(true) : f;
        return target == null || target.isExternal() ? null : target;
    }

    /** Ghidra gives sets in no order, and only the first few are shown: the
     *  same ones each time. */
    private static List<Function> inOrder(Set<Function> functions) {
        return functions.stream().sorted(Comparator.comparing(Function::getEntryPoint)).toList();
    }

    private static Discovery.Fn fn(Function f) {
        return new Discovery.Fn(f.getEntryPoint(), f.getName(true));
    }

    private static <T> List<T> limit(List<T> list) {
        return List.copyOf(list.subList(0, Math.min(list.size(), LIST_LIMIT)));
    }
}
