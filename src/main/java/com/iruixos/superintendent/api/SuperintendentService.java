package com.iruixos.superintendent.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Optional Bukkit service for integrations. Resolve the provider on the server thread.
 * All methods require the server thread except Permit.close().
 */
public interface SuperintendentService {
    /** Admission for one bounded, speculative trip. On refusal, use the normal departure path. */
    Optional<Permit> tryAcquireTravelPreparation();

    /** Whether participating effects should use the player's ambient audience preference. */
    boolean isAmbientAudienceEnabled();

    /** Whether an online player wants normal ambient effects. Gameplay cues are independent. */
    boolean allowsAmbientEffects(UUID playerId);

    interface Permit extends AutoCloseable {
        /** Release once the admitted work has settled. Idempotent and safe on completion threads. */
        @Override
        void close();
    }
}
