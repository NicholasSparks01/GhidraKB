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

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Persists {@link KbPage} objects inside the Ghidra {@link Program} itself,
 * using the Program's {@code Options} mechanism as the backing store. The
 * byte-level wire format for a single page lives in {@link KbPageCodec};
 * this class is only the Program-facing read/write and key layout.
 *
 * WHY OPTIONS AND NOT ProgramUserData:
 * ProgramUserData is explicitly documented as out-of-band, per-user storage
 * that is NOT part of the shared Program database -- it does not move
 * through checkin/checkout or get merged. Since the whole point of this
 * plugin is a *shared, collaborative* knowledge base, page data instead has
 * to live as real Program content. Program Options are read/written inside
 * a normal Program transaction, get saved with the Program file, and travel
 * through Ghidra's standard versioned-project checkin/checkout/merge flow,
 * which is exactly the behavior we want.
 *
 * MERGE SEMANTICS:
 * Ghidra's checkin merge resolver list (ProgramMultiUserMergeManager) is a
 * fixed set of built-in resolvers with no extension point -- a plugin cannot
 * register its own MergeManager participant or add a custom table to
 * Program's DB schema. However, one of those built-ins,
 * PropertyListMergeManager, already merges every Options category on a
 * per-option-key basis: unrelated keys auto-merge silently, and a key
 * changed differently on both sides gets a real interactive conflict dialog
 * (mine/theirs/original). Keying every field by the page's stable id (below)
 * -- instead of by array position -- is what makes two users' edits to
 * *different* pages land on disjoint keys and merge independently for free,
 * with no custom merge code.
 *
 * WHY THE WHOLE PAGE IS ONE OPTIONS KEY, NOT ONE KEY PER FIELD:
 * PropertyListMergeManager opens one interactive conflict dialog per
 * individually-conflicting option key, not per page -- and it labels that
 * dialog with the raw key (e.g. "kb.page.<uuid>.parentId"), which means
 * nothing to a user. Splitting a page's fields across separate keys means a
 * single genuine edit conflict on one page can cascade into several of these
 * meaningless extra dialogs. Since every edit rewrites the whole page, there
 * is no present benefit to per-field merge granularity, only the downside of
 * extra dialogs. So every field is packed into a single value under one key
 * per page (see {@link KbPageCodec}); the whole page conflicts (or merges) as
 * one atomic unit, which also matches how the UI frames it: "which page
 * [version] do you want to keep."
 *
 * STORAGE LAYOUT:
 * Options category: "Knowledge Base"
 *   kb.page.&lt;id&gt;.exists -&gt; boolean, true (existence marker so loadAll()
 *                          can enumerate ids without a separate,
 *                          contention-prone count slot; never conflicts
 *                          since it's always written as the same value)
 *   kb.page.&lt;id&gt;.body   -&gt; String, the {@link KbPageCodec} wire format
 *   kb.page.&lt;id&gt;.*      -&gt; whatever later versions add; left alone
 *   kb.history.&lt;id&gt;.*   -&gt; earlier versions, see {@link PageHistory}
 *   kb.subsystem.&lt;id&gt;   -&gt; see kb.subsystem.SubsystemService
 * Each page's keys are independent of every other page's, so save()/delete()
 * only ever touch the keys belonging to the one page being changed.
 *
 * A page in a format this version doesn't know (see {@link StorageFormat}) is
 * left out of loadAll(), counted by {@link #countNewer}, and never written to.
 *
 * Every save also records the page's history. What history there is gets read
 * once per instance, so use a new one for each transaction.
 */
public class KbPageStore {

    static final String OPTIONS_CATEGORY = "Knowledge Base";
    private static final String KEY_PREFIX = "kb.page.";
    private static final String EXISTS_SUFFIX = ".exists";

    private final Program program;
    private final PageHistory history;

    /** True if a Program option name (as carried by a PROPERTY_CHANGED
     *  event, i.e. including its category) belongs to the Knowledge Base. */
    public static boolean isKnowledgeBaseOption(Object optionName) {
        return optionName instanceof String name
                && name.startsWith(OPTIONS_CATEGORY + Options.DELIMITER);
    }

    public KbPageStore(Program program) {
        this.program = program;
        this.history = new PageHistory(program);
    }

    /** Loads every page currently stored in the program. */
    public List<KbPage> loadAll() {
        Options options = program.getOptions(OPTIONS_CATEGORY);

        List<KbPage> pages = new ArrayList<>();
        for (String optionName : options.getOptionNames()) {
            if (!optionName.startsWith(KEY_PREFIX) || !optionName.endsWith(EXISTS_SUFFIX)) {
                continue;
            }
            String id = optionName.substring(KEY_PREFIX.length(),
                    optionName.length() - EXISTS_SUFFIX.length());
            String prefix = KEY_PREFIX + id + ".";

            String stored = options.getString(prefix + "body", "");
            if (StorageFormat.isNewer(stored)) {
                continue;
            }
            KbPage page = new KbPage();
            page.setId(id);
            KbPageCodec.decode(page, stored);
            KbPageCodec.extractReferences(page);
            pages.add(page);
        }
        return pages;
    }

    /** How many pages a later GhidraKB saved in a way this one can't read. */
    public int countNewer() {
        Options options = program.getOptions(OPTIONS_CATEGORY);
        int count = 0;
        for (String name : options.getOptionNames()) {
            if (name.startsWith(KEY_PREFIX) && name.endsWith(".body")
                    && StorageFormat.isNewer(options.getString(name, ""))) {
                count++;
            }
        }
        return count;
    }

    /**
     * Saves (creates or updates) a single page. Only touches this page's own
     * keys -- never reads or rewrites any other page's data, so concurrent
     * edits to different pages land on disjoint Options keys and merge
     * independently during checkin.
     *
     * Must be called from within an active Program transaction -- callers in
     * the UI layer are responsible for wrapping this in
     * {@code program.startTransaction(...)} / {@code endTransaction(...)},
     * matching how every other Ghidra-data-mutating action behaves so this
     * change participates normally in undo/redo and versioning.
     */
    public void save(KbPage page) {
        save(page, null);
    }

    /** @param session the editing session it's part of, for its history (see
     *         {@link PageHistory}); null for a change on its own */
    public void save(KbPage page, String session) {
        Options options = program.getOptions(OPTIONS_CATEGORY);
        String prefix = KEY_PREFIX + page.getId() + ".";
        String stored = options.getString(prefix + "body", null);
        if (StorageFormat.isNewer(stored)) {
            throw new IllegalStateException("The page \u201c" + page.getTitle()
                    + "\u201d was saved by a newer GhidraKB. Update GhidraKB to change it.");
        }
        if (stored != null) {
            KbPage before = new KbPage();
            before.setId(page.getId());
            KbPageCodec.decode(before, stored);
            history.record(before, page, session);
        }

        options.setBoolean(prefix + "exists", true);
        options.setString(prefix + "body", KbPageCodec.encode(page));
    }

    /** Deletes a page by id, and its history. Only removes this page's own
     *  keys -- never touches any other page's data. Does NOT recursively delete children
     *  -- callers should re-parent or delete children explicitly so users
     *  don't lose data by surprise. */
    public void delete(String pageId) {
        deleteAll(List.of(pageId));
    }

    public void deleteAll(Collection<String> pageIds) {
        Options options = program.getOptions(OPTIONS_CATEGORY);
        Set<String> doomed = new HashSet<>(pageIds);
        doomed.forEach(history::delete);

        // All of them: also those a later version added, and those of early
        // versions, which stored each field separately.
        for (String name : options.getOptionNames()) {
            int end = name.lastIndexOf('.');
            if (name.startsWith(KEY_PREFIX) && end > KEY_PREFIX.length()
                    && doomed.contains(name.substring(KEY_PREFIX.length(), end))) {
                options.removeOption(name);
            }
        }
    }
}
