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

import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Bookmark;
import ghidra.program.model.listing.Program;
import kb.model.KbPage;
import kb.model.KbReference;
import kb.model.PageLinks;
import kb.model.UserTemplates;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Answers "is this kb-link broken?" -- does its target exist in this
 * Program (or, for page links, in this Knowledge Base)? Uses the same
 * {@link KbTargets} lookups as clicking the link, so a link is shown broken
 * exactly when clicking it would fail.
 *
 * Make one per render: it caches the Program's bookmark categories, which
 * would otherwise mean a pass over every bookmark per bookmark link, and
 * an index of the pages for page links.
 */
public final class LinkChecker implements Predicate<KbReference> {

    private final Program program;
    private final List<KbPage> allPages;
    private Set<String> bookmarkCategories;
    private PageLinks.Index pageIndex;

    public LinkChecker(Program program, List<KbPage> allPages) {
        this.program = program;
        this.allPages = allPages;
    }

    /** True if the link's target can't be found. */
    @Override
    public boolean test(KbReference ref) {
        return !resolves(ref);
    }

    public boolean resolves(KbReference ref) {
        if (ref == null || ref.getType() == null) {
            return false;
        }
        String target = ref.getTarget();
        if (UserTemplates.hasPlaceholder(target)) {
            return true; // in a template, filled in when it's used
        }
        try {
            return switch (ref.getType()) {
                case PAGE -> pageIndex().find(target) != null;
                case ADDRESS -> {
                    Address addr = KbTargets.parseAddress(program, target);
                    yield addr != null && program.getMemory().contains(addr);
                }
                case FUNCTION -> KbTargets.findFunction(program, target) != null;
                case SYMBOL -> !KbTargets.findSymbols(program, target).isEmpty();
                case DATATYPE -> KbTargets.findDataType(program, target) != null;
                case BOOKMARK -> bookmarkCategories().contains(target);
            };
        } catch (RuntimeException e) {
            // A malformed target is a broken link, not an error.
            return false;
        }
    }

    /** Explains a broken link in a few words, for a tooltip. */
    public static String describeBroken(KbReference ref) {
        return switch (ref.getType()) {
            case PAGE -> "No page with this title or id";
            case ADDRESS -> "Not an address in this program's memory";
            case FUNCTION -> "No function with this name or entry address";
            case SYMBOL -> "No global symbol with this name";
            case DATATYPE -> "No data type at this path";
            case BOOKMARK -> "No bookmarks in this category";
        } + ": " + ref.getTarget();
    }

    private PageLinks.Index pageIndex() {
        if (pageIndex == null) {
            pageIndex = new PageLinks.Index(allPages);
        }
        return pageIndex;
    }

    private Set<String> bookmarkCategories() {
        if (bookmarkCategories == null) {
            bookmarkCategories = new HashSet<>();
            Iterator<Bookmark> it = program.getBookmarkManager().getBookmarksIterator();
            while (it.hasNext()) {
                bookmarkCategories.add(it.next().getCategory());
            }
        }
        return bookmarkCategories;
    }
}
