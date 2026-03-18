package com.saturnx.chatmod.telegram;

import com.saturnx.chatmod.ChatMod;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TelegramNotifier {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "chatmod-telegram");
        t.setDaemon(true);
        return t;
    });

    private final String botToken;
    private final String chatId;

    public TelegramNotifier(String botToken, String chatId) {
        this.botToken = botToken;
        this.chatId = chatId;
    }

    public boolean isConfigured() {
        return botToken != null && !botToken.isEmpty() && chatId != null && !chatId.isEmpty();
    }

    public void sendAsync(String text) {
        if (!isConfigured()) return;
        EXEC.submit(() -> {
            try {
                send(text);
            } catch (Exception e) {
                ChatMod.LOGGER.warn("[ChatMod] Telegram send error: {}", e.getMessage());
            }
        });
    }

    public void send(String text) throws Exception {
        String urlStr = "https://api.telegram.org/bot" + botToken + "/sendMessage";
        String body = "chat_id=" + URLEncoder.encode(chatId, "UTF-8")
                + "&text=" + URLEncoder.encode(text, "UTF-8")
                + "&parse_mode=HTML";

        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");

        try (OutputStream os = conn.getOutputStream()) {
            os.write(body.getBytes(StandardCharsets.UTF_8));
            os.flush();
        }

        int code = conn.getResponseCode();
        if (code != 200) {
            ChatMod.LOGGER.warn("[ChatMod] Telegram HTTP {}", code);
        }
    }
}
