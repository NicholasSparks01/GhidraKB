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
import kb.model.KbPage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which functions and data types the Knowledge Base covers: a function is
 * <i>documented</i> by a page linking the whole function (a function link,
 * or a symbol link naming it) and <i>mentioned</i> by one linking an
 * address inside it. Built by {@link KnowledgeMapBuilder}; read-only after.
 */
public final class KnowledgeMap {

    private final Map<Address, Set<KbPage>> documented = new HashMap<>();
    private final Map<Address, Set<KbPage>> mentioned = new HashMap<>();
    private final Map<String, Set<KbPage>> types = new HashMap<>();

    public void documentFunction(Address entry, KbPage page) {
        documented.computeIfAbsent(entry, e -> new LinkedHashSet<>()).add(page);
    }

    public void mentionInFunction(Address entry, KbPage page) {
        mentioned.computeIfAbsent(entry, e -> new LinkedHashSet<>()).add(page);
    }

    public void documentType(String path, KbPage page) {
        types.computeIfAbsent(path, p -> new LinkedHashSet<>()).add(page);
    }

    /** True if any page links the function or an address in it. */
    public boolean hasPages(Address entry) {
        return documented.containsKey(entry) || mentioned.containsKey(entry);
    }

    /** True if a page links the function as a whole. */
    public boolean isDocumented(Address entry) {
        return documented.containsKey(entry);
    }

    /** Pages about the function: those linking it as a whole first, then
     *  those linking an address in it. */
    public List<KbPage> pagesFor(Address entry) {
        Set<KbPage> result = new LinkedHashSet<>(documented.getOrDefault(entry, Set.of()));
        result.addAll(mentioned.getOrDefault(entry, Set.of()));
        return new ArrayList<>(result);
    }

    /** Entry points of every function with at least one page. */
    public Set<Address> functionsWithPages() {
        Set<Address> all = new HashSet<>(documented.keySet());
        all.addAll(mentioned.keySet());
        return Collections.unmodifiableSet(all);
    }

    public List<KbPage> pagesForType(String path) {
        return new ArrayList<>(types.getOrDefault(path, Set.of()));
    }

    public Set<String> documentedTypes() {
        return Collections.unmodifiableSet(types.keySet());
    }
}
