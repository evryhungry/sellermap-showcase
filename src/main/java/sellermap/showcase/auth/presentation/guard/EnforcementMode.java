package sellermap.showcase.auth.presentation.guard;

import java.util.Locale;
import java.util.Optional;

public enum EnforcementMode {

    OBSERVE,

    ENFORCE,

    OBSERVE_FORCE;

    public static Optional<EnforcementMode> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return Optional.empty();
        }
        for (EnforcementMode mode : values()) {
            if (mode.name().equals(normalized)) {
                return Optional.of(mode);
            }
        }
        return Optional.empty();
    }

    public EnforcementMode effective() {
        return this == OBSERVE_FORCE ? OBSERVE : this;
    }

    public boolean blocks() {
        return this == ENFORCE;
    }
}
