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
package kb.sync;

import static org.junit.Assert.assertEquals;

import kb.sync.LineDiff.Kind;
import kb.sync.LineDiff.Line;
import org.junit.Test;

import java.util.List;

/** The conflict dialog's line diff. */
public class LineDiffTest {

    private static String show(List<Line> lines) {
        StringBuilder s = new StringBuilder();
        for (Line l : lines) {
            s.append(switch (l.kind()) {
                case SAME -> ' ';
                case REMOVED -> '-';
                case ADDED -> '+';
            }).append(l.text()).append('|');
        }
        return s.toString();
    }

    @Test
    public void changedLinesBetweenCommonOnes() {
        assertEquals(" a|-b|+B|+B2| c|", show(LineDiff.diff("a\nb\nc", "a\nB\nB2\nc\n")));
    }

    @Test
    public void insertionsDeletionsAndLineEndings() {
        assertEquals(" x|+new| y|- z|", show(LineDiff.diff("x\r\ny\r\n z", "x\nnew\ny")));
        assertEquals("+only|", show(LineDiff.diff("", "only")));
        assertEquals("", show(LineDiff.diff(null, "")));
    }

    @Test
    public void reorderedLinesKeepTheLongestCommonRun() {
        List<Line> d = LineDiff.diff("1\n2\n3\n4", "2\n3\n4\n1");
        assertEquals(3, d.stream().filter(l -> l.kind() == Kind.SAME).count());
    }
}
