
package com.aistudy.aistudy.ask

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

object GeminiClient {

    private const val TAG = "GeminiClient"
    private const val MODEL = "gemini-3.5-flash"

    fun ask(apiKey: String, prompt: String): String {

        Log.d(TAG, "Request started. Model=$MODEL")

        val urlString =
            "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent"

        val url = URL(urlString)
        val conn = url.openConnection() as HttpURLConnection

        try {
            conn.requestMethod = "POST"

            conn.setRequestProperty(
                "Content-Type",
                "application/json"
            )

            conn.setRequestProperty(
                "x-goog-api-key",
                apiKey
            )

            conn.doOutput = true
            conn.connectTimeout = 30000
            conn.readTimeout = 60000

            // Create request body
            val part = JSONObject()
            part.put("text", prompt)

            val content = JSONObject()
            content.put(
                "parts",
                JSONArray().put(part)
            )

            val body = JSONObject()
            body.put(
                "contents",
                JSONArray().put(content)
            )

            val bytes = body.toString()
                .toByteArray(StandardCharsets.UTF_8)

            Log.d(TAG, "Sending request. Bytes=${bytes.size}")

            conn.outputStream.use { os ->
                os.write(bytes)
            }

            // Read response
            val code = conn.responseCode

            Log.d(TAG, "HTTP response code=$code")

            val responseStream = if (code in 200..299) {
                conn.inputStream
            } else {
                conn.errorStream
                    ?: throw Exception("HTTP $code: No error response")
            }

            val reader = BufferedReader(
                InputStreamReader(
                    responseStream,
                    StandardCharsets.UTF_8
                )
            )

            val responseBody = reader.use {
                it.readText()
            }

            if (code !in 200..299) {
                Log.e(TAG, "API error: $responseBody")
                throw Exception("HTTP $code: $responseBody")
            }

            Log.d(TAG, "Response received successfully")

            // Parse Gemini response
            val json = JSONObject(responseBody)

            val candidates = json.optJSONArray("candidates")
                ?: throw Exception(
                    "Gemini returned no candidates: $responseBody"
                )

            if (candidates.length() == 0) {
                throw Exception("Gemini returned an empty response")
            }

            val responseText = candidates
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .optString("text", "")

            if (responseText.isBlank()) {
                throw Exception("Gemini response text is empty")
            }

            Log.d(
                TAG,
                "AI response length=${responseText.length}"
            )

            return responseText

        } finally {
            conn.disconnect()
        }
    }
}
