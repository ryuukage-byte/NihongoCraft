package dev.nihongocraft.client.lyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Translates one lyric line through Google Translate's public web endpoint (the one the
 * browser widget uses). It needs no API key; only the lyric text itself is sent.
 * Only call from the lyrics worker thread.
 */
final class Translator {
    /** Thrown when the service refuses for now (too many requests): try again later. */
    static final class BusyException extends IOException {
        BusyException(String m) {
            super(m);
        }
    }

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private Translator() {}

    /** @param target language code: "id" or "en" */
    static String translate(String text, String target) throws IOException, InterruptedException {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=ja&tl=" + target
                + "&dt=t&q=" + URLEncoder.encode(text, StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", "Mozilla/5.0")
                .GET()
                .build();
        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() == 429 || res.statusCode() >= 500) throw new BusyException("HTTP " + res.statusCode());
        if (res.statusCode() != 200) throw new IOException("HTTP " + res.statusCode());
        // [[["terjemahan","原文",...],["...","...",...]], null, "ja", ...]
        JsonArray parts = JsonParser.parseString(res.body()).getAsJsonArray().get(0).getAsJsonArray();
        StringBuilder out = new StringBuilder();
        for (JsonElement part : parts) {
            JsonElement piece = part.getAsJsonArray().get(0);
            if (piece != null && piece.isJsonPrimitive()) out.append(piece.getAsString());
        }
        return out.toString().trim();
    }
}
