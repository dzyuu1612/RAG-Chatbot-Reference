package com.blueai.model.quota;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/** The authenticated caller pays for shared-bot previews, never the bot's creator. */
public final class AiUsageActor {
    public enum TrafficPlane { INTERNAL, PUBLIC_WIDGET }

    private static final ThreadLocal<String> BACKGROUND_OWNER = new ThreadLocal<>();
    private static final ThreadLocal<String> OPERATION_KIND_OVERRIDE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> FORCE_SYSTEM = new ThreadLocal<>();
    private static final ThreadLocal<TrafficPlane> TRAFFIC_PLANE = new ThreadLocal<>();
    private static final ThreadLocal<String> WIDGET_BOT_ID = new ThreadLocal<>();

    private AiUsageActor() { }

    public static String operationKind() {
        String override = OPERATION_KIND_OVERRIDE.get();
        if (override != null && !override.isBlank()) {
            return override;
        }
        return BACKGROUND_OWNER.get() == null ? "COMPLETION" : "SUMMARY";
    }

    public static TrafficPlane trafficPlane() {
        if (Boolean.TRUE.equals(FORCE_SYSTEM.get())) {
            return TrafficPlane.INTERNAL;
        }
        TrafficPlane plane = TRAFFIC_PLANE.get();
        return plane == null ? TrafficPlane.INTERNAL : plane;
    }

    public static boolean isPublicWidget() {
        return !Boolean.TRUE.equals(FORCE_SYSTEM.get())
                && TRAFFIC_PLANE.get() == TrafficPlane.PUBLIC_WIDGET;
    }

    public static String widgetBotId() {
        return Boolean.TRUE.equals(FORCE_SYSTEM.get()) ? null : WIDGET_BOT_ID.get();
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
        return enterScope(ownerId, kind, TrafficPlane.INTERNAL, null);
    }

    public static Scope forPublicWidget(String ownerId, String botId) {
        return forPublicWidget(ownerId, botId, null);
    }

    public static Scope forPublicWidget(String ownerId, String botId, String kind) {
        if (ownerId == null || ownerId.isBlank()) {
            return () -> { };
        }
        return enterScope(ownerId, kind, TrafficPlane.PUBLIC_WIDGET, botId);
    }

    private static Scope enterScope(String ownerId, String kind, TrafficPlane plane, String botId) {
        String previousOwner = BACKGROUND_OWNER.get();
        String previousKind = OPERATION_KIND_OVERRIDE.get();
        Boolean previousSystem = FORCE_SYSTEM.get();
        TrafficPlane previousPlane = TRAFFIC_PLANE.get();
        String previousBotId = WIDGET_BOT_ID.get();
        FORCE_SYSTEM.remove();
        BACKGROUND_OWNER.set(ownerId);
        if (kind == null || kind.isBlank()) {
            OPERATION_KIND_OVERRIDE.remove();
        } else {
            OPERATION_KIND_OVERRIDE.set(kind);
        }
        if (plane == null) {
            TRAFFIC_PLANE.remove();
        } else {
            TRAFFIC_PLANE.set(plane);
        }
        if (botId == null || botId.isBlank()) {
            WIDGET_BOT_ID.remove();
        } else {
            WIDGET_BOT_ID.set(botId.trim());
        }
        return () -> {
            if (previousOwner == null) BACKGROUND_OWNER.remove();
            else BACKGROUND_OWNER.set(previousOwner);
            if (previousKind == null) OPERATION_KIND_OVERRIDE.remove();
            else OPERATION_KIND_OVERRIDE.set(previousKind);
            if (previousSystem == null) FORCE_SYSTEM.remove();
            else FORCE_SYSTEM.set(previousSystem);
            if (previousPlane == null) TRAFFIC_PLANE.remove();
            else TRAFFIC_PLANE.set(previousPlane);
            if (previousBotId == null) WIDGET_BOT_ID.remove();
            else WIDGET_BOT_ID.set(previousBotId);
        };
    }

    public static Scope systemOnly() {
        String previousOwner = BACKGROUND_OWNER.get();
        String previousKind = OPERATION_KIND_OVERRIDE.get();
        Boolean previousSystem = FORCE_SYSTEM.get();
        TrafficPlane previousPlane = TRAFFIC_PLANE.get();
        String previousBotId = WIDGET_BOT_ID.get();
        BACKGROUND_OWNER.remove();
        OPERATION_KIND_OVERRIDE.set("EMBEDDING");
        FORCE_SYSTEM.set(Boolean.TRUE);
        TRAFFIC_PLANE.remove();
        WIDGET_BOT_ID.remove();
        return () -> {
            if (previousOwner == null) BACKGROUND_OWNER.remove();
            else BACKGROUND_OWNER.set(previousOwner);
            if (previousKind == null) OPERATION_KIND_OVERRIDE.remove();
            else OPERATION_KIND_OVERRIDE.set(previousKind);
            if (previousSystem == null) FORCE_SYSTEM.remove();
            else FORCE_SYSTEM.set(previousSystem);
            if (previousPlane == null) TRAFFIC_PLANE.remove();
            else TRAFFIC_PLANE.set(previousPlane);
            if (previousBotId == null) WIDGET_BOT_ID.remove();
            else WIDGET_BOT_ID.set(previousBotId);
        };
    }
}
