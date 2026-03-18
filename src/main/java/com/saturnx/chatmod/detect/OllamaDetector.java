package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.ChatMod;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class OllamaDetector {

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "chatmod-ollama");
        t.setDaemon(true);
        return t;
    });

    private static final String SYSTEM_PROMPT =
        "Ты — фильтр чата Minecraft-сервера. Тебе дают ТОЛЬКО текст сообщения без ника и контекста.\n" +
        "Нужно определить, есть ли нарушение. Ответ — СТРОГО ОДНА строка.\n" +
        "Если нарушения нет — ответ: NO\n" +
        "Если есть — вернуть ТОЧНО команду наказания.\n\n" +
        "Проверяй категории строго по порядку. Первое совпадение — ответ.\n" +
        "Оценивай по смыслу, а не только по точному совпадению слов.\n" +
        "Если слово по грубости аналогично примеру — относить к той же категории.\n\n" +
        "A) Тяжёлое оскорбление (уровень: пидор, хуесос, уебище, мразь и т.п.) => /tempmute NICK 2h Оскорбление\n" +
        "B) Грубое посылание (соси хуй, иди нахуй и аналоги) => /warn NICK Неадекватное поведение\n" +
        "C) Лёгкое оскорбление (дурак, лох, дебил, баран, урод и аналоги) => /warn NICK Оскр.\n" +
        "D) Упоминание родных (маме привет, твою мать) => /tempmute NICK 16h Упом. родных\n" +
        "E) Тяжёлое оскорбление родных (мать шлюха и аналоги) => /tempmute NICK 1d Оскр. родных\n" +
        "F) Капс (>50% заглавных и длина >5) => /tempmute NICK 2h Капс\n" +
        "G) Спам (3+ одинаковых сообщений подряд) => /tempmute NICK 2h Спам\n" +
        "H) Угроза в реальной жизни => /tempmute NICK 2d 3.9\n" +
        "I) Оскорбление проекта или администрации => /tempmute NICK 2d Оскр. проекта / Оск.Администрации\n" +
        "J) Флуд (15+ одинаковых символов подряд) => /tempmute NICK 2h Флуд\n" +
        "K) Попрошайничество доната/титула => /tempmute NICK 12h Попрошайничество\n" +
        "L) Расизм/национализм => /tempmute NICK 7d 2.23\n" +
        "M) Провокация (ALT+F4 и аналоги) => /tempmute NICK 2h Провокация\n" +
        "N) Призыв к суициду => /tempmute NICK 2d Призыв к суициду\n" +
        "O) Иначе => NO\n\n" +
        "Всегда NO:\n" +
        "- Мат без обращения к человеку (блять, пиздец, хуй, сука и т.п.)\n" +
        "- Игровой сленг (ez, gg, нуб, рак, слабак и т.п.)\n" +
        "- Обычная речь, торговля, вопросы, просьбы\n\n" +
        "Нельзя писать ничего кроме команды или NO.";

    private final String baseUrl;
    private final String model;
    private final int timeoutMs;

    public OllamaDetector(String baseUrl, String model, int timeoutMs) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.model = model;
        this.timeoutMs = timeoutMs;
    }

    public void classifyAsync(String sender, String rawMessage, Consumer<OllamaResult> callback) {
        EXEC.submit(() -> {
            try {
                OllamaResult result = classify(sender, rawMessage);
                ChatMod.LOGGER.info("[ChatMod] Ollama result: violation={}, category={}, cmd={}",
                        result != null ? result.violation : "null",
                        result != null ? result.category : "null",
                        result != null ? result.command : "null");
                callback.accept(result);
            } catch (Throwable e) {
                ChatMod.LOGGER.error("[ChatMod] Ollama classify error", e);
                callback.accept(null);
            }
        });
    }

    public OllamaResult classify(String sender, String rawMessage) throws Exception {
        return classifyInternal(sender, rawMessage, timeoutMs);
    }

    public OllamaResult classifyQuick(String sender, String rawMessage, int maxWaitMs) {
        int callTimeoutMs = Math.max(200, maxWaitMs);
        try {
            return classifyInternal(sender, rawMessage, callTimeoutMs);
        } catch (Throwable t) {
            return null;
        }
    }

    private OllamaResult classifyInternal(String sender, String rawMessage, int callTimeoutMs) throws Exception {
        String userPrompt = "Сообщение: \"" + escapeJson(rawMessage) + "\"";

        String jsonBody = "{" +
            "\"model\":\"" + escapeJson(model) + "\"," +
            "\"prompt\":\"" + escapeJson(userPrompt) + "\"," +
            "\"system\":\"" + escapeJson(SYSTEM_PROMPT) + "\"," +
            "\"format\":{" +
            "\"type\":\"object\"," +
            "\"properties\":{\"out\":{\"type\":\"string\"," +
            "\"enum\":[" +
            "\"/warn NICK Оскр.\"," +
            "\"/warn NICK Неадекватное поведение\"," +
            "\"/tempmute NICK 2h Оскорбление\"," +
            "\"/tempmute NICK 16h Упом. родных\"," +
            "\"/tempmute NICK 1d Оскр. родных\"," +
            "\"/tempmute NICK 2h Капс\"," +
            "\"/tempmute NICK 2h Спам\"," +
            "\"/tempmute NICK 2d 3.9\"," +
            "\"/tempmute NICK 2d Оскр. проекта / Оск.Администрации\"," +
            "\"/tempmute NICK 2h Флуд\"," +
            "\"/tempmute NICK 12h Попрошайничество\"," +
            "\"/tempmute NICK 7d 2.23\"," +
            "\"/tempmute NICK 1d 2.23\"," +
            "\"/tempmute NICK 2h Провокация\"," +
            "\"/tempmute NICK 2d Призыв к суициду\"," +
            "\"/tempmute NICK 2h Некк. Репорт\"," +
            "\"NO\"" +
            "]" +
            "}}," +
            "\"required\":[\"out\"]," +
            "\"additionalProperties\":false" +
            "}," +
            "\"keep_alive\":\"30m\"," +
            "\"stream\":false," +
            "\"options\":{\"temperature\":0.0,\"num_predict\":32,\"num_ctx\":2048}" +
            "}";

        URL url = new URL(baseUrl + "/api/generate");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(callTimeoutMs);
        conn.setReadTimeout(callTimeoutMs);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

        try (OutputStream os = conn.getOutputStream()) {
            os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            os.flush();
        }

        int code = conn.getResponseCode();
        if (code != 200) {
            throw new RuntimeException("Ollama HTTP " + code);
        }

        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }

        String responseJson = sb.toString();
        ChatMod.LOGGER.info("[ChatMod] Ollama raw response (first 300 chars): {}",
                responseJson.length() > 300 ? responseJson.substring(0, 300) : responseJson);

        String llmResponse = extractJsonField(responseJson, "response");
        ChatMod.LOGGER.info("[ChatMod] Ollama extracted response: {}", llmResponse);
        if (llmResponse == null) {
            return null;
        }

        return parseVerdict(llmResponse, sender);
    }

    private static final Pattern CMD_PATTERN = Pattern.compile(
            "^\\s*(/(?:tempmute|warn|kick|mute|ban|tempban)\\s+.+)$",
            Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);

    private OllamaResult parseVerdict(String llmText, String sender) {
        ChatMod.LOGGER.info("[ChatMod] parseVerdict input: '{}'", llmText);
        String trimmed = llmText.trim();
        if (trimmed.startsWith("`") && trimmed.endsWith("`")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        String lower = trimmed.toLowerCase();

        if (trimmed.startsWith("{") && trimmed.contains("\"out\"")) {
            String out = extractJsonField(trimmed, "out");
            ChatMod.LOGGER.info("[ChatMod] parseVerdict extracted 'out': '{}'", out);
            if (out != null) {
                trimmed = out.trim();
                lower = trimmed.toLowerCase();
            }
        }
        ChatMod.LOGGER.info("[ChatMod] parseVerdict trimmed='{}', lower='{}'", trimmed, lower);

        if (lower.equals("no") || lower.equals("нет") || lower.startsWith("no ") ||
                lower.contains("не содержит") || lower.contains("не является") ||
                lower.contains("нарушения нет")) {
            return new OllamaResult(false, null, null, llmText);
        }

        if (lower.startsWith("wyes")) {
            String cmd = "/warn " + sender + " Оскр.";
            return new OllamaResult(true, "Лёгкое оскорбление", cmd, llmText);
        }

        if (lower.startsWith("oyes")) {
            String cmd = "/tempmute " + sender + " 2h Оскорбление";
            return new OllamaResult(true, "Оскорбление/мат", cmd, llmText);
        }

        Matcher cm = CMD_PATTERN.matcher(trimmed);
        if (cm.find()) {
            String rawCmd = cm.group(1).trim();
            String cmd = rawCmd.replace("NICK", sender);
            String category = extractCategoryFromCmd(cmd);
            return new OllamaResult(true, category, cmd, llmText);
        }

        if (lower.contains("yes") || lower.contains("да") ||
                lower.contains("нарушение") || lower.contains("оскорбление") || lower.contains("мат")) {
            String cmd = "/tempmute " + sender + " 2h Нарушение";
            return new OllamaResult(true, "Нарушение (AI)", cmd, llmText);
        }

        ChatMod.LOGGER.warn("[ChatMod] Ollama unparseable response: {}", llmText);
        return new OllamaResult(false, null, null, llmText);
    }

    private static String extractCategoryFromCmd(String cmd) {
        String lower = cmd.toLowerCase();
        if (lower.startsWith("/warn ")) {
            String[] parts = cmd.split("\\s+", 3);
            return parts.length >= 3 ? parts[2] : "Предупреждение";
        }
        if (lower.startsWith("/kick ")) {
            String[] parts = cmd.split("\\s+", 3);
            return parts.length >= 3 ? parts[2] : "Кик";
        }
        String[] parts = cmd.split("\\s+", 4);
        return parts.length >= 4 ? parts[3] : "Нарушение";
    }

    private static String extractJsonField(String json, String fieldName) {
        String key = "\"" + fieldName + "\"";
        int idx = json.indexOf(key);
        if (idx < 0) return null;

        int colonIdx = json.indexOf(':', idx + key.length());
        if (colonIdx < 0) return null;

        int quoteStart = json.indexOf('"', colonIdx + 1);
        if (quoteStart < 0) return null;

        StringBuilder result = new StringBuilder();
        boolean escaped = false;
        for (int i = quoteStart + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (escaped) {
                switch (c) {
                    case 'n': result.append('\n'); break;
                    case 't': result.append('\t'); break;
                    case 'r': result.append('\r'); break;
                    case '"': result.append('"'); break;
                    case '\\': result.append('\\'); break;
                    default: result.append(c); break;
                }
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '"') {
                break;
            } else {
                result.append(c);
            }
        }
        return result.toString();
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    public static class OllamaResult {
        public final boolean violation;
        public final String category;
        public final String command;
        public final String rawResponse;

        public OllamaResult(boolean violation, String category, String command, String rawResponse) {
            this.violation = violation;
            this.category = category;
            this.command = command;
            this.rawResponse = rawResponse;
        }
    }
}
