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
package kb.api;

import java.util.List;
import java.util.Objects;

import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import kb.subsystem.MemberTargets;

/** A group of functions and data types, as it was when it was read: see
 *  {@link KnowledgeBase#subsystems}. */
public final class Subsystem {

    private final kb.subsystem.Subsystem subsystem;
    private final List<Function> functions;
    private final List<DataType> dataTypes;

    Subsystem(Program program, kb.subsystem.Subsystem s) {
        subsystem = s;
        functions = s.members().stream().map(m -> MemberTargets.function(program, m)).filter(Objects::nonNull)
                .toList();
        dataTypes = s.members().stream().map(m -> MemberTargets.dataType(program, m)).filter(Objects::nonNull)
                .toList();
    }

    public String id() {
        return subsystem.id();
    }

    public String name() {
        return subsystem.name();
    }

    public String description() {
        return subsystem.description();
    }

    /** The id of the page about it; null if there's none. */
    public String pageId() {
        return subsystem.pageId().isEmpty() ? null : subsystem.pageId();
    }

    /** Its functions, without any that are gone from the program. */
    public List<Function> functions() {
        return functions;
    }

    /** Its data types, without any that are gone from the program. */
    public List<DataType> dataTypes() {
        return dataTypes;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Subsystem other && other.id().equals(id());
    }

    @Override
    public int hashCode() {
        return id().hashCode();
    }

    @Override
    public String toString() {
        return name();
    }
}
