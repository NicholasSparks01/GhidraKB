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

/**
 * Which format a stored value is in.
 *
 * <p>Everything GhidraKB has written so far is format 1, which has no marker.
 * A later format has to start its values with {@code \u0001<number>\0}, which
 * nothing in format 1 can: page fields never contain control characters, and a
 * subsystem starts with a word. So this version recognizes what it can't read,
 * leaves it exactly as it is, and says so (from 0.12; older versions would show
 * it as garbled text).
 *
 * <p>Most additions don't need a new format:
 * <ul>
 * <li>another field of a page goes in an option of its own,
 *     {@code kb.page.<id>.<field>}. Versions that don't know it leave it alone
 *     when they save the page, and remove it with the page;</li>
 * <li>another field of a subsystem is another line, which versions that don't
 *     know it keep.</li>
 * </ul>
 */
public final class StorageFormat {

    /** The newest format this version reads, and the one it writes. */
    public static final int CURRENT = 1;

    private static final char MARK = '\u0001';

    private StorageFormat() {
    }

    /** The format of a stored value; {@link Integer#MAX_VALUE} if it's marked,
     *  but not in a way this version understands. */
    public static int of(String value) {
        if (value == null || value.isEmpty() || value.charAt(0) != MARK) {
            return 1;
        }
        int end = value.indexOf('\0');
        try {
            return end < 0 ? Integer.MAX_VALUE : Integer.parseInt(value.substring(1, end));
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    public static boolean isNewer(String value) {
        return of(value) > CURRENT;
    }
}
