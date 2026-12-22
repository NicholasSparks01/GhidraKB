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

import ghidra.framework.options.Options;
import ghidra.program.model.listing.Program;
import kb.links.LinkRewriter;
import kb.model.KbReference;
import kb.storage.StorageFormat;
import kb.storage.Transactions;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;
import kb.subsystem.Subsystem.Position;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Loads and changes a program's subsystems. Each is one Program option,
 * like a page (see kb.storage.KbPageStore for why): shared through
 * versioning, merged one by one, and every change here is one undo step.
 */
public final class SubsystemService {

    private static final String OPTIONS_CATEGORY = "Knowledge Base";
    private static final String KEY_PREFIX = "kb.subsystem.";

    private final Program program;

    public SubsystemService(Program program) {
        this.program = program;
    }

    /** Every subsystem, by name. */
    public List<Subsystem> loadAll() {
        Options options = program.getOptions(OPTIONS_CATEGORY);
        List<Subsystem> result = new ArrayList<>();
        for (String key : options.getOptionNames()) {
            String text = key.startsWith(KEY_PREFIX) ? options.getString(key, "") : null;
            if (text != null && !StorageFormat.isNewer(text)) {
                result.add(SubsystemCodec.decode(key.substring(KEY_PREFIX.length()), text));
            }
        }
        result.sort(Comparator.comparing(Subsystem::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Subsystem::id));
        return result;
    }

    public Subsystem load(String id) {
        Options options = program.getOptions(OPTIONS_CATEGORY);
        // Asking for an option that isn't there would make Ghidra list it.
        String text = options.contains(KEY_PREFIX + id) ? options.getString(KEY_PREFIX + id, "") : null;
        return text == null || StorageFormat.isNewer(text) ? null : SubsystemCodec.decode(id, text);
    }

    public void create(Subsystem s) {
        Transactions.run(program, "Create subsystem", () -> store(s));
    }

    public void delete(String id) {
        Transactions.run(program, "Delete subsystem",
                () -> program.getOptions(OPTIONS_CATEGORY).removeOption(KEY_PREFIX + id));
    }

    public void editDetails(String id, String name, String description, int color) {
        change(id, "Edit subsystem", s -> s.withDetails(name, description, color));
    }

    public void setPage(String id, String pageId) {
        change(id, "Link subsystem page", s -> s.withPage(pageId));
    }

    public void addMembers(String id, List<Member> members) {
        change(id, "Add to subsystem", s -> s.adding(members));
    }

    public void removeMember(String id, Member member) {
        change(id, "Remove from subsystem", s -> s.removing(member));
    }

    /** Takes a member out of one subsystem and puts it in another. */
    public void moveMember(String fromId, String toId, Member member) {
        Subsystem from = load(fromId);
        Subsystem to = load(toId);
        if (from == null || to == null || fromId.equals(toId)) {
            return;
        }
        Transactions.run(program, "Move to subsystem", () -> {
            store(to.adding(List.of(member)));
            store(from.removing(member));
        });
    }

    /** Puts boxes where they were dragged to; a null position gives the
     *  box back to automatic placement. */
    public void setPositions(Map<String, Position> positions) {
        changeAll("Arrange subsystem map",
                s -> positions.containsKey(s.id()) ? s.withPosition(positions.get(s.id())) : s);
    }

    /** Follows data types renamed or moved in the Program. (Functions need
     *  nothing: they're kept by address.) Returns whether anything changed. */
    public boolean retarget(List<LinkRewriter.Retarget> retargets) {
        return changeAll("Update subsystems after rename", s -> s.withMembers(
                s.members().stream().map(m -> renamed(m, retargets)).toList()));
    }

    private static Member renamed(Member m, List<LinkRewriter.Retarget> retargets) {
        Member result = m;
        for (LinkRewriter.Retarget r : retargets) {
            if (m.kind() == MemberKind.DATATYPE && r.type() == KbReference.Type.DATATYPE) {
                String path = r.newTarget().apply(result.target());
                if (path != null) {
                    result = new Member(m.kind(), path, path.substring(path.lastIndexOf('/') + 1));
                }
            }
        }
        return result;
    }

    private void change(String id, String what, UnaryOperator<Subsystem> change) {
        Subsystem before = load(id);
        if (before == null) {
            return;
        }
        Subsystem after = change.apply(before);
        if (!after.equals(before)) {
            Transactions.run(program, what, () -> store(after));
        }
    }

    private boolean changeAll(String what, UnaryOperator<Subsystem> change) {
        List<Subsystem> changed = new ArrayList<>();
        for (Subsystem s : loadAll()) {
            Subsystem after = change.apply(s);
            if (!after.equals(s)) {
                changed.add(after);
            }
        }
        if (!changed.isEmpty()) {
            Transactions.run(program, what, () -> changed.forEach(this::store));
        }
        return !changed.isEmpty();
    }

    private void store(Subsystem s) {
        program.getOptions(OPTIONS_CATEGORY).setString(KEY_PREFIX + s.id(), SubsystemCodec.encode(s));
    }
}
