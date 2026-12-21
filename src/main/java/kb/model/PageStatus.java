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
import java.util.List;
import java.util.Locale;

/**
 * Page statuses ("In progress", "Done", ...). A page's status is kept as a
 * nested tag, {@code status/in-progress}: no storage change, older versions
 * of the plugin just show it as a tag, and a synced Obsidian vault lists it
 * under its tag tree. The statuses offered, their order, and which count as
 * finished come from a {@link Workflow} (a Tool Options setting).
 */
public final class PageStatus {

    public static final String PREFIX = "status/";

    /** Hue for a status with no color of its own (gray). */
    public static final float NEUTRAL = Float.NaN;

    private static final float[] MIDDLE_HUES = { 212, 42, 272, 190, 22, 330 };

    /** One status: display name, slug (as stored), color hue, finished? */
    public record Status(String name, String slug, float hue, boolean done) {
    }

    private PageStatus() {
    }

    /** "In progress" -> "in-progress". */
    public static String slug(String name) {
        return name.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", "-").replaceAll("[^\\p{L}\\p{N}_-]", "");
    }

    public static boolean isStatusTag(String tag) {
        return tag.regionMatches(true, 0, PREFIX, 0, PREFIX.length()) && tag.length() > PREFIX.length();
    }

    /** The page's status slug, or null if it has none. */
    public static String of(List<String> tags) {
        for (String t : tags) {
            if (isStatusTag(t)) {
                return slug(t.substring(PREFIX.length()));
            }
        }
        return null;
    }

    /** The tags without any status tag. */
    public static List<String> withoutStatus(List<String> tags) {
        return tags.stream().filter(t -> !isStatusTag(t)).toList();
    }

    /** The tags with the status replaced ({@code slug} null: removed). */
    public static List<String> withStatus(List<String> tags, String slug) {
        List<String> result = new ArrayList<>(withoutStatus(tags));
        if (slug != null && !slug.isEmpty()) {
            result.add(PREFIX + slug);
        }
        return result;
    }

    /**
     * The statuses on offer, parsed from a comma-separated setting such as
     * {@code "Not started, In progress, Needs review, Done"}. Names ending
     * in {@code *} count as finished; if none do, the last one does. The
     * first status is gray, finished ones green, the rest get distinct
     * colors.
     */
    public static final class Workflow {

        public static final String DEFAULT = "Not started, In progress, Needs review, Done";

        private final List<Status> statuses;

        private Workflow(List<Status> statuses) {
            this.statuses = statuses;
        }

        public static Workflow parse(String setting) {
            List<String> names = new ArrayList<>();
            List<Boolean> marked = new ArrayList<>();
            for (String raw : (setting == null ? "" : setting).split(",")) {
                String name = raw.trim();
                boolean star = name.endsWith("*");
                if (star) {
                    name = name.substring(0, name.length() - 1).trim();
                }
                if (!name.isEmpty() && !slug(name).isEmpty()
                        && names.stream().noneMatch(n -> slug(n).equals(slug(raw.replace("*", ""))))) {
                    names.add(name);
                    marked.add(star);
                }
            }
            if (names.isEmpty()) {
                return parse(DEFAULT);
            }
            boolean anyMarked = marked.contains(true);
            List<Status> statuses = new ArrayList<>();
            int middle = 0;
            for (int i = 0; i < names.size(); i++) {
                boolean done = anyMarked ? marked.get(i) : i == names.size() - 1;
                float hue;
                if (done) {
                    hue = 135;
                } else if (i == 0) {
                    hue = NEUTRAL;
                } else {
                    hue = MIDDLE_HUES[middle++ % MIDDLE_HUES.length];
                }
                statuses.add(new Status(names.get(i), slug(names.get(i)), hue, done));
            }
            return new Workflow(List.copyOf(statuses));
        }

        public List<Status> statuses() {
            return statuses;
        }

        /** The status with this slug; one not in the workflow (e.g. set by
         *  a teammate with other settings) gets a name made from its slug,
         *  gray, not finished. Null for a null slug. */
        public Status find(String slug) {
            if (slug == null) {
                return null;
            }
            for (Status s : statuses) {
                if (s.slug().equals(slug)) {
                    return s;
                }
            }
            String words = slug.replace('-', ' ');
            String name = words.isEmpty() ? slug : Character.toUpperCase(words.charAt(0)) + words.substring(1);
            return new Status(name, slug, NEUTRAL, false);
        }
    }
}
