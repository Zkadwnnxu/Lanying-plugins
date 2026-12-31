package com.github.tvbox.osc.mobile.ext.music

import android.content.Context
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import kotlin.coroutines.resume

internal val qualityLabels = mapOf("master" to "Master", "atmos" to "Atmos", "dolby" to "Dolby", "flac24bit" to "Hi-Res",
    "flac" to "无损", "320k" to "极高", "192k" to "192K", "128k" to "标准")
internal fun providerOptions(list: JSONArray?): List<String> {
    val keys = List(list?.length() ?: 0) { list?.optString(it) }.map { if (it == "hires") "flac24bit" else it }
    return qualityLabels.keys.filter { it in keys }
}
internal fun qualityOptions(list: JSONArray?): List<String> =
    qualityLabels.keys.filter { key -> list != null && (0 until list.length()).any { list.optString(it) == key } }

internal data class ScriptInfo(val version: String, val platforms: List<String>, val active: String, val subscription: String = "") {
    fun json() = JSONObject().put("version", version).put("platforms", JSONArray(platforms)).put("active", active).put("subscription", subscription)
    val platformName get() = platformLabel(active)
}

internal fun platformLabel(id: String) = when (id) {
    "tx" -> "QQ音乐"
    "wy" -> "网易云音乐"
    "kw" -> "酷我音乐"
    "kg" -> "酷狗音乐"
    "mg" -> "咪咕音乐"
    else -> id
}

internal fun scriptInfo(data: JSONObject): ScriptInfo {
    val list = data.getJSONArray("platforms")
    val ids = List(list.length()) { list.getString(it) }.distinct()
    require(ids.size in 1..24 && ids.all { it.matches(Regex("[a-zA-Z0-9_-]{1,24}")) })
    return ScriptInfo(data.getString("version"), ids, data.optString("active").takeIf { it in ids } ?: ids.first(), data.optString("subscription"))
}

// A single resolution may contact several services. Do not attribute a
// secondary request's refusal to the entire operation or print raw URLs.
internal class ResolutionFailures {
    private val reasons = linkedSetOf<String>()

    fun connection(error: Exception) {
        reasons += networkReason(error)
    }

    fun response(status: Int, body: String) {
        if (status !in 200..299) {
            reasons += "HTTP $status"
            return
        }
        if (!body.trimStart().startsWith("{")) return
        val code = try { JSONObject(body).optInt("code") } catch (_: org.json.JSONException) { return }
        if (code in 400..599) reasons += "业务码 $code"
    }

    fun providerMessage(action: String, failure: String): String {
        val stage = when (action) {
            "play" -> "播放解析"
            "lyrics" -> "歌词加载"
            "inspect" -> "插件检查"
            "search", "searchLists" -> "搜索"
            else -> "目录加载"
        }
        val reason = when (failure) {
            "timeout" -> "等待插件响应超时，请稍后重试"
            "runtime" -> "音乐运行库未就绪，请更新音乐插件"
            "TypeError" -> "脚本调用或数据类型不匹配"
            "ReferenceError" -> "脚本引用了未定义的接口或变量"
            "SyntaxError" -> "脚本或返回数据存在语法错误"
            "RangeError" -> "脚本参数超出范围"
            "worker" -> "无法启动插件脚本"
            "dependency" -> "插件依赖暂不支持"
            "unsupported" -> "插件未提供此功能"
            "empty" -> "插件未返回有效播放地址"
            "size" -> "返回数据过大"
            "protocol" -> "返回格式不正确"
            "network", "http" -> "网络请求失败"
            else -> "插件执行异常"
        }
        val detail = reasons.take(4).joinToString("、")
        if (failure == "network" || failure == "http") {
            return "${stage}失败，" + (if (detail.isEmpty()) reason else detail) + "。"
        }
        return "${stage}失败，$reason。" + if (detail.isEmpty()) "" else "请求记录：$detail。"
    }

    fun message(): String {
        val detail = reasons.take(4).joinToString("、")
        return if (detail.isEmpty()) "音源未返回地址，请检查曲目授权或切换音源。"
        else "音源未返回地址。请求过程中出现$detail。请检查音源或切换音源。"
    }
}

internal class SourceLimited(val seconds: Long, val source: String? = null) : Exception()

