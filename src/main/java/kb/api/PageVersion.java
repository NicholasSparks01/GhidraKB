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

import kb.storage.PageHistory;

/** An earlier version of a page: see {@link KnowledgeBase#history}. */
public final class PageVersion {

    final PageHistory.Version version;
    private final Page page;

    PageVersion(PageHistory.Version version) {
        this.version = version;
        this.page = new Page(version.page());
    }

    /** The page as it was. {@link Page#modifiedAt} and {@link Page#modifiedBy}
     *  say when this version was made, and who by. */
    public Page page() {
        return page;
    }

    @Override
    public String toString() {
        return page.modifiedAt() + " by " + page.modifiedBy();
    }
}
