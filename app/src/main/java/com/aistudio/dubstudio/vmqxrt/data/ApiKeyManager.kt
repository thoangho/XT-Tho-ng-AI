package com.aistudio.dubstudio.vmqxrt.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * ApiKeyManager - Quản lý API Key cho Gemini AI
 * Thuộc package chuẩn: com.aistudio.dubstudio.vmqxrt.data
 */
object ApiKeyManager {
    private const val TAG = "ApiKeyManager"
    private const val PREFS_NAME = "xthoang_ai_prefs"
    private const val KEY_GEMINI_API = "user_gemini_api_key"
    private const val KEY_GEMINI_API_KEYS_LIST = "user_gemini_api_keys_list"

    /**
     * Singleton instance hỗ trợ cú pháp ApiKeyManager.instance.getApiKey()
     */
    val instance: ApiKeyManager = this

    // Atomic / thread-safe round-robin counter for rotating keys
    private val keyRotationIndex = java.util.concurrent.atomic.AtomicInteger(0)

    // In-memory cache to ensure dynamic keys are available immediately across all background services
    @Volatile
    private var inMemoryCachedKeys: List<String> = emptyList()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Lấy key API đang hoạt động (dùng cho instance.getApiKey() và getApiKey())
     */
    fun getApiKey(context: Context? = null): String {
        return getSavedApiKey(context)
    }

    /**
     * Sanitizes raw API key string (trims, removes surrounding quotes or whitespace)
     */
    fun sanitizeApiKey(rawKey: String?): String {
        if (rawKey == null) return ""
        return rawKey.trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .trim()
    }

    /**
     * Validates an optional user-supplied Gemini API Key against gemini-3.8-flash.
     * Note: Firebase AI Logic (`Firebase.ai`) is built-in and requires no API key.
     */
    suspend fun validateGeminiApiKey(apiKey: String): Result<Boolean> {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isBlank() || cleanKey == "MY_GEMINI_API_KEY") {
            return Result.failure(IllegalArgumentException("Vui lòng nhập API Key hợp lệ."))
        }

