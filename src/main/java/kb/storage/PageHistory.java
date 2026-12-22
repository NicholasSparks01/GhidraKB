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

import ghidra.framework.options.Options;
import ghidra.program.model.listing.Program;
import kb.model.KbPage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Earlier versions of each page, kept in the Program beside the pages.
 *
 * <p>Each version is an option of its own,
 * {@code kb.history.<page id>.<when>-<kind><id>}. Ghidra merges options one by
 * one, so the versions two people add never conflict and both are there after a
 * merge -- including the text of whoever's page wasn't kept. (See
 * {@link KbPageStore} about merging.)
 *
 * <p>There's one version per stretch of work, not per save:
 * <ul>
 * <li><b>s</b>, an editing session: its autosaves all rewrite one version;</li>
 * <li><b>q</b>, quick changes (a tag, a checkbox, a rename, a sync): one
 *     version for those that one person makes within ten minutes;</li>
 * <li><b>b</b>, what was there before, when no version has it yet: pages from
 *     before there was a history, or changed by a GhidraKB without one. Its key
 *     comes from its content, so two people who each start from the same page
 *     add the same version.</li>
 * </ul>
 * The newest version is therefore usually the page as it is now.
 *
 * <p>Everything here belongs in the transaction that changes the page, so that
 * undo takes both back. An instance reads which versions there are once, so use
 * a new one for each change.
 */
public final class PageHistory {

    /** How many versions of a page are kept. */
    public static final int KEPT = 20;

    static final String KEY_PREFIX = "kb.history.";
    static final long QUICK_MS = 10 * 60 * 1000L;

    /** What compressed versions start with; other values are from a later
     *  GhidraKB, and left alone. */
    private static final String PACKED = "1";

    /** A version of a page: the page as it was. */
    public record Version(String key, KbPage page) {

        public long when() {
            return page.getLastModifiedAt();
        }

        public String author() {
            return page.getLastModifiedBy();
        }

        /** Whether this is the page as it is now. */
        public boolean isCurrent(KbPage now) {
            return when() == now.getLastModifiedAt() && sameContent(page, now);
        }
    }

    private final Options options;
    private Map<String, List<String>> keys;

    public PageHistory(Program program) {
        this.options = program.getOptions(KbPageStore.OPTIONS_CATEGORY);
    }

