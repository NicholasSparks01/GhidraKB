package kb.sync;

import java.nio.file.Path;
import java.util.List;

/**
 * One discovered markdown file's resolved state -- the unit
 * {@link MarkdownSyncEngine}'s reconciliation matrix operates on. Built by
 * walking the sync folder; {@code parentId} is already resolved per the
 * folder-ownership rule (a sibling note owns its same-named folder; an
 * unowned folder is transparent) by the time this is constructed.
 */
public class ExternalPage {

    private final String id;
    private final String title;
    private final String parentId;
    private final List<String> tags;
    private final String body;
    private final String created;
    private final String modified;
    private final String modifiedBy;
    private final Path file;
    private final long mtime;

    public ExternalPage(String id, String title, String parentId, List<String> tags, String body,
            String created, String modified, String modifiedBy, Path file, long mtime) {
        this.id = id;
        this.title = title;
        this.parentId = parentId;
        this.tags = tags;
        this.body = body;
        this.created = created;
        this.modified = modified;
        this.modifiedBy = modifiedBy;
        this.file = file;
        this.mtime = mtime;
    }

    /** Null if the file had no recognizable id -- a brand-new external page. */
    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getParentId() {
        return parentId;
    }

    public List<String> getTags() {
        return tags;
    }

    public String getBody() {
        return body;
    }

    public String getCreated() {
        return created;
    }

    public String getModified() {
        return modified;
    }

    public String getModifiedBy() {
        return modifiedBy;
    }

    public Path getFile() {
        return file;
    }

    public long getMtime() {
        return mtime;
    }
}
