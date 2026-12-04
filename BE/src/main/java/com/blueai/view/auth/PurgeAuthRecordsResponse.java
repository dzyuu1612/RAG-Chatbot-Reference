package com.blueai.view.auth;

public record PurgeAuthRecordsResponse(
        int resetTokensPurged,
        int refreshTokensPurged,
        int auditLogsPurged
) {
}
