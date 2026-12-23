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
package kb.api;

import java.time.Instant;
import java.util.List;

import kb.model.KbPage;
import kb.model.PageStatus;

/** A page as it was when it was read. To change it, pass it to
 *  {@link KnowledgeBase}, which gives back the page as it is then. */
public final class Page {

    private final String id;
    private final String title;
    private final String parentId;
    private final String text;
    private final List<String> tags;
    private final Instant createdAt;
    private final Instant modifiedAt;
    private final String modifiedBy;

    Page(KbPage p) {
        id = p.getId();
        title = p.getTitle();
        parentId = p.isRoot() ? null : p.getParentId();
        text = p.getMarkdownBody() == null ? "" : p.getMarkdownBody();
        tags = List.copyOf(p.getTags());
        createdAt = Instant.ofEpochMilli(p.getCreatedAt());
        modifiedAt = Instant.ofEpochMilli(p.getLastModifiedAt());
        modifiedBy = p.getLastModifiedBy();
    }

    /** What stays the same when the page is renamed or moved. */
    public String id() {
        return id;
    }

    public String title() {
        return title;
    }

    /** The id of the page it's under; null at the top. */
    public String parentId() {
        return parentId;
    }

    /** Its markdown. */
    public String text() {
        return text;
    }

    /** Its tags. A status is one of them, {@code status/<name>}. */
    public List<String> tags() {
        return tags;
    }

    /** Its status as it is in the tag, such as {@code in-progress}; null if it
     *  has none. */
    public String status() {
        return PageStatus.of(tags);
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant modifiedAt() {
        return modifiedAt;
    }

    public String modifiedBy() {
        return modifiedBy;
    }

    /** Whether both are the same page, though perhaps from different times. */
    @Override
    public boolean equals(Object o) {
        return o instanceof Page other && other.id.equals(id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return title;
    }
}
