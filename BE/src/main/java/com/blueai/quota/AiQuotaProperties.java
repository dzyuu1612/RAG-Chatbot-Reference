package com.blueai.quota;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** All limits can be changed without a schema migration. Defaults are a demo allocation. */
@Component
@ConfigurationProperties(prefix = "app.ai-quota")
public class AiQuotaProperties {
    private boolean enabled;
    private long fiveHourTokens = 100_000;
    private long weeklyTokens = 1_000_000;
    private int maxOutputTokens = 2048;
    private String chatModel = "gemini-3.5-flash-lite";
    private String embeddingModel = "gemini-embedding-001";
    private int chatRpm = 15;
    private long chatTpm = 250_000;
    private int chatRpd = 500;
    private int embeddingRpm = 100;
    private long embeddingTpm = 30_000;
    private int embeddingRpd = 1000;
    private long widgetFiveHourTokens = 250_000;
    private long widgetWeeklyTokens = 2_500_000;
    private int widgetChatRpm = 30;
    private long widgetChatTpm = 250_000;
    private int widgetChatRpd = 1000;
    private int widgetEmbeddingRpm = 60;
    private long widgetEmbeddingTpm = 30_000;
    private int widgetEmbeddingRpd = 2000;
    private long botKeyFiveHourTokens = 250_000;
    private long botKeyWeeklyTokens = 2_500_000;
    private int botKeyChatRpm = 30;
    private long botKeyChatTpm = 250_000;
    private int botKeyChatRpd = 1000;
    private int botKeyEmbeddingRpm = 60;
    private long botKeyEmbeddingTpm = 30_000;
    private int botKeyEmbeddingRpd = 2000;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean value) { enabled = value; }
    public long getFiveHourTokens() { return fiveHourTokens; }
    public void setFiveHourTokens(long value) { fiveHourTokens = positive(value); }
    public long getWeeklyTokens() { return weeklyTokens; }
    public void setWeeklyTokens(long value) { weeklyTokens = positive(value); }
    public int getMaxOutputTokens() { return maxOutputTokens; }
    public void setMaxOutputTokens(int value) { maxOutputTokens = (int) Math.min(8192, positive(value)); }
    public String getChatModel() { return chatModel; }
    public void setChatModel(String value) { chatModel = value; }
    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String value) { embeddingModel = value; }
    public int getChatRpm() { return chatRpm; }
    public void setChatRpm(int value) { chatRpm = (int) positive(value); }
    public long getChatTpm() { return chatTpm; }
    public void setChatTpm(long value) { chatTpm = positive(value); }
    public int getChatRpd() { return chatRpd; }
    public void setChatRpd(int value) { chatRpd = (int) positive(value); }
    public int getEmbeddingRpm() { return embeddingRpm; }
    public void setEmbeddingRpm(int value) { embeddingRpm = (int) positive(value); }
    public long getEmbeddingTpm() { return embeddingTpm; }
    public void setEmbeddingTpm(long value) { embeddingTpm = positive(value); }
    public int getEmbeddingRpd() { return embeddingRpd; }
    public void setEmbeddingRpd(int value) { embeddingRpd = (int) positive(value); }
    public long getWidgetFiveHourTokens() { return widgetFiveHourTokens; }
    public void setWidgetFiveHourTokens(long value) { widgetFiveHourTokens = positive(value); }
    public long getWidgetBotFiveHourTokenLimit() { return widgetFiveHourTokens; }
    public void setWidgetBotFiveHourTokenLimit(long value) { setWidgetFiveHourTokens(value); }
    public long getWidgetWeeklyTokens() { return widgetWeeklyTokens; }
    public void setWidgetWeeklyTokens(long value) { widgetWeeklyTokens = positive(value); }
    public long getWidgetBotWeeklyTokenLimit() { return widgetWeeklyTokens; }
    public void setWidgetBotWeeklyTokenLimit(long value) { setWidgetWeeklyTokens(value); }
    public int getWidgetChatRpm() { return widgetChatRpm; }
    public void setWidgetChatRpm(int value) { widgetChatRpm = (int) positive(value); }
    public long getWidgetChatTpm() { return widgetChatTpm; }
    public void setWidgetChatTpm(long value) { widgetChatTpm = positive(value); }
    public int getWidgetChatRpd() { return widgetChatRpd; }
    public void setWidgetChatRpd(int value) { widgetChatRpd = (int) positive(value); }
    public int getWidgetEmbeddingRpm() { return widgetEmbeddingRpm; }
    public void setWidgetEmbeddingRpm(int value) { widgetEmbeddingRpm = (int) positive(value); }
    public long getWidgetEmbeddingTpm() { return widgetEmbeddingTpm; }
    public void setWidgetEmbeddingTpm(long value) { widgetEmbeddingTpm = positive(value); }
    public int getWidgetEmbeddingRpd() { return widgetEmbeddingRpd; }
    public void setWidgetEmbeddingRpd(int value) { widgetEmbeddingRpd = (int) positive(value); }
    public long getBotKeyFiveHourTokens() { return botKeyFiveHourTokens; }
    public void setBotKeyFiveHourTokens(long value) { botKeyFiveHourTokens = positive(value); }
    public long getBotKeyWeeklyTokens() { return botKeyWeeklyTokens; }
    public void setBotKeyWeeklyTokens(long value) { botKeyWeeklyTokens = positive(value); }
    public int getBotKeyChatRpm() { return botKeyChatRpm; }
    public void setBotKeyChatRpm(int value) { botKeyChatRpm = (int) positive(value); }
    public long getBotKeyChatTpm() { return botKeyChatTpm; }
    public void setBotKeyChatTpm(long value) { botKeyChatTpm = positive(value); }
    public int getBotKeyChatRpd() { return botKeyChatRpd; }
    public void setBotKeyChatRpd(int value) { botKeyChatRpd = (int) positive(value); }
    public int getBotKeyEmbeddingRpm() { return botKeyEmbeddingRpm; }
    public void setBotKeyEmbeddingRpm(int value) { botKeyEmbeddingRpm = (int) positive(value); }
    public long getBotKeyEmbeddingTpm() { return botKeyEmbeddingTpm; }
    public void setBotKeyEmbeddingTpm(long value) { botKeyEmbeddingTpm = positive(value); }
    public int getBotKeyEmbeddingRpd() { return botKeyEmbeddingRpd; }
    public void setBotKeyEmbeddingRpd(int value) { botKeyEmbeddingRpd = (int) positive(value); }

    private static long positive(long value) {
        if (value <= 0) throw new IllegalArgumentException("AI quota limits must be positive");
        return value;
    }
}