// One worker invocation. Keep retries separate from the steps requested by the script.
internal class ScriptRequests(media: Boolean) {
    private val maxSteps = if (media) 24 else 12
    private val maxAttempts = if (media) maxSteps + 3 else maxSteps
    private var steps = 0
    private var retries = 0
    private var previousFailure: Pair<String, String>? = null
    private var consecutive = 0
    private var rejected = 0
    private var rejectedTotal = 0
    private var reason = ""
    val failures = ResolutionFailures()

    suspend fun execute(msg: JSONObject, send: () -> JSONObject): JSONObject? {
        if (steps >= maxSteps || steps + retries >= maxAttempts) {
            val detail = if (reason.isBlank()) "" else "最近一次失败为$reason。"
            throw ScriptImportError("本次操作已达 $maxSteps 个请求步骤，其中 $rejectedTotal 次未通过本地校验，已停止。$detail")
        }
        steps++
        val options = msg.optJSONObject("options")
        val get = (options?.optString("method", "GET") ?: "GET").equals("GET", true)
        val key = msg.getString("url") to (options?.toString() ?: "{}")
        if (get && key == previousFailure && consecutive >= 3)
            throw ScriptImportError("插件重复请求同一地址，连续失败 3 次（$reason），已停止。")
        var attempted = false
        val reply = try {
            musicRead(get && retries < 3 && steps + retries < maxAttempts, ::retryableReply) {
                if (attempted) retries++
                attempted = true
                send()
            }
        } catch (e: CancellationException) { throw e }
        catch (e: SourceLimited) { throw e }
        catch (e: Exception) {
            failures.connection(e)
            reason = networkReason(e)
            // A script may rotate endpoints or timestamps after each local rejection.
            if (e is MusicRequestError) {
                rejectedTotal++
                rejected++
                if (rejected >= 3) throw ScriptImportError("连续 3 次未通过本地请求校验，已停止本次操作。最后原因为$reason。")
            } else rejected = 0
            null
        }
        if (reply != null) {
            rejected = 0
            val wait = retryDelaySeconds(reply)
            if (wait > 0) throw SourceLimited(wait)
            val status = reply.optInt("statusCode")
            failures.response(status, reply.optString("body"))
            if (status in 200..299) {
                previousFailure = null
                consecutive = 0
                return reply
            }
            reason = "HTTP $status"
        }
        consecutive = if (key == previousFailure) consecutive + 1 else 1
        previousFailure = key
        return reply
    }
}

internal fun retryableReply(reply: JSONObject): Boolean =
    transientStatus(reply.optInt("statusCode")) && reply.optJSONObject("headers")?.has("retry-after") != true &&
        retryDelaySeconds(reply) == 0L

