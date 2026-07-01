package kb.storage;

import ghidra.framework.client.ClientUtil;

/**
 * The current Ghidra user's name, for collaborative attribution
 * (KbPage.lastModifiedBy). Falls back to the OS username outside of a
 * shared-project context, where ClientUtil has nothing to report.
 */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static String get() {
        try {
            return ClientUtil.getUserName();
        } catch (Throwable t) {
            return System.getProperty("user.name", "unknown");
        }
    }
}
