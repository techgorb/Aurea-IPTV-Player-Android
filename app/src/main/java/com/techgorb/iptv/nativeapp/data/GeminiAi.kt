package com.techgorb.iptv.nativeapp.data

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Optional AI help through Google's Gemini API, with the user's own key.
 *
 * PRIVACY — what is sent, and nothing else:
 *  - AI search: the words you typed in search (or the "What should I watch?" choices).
 *  - Title clean-up: a catalogue title such as "EN | Pathaan 4K HDCAM".
 * Never sent: provider addresses, usernames, passwords, MAC addresses, device IDs,
 * watch history, or which provider you use. The key is stored encrypted on the phone,
 * sent only to Google as the request's API-key header, and never written to the log.
 */
object GeminiAi {
    data class Pick(val title: String, val year: String, val mediaType: String)
    data class Answer(val label: String, val picks: List<Pick>)

    private const val PREFS = "third_party_services"
    private const val KEY = "gemini_api_key"
    private const val ENABLED = "gemini_enabled"
    private const val MODEL = "gemini_model"
    private const val SPARES = "gemini_spare_models"
    private const val CACHE = "aurea_ai_cache"
    private const val CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta"

    @Volatile var lastError: String? = null
        private set
    /** Set when Google says the free daily quota is used up; cleared after an hour. */
    @Volatile private var quotaHitAt = 0L

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS).build()

    // ---- settings ------------------------------------------------------------------------

    fun apiKey(context: Context): String = runCatching {
        CredentialVault.decrypt(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty())
    }.getOrDefault("")

    fun saveApiKey(context: Context, value: String): Boolean = runCatching {
        val clean = value.trim()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ok = prefs.edit().putString(KEY, if (clean.isBlank()) "" else CredentialVault.encrypt(clean))
            .putBoolean(ENABLED, clean.isNotBlank()).remove(MODEL).commit()
        ok && apiKey(context) == clean
    }.getOrDefault(false)

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false) && apiKey(context).isNotBlank()

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, on).apply()
    }

    fun modelName(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(MODEL, "").orEmpty()

    /** Usable now: switched on, key saved, and not paused by a used-up daily quota. */
    fun available(context: Context): Boolean =
        enabled(context) && System.currentTimeMillis() - quotaHitAt > 60 * 60 * 1000L

    // ---- key check -------------------------------------------------------------------------

    /** Picks a model your key can use and makes one tiny test request. Null = works. Run on IO. */
    fun testKey(context: Context): String? {
        val key = apiKey(context).ifBlank { return "No key saved" }
        val model = chooseModel(context, key) ?: return lastError ?: "Couldn't list Gemini models for this key"
        val reply = generate(key, model, "Reply with the single word OK.", "ping", json = false)
        if (reply == null && (lastStatus == 503 || lastStatus == 500)) {
            AppLog.record(context, "AI", "KEY_SAVED_SERVICE_BUSY", "model=$model")
            return "key saved, but Google's Gemini servers are busy right now (error 503). AI search will work when they recover; nothing to fix on your side."
        }
        return if (reply != null) { AppLog.record(context, "AI", "KEY_OK", "model=$model"); null }
            else (lastError ?: "Gemini didn't answer").also { AppLog.record(context, "AI", "KEY_CHECK_FAILED", "reason=\"$it\"") }
    }

    /** Model names change over time: ask Google which "flash" models this key may use and take the newest stable one. */
    private fun chooseModel(context: Context, key: String): String? {
        spareModels = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SPARES, "").orEmpty()
            .split(',').filter { it.isNotBlank() }
        modelName(context).takeIf { it.isNotBlank() }?.let { return it }
        val body = request(Request.Builder().url("$BASE/models?pageSize=200").header("x-goog-api-key", key).get().build()) ?: return null
        val models = runCatching { JSONObject(body).optJSONArray("models") }.getOrNull() ?: return null
        val names = (0 until models.length()).mapNotNull { i ->
            val m = models.optJSONObject(i) ?: return@mapNotNull null
            val methods = m.optJSONArray("supportedGenerationMethods")
            val canGenerate = methods != null && (0 until methods.length()).any { methods.optString(it) == "generateContent" }
            m.optString("name").removePrefix("models/").takeIf { canGenerate }
        }
        val bad = Regex("(?i)(lite|preview|exp|image|tts|audio|live|thinking|embedding|vision|learnlm|robotics|computer|native|8b)")
        val pick = names.firstOrNull { it == "gemini-flash-latest" }
            ?: names.filter { it.startsWith("gemini-") && it.contains("flash") && !bad.containsMatchIn(it) }
                .maxByOrNull { Regex("(\\d+(?:\\.\\d+)?)").find(it)?.value?.toDoubleOrNull() ?: 0.0 }
            ?: names.firstOrNull { it.startsWith("gemini-") && it.contains("flash") }
        if (pick == null) { lastError = "No suitable Gemini model for this key"; return null }
        // Spares for when Google says the main model is busy (HTTP 503): other flash models, lite last.
        val spares = (names.filter { it.startsWith("gemini-") && it.contains("flash") && it != pick && !Regex("(?i)(image|tts|audio|live|embedding|exp|preview)").containsMatchIn(it) }
            .sortedWith(compareBy<String> { it.contains("lite") }.thenByDescending { Regex("(\\d+(?:\\.\\d+)?)").find(it)?.value?.toDoubleOrNull() ?: 0.0 }))
            .take(3)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(MODEL, pick).putString(SPARES, spares.joinToString(",")).apply()
        spareModels = spares
        return pick
    }

    // ---- features ----------------------------------------------------------------------------

    private const val SEARCH_RULES = "You help people find movies and TV series to watch. " +
        "Reply with JSON only, in this form: {\"label\":\"short description of what was asked\",\"titles\":[{\"title\":\"...\",\"year\":\"YYYY\",\"type\":\"movie\" or \"tv\"}]}. " +
        "Give up to 20 real, released titles that best fit the request, using the official title as listed on TMDB (English title if one exists, otherwise the original title in Latin letters). " +
        "If the request asks for an order (a franchise in sequence), list them in that order. Never invent titles. No text outside the JSON."

    /** Natural-language search ("that movie where the guy is stuck on Mars"). Cached for 7 days. Run on IO. */
    fun search(context: Context, query: String): Answer? {
        val q = query.trim().take(300)
        if (q.length < 3 || !available(context)) return null
        cached(context, "s:" + q.lowercase())?.let { return parseAnswer(it) }
        val key = apiKey(context)
        val model = chooseModel(context, key) ?: return null
        val raw = generate(key, model, SEARCH_RULES, q, json = true) ?: run { if (lastError?.startsWith("That Gemini model") == true) resetModel(context); return null }
        val answer = parseAnswer(raw) ?: return null
        store(context, "s:" + q.lowercase(), raw)
        AppLog.record(context, "AI", "SEARCH_ANSWERED", "titles=${answer.picks.size}")
        return answer
    }

    private const val CLEAN_RULES = "You clean up IPTV catalogue titles. The input is one movie or series name from a provider list; it may carry prefixes, " +
        "country or language tags, quality words, release-group labels or other noise. Reply with JSON only: " +
        "{\"title\":\"the real title as listed on TMDB\",\"year\":\"YYYY or empty\",\"type\":\"movie\" or \"tv\"}. " +
        "If you are not sure what it is, reply {\"title\":\"\"}."

    /** "TOP|IN 4K Pathaan HDCAM Dual" → Pathaan (2023). Used only when TMDB found no confident match. Cached. Run on IO. */
    fun cleanTitle(context: Context, providerTitle: String): Pick? {
        val t = providerTitle.trim().take(200)
        if (t.length < 2 || !available(context)) return null
        val cacheKey = "c:" + t.lowercase()
        val raw = cached(context, cacheKey) ?: run {
            val key = apiKey(context)
            val model = chooseModel(context, key) ?: return null
            generate(key, model, CLEAN_RULES, t, json = true)?.also { store(context, cacheKey, it) }
                ?: run { if (lastError?.startsWith("That Gemini model") == true) resetModel(context); null }
        } ?: return null
        return runCatching {
            val o = JSONObject(raw)
            Pick(o.optString("title").trim(), o.optString("year").take(4), if (o.optString("type") == "tv") "tv" else "movie")
        }.getOrNull()?.takeIf { it.title.length >= 2 }
    }

    // ---- plumbing ------------------------------------------------------------------------------

    private fun parseAnswer(raw: String): Answer? = runCatching {
        val o = JSONObject(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```"))
        val arr = o.optJSONArray("titles") ?: JSONArray()
        val picks = (0 until minOf(arr.length(), 25)).mapNotNull { i ->
            arr.optJSONObject(i)?.let { p ->
                Pick(p.optString("title").trim(), p.optString("year").take(4), if (p.optString("type") == "tv") "tv" else "movie")
            }?.takeIf { it.title.length >= 2 }
        }
        Answer(o.optString("label").take(80), picks)
    }.getOrNull()?.takeIf { it.picks.isNotEmpty() }

    @Volatile private var spareModels: List<String> = emptyList()

    /**
     * Google answers 503 when a model is briefly overloaded (common on the free tier).
     * Retry twice with short pauses, then try the spare models, before giving up.
     */
    private fun generate(key: String, model: String, rules: String, userText: String, json: Boolean): String? {
        val models = (listOf(model) + spareModels).distinct()
        for ((i, m) in models.withIndex()) {
            val attempts = if (i == 0) 3 else 1
            repeat(attempts) { attempt ->
                generateOnce(key, m, rules, userText, json)?.let { return it }
                if (lastStatus != 503 && lastStatus != 500) return null // a real error: don't hammer the service
                if (attempt < attempts - 1) Thread.sleep(if (attempt == 0) 1500L else 4000L)
            }
        }
        lastError = "Gemini is busy right now (Google's servers are overloaded). Try again in a minute; smart search still works."
        return null
    }

    @Volatile private var lastStatus = 0

    private fun generateOnce(key: String, model: String, rules: String, userText: String, json: Boolean): String? {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", rules))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userText)))))
            .put("generationConfig", JSONObject().put("temperature", 0.3).put("maxOutputTokens", 2048).apply {
                if (json) put("responseMimeType", "application/json")
            })
        val req = Request.Builder().url("$BASE/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val text = request(req) ?: return null
        return runCatching {
            val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            (0 until (parts?.length() ?: 0)).joinToString("") { parts!!.optJSONObject(it)?.optString("text").orEmpty() }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun request(req: Request): String? = try {
        http.newCall(req).execute().use { r ->
            lastStatus = r.code
            if (!r.isSuccessful) {
                lastError = when (r.code) {
                    400, 401, 403 -> "Gemini rejected the key. Check it in Settings."
                    404 -> "That Gemini model isn't available to this key."
                    429 -> { quotaHitAt = System.currentTimeMillis(); "Gemini's free quota is used up for now. Smart search still works." }
                    500, 503 -> "Gemini is busy right now (Google's servers are overloaded). Try again in a minute."
                    else -> "Gemini error ${r.code}"
                }
                null
            } else { lastError = null; r.body?.string() }
        }
    } catch (e: java.io.IOException) {
        lastStatus = 0
        lastError = "Can't reach Gemini (${e.javaClass.simpleName})."; null
    }

    private fun digest(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    private fun cached(context: Context, key: String): String? {
        val p = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
        val k = digest(key)
        val at = p.getLong("$k.t", 0L)
        if (at == 0L || System.currentTimeMillis() - at > CACHE_TTL_MS) return null
        return p.getString("$k.v", null)
    }

    private fun store(context: Context, key: String, value: String) {
        val p = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE)
        val k = digest(key)
        val e = p.edit().putString("$k.v", value.take(20_000)).putLong("$k.t", System.currentTimeMillis())
        if (p.all.size > 1600) p.all.keys.filter { it.endsWith(".t") }.sortedBy { p.getLong(it, 0L) }.take(400)
            .forEach { t -> e.remove(t); e.remove(t.removeSuffix(".t") + ".v") }
        e.apply()
    }

    /** Called when the model is no longer available (e.g. retired): pick a new one next time. */
    fun resetModel(context: Context) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(MODEL).remove(SPARES).apply() }
}