internal fun retryDelaySeconds(reply: JSONObject): Long {
    val status = reply.optInt("statusCode")
    if (status != 429) {
        val body = reply.optString("body")
        if (!body.contains("请求频率过高")) return 0
        val message = try { JSONObject(body).optString("msg") } catch (_: org.json.JSONException) { return 0 }
        if (!message.contains("请求频率过高")) return 0
    }
    val retry = reply.optJSONObject("headers")?.optString("retry-after").orEmpty().trim()
    retry.toLongOrNull()?.takeIf { it > 0 }?.let { return it.coerceAtMost(86400L) }
    if (retry.isNotEmpty()) {
        try {
            val until = java.time.ZonedDateTime.parse(retry, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
            val ms = until.toInstant().toEpochMilli() - System.currentTimeMillis()
            if (ms > 0) return ((ms + 999) / 1000).coerceAtMost(86400L)
        } catch (_: java.time.format.DateTimeParseException) { /* Missing or invalid delay. */ }
    }
    return 60
}

internal class ResolutionWindow {
    private val deadlines = mutableMapOf<String, Long>()
    @Synchronized fun limit(source: String, seconds: Long, now: Long) {
        deadlines[source] = maxOf(deadlines[source] ?: 0L, now + seconds * 1000)
    }

    suspend fun <T> catalog(source: String, now: () -> Long, load: suspend () -> T): T {
        fun cooldown(seconds: Long): Nothing =
            throw ScriptImportError("目录请求过于频繁，请在 $seconds 秒后重试或切换音源。")
        val wait = remaining(source, now())
        if (wait > 0) cooldown(wait)
        return try {
            load()
        } catch (e: SourceLimited) {
            val time = now()
            limit(source, e.seconds, time)
            cooldown(remaining(source, time))
        }
    }

    @Synchronized fun remaining(source: String, now: Long): Long {
        val delta = (deadlines[source] ?: return 0L) - now
        if (delta <= 0) deadlines.remove(source)
        return (delta.coerceAtLeast(0) + 999) / 1000
    }

    fun duplicate(source: String?, url: String?, next: String?, target: String, loading: Boolean) =
        loading && source != null && source == next && url == target
}

internal class ScriptImportError(message: String) : IllegalArgumentException(message)

private fun metadata(text: String): JSONObject {
    fun tag(key: String) = Regex("""(?m)^\s*(?:\*|//)?\s*@${key}[ \t]+([^\r\n*]{1,64})""")
        .find(text.take(4096))?.groupValues?.get(1)?.trim().orEmpty()
    val name = tag("name")
    if (name.isBlank() || name.length > 40) throw ScriptImportError("脚本缺少有效的 @name 名称。")
    val version = tag("version").ifEmpty { "未知" }
    return JSONObject().put("name", name).put("version", version)
        .put("author", tag("author")).put("description", tag("description")).put("homepage", tag("homepage"))
}

internal fun scriptSource(text: String, platforms: String, link: String? = null): MusicSource {
    val meta = metadata(text)
    val name = meta.getString("name")
    val info = scriptInfo(JSONObject().put("version", meta.getString("version")).put("platforms", JSONArray(platforms)))
    return MusicSource(link ?: "file-js:$name", name, false, info)
}

internal fun readSourceText(stream: InputStream): String = stream.bufferedReader().use { reader ->
    buildString {
        val buffer = CharArray(8192)
        while (true) {
            val n = reader.read(buffer)
            if (n < 0) break
            if (length + n > 1024 * 1024) throw ScriptImportError("音乐源超过大小限制。")
            append(buffer, 0, n)
        }
    }.removePrefix("\uFEFF")
}

// The worker can only exchange JSON with the bounded request loop. The parent
// has no Android JS bridge. Its opaque origin and CSP also apply to the blob worker.
private const val BOOT = """
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; connect-src 'none'; worker-src blob:; script-src 'unsafe-inline' 'unsafe-eval' blob:">
<script>
let result = null;
let worker;
const pending = [];
function poll() { return result === null ? pending.shift() || null : result; }
function inspect(text, meta, track) {
  const setup = `
    self.window = self;
    $LYRIC_READER
    const track = ` + JSON.stringify(track) + `;
    const calls = new Map();
    let sequence = 0;
    self.onmessage = event => {
      const {id, reply} = event.data;
      const cb = calls.get(id);
      calls.delete(id);
      if (!cb) return;
      if (!reply) return cb(new Error('Request failed'), null, null);
      try { reply.body = JSON.parse(reply.body); } catch (_) {}
      cb(null, reply, reply.body);
    };
    self.console = {log(){},warn(){},error(){},info(){},debug(){}};
    const listeners = new Map();
    self.lx = {
      version:'2.0.0', env:'mobile', currentScriptInfo:` + JSON.stringify({...meta,rawScript:text}) + `,
      EVENT_NAMES:{request:'request',inited:'inited',updateAlert:'updateAlert'},
      on:async(event, listener)=>{
        if (typeof listener !== 'function') throw TypeError('Invalid listener');
        listeners.set(event, listener);
      },
      request:(url, options, callback)=>{
        const done = typeof options === 'function' ? options : callback;
        if (typeof done !== 'function') throw Error('Offline registration');
        if (track) {
          const id = ++sequence;
          calls.set(id, done);
          postMessage({id,url,options:typeof options === 'object' ? options : {}});
          return ()=>calls.delete(id);
        }
        const timer = setTimeout(()=>done(new Error('Offline registration'), null, null), 0);
        return ()=>clearTimeout(timer);
      },
      utils:{crypto:{},buffer:{
        from:(value, encoding)=>{
          if (typeof value !== 'string') return new Uint8Array(value);
          if (encoding === 'base64') return Uint8Array.from(atob(value), c=>c.charCodeAt(0));
          if (encoding === 'hex') return Uint8Array.from(value.match(/../g)||[], h=>parseInt(h,16));
          return new TextEncoder().encode(value);
        },
        bufToString:(bytes, encoding)=>{
          const data = new Uint8Array(bytes);
          if (encoding === 'hex') return Array.from(data, b=>b.toString(16).padStart(2,'0')).join('');
          if (encoding === 'base64') return btoa(Array.from(data, b=>String.fromCharCode(b)).join(''));
          return new TextDecoder().decode(data);
        }
      }},
      send:async(event, data)=>{
        if (event !== 'inited') return;
        const sources = data.sources || {};
        if (track) {
          const source = track.source, config = sources[source];
          const declared = config && Array.isArray(config.qualitys) ? config.qualitys : [];
          const quality = track.allowed?.length ? declared.filter(q=>track.allowed.includes(q)) : declared;
          const type = quality.includes(track.preferred) ? track.preferred : ['flac24bit','flac','320k','128k'].find(q=>quality.includes(q)) || quality[0] || '128k';
          setTimeout(async()=>{
            try {
              if (track.action === 'lyric') {
                if (!config || !config.actions.includes('lyric')) return postMessage({lyric:''});
                const value = await listeners.get('request')({source, action:'lyric', info:{musicInfo:track.musicInfo}});
                return postMessage({lyric:lyricText(value)});
              }
              if (!config || !config.actions.includes('musicUrl') || (track.allowed?.length && !quality.includes(type))) throw Error();
              const info = {type, musicInfo:track.musicInfo};
              const answer = await listeners.get('request')({source, action:'musicUrl', info});
              const link = typeof answer === 'string' ? answer : answer && answer.url;
              postMessage({options:quality, requested:type, link:typeof link === 'string' ? link : ''});
            } catch (_) { postMessage({link:''}); }
          },0);
          return;
        }
        postMessage(Object.keys(sources).filter(k => k !== 'local' &&
          Array.isArray(sources[k].actions) && sources[k].actions.includes('musicUrl')));
      }
    };
  `;
  const url = URL.createObjectURL(new Blob([setup, '\n', text], {type:'text/javascript'}));
  worker = new Worker(url);
  const finish = ids => {
    worker.terminate();
    URL.revokeObjectURL(url);
    result = ids;
  };
  worker.onmessage = e => {
    if (track) {
      const msg = e.data || {};
      if (track.action === 'lyric' && typeof msg.lyric === 'string') return finish({lyric:msg.lyric.slice(0,120000)});
      if (typeof msg.link === 'string') return finish({link:msg.link.slice(0,8193), requested:typeof msg.requested==='string'?msg.requested.slice(0,20):'', options:Array.isArray(msg.options) ? msg.options.filter(q=>typeof q === 'string' && q.length<20).slice(0,16) : []});
      if (Number.isInteger(msg.id) && typeof msg.url === 'string' && pending.length < 8) {
        const data = JSON.stringify(msg);
        if (data.length < 65536) pending.push(msg);
        else finish([]);
      } else finish([]);
      return;
    }
    finish(Array.isArray(e.data) && e.data.length <= 24 &&
    e.data.every(k => typeof k === 'string' && /^[a-zA-Z0-9_-]{1,24}$/.test(k)) ? e.data : []);
  };
  worker.onerror = e => { e.preventDefault(); finish([]); };
}
</script>"""

@Suppress("SetJavaScriptEnabled")
internal suspend fun inspectScript(context: Context, text: String, link: String?): MusicSource =
    scriptSource(text, runWorker(context, text, null), link)

internal suspend fun resolveTrack(context: Context, text: String, song: Song,
    preferred: String = "", onOptions: (List<String>, String) -> Unit = { _, _ -> }): String =
    runWorker(context, text, lxInput(song).put("preferred", preferred), onOptions)

internal val providerCrypto by lazy {
    val bytes = java.util.Base64.getDecoder().decode(MusicRuntimeData.encoded())
    java.util.zip.GZIPInputStream(java.io.ByteArrayInputStream(bytes)).bufferedReader().use { it.readText() }
}

// A worker can reply immediately after startup or a network response. Keep the
// original 80 ms cadence for slow workers and for non-media jobs.
internal suspend fun awaitWorkerMessage(media: Boolean, poll: suspend (Long) -> String): String {
    var wait = if (media) 10L else 80L
    while (true) {
        val message = poll(wait)
        if (message != "null") return message
        wait = when (wait) {
            10L -> 20L
            20L -> 50L
            else -> 80L
        }
    }
}

// Build the large script argument while the WebView loads its isolated page.
// Both operations belong to the caller's timeout and cancellation scope.
internal suspend fun workerInvocation(
    text: String, track: JSONObject?, provider: Boolean, loadPage: suspend () -> Unit
): String = coroutineScope {
    val invocation = async(Dispatchers.Default) {
        val meta = if (provider) JSONObject().put("crypto", providerCrypto) else metadata(text)
        "inspect(" + JSONObject.quote(text) + "," + meta + "," + track + ")"
    }
    loadPage()
    invocation.await()
}

internal suspend fun runWorker(context: Context, text: String, track: JSONObject?, onOptions: (List<String>, String) -> Unit = { _, _ -> }, provider: Boolean = false): String =
    withContext(Dispatchers.Main) {
        val view = WebView(context)
        try {
            view.settings.apply {
                blockNetworkLoads = true
                allowContentAccess = false
                allowFileAccess = false
                javaScriptEnabled = true
            }
            val ids = withTimeoutOrNull(if (track == null) 6000L else 40000L) {
                val invocation = workerInvocation(text, track, provider) {
                    suspendCancellableCoroutine<Unit> { ready ->
                        view.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String) {
                                if (ready.isActive) ready.resume(Unit)
                            }
                        }
                        val page = if (provider) PROVIDER_BOOT else BOOT
                        view.loadData(Base64.encodeToString(page.toByteArray(), Base64.NO_WRAP), "text/html", "base64")
                    }
                }
                view.evaluateJavascript(invocation, null)
                var value = "null"
                val media = track != null && (if (provider) track.optString("action") == "play" else track.optString("action") != "lyric")
                val requests = ScriptRequests(media)
                val failures = requests.failures
                val probeQuality = mutableMapOf<String, String>()
                while (value == "null") {
                    value = awaitWorkerMessage(media) { wait ->
                        delay(wait)
                        suspendCancellableCoroutine { pending ->
                            view.evaluateJavascript("poll()") { if (pending.isActive) pending.resume(it ?: "null") }
                        }
                    }
                    if (track == null) break
                    if (!value.startsWith("{")) throw ScriptImportError("音源执行失败，请检查脚本兼容性。")
                    val msg = JSONObject(value)
                    if (!provider && track.optString("action") == "lyric" && msg.has("lyric")) break
                    if (provider && msg.has("result")) {
                        val result = msg.getJSONObject("result")
                        if (track.optString("action") == "play" && result.optJSONObject("prepared") == null &&
                            (result.opt("url") as? String).isNullOrBlank()) {
                            throw ScriptImportError(failures.providerMessage("play", "empty"))
                        }
                        result.remove("probeQuality")
                        probeQuality[result.optString("url")]?.let { result.put("probeQuality", it) }
                        value = result.toString()
                        break
                    }
                    if (provider && msg.has("failed")) throw ScriptImportError(
                        failures.providerMessage(track.optString("action"), msg.optString("failed"))
                    )
                    if (!provider && msg.has("link")) {
                        onOptions(qualityOptions(msg.optJSONArray("options")), msg.optString("requested"))
                        val url = msg.optString("link")
                        if (url.isBlank()) throw ScriptImportError(failures.message())
                        value = withContext(Dispatchers.IO) { checkedPlaybackUrl(scriptEndpoint(url)) }
                        break
                    }
                    val callback = withContext(Dispatchers.IO) {
                        val reply = requests.execute(msg) {
                            if (provider) providerRequest(msg, media) else scriptRequest(msg)
                        }
                        (reply?.remove("probeQuality") as? String)?.let { probeQuality[msg.getString("url")] = it }
                        val response = JSONObject().put("id", msg.getInt("id")).put("reply", reply ?: JSONObject.NULL)
                        "worker.postMessage(" + response + ")"
                    }
                    view.evaluateJavascript(callback, null)
                    value = "null"
                }
                value
            }
            if (provider && track != null && ids == null) {
                throw ScriptImportError(ResolutionFailures().providerMessage(track.optString("action"), "timeout"))
            }
            if (track != null && ids == null) throw ScriptImportError("音源解析超时，请切换音源。")
            if (ids == null) throw ScriptImportError("脚本初始化超时，未收到 LX 注册事件。")
            if (ids == "[]") throw ScriptImportError("脚本执行失败或未注册支持 musicUrl 的平台。")
            ids
        } finally {
            view.destroy()
        }
    }
