package kb.storage;

import ghidra.framework.options.Options;
import ghidra.program.model.listing.Program;
import kb.model.KbPage;
import kb.model.KbReference;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists {@link KbPage} objects inside the Ghidra {@link Program} itself,
 * using the Program's {@code Options} mechanism as the backing store.
 *
 * WHY OPTIONS AND NOT ProgramUserData:
 * ProgramUserData is explicitly documented as out-of-band, per-user storage
 * that is NOT part of the shared Program database -- it does not move
 * through checkin/checkout or get merged. Since the whole point of this
 * plugin is a *shared, collaborative* knowledge base, page data instead has
 * to live as real Program content. Program Options are read/written inside
 * a normal Program transaction, get saved with the Program file, and travel
 * through Ghidra's standard versioned-project checkin/checkout/merge flow,
 * which is exactly the behavior we want for an MVP.
 *
 * MERGE SEMANTICS:
 * Ghidra's checkin merge resolver list (ProgramMultiUserMergeManager) is a
 * fixed set of 8 built-in resolvers with no extension point -- a plugin
 * cannot register its own MergeManager participant or add a custom table
 * to Program's DB schema. However, one of those 8 built-ins,
 * PropertyListMergeManager, already merges every Options category on a
 * per-option-key basis: unrelated keys auto-merge silently, and a key
 * changed differently on both sides gets a real interactive conflict
 * dialog (mine/theirs/original). Keying every field by the page's stable
 * id (below) -- instead of by array position -- is what makes two users'
 * edits to *different* pages land on disjoint keys and merge independently
 * for free, with no custom merge code.
 *
 * WHY EVERY FIELD OF A PAGE IS ONE OPTIONS KEY, NOT ONE KEY PER FIELD:
 * PropertyListMergeManager opens one interactive conflict dialog per
 * individually-conflicting option key, not per page -- and it labels that
 * dialog with the raw key (e.g. "kb.page.<uuid>.parentId"), which means
 * nothing to a user. Splitting a page's title/parentId/sortOrder/body/etc.
 * across separate keys means a single genuine edit conflict on one page
 * can cascade into several of these meaningless extra dialogs (one per
 * field that happens to differ). Since this plugin has no feature yet that
 * changes one of a page's fields independently of the others (there's no
 * reorder/move UI -- every edit rewrites the whole page), there's no
 * present benefit to per-field merge granularity, only the downside of
 * extra dialogs. So every field is packed into a single value under one
 * key per page; the whole page conflicts (or merges) as one atomic unit,
 * which also matches how the UI already frames it to the user: "which
 * page [version] do you want to keep."
 *
 * STORAGE LAYOUT:
 * Options category: "Knowledge Base"
 *   kb.page.<id>.exists -> boolean, true (existence marker so loadAll()
 *                          can enumerate ids without a separate,
 *                          contention-prone count slot; never conflicts
 *                          since it's always written as the same value)
 *   kb.page.<id>.body   -> String, NUL-joined fields (see encode/decode):
 *                          title \0 parentId \0 sortOrder \0 createdAt \0
 *                          lastModifiedAt \0 lastModifiedBy \0 tags \0
 *                          markdownBody
 *                          (markdownBody includes [[ref]] links inline so
 *                          references don't need separate serialization;
 *                          it is always the last field so it may safely
 *                          contain its own NUL bytes without corrupting
 *                          the fields before it. tags is itself a
 *                          comma-joined list -- see KbPage.setTags -- since
 *                          tags can't contain commas, no escaping is needed)
 * Each page's keys are independent of every other page's, so save()/
 * delete() only ever touch the keys belonging to the one page being
 * changed.
 */
public class KbPageStore {

    private static final String OPTIONS_CATEGORY = "Knowledge Base";
    private static final String EXISTS_SUFFIX = ".exists";
    private static final char SEP = '\0';
    private static final int FIELD_COUNT = 8;
    // Pre-tags layout (title/parentId/sortOrder/createdAt/lastModifiedAt/
    // lastModifiedBy/body): kept so pages saved by older versions of this
    // plugin still load their structured fields instead of falling all the
    // way back to "treat the whole value as the body".
    private static final int LEGACY_FIELD_COUNT_NO_TAGS = 7;

    private final Program program;

    public KbPageStore(Program program) {
        this.program = program;
    }

    /** Loads every page currently stored in the program. */
    public List<KbPage> loadAll() {
        Options options = program.getOptions(OPTIONS_CATEGORY);

        List<KbPage> pages = new ArrayList<>();
        for (String optionName : options.getOptionNames()) {
            if (!optionName.startsWith("kb.page.") || !optionName.endsWith(EXISTS_SUFFIX)) {
                continue;
            }
            String id = optionName.substring("kb.page.".length(),
                    optionName.length() - EXISTS_SUFFIX.length());
            String prefix = "kb.page." + id + ".";

            KbPage page = new KbPage();
            page.setId(id);
            decode(page, options.getString(prefix + "body", ""));
            extractReferences(page);
            pages.add(page);
        }
        return pages;
    }

    /**
     * Saves (creates or updates) a single page. Only touches this page's
     * own keys -- never reads or rewrites any other page's data, so
     * concurrent edits to different pages land on disjoint Options keys
     * and merge independently during checkin.
     *
     * Must be called from within an active Program transaction -- callers
     * in the UI layer are responsible for wrapping this in
     * {@code program.startTransaction(...)} / {@code endTransaction(...)},
     * matching how every other Ghidra-data-mutating action behaves so this
     * change participates normally in undo/redo and versioning.
     */
    public void save(KbPage page) {
        Options options = program.getOptions(OPTIONS_CATEGORY);
        String prefix = "kb.page." + page.getId() + ".";

        options.setBoolean(prefix + "exists", true);
        options.setString(prefix + "body", encode(page));
    }

    /**
     * Packs every field of a page into one option value -- see the
     * class-level "WHY EVERY FIELD..." note above. markdownBody is last so
     * it can contain arbitrary text, including its own NUL bytes, without
     * disturbing the fields before it.
     */
    private static String encode(KbPage page) {
        String title = page.getTitle() == null ? "" : page.getTitle();
        String parentId = page.getParentId() == null ? "" : page.getParentId();
        String lastModifiedBy =
                page.getLastModifiedBy() == null ? "unknown" : page.getLastModifiedBy();
        String body = page.getMarkdownBody() == null ? "" : page.getMarkdownBody();
        return String.join("" + SEP, title, parentId,
                Integer.toString(page.getSortOrder()),
                Long.toString(page.getCreatedAt()),
                Long.toString(page.getLastModifiedAt()),
                lastModifiedBy, String.join(",", page.getTags()), body);
    }

    /**
     * Unpacks an encode() value back into the page's fields. Tries the
     * current field count first, then the pre-tags layout (so existing
     * pages don't lose their structured fields just because tags didn't
     * exist when they were saved), and only falls all the way back to
     * treating the whole value as the markdown body if neither matches --
     * i.e. data from before any of this bundling existed.
     */
    private static void decode(KbPage page, String encoded) {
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

    /** Deletes a page by id. Only removes this page's own keys -- never
     *  touches any other page's data. Does NOT recursively delete children
     *  -- callers should re-parent or delete children explicitly so users
     *  don't lose data by surprise. */
    public void delete(String pageId) {
        Options options = program.getOptions(OPTIONS_CATEGORY);
        String prefix = "kb.page." + pageId + ".";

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

    /**
     * Scans a page's markdown body for [[type:target|label]] kb-link syntax
     * and populates its in-memory reference list. References are not stored
     * separately -- they're derived from the body text every load, so the
     * markdown stays the single source of truth and never gets out of sync.
     */
    private void extractReferences(KbPage page) {
        String body = page.getMarkdownBody();
        if (body == null || body.isEmpty()) {
            return;
        }
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("\\[\\[(\\w+):([^|\\]]+)(?:\\|([^\\]]+))?]]")
                        .matcher(body);
        while (m.find()) {
            String typeStr = m.group(1).toUpperCase();
            String target = m.group(2).trim();
            String label = m.group(3);
            try {
                KbReference.Type type = KbReference.Type.valueOf(typeStr);
                page.addReference(new KbReference(type, target, label));
            } catch (IllegalArgumentException ex) {
                // Unknown ref type in user-typed markdown; ignore silently,
                // it'll just render as plain text rather than a link.
            }
        }
    }
}
