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
package kb.proposals;

import static org.junit.Assert.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.Test;

import kb.proposals.Proposal.Edit;
import kb.proposals.Proposal.Kind;
import kb.proposals.Proposal.State;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;

/** Proposals that wait while GhidraKB is updated: each line of the file is one as
 *  0.14 stored it. */
public class ProposalFormatTest {

    private static final Path STORED = Path.of("src/test/resources/compatibility/proposals.txt");

    private static final List<Proposal> THEY_ARE = List.of(
            new Proposal("id", Kind.PAGE, "claude-code", 1700000000000L, "Not described yet",
                    List.of("[[function:main]]"), "new-page", "Boot", "Start", "Starts at main.\n\u4e2d", List.of(),
                    List.of("net"), List.of(), "needs-review", List.of(), State.WAITING, 0, ""),
            new Proposal("id", Kind.EDIT, "codex", 1700000000001L, "It's wrong", List.of(), "page-id", "Keys", "",
                    "More.", List.of(new Edit("before", "after")), List.of("a"), List.of("b"), "done", List.of(),
                    State.REJECTED, 1700000000002L, "It was right"),
            new Proposal("id", Kind.SUBSYSTEM, "codex", 1700000000003L, "They belong together", List.of(), "new-one",
                    "Network", "", "Frames in and out", List.of(), List.of(), List.of(), "",
                    List.of(new Member(MemberKind.FUNCTION, "00401400", "uart_send")), State.WAITING, 0, ""));

    @Test
    public void whatIsStoredCanBeRead() throws Exception {
        assertEquals(THEY_ARE, Files.readAllLines(STORED).stream().map(s -> Proposal.fromJson("id", s)).toList());
    }

    /** If this only gained something, record it in another file and keep reading
     *  this one. */
    @Test
    public void itIsStoredTheSameWay() throws Exception {
        assertEquals(String.join("\n", Files.readAllLines(STORED)),
                String.join("\n", THEY_ARE.stream().map(Proposal::toJson).toList()));
    }
}
