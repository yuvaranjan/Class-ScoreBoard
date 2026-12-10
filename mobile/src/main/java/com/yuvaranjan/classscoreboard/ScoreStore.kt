package com.yuvaranjan.classscoreboard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * SharedPreferences-backed persistence for paired classroom metadata, per-subject scores,
 * offline delta queue, draggable overlay position, and collapsed dot state.
 */
class ScoreStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()

    var joinCode: String?
        get() = prefs.getString(KEY_JOIN_CODE, null)?.takeIf { it.isNotBlank() }
        set(value) {
            prefs.edit().putString(KEY_JOIN_CODE, value?.trim()?.uppercase()).apply()
        }

    var classroomId: String?
        get() = prefs.getString(KEY_CLASSROOM_ID, null)?.takeIf { it.isNotBlank() }
        set(value) {
            prefs.edit().putString(KEY_CLASSROOM_ID, value?.trim()).apply()
        }

    var classroomName: String
        get() = prefs.getString(KEY_CLASSROOM_NAME, DEFAULT_CLASSROOM_NAME)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_CLASSROOM_NAME
        set(value) {
            val sanitized = value.trim().ifEmpty { DEFAULT_CLASSROOM_NAME }
            prefs.edit().putString(KEY_CLASSROOM_NAME, sanitized).apply()
        }

    var teamAName: String
        get() = prefs.getString(KEY_TEAM_A_NAME, DEFAULT_TEAM_A)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_TEAM_A
        set(value) {
            val sanitized = value.trim().ifEmpty { DEFAULT_TEAM_A }
            prefs.edit().putString(KEY_TEAM_A_NAME, sanitized).apply()
        }

    var teamBName: String
        get() = prefs.getString(KEY_TEAM_B_NAME, DEFAULT_TEAM_B)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_TEAM_B
        set(value) {
            val sanitized = value.trim().ifEmpty { DEFAULT_TEAM_B }
            prefs.edit().putString(KEY_TEAM_B_NAME, sanitized).apply()
        }

    var activeSubjectId: String
        get() = prefs.getString(KEY_ACTIVE_SUBJECT_ID, LOCAL_GENERAL_ID)
            ?.takeIf { it.isNotBlank() } ?: LOCAL_GENERAL_ID
        set(value) {
            prefs.edit().putString(KEY_ACTIVE_SUBJECT_ID, value.trim().ifEmpty { LOCAL_GENERAL_ID }).apply()
        }

    var posXPercent: Float
        get() = prefs.getFloat(KEY_POS_X_PERCENT, 0.95f).coerceIn(0f, 1f)
        set(value) {
            prefs.edit().putFloat(KEY_POS_X_PERCENT, value.coerceIn(0f, 1f)).apply()
        }

    var posYPercent: Float
        get() = prefs.getFloat(KEY_POS_Y_PERCENT, 0.04f).coerceIn(0f, 1f)
        set(value) {
            prefs.edit().putFloat(KEY_POS_Y_PERCENT, value.coerceIn(0f, 1f)).apply()
        }

    var isCollapsed: Boolean
        get() = prefs.getBoolean(KEY_IS_COLLAPSED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_IS_COLLAPSED, value).apply()
        }

    var collegeWifiAutoLoginEnabled: Boolean
        get() = prefs.getBoolean(KEY_COLLEGE_WIFI_AUTO_LOGIN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_COLLEGE_WIFI_AUTO_LOGIN, value).apply()
        }

    fun getCollegeWifiConfig(): CollegeWifiConfig {
        val username = prefs.getString(KEY_COLLEGE_WIFI_USERNAME, null)
            ?.takeIf { it.isNotBlank() } ?: CollegeWifiConfig.DEFAULT_USERNAME
        val password = prefs.getString(KEY_COLLEGE_WIFI_PASSWORD, null)
            ?.takeIf { it.isNotEmpty() } ?: CollegeWifiConfig.DEFAULT_PASSWORD
        val serverIp = prefs.getString(KEY_COLLEGE_WIFI_SERVER_IP, null)
            ?.takeIf { it.isNotBlank() } ?: CollegeWifiConfig.DEFAULT_SERVER_IP
        return CollegeWifiConfig(
            username = username,
            password = password,
            serverIp = serverIp
        )
    }

    fun saveCollegeWifiConfig(config: CollegeWifiConfig) {
        prefs.edit()
            .putString(
                KEY_COLLEGE_WIFI_USERNAME,
                config.username.trim().ifEmpty { CollegeWifiConfig.DEFAULT_USERNAME }
            )
            .putString(
                KEY_COLLEGE_WIFI_PASSWORD,
                config.password.ifEmpty { CollegeWifiConfig.DEFAULT_PASSWORD }
            )
            .putString(
                KEY_COLLEGE_WIFI_SERVER_IP,
                config.serverIp.trim().ifEmpty { CollegeWifiConfig.DEFAULT_SERVER_IP }
            )
            .apply()
    }

    fun resetCollegeWifiConfig(): CollegeWifiConfig {
        val defaults = CollegeWifiConfig()
        saveCollegeWifiConfig(defaults)
        return defaults
    }

    val isPaired: Boolean
        get() = !joinCode.isNullOrBlank() && !classroomId.isNullOrBlank()

    fun getSubjects(): List<SubjectScore> = synchronized(lock) {
        val raw = prefs.getString(KEY_SUBJECTS_JSON, null)
        val parsed = if (raw.isNullOrBlank()) emptyList() else parseSubjects(raw)
        if (parsed.isNotEmpty()) return@synchronized parsed

        val fallback = listOf(
            SubjectScore(
                id = LOCAL_GENERAL_ID,
                name = "General",
                scoreA = prefs.getInt(KEY_LEGACY_SCORE_A, 0).coerceAtLeast(0),
                scoreB = prefs.getInt(KEY_LEGACY_SCORE_B, 0).coerceAtLeast(0),
                sortOrder = 0
            )
        )
        saveSubjectsLocked(fallback)
        fallback
    }

    fun activeSubject(): SubjectScore = synchronized(lock) {
        val list = getSubjects()
        val currentId = activeSubjectId
        list.firstOrNull { it.id == currentId } ?: list.first().also {
            activeSubjectId = it.id
        }
    }

    fun activeSubjectIndex(): Int = synchronized(lock) {
        val list = getSubjects()
        val currentId = activeSubjectId
        val idx = list.indexOfFirst { it.id == currentId }
        if (idx >= 0) idx else 0
    }

    fun selectSubject(subjectId: String): SubjectScore? = synchronized(lock) {
        val list = getSubjects()
        val target = list.firstOrNull { it.id == subjectId } ?: return@synchronized null
        activeSubjectId = target.id
        target
    }

    fun switchSubjectByOffset(delta: Int): SubjectScore? = synchronized(lock) {
        val list = getSubjects()
        if (list.isEmpty()) return@synchronized null
        if (list.size == 1) return@synchronized list.first()
        val currentIdx = list.indexOfFirst { it.id == activeSubjectId }.let { if (it < 0) 0 else it }
        val nextIdx = ((currentIdx + delta) % list.size + list.size) % list.size
        val next = list[nextIdx]
        activeSubjectId = next.id
        next
    }

    fun incrementA(): SubjectScore = adjustActiveScore(team = "A", delta = 1)
    fun incrementB(): SubjectScore = adjustActiveScore(team = "B", delta = 1)
    fun decrementA(): SubjectScore = adjustActiveScore(team = "A", delta = -1)
    fun decrementB(): SubjectScore = adjustActiveScore(team = "B", delta = -1)

    fun adjustActiveScore(team: String, delta: Int): SubjectScore = synchronized(lock) {
        val list = getSubjects().toMutableList()
        val active = activeSubject()
        val idx = list.indexOfFirst { it.id == active.id }.coerceAtLeast(0)
        val updated = if (team.equals("A", ignoreCase = true)) {
            active.copy(scoreA = (active.scoreA + delta).coerceAtLeast(0))
        } else {
            active.copy(scoreB = (active.scoreB + delta).coerceAtLeast(0))
        }
        list[idx] = updated
        saveSubjectsLocked(list)
        updated
    }

    fun resetActiveScores(): SubjectScore = synchronized(lock) {
        val list = getSubjects().toMutableList()
        val active = activeSubject()
        val idx = list.indexOfFirst { it.id == active.id }.coerceAtLeast(0)
        val updated = active.copy(scoreA = 0, scoreB = 0)
        list[idx] = updated
        saveSubjectsLocked(list)
        updated
    }

    fun applyClassroomSnapshot(snapshot: ClassroomSnapshot) = synchronized(lock) {
        classroomId = snapshot.classroomId
        classroomName = snapshot.name
        joinCode = snapshot.joinCode
        teamAName = snapshot.teamAName
        teamBName = snapshot.teamBName

        val subjects = if (snapshot.subjects.isNotEmpty()) {
            snapshot.subjects.sortedBy { it.sortOrder }
        } else {
            listOf(SubjectScore(LOCAL_GENERAL_ID, "General", 0, 0, 0))
        }
        saveSubjectsLocked(subjects)

        val preferredId = snapshot.activeSubjectId
        activeSubjectId = if (preferredId != null && subjects.any { it.id == preferredId }) {
            preferredId
        } else {
            subjects.first().id
        }
    }

    fun applyRemoteScore(subjectId: String, scoreA: Int, scoreB: Int): SubjectScore? = synchronized(lock) {
        val list = getSubjects().toMutableList()
        val idx = list.indexOfFirst { it.id == subjectId }
        if (idx < 0) return@synchronized null
        val updated = list[idx].copy(
            scoreA = scoreA.coerceAtLeast(0),
            scoreB = scoreB.coerceAtLeast(0)
        )
        list[idx] = updated
        saveSubjectsLocked(list)
        updated
    }

    fun getPendingActions(): List<PendingAction> = synchronized(lock) {
        val raw = prefs.getString(KEY_PENDING_ACTIONS_JSON, null) ?: return@synchronized emptyList()
        parsePendingActions(raw)
    }

    fun enqueuePendingAction(subjectId: String, type: String, team: String = "", delta: Int = 0): PendingAction =
        synchronized(lock) {
            val list = getPendingActions().toMutableList()
            val action = PendingAction(
                id = UUID.randomUUID().toString(),
                subjectId = subjectId,
                type = type,
                team = team,
                delta = delta,
                createdAtMs = System.currentTimeMillis()
            )
            list.add(action)
            savePendingActionsLocked(list)
            action
        }

    fun removePendingAction(id: String) = synchronized(lock) {
        val list = getPendingActions().filterNot { it.id == id }
        savePendingActionsLocked(list)
    }

    fun clearPairing() = synchronized(lock) {
        prefs.edit()
            .remove(KEY_JOIN_CODE)
            .remove(KEY_CLASSROOM_ID)
            .remove(KEY_PENDING_ACTIONS_JSON)
            .putString(KEY_CLASSROOM_NAME, DEFAULT_CLASSROOM_NAME)
            .putString(KEY_ACTIVE_SUBJECT_ID, LOCAL_GENERAL_ID)
            .apply()
        saveSubjectsLocked(
            listOf(SubjectScore(LOCAL_GENERAL_ID, "General", 0, 0, 0))
        )
    }

    private fun saveSubjectsLocked(subjects: List<SubjectScore>) {
        val arr = JSONArray()
        subjects.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("scoreA", s.scoreA)
                    put("scoreB", s.scoreB)
                    put("sortOrder", s.sortOrder)
                }
            )
        }
        prefs.edit().putString(KEY_SUBJECTS_JSON, arr.toString()).apply()
    }

    private fun savePendingActionsLocked(actions: List<PendingAction>) {
        val arr = JSONArray()
        actions.forEach { a ->
            arr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("subjectId", a.subjectId)
                    put("type", a.type)
                    put("team", a.team)
                    put("delta", a.delta)
                    put("createdAtMs", a.createdAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_PENDING_ACTIONS_JSON, arr.toString()).apply()
    }

    private fun parseSubjects(raw: String): List<SubjectScore> {
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        SubjectScore(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            scoreA = obj.optInt("scoreA", 0).coerceAtLeast(0),
                            scoreB = obj.optInt("scoreB", 0).coerceAtLeast(0),
                            sortOrder = obj.optInt("sortOrder", i)
                        )
                    )
                }
            }.sortedBy { it.sortOrder }
        }.getOrDefault(emptyList())
    }

    private fun parsePendingActions(raw: String): List<PendingAction> {
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        PendingAction(
                            id = obj.getString("id"),
                            subjectId = obj.getString("subjectId"),
                            type = obj.getString("type"),
                            team = obj.optString("team", ""),
                            delta = obj.optInt("delta", 0),
                            createdAtMs = obj.optLong("createdAtMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "class_scoreboard_prefs"
        private const val KEY_JOIN_CODE = "join_code"
        private const val KEY_CLASSROOM_ID = "classroom_id"
        private const val KEY_CLASSROOM_NAME = "classroom_name"
        private const val KEY_TEAM_A_NAME = "team_a_name"
        private const val KEY_TEAM_B_NAME = "team_b_name"
        private const val KEY_ACTIVE_SUBJECT_ID = "active_subject_id"
        private const val KEY_SUBJECTS_JSON = "subjects_json"
        private const val KEY_PENDING_ACTIONS_JSON = "pending_actions_json"
        private const val KEY_POS_X_PERCENT = "pos_x_percent"
        private const val KEY_POS_Y_PERCENT = "pos_y_percent"
        private const val KEY_IS_COLLAPSED = "is_collapsed"
        private const val KEY_COLLEGE_WIFI_AUTO_LOGIN = "college_wifi_auto_login"
        private const val KEY_COLLEGE_WIFI_USERNAME = "college_wifi_username"
        private const val KEY_COLLEGE_WIFI_PASSWORD = "college_wifi_password"
        private const val KEY_COLLEGE_WIFI_SERVER_IP = "college_wifi_server_ip"
        private const val KEY_LEGACY_SCORE_A = "score_a"
        private const val KEY_LEGACY_SCORE_B = "score_b"

        const val LOCAL_GENERAL_ID = "local-general"
        const val DEFAULT_CLASSROOM_NAME = "Offline Classroom"
        const val DEFAULT_TEAM_A = "TEAM A"
        const val DEFAULT_TEAM_B = "TEAM B"
    }
}
