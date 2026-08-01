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

import ghidra.program.model.listing.Program;

/**
 * Wraps the start/try/success-flag/finally dance every Program-mutating
 * action in this plugin needs, so call sites are one line instead of six.
 */
public final class Transactions {

    private Transactions() {
    }

    public static void run(Program program, String description, Runnable work) {
        int txId = program.startTransaction(description);
        boolean success = false;
        try {
            work.run();
            success = true;
        } finally {
            program.endTransaction(txId, success);
        }
    }
}
