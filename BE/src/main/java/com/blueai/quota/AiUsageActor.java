package com.blueai.quota;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/** The authenticated caller pays for shared-bot previews, never the bot's creator. */
public final class AiUsageActor {

    public enum TrafficPlane { INTERNAL, PUBLIC_WIDGET, PUBLISHED_BOT_KEY }

    private static final ThreadLocal<String> BACKGROUND_OWNER = new ThreadLocal<>();
    private static final ThreadLocal<String> OPERATION_KIND_OVERRIDE = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> FORCE_SYSTEM = new ThreadLocal<>();
    private static final ThreadLocal<TrafficPlane> TRAFFIC_PLANE = new ThreadLocal<>();
    private static final ThreadLocal<String> ISOLATED_PLANE_KEY = new ThreadLocal<>();
    private static final ThreadLocal<String> PLANE_TARGET_ID = new ThreadLocal<>();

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

    public static boolean isPublishedBotKey() {
        return !Boolean.TRUE.equals(FORCE_SYSTEM.get())
                && TRAFFIC_PLANE.get() == TrafficPlane.PUBLISHED_BOT_KEY;
    }

    public static String isolatedPlaneKey() {
        return Boolean.TRUE.equals(FORCE_SYSTEM.get()) ? null : ISOLATED_PLANE_KEY.get();
    }

    public static String widgetBotId() {
        return isPublicWidget() ? PLANE_TARGET_ID.get() : null;
    }

    public static String publishedBotKeyId() {
        return isPublishedBotKey() ? PLANE_TARGET_ID.get() : null;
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
        return enterScope(ownerId, kind, TrafficPlane.INTERNAL, null, null);
    }

    public static Scope forPublicWidget(String ownerId, String botId) {
        return forPublicWidget(ownerId, botId, null);
    }

    public static Scope forPublicWidget(String ownerId, String botId, String kind) {
        if (ownerId == null || ownerId.isBlank()) {
            return () -> { };
        }
        String trimmedId = (botId == null || botId.isBlank()) ? null : botId.trim();
        String planeKey = trimmedId == null ? "widget:" + ownerId.trim() : "widget:" + trimmedId;
        return enterScope(ownerId, kind, TrafficPlane.PUBLIC_WIDGET, trimmedId, planeKey);
    }

    public static Scope forPublishedBotKey(String ownerId, String keyId) {
        return forPublishedBotKey(ownerId, keyId, null);
    }

    public static Scope forPublishedBotKey(String ownerId, String keyId, String kind) {
        if (ownerId == null || ownerId.isBlank()) {
            return () -> { };
        }
        String trimmedId = (keyId == null || keyId.isBlank()) ? null : keyId.trim();
        String planeKey = trimmedId == null ? "botkey:" + ownerId.trim() : "botkey:" + trimmedId;
        return enterScope(ownerId, kind, TrafficPlane.PUBLISHED_BOT_KEY, trimmedId, planeKey);
    }

    private static Scope enterScope(
            String ownerId,
            String kind,
            TrafficPlane plane,
            String targetId,
            String planeKey
    ) {
        String previousOwner = BACKGROUND_OWNER.get();
        String previousKind = OPERATION_KIND_OVERRIDE.get();
        Boolean previousSystem = FORCE_SYSTEM.get();
        TrafficPlane previousPlane = TRAFFIC_PLANE.get();
        String previousTargetId = PLANE_TARGET_ID.get();
        String previousPlaneKey = ISOLATED_PLANE_KEY.get();
        FORCE_SYSTEM.remove();
        BACKGROUND_OWNER.set(ownerId);
        setOrRemove(OPERATION_KIND_OVERRIDE, (kind == null || kind.isBlank()) ? null : kind);
        if (plane == null) TRAFFIC_PLANE.remove();
        else TRAFFIC_PLANE.set(plane);
        setOrRemove(PLANE_TARGET_ID, targetId);
        setOrRemove(ISOLATED_PLANE_KEY, planeKey);
        return () -> {
            setOrRemove(BACKGROUND_OWNER, previousOwner);
            setOrRemove(OPERATION_KIND_OVERRIDE, previousKind);
            if (previousSystem == null) FORCE_SYSTEM.remove();
            else FORCE_SYSTEM.set(previousSystem);
            if (previousPlane == null) TRAFFIC_PLANE.remove();
            else TRAFFIC_PLANE.set(previousPlane);
            setOrRemove(PLANE_TARGET_ID, previousTargetId);
            setOrRemove(ISOLATED_PLANE_KEY, previousPlaneKey);
        };
    }

    public static Scope systemOnly() {
        String previousOwner = BACKGROUND_OWNER.get();
        String previousKind = OPERATION_KIND_OVERRIDE.get();
        Boolean previousSystem = FORCE_SYSTEM.get();
        TrafficPlane previousPlane = TRAFFIC_PLANE.get();
        String previousTargetId = PLANE_TARGET_ID.get();
        String previousPlaneKey = ISOLATED_PLANE_KEY.get();
        BACKGROUND_OWNER.remove();
        OPERATION_KIND_OVERRIDE.set("EMBEDDING");
        FORCE_SYSTEM.set(Boolean.TRUE);
        TRAFFIC_PLANE.remove();
        PLANE_TARGET_ID.remove();
        ISOLATED_PLANE_KEY.remove();
        return () -> {
            setOrRemove(BACKGROUND_OWNER, previousOwner);
            setOrRemove(OPERATION_KIND_OVERRIDE, previousKind);
            if (previousSystem == null) FORCE_SYSTEM.remove();
            else FORCE_SYSTEM.set(previousSystem);
            if (previousPlane == null) TRAFFIC_PLANE.remove();
            else TRAFFIC_PLANE.set(previousPlane);
            setOrRemove(PLANE_TARGET_ID, previousTargetId);
            setOrRemove(ISOLATED_PLANE_KEY, previousPlaneKey);
        };
    }

    private static void setOrRemove(ThreadLocal<String> local, String value) {
        if (value == null) local.remove();
        else local.set(value);
    }
}
