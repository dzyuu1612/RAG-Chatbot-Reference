package com.blueai.view.auth;

import com.blueai.model.auth.UserStatus;
import jakarta.validation.constraints.NotNull;

public record UpdateUserStatusRequest(@NotNull UserStatus status) {
}
