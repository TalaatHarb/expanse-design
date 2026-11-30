package net.talaatharb.expanse.application;

import java.util.Optional;

/** Resolves the principal of the current request; the server implements it from its security context. */
public interface CurrentCaller {
    /** The authenticated caller, or empty outside an authenticated request. */
    Optional<Caller> get();

    /** The authenticated caller; throws {@code UNAUTHENTICATED} when there is none. */
    default Caller require() {
        return get().orElseThrow(() -> new net.talaatharb.expanse.domain.DesignException("UNAUTHENTICATED",
                "No authenticated caller"));
    }
}