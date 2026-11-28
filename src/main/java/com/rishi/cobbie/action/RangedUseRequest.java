package com.rishi.cobbie.action;

import com.rishi.cobbie.action.ActionIntent;

import java.util.UUID;

public record RangedUseRequest(int x, int y, int z, UUID entityUuid, int chargeTicks) {

    public static RangedUseRequest parse(ActionIntent intent) {
        if (intent == null) throw new IllegalArgumentException("ranged intent is required");
        Integer requestedCharge = null;
        UUID entity = null;
        boolean chargeSeen = false;
        boolean entitySeen = false;
        String data = intent.data() == null ? "" : intent.data();
        for (String raw : data.split("[;,]")) {
            String token = raw.trim();
            if (token.isEmpty() || token.equalsIgnoreCase("ranged")) continue;
            if (token.startsWith("charge=")) {
                if (chargeSeen) throw new IllegalArgumentException("charge must be specified only once");
                chargeSeen = true;
                try {
                    requestedCharge = Integer.parseInt(token.substring("charge=".length()).trim());
                } catch (NumberFormatException failure) {
                    throw new IllegalArgumentException("charge must be a positive integer", failure);
                }
            } else if (token.startsWith("entity=")) {
                if (entitySeen) throw new IllegalArgumentException("entity must be specified only once");
                entitySeen = true;
                try {
                    entity = UUID.fromString(token.substring("entity=".length()).trim());
                } catch (IllegalArgumentException failure) {
                    throw new IllegalArgumentException("entity must be a UUID", failure);
                }
            }
        }
        if (requestedCharge != null && (requestedCharge <= 0 || requestedCharge > 72000)) {
            throw new IllegalArgumentException("charge must be between 1 and 72000 ticks");
        }
        return new RangedUseRequest(intent.x(), intent.y(), intent.z(), entity,
                requestedCharge == null ? 0 : requestedCharge);
    }

    public boolean hasBlockAim() {
        return x != 0 || y != 0 || z != 0;
    }
}
