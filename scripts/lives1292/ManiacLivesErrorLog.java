package com.nikita.maniaclives;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Emits one warning per swallowed exception site so recurring UI failures
 * remain visible without flooding the game log every render tick.
 */
public final class ManiacLivesErrorLog {
    private static final Logger LOGGER = LoggerFactory.getLogger("Maniac Lives");
    private static final Set<String> WARNED_OPERATIONS = ConcurrentHashMap.newKeySet();

    private ManiacLivesErrorLog() {}

    public static void warnOnce(String operation, Throwable error) {
        if (WARNED_OPERATIONS.add(operation)) {
            LOGGER.warn("[Maniac Lives] " + operation
                    + " failed; further warnings for this operation are suppressed.", error);
        }
    }
}
