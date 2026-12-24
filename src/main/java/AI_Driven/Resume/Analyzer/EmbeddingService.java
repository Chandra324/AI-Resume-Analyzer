package AI_Driven.Resume.Analyzer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.util.Base64;

/**
 * Local embeddings through Spring AI (Ollama, default model nomic-embed-text).
 * If the model is not installed or Ollama is down the service reports {@code available() == false} for a few
 * minutes and matching silently falls back to the rule-based score: embeddings are an enhancement, never a requirement.
 */
@Service
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);
    private static final long RETRY_AFTER_FAILURE_MS = 5 * 60_000L;
    private static final int MAX_CHARS = 2000;

    private final ObjectProvider<EmbeddingModel> modelProvider;

    @Value("${match.embeddings.enabled:true}") private boolean enabled;
    @Value("${spring.ai.ollama.embedding.options.model:nomic-embed-text}") private String modelName;

    private volatile long unavailableUntil = 0;

    public EmbeddingService(ObjectProvider<EmbeddingModel> modelProvider) {
        this.modelProvider = modelProvider;
    }

    public boolean available() {
        return enabled && System.currentTimeMillis() >= unavailableUntil && modelProvider.getIfAvailable() != null;
    }

    /** Identifies the model that produced stored vectors; vectors of another model are never compared. */
    public String modelId() { return modelName; }

    /** Vector for the text, or null when embeddings are unavailable/failed. */
    public float[] embed(String text, boolean isQuery) {
        if (!available() || text == null || text.isBlank()) return null;
        String t = text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
        if (modelName.contains("nomic")) t = (isQuery ? "search_query: " : "search_document: ") + t;   // model's expected prefixes
        try {
            return modelProvider.getObject().embed(t);
        } catch (Exception e) {
            unavailableUntil = System.currentTimeMillis() + RETRY_AFTER_FAILURE_MS;
            log.warn("Embedding unavailable for the next 5 minutes (rule-based scoring only): {}", e.toString());
            return null;
        }
    }

    // ── storage format: Base64 of big-endian float32 ─────────────────────────

    public static String encode(float[] v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4);
        for (float f : v) b.putFloat(f);
        return Base64.getEncoder().encodeToString(b.array());
    }

    public static float[] decode(String s) {
        if (s == null || s.isBlank()) return null;
        ByteBuffer b = ByteBuffer.wrap(Base64.getDecoder().decode(s));
        float[] v = new float[b.remaining() / 4];
        for (int i = 0; i < v.length; i++) v[i] = b.getFloat();
        return v;
    }

    public static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) return 0;
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    /** Maps a raw cosine similarity (related texts ~0.6-0.8 for nomic) to 0-100. */
    public static int similarityScore(double cosine) {
        double s = (cosine - 0.45) / (0.80 - 0.45);
        return (int) Math.round(Math.max(0, Math.min(1, s)) * 100);
    }
}
