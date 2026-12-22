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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The text logic behind {@code [[} completion in the page editor: working
 * out what's being typed at the caret, ranking suggestions, and the edit
 * that accepting one makes. Swing- and Program-free, so it's unit tested
 * directly; the popup ({@code kb.ui.LinkCompletionPopup}) and the
 * suggestion lists ({@link LinkSuggestions}) sit on top.
 */
public final class LinkCompletion {

    private LinkCompletion() {
    }

    /**
     * What the caret is in the middle of typing.
     *
     * @param type null while typing the link type ("[[fun"), else the type
     *        whose target is being typed ("[[function:par")
     * @param query the text typed so far for that part
     * @param replaceStart start of the text an accepted suggestion replaces
     * @param replaceEnd end of it: the caret, extended over the rest of an
     *        existing target (so editing a link's target replaces all of it)
     */
    public record Context(KbReference.Type type, String query, int replaceStart, int replaceEnd) {
    }

    /** Link types that only make sense as embeds. */
    static final Set<String> EMBED_TAGS = Set.of("decompile", "disasm", "struct");

    /** A suggestion: matched on {@code key}, inserts {@code insert}, and
     *  shows {@code detail} beside it (e.g. an address). */
    public record Candidate(String key, String insert, String detail) {
    }

    /** The edit an accepted suggestion makes. {@code continueCompleting}
     *  means the popup should immediately offer the next part (after a
     *  type was picked, its targets). */
    public record Edit(int start, int end, String replacement, int caretAfter, boolean continueCompleting) {
    }

    /** The completion context at the caret, or null if the caret isn't in
     *  an unfinished kb-link's type or target on this line. */
    public static Context at(String text, int caret) {
        if (text == null || caret < 2 || caret > text.length()) {
            return null;
        }
        int lineStart = text.lastIndexOf('\n', caret - 1) + 1;
        int open = text.lastIndexOf("[[", caret - 2);
        if (open < lineStart) {
            return null;
        }
        String typed = text.substring(open + 2, caret);
        if (typed.contains("]]") || typed.contains("[") || typed.indexOf('|') >= 0) {
            return null; // the link is closed, or the caret is in its label
        }
        int colon = typed.indexOf(':');
        if (colon < 0) {
            if (!typed.chars().allMatch(Character::isLetter)) {
                return null;
            }
            return new Context(null, typed, open + 2, caret);
        }
        KbReference.Type type = KbReference.typeOf(typed.substring(0, colon), typed.substring(colon + 1));
        if (type == null) {
            return null;
        }
        return new Context(type, typed.substring(colon + 1), open + 2 + colon + 1, targetEnd(text, caret));
    }

    /** Where the target being edited ends: at the link's '|' or ']]' if the
     *  link is closed later on this line (so the rest of an existing target
     *  is replaced too), else at the caret (a new link: nothing after the
     *  caret belongs to it). */
    private static int targetEnd(String text, int caret) {
        for (int i = caret; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '|' || ch == ']') {
                return i;
            }
            if (ch == '\n' || text.startsWith("[[", i)) {
                break;
            }
        }
        return caret;
    }

    /** The edit accepting {@code insert} in this context makes: a type
     *  becomes "type:" (and completion continues with its targets); a
     *  target is put in place, and the link closed with "]]" unless it
     *  already is, leaving the caret after the link. */
    public static Edit accept(String text, Context ctx, String insert) {
        if (ctx.type() == null) {
            String replacement = insert.toLowerCase(Locale.ROOT) + ":";
            int start = ctx.replaceStart();
            int end = ctx.replaceEnd();
            if (EMBED_TAGS.contains(insert.toLowerCase(Locale.ROOT))
                    && (start < 3 || text.charAt(start - 3) != '!')) {
                // An embed is written ![[...]]: put the "!" in too.
                replacement = "![[" + replacement;
                start -= 2;
            }
            // Replacing "fun" in "[[fun:..." keeps the existing colon.
            if (end < text.length() && text.charAt(end) == ':') {
                end++;
            }
            return new Edit(start, end, replacement, start + replacement.length(), true);
        }
        int end = ctx.replaceEnd();
        if (text.startsWith("]]", end)) {
            return new Edit(ctx.replaceStart(), end, insert, ctx.replaceStart() + insert.length() + 2, false);
        }
        if (text.startsWith("|", end)) {
            return new Edit(ctx.replaceStart(), end, insert, ctx.replaceStart() + insert.length(), false);
        }
        String replacement = insert + "]]";
        return new Edit(ctx.replaceStart(), end, replacement, ctx.replaceStart() + replacement.length(), false);
    }

    /**
     * The best {@code limit} candidates for a query, case-insensitively:
     * exact key matches, then keys starting with the query, then keys with
     * a word starting with it (after '_', ':', '/', '.', space or a
     * lower-to-upper case change), then keys merely containing it. Shorter
     * keys first within a tier, then alphabetical. An empty query keeps
     * every candidate, in that order.
     */
    public static List<Candidate> rank(Collection<Candidate> candidates, String query, int limit) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Scored> scored = new ArrayList<>();
        for (Candidate c : candidates) {
            int tier = tier(c.key(), q);
            if (tier >= 0) {
                scored.add(new Scored(c, tier));
            }
        }
        scored.sort(Comparator.comparingInt(Scored::tier)
                .thenComparingInt(s -> s.candidate().key().length())
                .thenComparing(s -> s.candidate().key(), String.CASE_INSENSITIVE_ORDER));
        List<Candidate> result = new ArrayList<>();
        for (int i = 0; i < scored.size() && result.size() < limit; i++) {
            Candidate c = scored.get(i).candidate();
            if (result.stream().noneMatch(r -> r.insert().equals(c.insert()))) {
                result.add(c);
            }
        }
        return result;
    }

    private record Scored(Candidate candidate, int tier) {
    }

    /** 0 exact, 1 prefix, 2 word start, 3 contains, -1 no match. */
    private static int tier(String key, String q) {
        if (key == null) {
            return -1;
        }
        if (q.isEmpty()) {
            return 1;
        }
        String k = key.toLowerCase(Locale.ROOT);
        if (k.equals(q)) {
            return 0;
        }
        if (k.startsWith(q)) {
            return 1;
        }
        int i = k.indexOf(q);
        if (i < 0) {
            return -1;
        }
        for (; i >= 0; i = k.indexOf(q, i + 1)) {
            if (isWordStart(key, i)) {
                return 2;
            }
        }
        return 3;
    }

    private static boolean isWordStart(String key, int i) {
        char prev = key.charAt(i - 1);
        return "_:/. -".indexOf(prev) >= 0
                || (Character.isLowerCase(prev) && Character.isUpperCase(key.charAt(i)));
    }
}
