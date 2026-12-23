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
package kb.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A singleton Knowledge Base wiki page.
 *
 * Pages are freeform markdown documents that can be organized into a
 * folder/category hierarchy (via {@link #parentId}) and can carry inline
 * "kb-refs" that point back into the Ghidra Program (addresses, bookmarks,
 * data types, functions, symbols). See KbReference. 
 * 
 * Pages also carry freeform tags (e.g. triage status like "Untriaged"/"In-Progress");
 * unlike kb-refs these aren't parsed out of the markdown, they're tracked as their own field.
 *
 * Instances are plain data holders -- persistence is handled separately by
 * kb.storage.KbPageStore so this class has no dependency on the
 * Ghidra Program/DB API and is trivial to unit test or serialize.
 */
public class KbPage {

    private String id;
    private String title;
    private String parentId;          // null/empty => top-level (root) page
    private String markdownBody;
    private long createdAt;
    private long lastModifiedAt;
    private String lastModifiedBy;    // Ghidra user name, for collaborative attribution
    private final List<KbReference> references = new ArrayList<>();
    private int sortOrder;            // manual ordering within a parent
    private final List<String> tags = new ArrayList<>();   // freeform, e.g. status labels

    /** No-arg constructor for deserialization. */
    public KbPage() {
    }

    /** Convenience constructor for creating a brand-new page. */
    public KbPage(String title, String parentId, String createdBy) {
        this.id = UUID.randomUUID().toString();
        this.title = title;
        this.parentId = parentId;
        this.markdownBody = "";
        this.createdAt = System.currentTimeMillis();
        this.lastModifiedAt = this.createdAt;
        this.lastModifiedBy = createdBy;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getParentId() {
        return parentId;
    }

    public void setParentId(String parentId) {
        this.parentId = parentId;
    }

    public boolean isRoot() {
        return parentId == null || parentId.isEmpty();
    }

    public String getMarkdownBody() {
        return markdownBody;
    }

    public void setMarkdownBody(String markdownBody) {
        this.markdownBody = markdownBody;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public long getLastModifiedAt() {
        return lastModifiedAt;
    }

    public void setLastModifiedAt(long lastModifiedAt) {
        this.lastModifiedAt = lastModifiedAt;
    }

    public String getLastModifiedBy() {
        return lastModifiedBy;
    }

    public void setLastModifiedBy(String lastModifiedBy) {
        this.lastModifiedBy = lastModifiedBy;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    public List<KbReference> getReferences() {
        return references;
    }

    public void addReference(KbReference ref) {
        references.add(ref);
    }

    public List<String> getTags() {
        return tags;
    }

    /** Replaces the entire tag list. Tags can't contain commas -- that's
     *  the delimiter both the tag-editing UI and KbPageStore use to keep a
     *  page's tags packed into a single value alongside everything else. */
    public void setTags(List<String> newTags) {
        tags.clear();
        if (newTags != null) {
            tags.addAll(newTags);
        }
    }

    /** Marks the page as changed now, and in any case after its last change:
     *  its history is in this order, also for changes within a millisecond or
     *  by someone whose clock is ahead (by up to a day: more is a mistake). */
    public void touch(String editor) {
        long now = System.currentTimeMillis();
        this.lastModifiedAt = lastModifiedAt >= now && lastModifiedAt - now < 24 * 60 * 60 * 1000L
                ? lastModifiedAt + 1 : now;
        this.lastModifiedBy = editor;
    }

    /** Builds an id -> page lookup -- the same handful of lines were
     *  independently copy-pasted at every call site that needed one. */
    public static Map<String, KbPage> indexById(List<KbPage> pages) {
        Map<String, KbPage> byId = new HashMap<>();
        for (KbPage page : pages) {
            byId.put(page.getId(), page);
        }
        return byId;
    }
}
