package com.blueai.model.task;

/** Authenticated machine client and the administrator that owns it. */
public record AiClientPrincipal(String clientId, String ownerId) {}
