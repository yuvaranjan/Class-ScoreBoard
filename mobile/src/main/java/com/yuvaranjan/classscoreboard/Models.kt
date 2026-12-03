package com.yuvaranjan.classscoreboard

data class SubjectScore(
    val id: String,
    val name: String,
    val scoreA: Int,
    val scoreB: Int,
    val sortOrder: Int
)

data class ClassroomSnapshot(
    val classroomId: String,
    val name: String,
    val joinCode: String,
    val teamAName: String,
    val teamBName: String,
    val activeSubjectId: String?,
    val subjects: List<SubjectScore>
)

data class PendingAction(
    val id: String,
    val subjectId: String,
    val type: String, // "ADJUST" | "RESET" | "SET_SUBJECT"
    val team: String, // "A" | "B" | ""
    val delta: Int,
    val createdAtMs: Long
)

enum class SyncStatus {
    OFFLINE,
    CONNECTING,
    LIVE,
    SYNCING
}
