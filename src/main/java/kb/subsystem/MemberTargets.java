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
package kb.subsystem;

import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressOutOfBoundsException;
import ghidra.program.model.data.DataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Program;
import kb.storage.KbTargets;
import kb.subsystem.Subsystem.Member;
import kb.subsystem.Subsystem.MemberKind;

/**
 * How subsystem members name what's in the program. A function is stored
 * by its entry point <i>relative to the image base</i> ("base+1a40"), so
 * neither renaming it nor rebasing the program loses it; if it moved some
 * other way, the name it was added under may still find it. A data type is stored by path.
 */
public final class MemberTargets {

    private static final String BASE = "base";

    private MemberTargets() {
    }

    public static Member of(Function f) {
        return new Member(MemberKind.FUNCTION, encode(f.getProgram(), f.getEntryPoint()), f.getName());
    }

    public static Member of(DataType dt) {
        return new Member(MemberKind.DATATYPE, dt.getPathName(), dt.getName());
    }

    /** The function, or null if it's gone. */
    public static Function function(Program program, Member m) {
        if (m.kind() != MemberKind.FUNCTION) {
            return null;
        }
        Address at = decode(program, m.target());
        Function f = at == null ? null : program.getFunctionManager().getFunctionAt(at);
        return f != null || m.name().isBlank() ? f : KbTargets.findFunction(program, m.name());
    }

    /** The data type, or null if it's gone. */
    public static DataType dataType(Program program, Member m) {
        return m.kind() == MemberKind.DATATYPE ? KbTargets.findDataType(program, m.target()) : null;
    }

    static String encode(Program program, Address entry) {
        Address base = program.getImageBase();
        if (!entry.getAddressSpace().equals(base.getAddressSpace())) {
            return entry.toString(); // an overlay or another space: has no offset from the base
        }
        long offset = entry.subtract(base);
        return BASE + (offset < 0 ? "-" + Long.toHexString(-offset) : "+" + Long.toHexString(offset));
    }

    static Address decode(Program program, String target) {
        if (!target.startsWith(BASE + "+") && !target.startsWith(BASE + "-")) {
            return KbTargets.parseAddress(program, target);
        }
        try {
            long offset = Long.parseUnsignedLong(target.substring(BASE.length() + 1), 16);
            return target.charAt(BASE.length()) == '-' ? program.getImageBase().subtract(offset)
                    : program.getImageBase().add(offset);
        } catch (NumberFormatException | AddressOutOfBoundsException e) {
            return null;
        }
    }
}
