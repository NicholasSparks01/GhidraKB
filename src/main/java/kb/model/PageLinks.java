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
import java.util.Locale;
import java.util.Map;

/**
 * Pure resolution logic for {@code [[page:...]]} cross-page links -- turning
 * a link target into the page it points at, and computing the reverse
 * ("Linked from") view. Kept Program-free and side-effect-free so it can be
 * unit tested directly and reused by both navigation (forward) and the
 * backlinks panel (reverse) without either drifting from the other.
 */
public final class PageLinks {

    private PageLinks() {
    }

    /**
     * Resolves a {@code [[page:target]]} target to a page. Matches by exact
     * id first (the stable, rename-proof form), then falls back to a
     * case-insensitive title match (the form a human actually types). Returns
     * null if nothing matches -- e.g. a link to a page that was since
     * renamed or deleted.
     */
    public static KbPage findByRef(List<KbPage> pages, String target) {
        if (target == null) {
            return null;
        }
        String t = target.trim();
        if (t.isEmpty()) {
            return null;
        }
        for (KbPage p : pages) {
            if (t.equals(p.getId())) {
                return p;
            }
        }
        for (KbPage p : pages) {
            if (p.getTitle() != null && p.getTitle().equalsIgnoreCase(t)) {
                return p;
            }
        }
        return null;
    }

    /**
     * {@link #findByRef} for many lookups against the same pages: built
     * once, then each lookup is a hash lookup instead of a pass over every
     * page. Resolves exactly as findByRef does (id first, then the first
     * page in list order with that title, ignoring case).
     */
    public static final class Index {
        private final Map<String, KbPage> byId = new HashMap<>();
        private final Map<String, KbPage> byTitle = new HashMap<>();

        public Index(List<KbPage> pages) {
            for (KbPage p : pages) {
                if (p.getId() != null) {
                    byId.putIfAbsent(p.getId(), p);
                }
                if (p.getTitle() != null) {
                    byTitle.putIfAbsent(fold(p.getTitle()), p);
                }
            }
        }

        public KbPage find(String target) {
            if (target == null || target.isBlank()) {
                return null;
            }
            String t = target.trim();
            KbPage page = byId.get(t);
            return page != null ? page : byTitle.get(fold(t));
        }

        private static String fold(String s) {
            return s.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Every page (other than {@code target} itself) that contains at least
     * one {@code [[page:...]]} link resolving to {@code target}. A page that
     * links to the target more than once appears only once. Order follows
     * the input list.
     */
    public static List<KbPage> backlinksTo(KbPage target, List<KbPage> allPages) {
        return target == null ? new ArrayList<>() : backlinksTo(target, allPages, new Index(allPages));
    }

    /** As above, with an index of allPages that's already been built. */
    public static List<KbPage> backlinksTo(KbPage target, List<KbPage> allPages, Index index) {
        List<KbPage> result = new ArrayList<>();
        if (target == null) {
            return result;
        }
        for (KbPage source : allPages) {
            if (source.getId() != null && source.getId().equals(target.getId())) {
                continue;
            }
            if (linksTo(source, target, index)) {
                result.add(source);
            }
        }
        return result;
    }

    private static boolean linksTo(KbPage source, KbPage target, Index index) {
        for (KbReference ref : source.getReferences()) {
            if (ref.getType() != KbReference.Type.PAGE) {
                continue;
            }
            KbPage resolved = index.find(ref.getTarget());
            if (resolved != null && resolved.getId().equals(target.getId())) {
                return true;
            }
        }
        return false;
    }
}
