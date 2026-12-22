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
package kb.mentions;

import ghidra.program.model.address.Address;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/**
 * Values attached to address ranges (which may overlap), found by binary
 * search: sorted by start, each with the furthest end so far, so a lookup
 * knows how far back it has to go.
 */
final class RangeIndex<T> {

    private record Entry<T>(Address start, Address end, T value) {
    }

    private final List<Entry<T>> entries = new ArrayList<>();
    private Address[] furthestEnd;

    void add(Address start, Address end, T value) {
        entries.add(new Entry<>(start, end, value));
        furthestEnd = null;
    }

    boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Sorts what was added; lookups do it themselves if need be. */
    void finish() {
        if (furthestEnd != null) {
            return;
        }
        entries.sort(Comparator.comparing(Entry::start));
        Address[] ends = new Address[entries.size()];
        for (int i = 0; i < ends.length; i++) {
            Address end = entries.get(i).end();
            ends[i] = i > 0 && ends[i - 1].compareTo(end) > 0 ? ends[i - 1] : end;
        }
        furthestEnd = ends;
    }

    void containing(Address at, Consumer<T> found) {
        touching(at, at, found);
    }

    /** Everything whose range shares an address with this one. */
    void touching(Address from, Address to, Consumer<T> found) {
        finish();
        int low = 0;
        int high = entries.size();
        while (low < high) { // the first that starts after "to"
            int mid = (low + high) >>> 1;
            if (entries.get(mid).start().compareTo(to) <= 0) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        for (int i = low - 1; i >= 0 && furthestEnd[i].compareTo(from) >= 0; i--) {
            Entry<T> e = entries.get(i);
            if (e.end().compareTo(from) >= 0) {
                found.accept(e.value());
            }
        }
    }
}
