package com.blueai.model.quota;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/** The authenticated caller pays for shared-bot previews, never the bot's creator. */
public final class AiUsageActor {
    private static final ThreadLocal<String> BACKGROUND_OWNER = new ThreadLocal<>();
    private static final ThreadLocal<String> OPERATION_KIND_OVERRIDE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> FORCE_SYSTEM = new ThreadLocal<>();

    private AiUsageActor() { }

    public static String operationKind() {
        String override = OPERATION_KIND_OVERRIDE.get();
        if (override != null && !override.isBlank()) {
            return override;
        }
        return BACKGROUND_OWNER.get() == null ? "COMPLETION" : "SUMMARY";
    }

    public static String current() {
        if (Boolean.TRUE.equals(FORCE_SYSTEM.get())) {
            return null;
        }
        if (BACKGROUND_OWNER.get() != null) return BACKGROUND_OWNER.get();
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Jwt jwt ? jwt.getSubject() : null;
    }

    public interface Scope extends AutoCloseable {
        @Override void close();
    }

    public static Scope forOwner(String ownerId) {
        return forOwner(ownerId, null);
    }

    public static Scope forOwner(String ownerId, String kind) {
        if (ownerId == null || ownerId.isBlank()) {
            return () -> { };
        }
        String previousOwner = BACKGROUND_OWNER.get();
        String previousKind = OPERATION_KIND_OVERRIDE.get();
        Boolean previousSystem = FORCE_SYSTEM.get();
        FORCE_SYSTEM.remove();
        BACKGROUND_OWNER.set(ownerId);
        if (kind == null || kind.isBlank()) {
            OPERATION_KIND_OVERRIDE.remove();
        } else {
            OPERATION_KIND_OVERRIDE.set(kind);
        }
        return () -> {
            if (previousOwner == null) BACKGROUND_OWNER.remove();
            else BACKGROUND_OWNER.set(previousOwner);
            if (previousKind == null) OPERATION_KIND_OVERRIDE.remove();
            else OPERATION_KIND_OVERRIDE.set(previousKind);
            if (previousSystem == null) FORCE_SYSTEM.remove();
            else FORCE_SYSTEM.set(previousSystem);
        };
    }

    public static Scope systemOnly() {
        String previousOwner = BACKGROUND_OWNER.get();
        String previousKind = OPERATION_KIND_OVERRIDE.get();
        Boolean previousSystem = FORCE_SYSTEM.get();
        BACKGROUND_OWNER.remove();
        OPERATION_KIND_OVERRIDE.set("EMBEDDING");
        FORCE_SYSTEM.set(Boolean.TRUE);
        return () -> {
            if (previousOwner == null) BACKGROUND_OWNER.remove();
            else BACKGROUND_OWNER.set(previousOwner);
            if (previousKind == null) OPERATION_KIND_OVERRIDE.remove();
            else OPERATION_KIND_OVERRIDE.set(previousKind);
            if (previousSystem == null) FORCE_SYSTEM.remove();
            else FORCE_SYSTEM.set(previousSystem);
        };
    }
}
