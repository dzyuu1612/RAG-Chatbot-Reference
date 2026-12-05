package com.blueai.rag.conversation.dto;

import jakarta.validation.constraints.Pattern;

public record MessageFeedbackRequest(@Pattern(regexp = "up|down") String rating) {
}
