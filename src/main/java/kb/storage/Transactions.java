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