    /** Names an editing session: pass it with each save that belongs to it. */
    public static String newSession() {
        return stamp(System.currentTimeMillis()) + "-s" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** A page's versions, newest first. Usually starts with the page as it is
     *  now (see {@link Version#isCurrent}). */
    public List<Version> versions(String pageId) {
        List<Version> result = new ArrayList<>();
        for (String key : keysOf(pageId)) {
            KbPage page = unpack(options.getString(key, ""));
            if (page != null) {
                page.setId(pageId);
                result.add(new Version(key, page));
            }
        }
        result.sort(Comparator.comparingLong(Version::when).thenComparing(Version::key).reversed());
        return result;
    }

    /**
     * Records a change to a page's title, tags or text. (Moving a page isn't
     * one.)
     *
     * @param before the page as it was stored
     * @param session the editing session this belongs to; null for a quick
     *        change
     */
    void record(KbPage before, KbPage after, String session) {
        if (sameContent(before, after)) {
            return;
        }
        String id = after.getId();
        if (session != null && options.getString(KEY_PREFIX + id + "." + session, null) != null) {
            put(id, session, after); // it has everything before it already
            return;
        }
        List<Version> have = new ArrayList<>(versions(id));
        if (!isBlank(before) && have.stream().noneMatch(v -> v.isCurrent(before))) {
            have.add(put(id, stamp(before.getLastModifiedAt()) + "-b" + contentId(before), before));
        }
        if (!isBlank(after) && have.stream().noneMatch(v -> v.isCurrent(after))) {
            String name = session != null ? session : quick(have, before, after);
            Version added = put(id, name, after);
            have.removeIf(v -> v.key().equals(added.key()));
            have.add(added);
        }
        // The two at hand stay, whatever their dates say (a synced file's can
        // be old).
        have.sort(Comparator.comparing((Version v) -> v.isCurrent(before) || v.isCurrent(after))
                .thenComparingLong(Version::when).reversed());
        for (Version old : have.subList(Math.min(KEPT, have.size()), have.size())) {
            options.removeOption(old.key());
            keysOf(id).remove(old.key());
        }
    }

    /** The last quick change's version, if this one follows on from it. */
    private static String quick(List<Version> have, KbPage before, KbPage after) {
        for (Version v : have) {
            String name = v.key().substring(v.key().lastIndexOf('.') + 1);
            int dash = name.indexOf('-');
            if (name.startsWith("-q", dash) && v.isCurrent(before) && after.getLastModifiedBy() != null
                    && after.getLastModifiedBy().equals(v.author())
                    && Math.abs(after.getLastModifiedAt() - Long.parseLong(name.substring(0, dash))) < QUICK_MS) {
                return name;
            }
        }
        return stamp(after.getLastModifiedAt()) + "-q" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Removes a page's whole history, with the page. */
    void delete(String pageId) {
        keysOf(pageId).forEach(options::removeOption);
        keys.remove(pageId);
    }

    private Version put(String pageId, String name, KbPage page) {
        String key = KEY_PREFIX + pageId + "." + name;
        options.setString(key, pack(page));
        List<String> known = keysOf(pageId);
        if (!known.contains(key)) {
            known.add(key);
        }
        KbPage copy = new KbPage();
        copy.setId(pageId);
        KbPageCodec.decode(copy, KbPageCodec.encode(page));
        return new Version(key, copy);
    }

    private List<String> keysOf(String pageId) {
        if (keys == null) {
            keys = index(options.getOptionNames());
        }
        return keys.computeIfAbsent(pageId, k -> new ArrayList<>());
    }

    private static Map<String, List<String>> index(Collection<String> names) {
        Map<String, List<String>> result = new HashMap<>();
        for (String name : names) {
            int dot = name.lastIndexOf('.');
            if (name.startsWith(KEY_PREFIX) && dot > KEY_PREFIX.length()
                    && name.substring(dot + 1).matches("\\d{1,18}-[a-z]\\w*")) {
                result.computeIfAbsent(name.substring(KEY_PREFIX.length(), dot), k -> new ArrayList<>()).add(name);
            }
        }
        return result;
    }

    static boolean sameContent(KbPage a, KbPage b) {
        return text(a.getTitle()).equals(text(b.getTitle())) && a.getTags().equals(b.getTags())
                && text(a.getMarkdownBody()).equals(text(b.getMarkdownBody()));
    }

    private static boolean isBlank(KbPage p) {
        return text(p.getMarkdownBody()).isBlank() && p.getTags().isEmpty();
    }

    private static String text(String s) {
        return s == null ? "" : s;
    }

    private static String stamp(long when) {
        return String.format("%013d", Math.max(0, when));
    }

    private static String contentId(KbPage p) {
        return UUID.nameUUIDFromBytes(KbPageCodec.encode(p).getBytes(StandardCharsets.UTF_8)).toString()
                .substring(0, 8);
    }

    // -- a version's stored form: compressed, as there can be twenty per page

    static String pack(KbPage page) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(bytes)) {
            out.write(KbPageCodec.encode(page).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e); // not in memory
        }
        return PACKED + Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    /** Null if it's damaged, or from a later GhidraKB. */
    static KbPage unpack(String value) {
        if (value == null || !value.startsWith(PACKED)) {
            return null;
        }
        try (InflaterInputStream in = new InflaterInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(value.substring(PACKED.length()))))) {
            String encoded = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (StorageFormat.isNewer(encoded)) {
                return null;
            }
            KbPage page = new KbPage();
            KbPageCodec.decode(page, encoded);
            return page;
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }
}
