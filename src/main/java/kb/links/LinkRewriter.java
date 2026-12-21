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
package kb.links;

import kb.model.KbReference;

import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites kb-link targets inside page markdown -- the text half of keeping
 * links working when what they point at is renamed. Only the target
 * changes: the link's type tag (as typed), its label and everything around
 * it are kept byte for byte. Pure, so it's unit tested directly.
 */
public final class LinkRewriter {

    // Same shape the page codec parses links with.
    private static final Pattern KB_LINK =
            Pattern.compile("\\[\\[(\\w+):([^|\\]]+)(\\|[^\\]]+)?]]");

    /** One change to apply: links of this type whose target maps to a
     *  non-null value get that value as their new target. */
    public record Retarget(KbReference.Type type, UnaryOperator<String> newTarget) {

        /** Exact rename: target "old" (ignoring surrounding spaces) becomes "new". */
        public static Retarget rename(KbReference.Type type, String oldTarget, String newTarget) {
            return new Retarget(type, t -> t.trim().equals(oldTarget) ? newTarget : null);
        }

        /** Data type category rename/move: every type path under
         *  {@code oldCategory} moves under {@code newCategory}. Paths are
         *  "/A/B" style; the root category can't be renamed. */
        public static Retarget movePathPrefix(String oldCategory, String newCategory) {
            String oldPrefix = oldCategory.endsWith("/") ? oldCategory : oldCategory + "/";
            String newPrefix = newCategory.endsWith("/") ? newCategory : newCategory + "/";
            return new Retarget(KbReference.Type.DATATYPE,
                    t -> t.trim().startsWith(oldPrefix) ? newPrefix + t.trim().substring(oldPrefix.length()) : null);
        }
    }

    private LinkRewriter() {
    }

    /** Applies every retarget, in order, to each link in the markdown.
     *  Returns the input string itself when nothing changed. */
    public static String rewrite(String markdown, List<Retarget> retargets) {
        if (markdown == null || markdown.isEmpty() || retargets.isEmpty()) {
            return markdown;
        }
        Matcher m = KB_LINK.matcher(markdown);
        StringBuilder out = null;
        int last = 0;
        while (m.find()) {
            KbReference.Type type = typeOf(m.group(1));
            if (type == null) {
                continue;
            }
            String target = m.group(2);
            String rewritten = target;
            for (Retarget r : retargets) {
                if (r.type() == type) {
                    String next = r.newTarget().apply(rewritten);
                    if (next != null && isSafeTarget(next)) {
                        rewritten = next;
                    }
                }
            }
            if (rewritten.equals(target)) {
                continue;
            }
            if (out == null) {
                out = new StringBuilder(markdown.length() + 16);
            }
            out.append(markdown, last, m.start(2)).append(rewritten);
            last = m.end(2);
        }
        if (out == null) {
            return markdown;
        }
        return out.append(markdown, last, markdown.length()).toString();
    }

    /** A target that would end the link early (or start a label) can't be
     *  written into one; such a link is left alone (and shows as broken). */
    private static boolean isSafeTarget(String target) {
        return !target.isBlank() && target.indexOf('|') < 0 && target.indexOf(']') < 0
                && target.indexOf('\n') < 0;
    }

    private static KbReference.Type typeOf(String tag) {
        try {
            return KbReference.Type.valueOf(tag.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
