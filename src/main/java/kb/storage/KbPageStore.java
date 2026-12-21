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
import java.util.List;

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
 * Each page's keys are independent of every other page's, so save()/delete()
 * only ever touch the keys belonging to the one page being changed.
 */
public class KbPageStore {

    private static final String OPTIONS_CATEGORY = "Knowledge Base";
    private static final String KEY_PREFIX = "kb.page.";
    private static final String EXISTS_SUFFIX = ".exists";

    private final Program program;

    /** True if a Program option name (as carried by a PROPERTY_CHANGED
     *  event, i.e. including its category) belongs to the Knowledge Base. */
    public static boolean isKnowledgeBaseOption(Object optionName) {
        return optionName instanceof String name
                && name.startsWith(OPTIONS_CATEGORY + Options.DELIMITER);
    }

    public KbPageStore(Program program) {
        this.program = program;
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

            KbPage page = new KbPage();
            page.setId(id);
            KbPageCodec.decode(page, options.getString(prefix + "body", ""));
            KbPageCodec.extractReferences(page);
            pages.add(page);
        }
        return pages;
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
        Options options = program.getOptions(OPTIONS_CATEGORY);
        String prefix = KEY_PREFIX + page.getId() + ".";

        options.setBoolean(prefix + "exists", true);
        options.setString(prefix + "body", KbPageCodec.encode(page));
    }

    /** Deletes a page by id. Only removes this page's own keys -- never
     *  touches any other page's data. Does NOT recursively delete children
     *  -- callers should re-parent or delete children explicitly so users
     *  don't lose data by surprise. */
    public void delete(String pageId) {
        Options options = program.getOptions(OPTIONS_CATEGORY);
        String prefix = KEY_PREFIX + pageId + ".";

        options.removeOption(prefix + "exists");
        options.removeOption(prefix + "body");
        // Legacy keys from older versions of this plugin that stored each
        // field separately -- removed defensively so upgraded programs
        // don't accumulate orphaned options when their pages are deleted.
        options.removeOption(prefix + "title");
        options.removeOption(prefix + "parentId");
        options.removeOption(prefix + "sortOrder");
        options.removeOption(prefix + "createdAt");
        options.removeOption(prefix + "lastModifiedAt");
        options.removeOption(prefix + "lastModifiedBy");
    }
}
