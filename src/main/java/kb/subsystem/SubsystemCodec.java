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

import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;
import kb.subsystem.Subsystem.Position;

import java.util.ArrayList;
import java.util.List;

/**
 * A subsystem as the text stored in the Program: one {@code key value}
 * line per field and per member, tabs between a member's parts.
 * Backslash, tab and line breaks in a value are escaped. Lines with a key
 * this version doesn't know are kept as they are, so later versions can add
 * some.
 */
public final class SubsystemCodec {

    private SubsystemCodec() {
    }

    public static String encode(Subsystem s) {
        StringBuilder out = new StringBuilder();
        line(out, "name", s.name());
        line(out, "description", s.description());
        line(out, "color", Integer.toString(s.color()));
        if (!s.pageId().isEmpty()) {
            line(out, "page", s.pageId());
        }
        if (s.position() != null) {
            line(out, "at", s.position().x() + "," + s.position().y());
        }
        for (Member m : s.members()) {
            out.append(m.kind() == MemberKind.FUNCTION ? "function " : "datatype ").append(escape(m.target()))
                    .append('\t').append(escape(m.name())).append('\n');
        }
        s.unknown().forEach(l -> out.append(l).append('\n'));
        return out.toString();
    }

    public static Subsystem decode(String id, String text) {
        String name = "";
        String description = "";
        String page = "";
        int color = 0;
        Position position = null;
        List<Member> members = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (String line : text == null ? new String[0] : text.split("\n")) {
            int space = line.indexOf(' ');
            if (space < 0) {
                if (!line.isEmpty()) {
                    unknown.add(line);
                }
                continue;
            }
            String value = line.substring(space + 1);
            switch (line.substring(0, space)) {
                case "name" -> name = unescape(value);
                case "description" -> description = unescape(value);
                case "color" -> color = number(value, 0);
                case "page" -> page = unescape(value);
                case "at" -> {
                    String[] xy = value.split(",");
                    position = xy.length == 2 ? new Position(number(xy[0], 0), number(xy[1], 0)) : null;
                }
                case "function" -> members.add(member(MemberKind.FUNCTION, value));
                case "datatype" -> members.add(member(MemberKind.DATATYPE, value));
                default -> unknown.add(line);
            }
        }
        return new Subsystem(id, name, description, color, page, position, members, unknown);
    }

    private static Member member(MemberKind kind, String value) {
        String[] parts = value.split("\t", 2);
        return new Member(kind, unescape(parts[0]), parts.length > 1 ? unescape(parts[1]) : "");
    }

    private static void line(StringBuilder out, String key, String value) {
        out.append(key).append(' ').append(escape(value)).append('\n');
    }

    private static int number(String s, int otherwise) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\r", "").replace("\n", "\\n");
    }

    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char next = s.charAt(++i);
                out.append(next == 't' ? '\t' : next == 'n' ? '\n' : next);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
