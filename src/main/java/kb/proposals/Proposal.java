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
package kb.proposals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * A change an AI agent would like to make, for a person to decide on.
 *
 * @param agent what the agent calls itself; nobody has checked that
 * @param evidence what it says to look at, as links ({@code [[function:main]]})
 * @param target the id of the page or subsystem it's about; for a new one, the
 *        id it will get, so that others can already refer to it
 * @param title the page's or subsystem's name
 * @param parent a new page's parent, by id; "" for the top
 * @param text a new page's text; what an edit adds at the end; a new
 *        subsystem's description
 * @param status the status to give the page, as {@code in-progress}; or ""
 * @param note why it was rejected; or ""
 */
public record Proposal(String id, Kind kind, String agent, long at, String reason, List<String> evidence,
        String target, String title, String parent, String text, List<Edit> edits, List<String> addTags,
        List<String> removeTags, String status, List<Member> members, State state, long decidedAt, String note) {

    public enum Kind {
        PAGE, EDIT, SUBSYSTEM
    }

    public enum State {
        WAITING, ACCEPTED, EDITED, REJECTED, WITHDRAWN
    }

    /** Text that's in the page exactly once, and what to put there. */
    public record Edit(String find, String replace) {
    }

    private static final int FORMAT = 1;

    public Proposal {
        evidence = List.copyOf(evidence);
        edits = List.copyOf(edits);
        addTags = List.copyOf(addTags);
        removeTags = List.copyOf(removeTags);
        members = List.copyOf(members);
    }

    public static Proposal page(String agent, String reason, List<String> evidence, String title, String parent,
            String text, List<String> tags, String status) {
        return made(Kind.PAGE, agent, reason, evidence, UUID.randomUUID().toString(), title, parent, text, List.of(),
                tags, List.of(), status, List.of());
    }

    public static Proposal edit(String agent, String reason, List<String> evidence, String pageId, String title,
            List<Edit> edits, String append, List<String> addTags, List<String> removeTags, String status) {
        return made(Kind.EDIT, agent, reason, evidence, pageId, title, "", append, edits, addTags, removeTags, status,
                List.of());
    }

    /** @param id the subsystem's; null for a new one */
    public static Proposal subsystem(String agent, String reason, List<String> evidence, String id, String name,
            String description, List<Member> members) {
        return made(Kind.SUBSYSTEM, agent, reason, evidence, id == null ? UUID.randomUUID().toString() : id, name, "",
                description, List.of(), List.of(), List.of(), "", members);
    }

    private static Proposal made(Kind kind, String agent, String reason, List<String> evidence, String target,
            String title, String parent, String text, List<Edit> edits, List<String> addTags,
            List<String> removeTags, String status, List<Member> members) {
        return new Proposal(UUID.randomUUID().toString().substring(0, 8), kind, agent, System.currentTimeMillis(),
                reason, evidence, target, title, parent == null ? "" : parent, text == null ? "" : text, edits,
                addTags, removeTags, status == null ? "" : status, members, State.WAITING, 0, "");
    }

    public boolean isWaiting() {
        return state == State.WAITING;
    }

    Proposal decided(State now, String why) {
        return new Proposal(id, kind, agent, at, reason, evidence, target, title, parent, text, edits, addTags,
                removeTags, status, members, now, now == State.WAITING ? 0 : System.currentTimeMillis(),
                why == null ? "" : why);
    }

    /** Whether both ask for the same change, whatever their reasons. */
    boolean sameAs(Proposal o) {
        boolean sameTarget = kind == Kind.EDIT ? target.equals(o.target) : title.equalsIgnoreCase(o.title);
        return kind == o.kind && sameTarget && parent.equals(o.parent) && text.equals(o.text)
                && edits.equals(o.edits) && addTags.equals(o.addTags) && removeTags.equals(o.removeTags)
                && status.equals(o.status) && members.equals(o.members);
    }

    /** How much of the person's time and disk it asks for. */
    int length() {
        int n = title.length() + reason.length() + text.length();
        for (Edit e : edits) {
            n += e.find().length() + e.replace().length();
        }
        for (String s : evidence) {
            n += s.length();
        }
        return n;
    }

    // -- stored form

    String toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("format", FORMAT);
        o.addProperty("kind", kind.name());
        o.addProperty("agent", agent);
        o.addProperty("at", at);
        o.addProperty("reason", reason);
        o.add("evidence", array(evidence));
        o.addProperty("target", target);
        o.addProperty("title", title);
        o.addProperty("parent", parent);
        o.addProperty("text", text);
        JsonArray changes = new JsonArray();
        for (Edit e : edits) {
            JsonObject c = new JsonObject();
            c.addProperty("find", e.find());
            c.addProperty("replace", e.replace());
            changes.add(c);
        }
        o.add("edits", changes);
        o.add("addTags", array(addTags));
        o.add("removeTags", array(removeTags));
        o.addProperty("status", status);
        JsonArray added = new JsonArray();
        for (Member m : members) {
            JsonObject c = new JsonObject();
            c.addProperty("kind", m.kind().name());
            c.addProperty("target", m.target());
            c.addProperty("name", m.name());
            added.add(c);
        }
        o.add("members", added);
        o.addProperty("state", state.name());
        o.addProperty("decidedAt", decidedAt);
        o.addProperty("note", note);
        return o.toString();
    }

    /** Null if it's damaged, or from a later GhidraKB. */
    static Proposal fromJson(String id, String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            if (o.get("format").getAsInt() != FORMAT) {
                return null;
            }
            return new Proposal(id, Kind.valueOf(text(o, "kind")), text(o, "agent"), o.get("at").getAsLong(),
                    text(o, "reason"), list(o, "evidence", JsonElement::getAsString), text(o, "target"),
                    text(o, "title"), text(o, "parent"), text(o, "text"),
                    list(o, "edits", e -> new Edit(text(e.getAsJsonObject(), "find"),
                            text(e.getAsJsonObject(), "replace"))),
                    list(o, "addTags", JsonElement::getAsString), list(o, "removeTags", JsonElement::getAsString),
                    text(o, "status"),
                    list(o, "members", e -> new Member(MemberKind.valueOf(text(e.getAsJsonObject(), "kind")),
                            text(e.getAsJsonObject(), "target"), text(e.getAsJsonObject(), "name"))),
                    State.valueOf(text(o, "state")), o.get("decidedAt").getAsLong(), text(o, "note"));
        } catch (JsonParseException | IllegalStateException | IllegalArgumentException | NullPointerException
                | UnsupportedOperationException e) {
            return null;
        }
    }

    private static JsonArray array(List<String> strings) {
        JsonArray a = new JsonArray();
        strings.forEach(a::add);
        return a;
    }

    private static String text(JsonObject o, String key) {
        return o.get(key).getAsString();
    }

    private static <T> List<T> list(JsonObject o, String key, Function<JsonElement, T> read) {
        List<T> result = new ArrayList<>();
        o.getAsJsonArray(key).forEach(e -> result.add(read.apply(e)));
        return result;
    }
}
