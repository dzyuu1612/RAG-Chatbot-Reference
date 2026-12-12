package com.blueai.ai.task.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Ajv-strict ({@code additionalProperties: false}) Phase-1 CEP rich response message models.
 */
public final class CepMessageModels {

    private CepMessageModels() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public sealed interface CepMessage permits TextMessage, ImageMessage, QuickReplyMessage, CardListMessage {
        @JsonProperty("type")
        String type();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TextMessage(
            @JsonProperty("type") String type,
            @JsonProperty("text") String text,
            @JsonProperty("parse_mode") String parseMode
    ) implements CepMessage {
        public TextMessage {
            type = (type == null || type.isBlank()) ? "TEXT" : type;
        }

        public TextMessage(String text) {
            this("TEXT", text, "PLAIN");
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ImageMessage(
            @JsonProperty("type") String type,
            @JsonProperty("url") String url,
            @JsonProperty("caption") String caption,
            @JsonProperty("fallback_text") String fallbackText
    ) implements CepMessage {
        public ImageMessage {
            type = (type == null || type.isBlank()) ? "IMAGE" : type;
        }

        public ImageMessage(String url, String caption, String fallbackText) {
            this("IMAGE", url, caption, fallbackText);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record QuickReplyButton(
            @JsonProperty("id") String id,
            @JsonProperty("title") String title,
            @JsonProperty("payload") String payload
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record QuickReplyMessage(
            @JsonProperty("type") String type,
            @JsonProperty("text") String text,
            @JsonProperty("header_image_url") String headerImageUrl,
            @JsonProperty("buttons") List<QuickReplyButton> buttons
    ) implements CepMessage {
        public QuickReplyMessage {
            type = (type == null || type.isBlank()) ? "QUICK_REPLY" : type;
            headerImageUrl = (headerImageUrl != null && headerImageUrl.isBlank()) ? null : headerImageUrl;
            buttons = buttons == null ? List.of() : List.copyOf(buttons);
        }

        public QuickReplyMessage(String text, String headerImageUrl, List<QuickReplyButton> buttons) {
            this("QUICK_REPLY", text, headerImageUrl, buttons);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CardAction(
            @JsonProperty("type") String type,
            @JsonProperty("value") String value
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CardItem(
            @JsonProperty("id") String id,
            @JsonProperty("title") String title,
            @JsonProperty("subtitle") String subtitle,
            @JsonProperty("image_url") String imageUrl,
            @JsonProperty("action") CardAction action
    ) {
        public CardItem {
            imageUrl = (imageUrl != null && imageUrl.isBlank()) ? null : imageUrl;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CardListMessage(
            @JsonProperty("type") String type,
            @JsonProperty("text") String text,
            @JsonProperty("button_label") String buttonLabel,
            @JsonProperty("items") List<CardItem> items
    ) implements CepMessage {
        public CardListMessage {
            type = (type == null || type.isBlank()) ? "CARD_LIST" : type;
            items = items == null ? List.of() : List.copyOf(items);
        }

        public CardListMessage(String text, String buttonLabel, List<CardItem> items) {
            this("CARD_LIST", text, buttonLabel, items);
        }
    }
}
