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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * An analyst's grouping of functions and data types by what they're for
 * ("Firmware update", "Serial protocol"). A function can be in more than
 * one. Immutable: each {@code with} method returns a changed copy.
 *
 * @param color which of the map's colors it has
 * @param pageId the page written about it, or ""
 * @param position where an analyst put it on the map; null to let the
 *        map place it
 * @param unknown stored lines this version doesn't know, from a later one
 */
public record Subsystem(String id, String name, String description, int color, String pageId,
        Position position, List<Member> members, List<String> unknown) {

    /** The middle of the top edge of its box on the map (so a box that
     *  grows, grows downwards). */
    public record Position(int x, int y) {
    }

    public enum MemberKind {
        FUNCTION, DATATYPE
    }

    /**
     * A function or data type in a subsystem.
     *
     * @param target a function's entry point (see {@link MemberTargets}), a
     *        data type's path
     * @param name a function's name when it was added: how to find it again if
     *        it moved
     */
    public record Member(MemberKind kind, String target, String name) {

        /** Whether both are the same function or type, whatever its name was. */
        public boolean sameAs(Member other) {
            return kind == other.kind && target.equals(other.target);
        }
    }

    public Subsystem {
        name = name == null ? "" : name;
        description = description == null ? "" : description;
        pageId = pageId == null ? "" : pageId;
        members = List.copyOf(members);
        unknown = List.copyOf(unknown);
    }

    public Subsystem(String id, String name, String description, int color, String pageId, Position position,
            List<Member> members) {
        this(id, name, description, color, pageId, position, members, List.of());
    }

    public static Subsystem create(String name, String description, int color) {
        return new Subsystem(UUID.randomUUID().toString(), name, description, color, "", null, List.of());
    }

    public Subsystem withDetails(String newName, String newDescription, int newColor) {
        return new Subsystem(id, newName, newDescription, newColor, pageId, position, members, unknown);
    }

    public Subsystem withPage(String newPageId) {
        return new Subsystem(id, name, description, color, newPageId, position, members, unknown);
    }

    public Subsystem withPosition(Position newPosition) {
        return new Subsystem(id, name, description, color, pageId, newPosition, members, unknown);
    }

    public Subsystem withMembers(List<Member> newMembers) {
        return new Subsystem(id, name, description, color, pageId, position, newMembers, unknown);
    }

    public boolean has(Member member) {
        return members.stream().anyMatch(member::sameAs);
    }

    /** With these added after the ones it has; ones it has already are skipped. */
    public Subsystem adding(List<Member> added) {
        List<Member> all = new ArrayList<>(members);
        for (Member m : new LinkedHashSet<>(added)) {
            if (all.stream().noneMatch(m::sameAs)) {
                all.add(m);
            }
        }
        return all.size() == members.size() ? this : withMembers(all);
    }

    public Subsystem removing(Member member) {
        List<Member> rest = members.stream().filter(m -> !m.sameAs(member)).toList();
        return rest.size() == members.size() ? this : withMembers(rest);
    }

    public int count(MemberKind kind) {
        return (int) members.stream().filter(m -> m.kind() == kind).count();
    }
}
