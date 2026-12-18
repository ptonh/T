package com.phoneshare.app.tv

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class TvHttpResult(val code: Int, val body: String, val headers: Map<String, String>)

object TvApi {
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    fun request(
        method: String,
        url: String,
        body: String?,
        name: String?,
        token: String?,
        lgrant: String?,
        connectMs: Int = 10000,
        readMs: Int = 15000
    ): TvHttpResult {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = connectMs
            c.readTimeout = readMs
            c.setRequestProperty("Cache-Control", "no-store")
            c.setRequestProperty("Accept", "application/json")
            if (!name.isNullOrEmpty()) c.setRequestProperty("x-name", enc(name))
            if (!token.isNullOrEmpty()) c.setRequestProperty("x-token", token)
            // 电视同步不带 x-dev；lgrant 空也带空串
            c.setRequestProperty("x-lgrant", lgrant ?: "")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val headers = HashMap<String, String>()
            // common response headers we care about
            for (h in listOf("x-rv", "x-call", "X-Rv", "X-Call")) {
                val v = c.getHeaderField(h)
                if (!v.isNullOrEmpty()) headers[h.lowercase()] = v
            }
            // also scan
            var i = 0
            while (true) {
                val k = c.getHeaderFieldKey(i) ?: break
                val v = c.getHeaderField(i)
                if (k.equals("x-rv", true) || k.equals("x-call", true)) {
                    headers[k.lowercase()] = v ?: ""
                }
                i++
            }
            return TvHttpResult(code, text, headers)
        } finally {
            c.disconnect()
        }
    }

    fun info(base: String): JSONObject {
        val r = request("GET", "$base/api/info", null, null, null, null)
        if (r.code !in 200..299) throw IOException("info HTTP ${r.code}")
        return JSONObject(r.body.ifEmpty { "{}" })
    }

    fun join(base: String, name: String, pass: String, apw: String, token: String): TvHttpResult {
        val body = JSONObject()
            .put("name", name)
            .put("pass", pass)
            .put("apw", apw)
            .put("token", token)
            .toString()
        return request("POST", "$base/api/join", body, null, null, null)
    }

    fun loginVerify(base: String, pass: String, name: String, token: String, lgrant: String): TvHttpResult {
        val body = JSONObject().put("pass", pass).toString()
        return request("POST", "$base/api/login/verify", body, name, token, lgrant)
    }

    fun rooms(base: String, sess: TvPrefs.Session): TvHttpResult =
        request("GET", "$base/api/rooms", null, sess.name, sess.token, sess.lgrant)

    fun friendResp(base: String, sess: TvPrefs.Session, id: Long, accept: Int): TvHttpResult {
        val body = JSONObject().put("id", id).put("accept", accept).toString()
        return request("POST", "$base/api/friend/resp", body, sess.name, sess.token, sess.lgrant)
    }

    fun syncLight(base: String, sess: TvPrefs.Session): TvHttpResult =
        request(
            "GET",
            "$base/api/sync?after=9007199254740991",
            null,
            sess.name,
            sess.token,
            sess.lgrant,
            readMs = 12000
        )

    fun callStart(base: String, sess: TvPrefs.Session, room: Long, voice: Boolean): TvHttpResult {
        val body = JSONObject().put("room", room).put("voice", voice).toString()
        return request("POST", "$base/api/call/start", body, sess.name, sess.token, sess.lgrant)
    }

    fun callAccept(base: String, sess: TvPrefs.Session, id: String): TvHttpResult {
        val body = JSONObject().put("id", id).toString()
        return request("POST", "$base/api/call/accept", body, sess.name, sess.token, sess.lgrant)
    }

    fun callEnd(base: String, sess: TvPrefs.Session, id: String): TvHttpResult {
        val body = JSONObject().put("id", id).toString()
        return request("POST", "$base/api/call/end", body, sess.name, sess.token, sess.lgrant)
    }

    fun callHb(base: String, sess: TvPrefs.Session, id: String): TvHttpResult {
        val body = JSONObject().put("id", id).toString()
        return request("POST", "$base/api/call/hb", body, sess.name, sess.token, sess.lgrant)
    }

    fun accountPwGet(base: String, sess: TvPrefs.Session): TvHttpResult =
        request("GET", "$base/api/account/pw", null, sess.name, sess.token, sess.lgrant)

    fun accountPwSet(base: String, sess: TvPrefs.Session, old: String, pass: String): TvHttpResult {
        val body = JSONObject().put("old", old).put("pass", pass).toString()
        return request("POST", "$base/api/account/pw", body, sess.name, sess.token, sess.lgrant)
    }

    fun parseCode(body: String): String? = try {
        JSONObject(body).optString("code").ifEmpty { null }
    } catch (_: Throwable) {
        null
    }
}
