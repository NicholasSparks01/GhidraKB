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
package kb.storage;

import kb.model.KbPage;
import kb.model.KbReference;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure (Program-free) serialization for a {@link KbPage} to and from the
 * single NUL-joined option value that {@link KbPageStore} persists. Kept
 * separate from KbPageStore precisely because it has no Ghidra dependency:
 * every corruption-critical byte-layout decision lives here where it can be
 * unit tested directly against arbitrary content, with no Program stand-in.
 *
 * WIRE FORMAT (one option value per page):
 *   title \0 parentId \0 sortOrder \0 createdAt \0 lastModifiedAt \0
 *   lastModifiedBy \0 tags \0 markdownBody
 *
 * markdownBody is always the last field, so it may safely contain its own
 * NUL bytes without corrupting the fields before it -- decode() splits with
 * a field-count limit that leaves the tail intact. tags is a comma-joined
 * list (commas are forbidden in tags, so no escaping is needed).
 *
 * THE ONE INVARIANT THAT KEEPS decode() ALIGNED: every field *before* the
 * body must contain exactly zero NUL bytes, otherwise decode() would see too
 * many separators and shift every subsequent field. {@link #sanitizeField}
 * enforces this on encode by stripping control characters from the leading
 * fields; in normal use none ever contains a NUL (titles come from text
 * dialogs or filenames, the rest are machine-generated), but encoding it as
 * an enforced invariant means a hostile or corrupt input can never desync
 * the decoder.
 */
public final class KbPageCodec {

    static final char SEP = '\0';
    static final int FIELD_COUNT = 8;
    // Pre-tags layout (title/parentId/sortOrder/createdAt/lastModifiedAt/
    // lastModifiedBy/body): kept so pages saved by older versions of this
    // plugin still load their structured fields instead of falling all the
    // way back to "treat the whole value as the body".
    static final int LEGACY_FIELD_COUNT_NO_TAGS = 7;

    private static final Pattern KB_LINK =
            Pattern.compile("\\[\\[(\\w+):([^|\\]]+)(?:\\|([^\\]]+))?]]");

    private KbPageCodec() {
    }

    /**
     * Packs every field of a page into one NUL-joined value. markdownBody is
     * last so it can contain arbitrary text, including its own NUL bytes,
     * without disturbing the fields before it.
     */
    public static String encode(KbPage page) {
        String title = sanitizeField(page.getTitle());
        String parentId = sanitizeField(page.getParentId());
        String lastModifiedBy = sanitizeField(
                page.getLastModifiedBy() == null ? "unknown" : page.getLastModifiedBy());
        String tags = sanitizeField(String.join(",", page.getTags()));
        String body = page.getMarkdownBody() == null ? "" : page.getMarkdownBody();
        return String.join(String.valueOf(SEP), title, parentId,
                Integer.toString(page.getSortOrder()),
                Long.toString(page.getCreatedAt()),
                Long.toString(page.getLastModifiedAt()),
                lastModifiedBy, tags, body);
    }

    /**
     * Unpacks an {@link #encode} value back into the page's fields. Tries the
     * current field count first, then the pre-tags layout (so existing pages
     * don't lose their structured fields just because tags didn't exist when
     * they were saved), and only falls all the way back to treating the whole
     * value as the markdown body if neither matches -- i.e. data from before
     * any of this bundling existed.
     */
    public static void decode(KbPage page, String encoded) {
        String[] parts = encoded.split(String.valueOf(SEP), FIELD_COUNT);
        if (parts.length == FIELD_COUNT) {
            page.setTitle(parts[0]);
            page.setParentId(parts[1]);
            page.setSortOrder(parseIntSafe(parts[2]));
            page.setCreatedAt(parseLongSafe(parts[3]));
            page.setLastModifiedAt(parseLongSafe(parts[4]));
            page.setLastModifiedBy(parts[5]);
            page.setTags(parseTags(parts[6]));
            page.setMarkdownBody(parts[7]);
            return;
        }

        String[] legacyParts = encoded.split(String.valueOf(SEP), LEGACY_FIELD_COUNT_NO_TAGS);
        if (legacyParts.length == LEGACY_FIELD_COUNT_NO_TAGS) {
            page.setTitle(legacyParts[0]);
            page.setParentId(legacyParts[1]);
            page.setSortOrder(parseIntSafe(legacyParts[2]));
            page.setCreatedAt(parseLongSafe(legacyParts[3]));
            page.setLastModifiedAt(parseLongSafe(legacyParts[4]));
            page.setLastModifiedBy(legacyParts[5]);
            page.setTags(List.of());
            page.setMarkdownBody(legacyParts[6]);
            return;
        }

        page.setTitle("Untitled");
        page.setParentId("");
        page.setSortOrder(0);
        page.setCreatedAt(0L);
        page.setLastModifiedAt(0L);
        page.setLastModifiedBy("unknown");
        page.setTags(List.of());
        page.setMarkdownBody(encoded);
    }

    /**
     * Scans a page's markdown body for {@code [[type:target|label]]} kb-link
     * syntax and populates its in-memory reference list. References are not
     * stored separately -- they're derived from the body text every load, so
     * the markdown stays the single source of truth and never gets out of
     * sync. Unknown ref types are ignored (they render as plain text).
     */
    public static void extractReferences(KbPage page) {
        String body = page.getMarkdownBody();
        if (body == null || body.isEmpty()) {
            return;
        }
        Matcher m = KB_LINK.matcher(body);
        while (m.find()) {
            String typeStr = m.group(1).toUpperCase();
            String target = m.group(2).trim();
            String label = m.group(3);
            try {
                KbReference.Type type = KbReference.Type.valueOf(typeStr);
                page.addReference(new KbReference(type, target, label));
            } catch (IllegalArgumentException ex) {
                // Unknown ref type in user-typed markdown; ignore silently.
            }
        }
    }

    /**
     * Guarantees a leading (non-body) field carries no NUL byte -- the field
     * separator -- and no other control characters that would be meaningless
     * in a title/id/tag anyway. Null becomes empty. This is what makes the
     * NUL-join format unable to desync the decoder regardless of input.
     */
    static String sanitizeField(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            // Drop C0 control chars (incl. NUL); keep tab as a space so
            // whitespace in a title survives in a harmless form.
            if (c == '\t') {
                sb.append(' ');
            } else if (c >= 0x20) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static List<String> parseTags(String csv) {
        if (csv == null || csv.isEmpty()) {
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        for (String tag : csv.split(",")) {
            String trimmed = tag.trim();
            if (!trimmed.isEmpty()) {
                tags.add(trimmed);
            }
        }
        return tags;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }
}
