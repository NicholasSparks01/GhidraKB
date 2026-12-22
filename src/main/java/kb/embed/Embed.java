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
package kb.embed;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An embed: a piece of the program shown inside a page, written on a line of
 * its own as {@code ![[decompile:parse_header]]}, {@code ![[disasm:00401000]]}
 * or {@code ![[struct:/Boot/FwHeader]]}, optionally with how many lines to
 * show ({@code ![[disasm:00401000|40]]}). Only this text is stored; what it
 * shows is read from the program each time.
 *
 * @param limit the most lines to show, or 0 for the usual number
 */
public record Embed(Kind kind, String target, int limit) {

    public enum Kind {
        /** A function's C code. */
        DECOMPILE,
        /** A function's instructions, or those from an address on. */
        DISASM,
        /** A data type's fields (or an enum's values). */
        STRUCT;

        /** As written: "decompile". */
        public String tag() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The most lines any embed shows. */
    public static final int MAX_LINES = 2000;

    private static final Pattern LINE =
            Pattern.compile("^\\s*!\\[\\[(\\w+):([^|\\]]+)(?:\\|([^\\]]*))?]]\\s*$");

    /** The embed this line is, or null if it's anything else (including a
     *  line with other text on it). */
    public static Embed parse(String line) {
        if (line.indexOf("![[") < 0) {
            return null;
        }
        Matcher m = LINE.matcher(line);
        if (!m.matches()) {
            return null;
        }
        Kind kind = kindOf(m.group(1));
        String target = m.group(2).trim();
        if (kind == null || target.isEmpty()) {
            return null;
        }
        int limit = 0;
        String option = m.group(3) == null ? "" : m.group(3).trim();
        if (option.matches("\\d{1,6}")) {
            limit = Math.min(MAX_LINES, Integer.parseInt(option));
        }
        return new Embed(kind, target, limit);
    }

    /** The kind a tag names. An ordinary link's tag works too, so putting
     *  "!" before a link embeds what it points at. */
    public static Kind kindOf(String tag) {
        return switch (tag.toLowerCase(Locale.ROOT)) {
            case "decompile", "function" -> Kind.DECOMPILE;
            case "disasm", "address", "symbol" -> Kind.DISASM;
            case "struct", "datatype" -> Kind.STRUCT;
            default -> null;
        };
    }
}