        return withContext(Dispatchers.IO) {
            val model = "gemini-3.8-flash"
            val jsonBody = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply {
                                put("text", "ping")
                            })
                        })
                    })
                })
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$cleanKey"
            val request = Request.Builder()
                .url(url)
                .post(jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    when (response.code) {
                        200 -> {
                            Log.d(TAG, "API Key hợp lệ và hoạt động hoàn hảo với model $model!")
                            return@withContext Result.success(true)
                        }
                        400 -> return@withContext Result.failure(Exception("Định dạng API Key hoặc yêu cầu không hợp lệ (400)."))
                        401, 403 -> return@withContext Result.failure(Exception("API Key không hợp lệ hoặc đã bị vô hiệu hóa (Mã lỗi: ${response.code})."))
                        404 -> return@withContext Result.failure(Exception("Model Gemini không tìm thấy (404)."))
                        429 -> return@withContext Result.failure(Exception("API Key đã hết hạn ngạch truy vấn (Rate limit/Quota exceeded)."))
                        else -> return@withContext Result.failure(Exception("Lỗi kết nối máy chủ Google AI Studio (Mã lỗi: ${response.code})."))
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Validation failed", e)
                return@withContext Result.failure(Exception("Không thể kết nối đến Google AI Studio: ${e.localizedMessage ?: "Lỗi kết nối"}"))
            }
        }
    }

    /**
     * Tách chuỗi nhập đa dòng/dấu phẩy/chấm phẩy thành danh sách các API Key hợp lệ và không trùng lặp
     */
    fun parseApiKeys(rawText: String?): List<String> {
        if (rawText.isNullOrBlank()) return emptyList()
        return rawText.split("\n", ",", ";", "\t")
            .map { sanitizeApiKey(it) }
            .filter { it.isNotBlank() && it != "MY_GEMINI_API_KEY" }
            .distinct()
    }

    /**
     * Lấy danh sách tất cả các Gemini API Key người dùng đã nạp
     */
    fun getSavedApiKeys(context: Context? = null): List<String> {
        if (context == null) {
            return inMemoryCachedKeys
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(KEY_GEMINI_API_KEYS_LIST, null)
        val list = mutableListOf<String>()
        if (!jsonStr.isNullOrBlank()) {
            try {
                val array = JSONArray(jsonStr)
                for (i in 0 until array.length()) {
                    val k = sanitizeApiKey(array.optString(i))
                    if (k.isNotBlank() && k != "MY_GEMINI_API_KEY" && !list.contains(k)) {
                        list.add(k)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Lỗi phân tích cú pháp danh sách API Key: ${e.message}")
            }
        }
        if (list.isEmpty()) {
            val single = prefs.getString(KEY_GEMINI_API, "") ?: ""
            val clean = sanitizeApiKey(single)
            if (clean.isNotBlank() && clean != "MY_GEMINI_API_KEY") {
                list.add(clean)
            }
        }
        inMemoryCachedKeys = list
        return list
    }

    /**
     * Tổng hợp toàn bộ API Key tùy chọn người dùng đã nạp (nếu có).
     * Ứng dụng mặc định sử dụng Firebase AI Logic không cần API Key.
     */
    fun getActiveApiKeys(context: Context? = null, userKeyInput: String? = null): List<String> {
        val combined = mutableListOf<String>()
        val parsedInput = parseApiKeys(userKeyInput)
        combined.addAll(parsedInput)

        val saved = getSavedApiKeys(context)
        for (k in saved) {
            if (!combined.contains(k)) {
                combined.add(k)
            }
        }
        return combined
    }

    /**
     * Lưu danh sách nhiều API Key vào SharedPreferences và cập nhật cache tức thì
     */
    fun saveApiKeys(context: Context, keys: List<String>) {
        val cleanKeys = keys.map { sanitizeApiKey(it) }
            .filter { it.isNotBlank() && it != "MY_GEMINI_API_KEY" }
            .distinct()
        inMemoryCachedKeys = cleanKeys
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val jsonArray = JSONArray()
        cleanKeys.forEach { jsonArray.put(it) }
        val primaryKey = cleanKeys.firstOrNull() ?: ""
        prefs.edit()
            .putString(KEY_GEMINI_API_KEYS_LIST, jsonArray.toString())
            .putString(KEY_GEMINI_API, primaryKey)
            .apply()
    }

    /**
     * Lấy API Key đầu tiên hoặc key đơn lẻ
     */
    fun getSavedApiKey(context: Context? = null): String {
        val all = getSavedApiKeys(context)
        return all.firstOrNull() ?: ""
    }

    /**
     * Lưu 1 chuỗi chứa 1 hoặc nhiều API Key (phân cách bằng xuống dòng hoặc dấu phẩy)
     */
    fun saveApiKey(context: Context, key: String) {
        val parsed = parseApiKeys(key)
        saveApiKeys(context, parsed)
    }

    /**
     * Lấy key theo thứ tự xoay vòng Round-Robin từ danh sách
     */
    fun getNextRotatedKey(context: Context): String? {
        val allKeys = getSavedApiKeys(context)
        if (allKeys.isEmpty()) return null
        val idx = Math.floorMod(keyRotationIndex.getAndIncrement(), allKeys.size)
        return allKeys.getOrNull(idx)
    }

    /**
     * Cơ chế Round-Robin + Fallback
     */
    suspend fun <T> executeWithRoundRobinFallback(
        context: Context,
        candidateKeys: List<String> = emptyList(),
        action: suspend (apiKey: String) -> T?
    ): T? {
        val keys = if (candidateKeys.isNotEmpty()) {
            candidateKeys.map { sanitizeApiKey(it) }.filter { it.isNotBlank() && it != "MY_GEMINI_API_KEY" }.distinct()
        } else {
            getSavedApiKeys(context)
        }

        if (keys.isEmpty()) {
            return null
        }

        val startIndex = Math.floorMod(keyRotationIndex.getAndIncrement(), keys.size)
        val orderedKeys = List(keys.size) { i ->
            keys[(startIndex + i) % keys.size]
        }

        for ((attemptIndex, key) in orderedKeys.withIndex()) {
            try {
                val result = action(key)
                if (result != null) {
                    return result
                }
                Log.w(TAG, "Key #${attemptIndex + 1}/${orderedKeys.size} không trả về kết quả, thử key kế tiếp...")
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: e.message ?: ""
                Log.w(TAG, "Key #${attemptIndex + 1}/${orderedKeys.size} gặp lỗi ($msg). Tự động xoay vòng sang key tiếp theo...")
            }
        }
        return null
    }

    fun clearApiKey(context: Context) {
        inMemoryCachedKeys = emptyList()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_GEMINI_API)
            .remove(KEY_GEMINI_API_KEYS_LIST)
            .apply()
    }
}
