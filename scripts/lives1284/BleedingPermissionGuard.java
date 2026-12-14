package com.nikita.maniaclives;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * Server-side permission gate for the global bleeding setting.
 * Only operators with permission level 2 may change this server-wide option.
 */
public final class BleedingPermissionGuard {
    private BleedingPermissionGuard() {}

    public static boolean isAllowed(ServerPlayer requester) {
        if (requester == null) {
            return false;
        }
        if (requester.hasPermissions(2)) {
            return true;
        }
        requester.displayClientMessage(
                Component.literal("Недостаточно прав: кровотечение может менять только оператор."),
                true
        );
        return false;
    }
}
