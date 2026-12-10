package com.yuvaranjan.classscoreboard

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

sealed class RemoteEvent {
    data class ScoreUpdate(
        val subjectId: String,
        val scoreA: Int,
        val scoreB: Int,
        val team: String? = null,
        val delta: Int? = null,
        val isReset: Boolean = false
    ) : RemoteEvent()
    data class SubjectChange(val subjectId: String) : RemoteEvent()
    data object ClassroomRefresh : RemoteEvent()
}

/**
 * Lightweight Supabase PostgREST RPC + Realtime Broadcast WebSocket client.
 * Uses OkHttp directly to keep APK size and memory footprint minimal on smart boards.
 */
object SupabaseSyncClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val refCounter = AtomicInteger(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val _syncStatus = MutableStateFlow(SyncStatus.OFFLINE)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _events = MutableSharedFlow<RemoteEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<RemoteEvent> = _events.asSharedFlow()

    private var webSocket: WebSocket? = null
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null
    private var activeClassroomId: String? = null
    private var reconnectAttempt = 0

    fun connectRealtime(classroomId: String, forceReconnect: Boolean = false) {
        if (!forceReconnect && activeClassroomId == classroomId && webSocket != null) return
        disconnectRealtime()
        activeClassroomId = classroomId
        reconnectAttempt = 0
        openSocket(classroomId)
    }

    fun disconnectRealtime() {
        activeClassroomId = null
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        webSocket?.close(1000, "Disconnected")
        webSocket = null
        _syncStatus.value = SyncStatus.OFFLINE
    }

    private fun openSocket(classroomId: String) {
        _syncStatus.value = SyncStatus.CONNECTING
        val wsBase = BuildConfig.SUPABASE_URL
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
            .trimEnd('/')
        val wsUrl = "$wsBase/realtime/v1/websocket?apikey=${BuildConfig.SUPABASE_PUBLISHABLE_KEY}&vsn=1.0.0"

        val request = Request.Builder().url(wsUrl).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt = 0
                val joinPayload = JSONObject().apply {
                    put("topic", "realtime:classroom:$classroomId")
                    put("event", "phx_join")
                    put(
                        "payload",
                        JSONObject().apply {
                            put(
                                "config",
                                JSONObject().apply {
                                    put(
                                        "broadcast",
                                        JSONObject().apply {
                                            put("ack", false)
                                            put("self", false)
                                        }
                                    )
                                }
                            )
                        }
                    )
                    put("ref", nextRef())
                }
                webSocket.send(joinPayload.toString())
                _syncStatus.value = SyncStatus.LIVE
                startHeartbeat()
                _events.tryEmit(RemoteEvent.ClassroomRefresh)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                parseSocketMessage(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleDisconnect(classroomId)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                handleDisconnect(classroomId)
            }
        })
    }

    private fun handleDisconnect(classroomId: String) {
        heartbeatJob?.cancel()
        heartbeatJob = null
        webSocket = null
        if (activeClassroomId != classroomId) {
            _syncStatus.value = SyncStatus.OFFLINE
            return
        }
        _syncStatus.value = SyncStatus.OFFLINE
        scheduleReconnect(classroomId)
    }

    private fun scheduleReconnect(classroomId: String) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val backoffMs = minOf(15_000L, 1_000L * (1L shl minOf(reconnectAttempt, 4)))
            reconnectAttempt++
            delay(backoffMs)
            if (isActive && activeClassroomId == classroomId) {
                openSocket(classroomId)
            }
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(25_000L)
                val hb = JSONObject().apply {
                    put("topic", "phoenix")
                    put("event", "heartbeat")
                    put("payload", JSONObject())
                    put("ref", nextRef())
                }
                webSocket?.send(hb.toString())
            }
        }
    }

    private fun parseSocketMessage(text: String) {
        runCatching {
            val root = JSONObject(text)
            val event = root.optString("event")
            if (event != "broadcast") return
            val outerPayload = root.optJSONObject("payload") ?: return
            val broadcastEvent = outerPayload.optString("event")
            val data = outerPayload.optJSONObject("payload") ?: JSONObject()

            when (broadcastEvent) {
                "score_update" -> {
                    val subjectId = data.optString("subject_id")
                    if (subjectId.isNotBlank()) {
                        val team = data.optString("team").takeIf { it == "A" || it == "B" }
                        val delta = if (data.has("delta")) data.optInt("delta") else null
                        val isReset = data.optBoolean("reset", false)
                        _events.tryEmit(
                            RemoteEvent.ScoreUpdate(
                                subjectId = subjectId,
                                scoreA = data.optInt("score_a", 0),
                                scoreB = data.optInt("score_b", 0),
                                team = team,
                                delta = delta,
                                isReset = isReset
                            )
                        )
                    }
                }
                "subject_change" -> {
                    val subjectId = data.optString("subject_id")
                    if (subjectId.isNotBlank()) {
                        _events.tryEmit(RemoteEvent.SubjectChange(subjectId))
                    }
                }
                "classroom_refresh" -> {
                    _events.tryEmit(RemoteEvent.ClassroomRefresh)
                }
            }
        }
    }

    fun broadcastScoreUpdate(
        subjectId: String,
        scoreA: Int,
        scoreB: Int,
        team: String? = null,
        delta: Int? = null,
        isReset: Boolean = false
    ) {
        sendBroadcast(
            event = "score_update",
            payload = JSONObject().apply {
                put("subject_id", subjectId)
                put("score_a", scoreA)
                put("score_b", scoreB)
                if (team != null) put("team", team)
                if (delta != null) put("delta", delta)
                if (isReset) put("reset", true)
            }
        )
    }

    fun broadcastSubjectChange(subjectId: String) {
        sendBroadcast(
            event = "subject_change",
            payload = JSONObject().apply {
                put("subject_id", subjectId)
            }
        )
    }

    private fun sendBroadcast(event: String, payload: JSONObject) {
        val classroomId = activeClassroomId ?: return
        val ws = webSocket ?: return
        val frame = JSONObject().apply {
            put("topic", "realtime:classroom:$classroomId")
            put("event", "broadcast")
            put(
                "payload",
                JSONObject().apply {
                    put("type", "broadcast")
                    put("event", event)
                    put("payload", payload)
                }
            )
            put("ref", nextRef())
        }
        ws.send(frame.toString())
    }

    suspend fun pairClassroom(joinCode: String): Result<ClassroomSnapshot> {
        val body = JSONObject().apply {
            put("p_join_code", joinCode.trim().uppercase())
        }
        return callRpc("pair_classroom", body).mapCatching { raw ->
            parseClassroomSnapshot(JSONObject(raw))
        }
    }

    suspend fun fetchClassroomState(joinCode: String): Result<ClassroomSnapshot> {
        return pairClassroom(joinCode)
    }

    suspend fun adjustScore(
        joinCode: String,
        subjectId: String,
        team: String,
        delta: Int
    ): Result<Pair<Int, Int>> {
        val body = JSONObject().apply {
            put("p_join_code", joinCode)
            put("p_subject_id", subjectId)
            put("p_team", team)
            put("p_delta", delta)
            put("p_source", "smartboard")
        }
        return callRpc("adjust_score", body).mapCatching { raw ->
            val obj = JSONObject(raw)
            obj.getInt("score_a") to obj.getInt("score_b")
        }
    }

    suspend fun resetSubjectScores(joinCode: String, subjectId: String): Result<Unit> {
        val body = JSONObject().apply {
            put("p_join_code", joinCode)
            put("p_subject_id", subjectId)
            put("p_source", "smartboard")
        }
        return callRpc("reset_subject_scores", body).map { Unit }
    }

    suspend fun setActiveSubject(joinCode: String, subjectId: String): Result<Unit> {
        val body = JSONObject().apply {
            put("p_join_code", joinCode)
            put("p_subject_id", subjectId)
        }
        return callRpc("set_active_subject", body).map { Unit }
    }

    private suspend fun callRpc(functionName: String, body: JSONObject): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
                val key = BuildConfig.SUPABASE_PUBLISHABLE_KEY
                val request = Request.Builder()
                    .url("$baseUrl/rest/v1/rpc/$functionName")
                    .addHeader("apikey", key)
                    .addHeader("Authorization", "Bearer $key")
                    .addHeader("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMediaType))
                    .build()

                client.newCall(request).execute().use { response ->
                    val responseBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val message = runCatching {
                            JSONObject(responseBody).optString("message").ifBlank { responseBody }
                        }.getOrDefault(responseBody)
                        throw IllegalStateException(message.ifBlank { "HTTP ${response.code}" })
                    }
                    responseBody
                }
            }
        }

    private fun parseClassroomSnapshot(obj: JSONObject): ClassroomSnapshot {
        val subjectsArr = obj.optJSONArray("subjects") ?: JSONArray()
        val subjects = buildList {
            for (i in 0 until subjectsArr.length()) {
                val s = subjectsArr.getJSONObject(i)
                add(
                    SubjectScore(
                        id = s.getString("id"),
                        name = s.getString("name"),
                        scoreA = s.optInt("score_a", 0).coerceAtLeast(0),
                        scoreB = s.optInt("score_b", 0).coerceAtLeast(0),
                        sortOrder = s.optInt("sort_order", i)
                    )
                )
            }
        }.sortedBy { it.sortOrder }

        val activeId = obj.optString("active_subject_id").takeIf { it.isNotBlank() && it != "null" }
        return ClassroomSnapshot(
            classroomId = obj.getString("classroom_id"),
            name = obj.getString("name"),
            joinCode = obj.getString("join_code"),
            teamAName = obj.optString("team_a_name", ScoreStore.DEFAULT_TEAM_A),
            teamBName = obj.optString("team_b_name", ScoreStore.DEFAULT_TEAM_B),
            activeSubjectId = activeId,
            subjects = subjects
        )
    }

    private fun nextRef(): String = refCounter.getAndIncrement().toString()
}
