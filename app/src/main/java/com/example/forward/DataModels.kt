package com.example.forward

import androidx.room.*

// --- 앱 전체 설정 모델 ---
data class AppData(
    val profiles: List<Profile> = listOf(
        Profile(id = 1, name = "기본 설정", active = true)
    ),
    val activeProfileId: Long = 1,
    val themeMode: String = "SYSTEM",      // SYSTEM, LIGHT, DARK
    val isMasterSwitchOn: Boolean = true,  // 앱 전체 마스터 스위치
    val notifyOnSuccess: Boolean = false,  // 전달 성공 알림 여부
    val notifyOnFailure: Boolean = true,   // 전달 실패 알림 여부
    val logRetentionDays: Int = 30         // 로그 보관 기간
)

data class Profile(
    val id: Long = System.currentTimeMillis(),
    val name: String = "새 설정",
    val active: Boolean = false,
    val isExpertMode: Boolean = false,     // 전문가 모드 여부
    val simId: Int = -1,                   // 발신 SIM ID (-1: 기본)
    val targetNumbers: List<String> = listOf(),
    val filterGroups: List<FilterGroup> = listOf()
) {
    fun shouldForward(sender: String, message: String): Boolean {
        if (filterGroups.isEmpty()) return true
        return filterGroups.any { group ->
            if (group.logic == "AND") {
                group.conditions.all { it.check(sender, message) }
            } else {
                group.conditions.any { it.check(sender, message) }
            }
        }
    }
}

data class FilterGroup(
    val id: Long = System.currentTimeMillis(),
    val logic: String = "AND",
    val conditions: List<Condition> = listOf()
)

data class Condition(
    val id: Long = System.currentTimeMillis(),
    val type: String = "message_contains", 
    val keyword: String = ""
) {
    fun check(sender: String, message: String): Boolean {
        val msgLower = message.lowercase()
        val keyLower = keyword.lowercase().trim()
        val senderDigits = sender.replace(Regex("[^0-9]"), "")
        val keyDigits = keyword.replace(Regex("[^0-9]"), "")

        if (keyword.isBlank()) return false

        return when (type) {
            "message_contains" -> msgLower.contains(keyLower)
            "message_not_contains" -> !msgLower.contains(keyLower)
            "sender_is" -> senderDigits.isNotEmpty() && senderDigits.endsWith(keyDigits) && keyDigits.length >= 8
            "sender_contains" -> senderDigits.contains(keyDigits)
            else -> false
        }
    }
}

// --- Room DB: 전달 이력 ---
@Entity(tableName = "forward_logs")
data class ForwardLog(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val profileName: String,
    val fromNumber: String,
    val toNumber: String,
    val messageBody: String,
    val timestamp: Long = System.currentTimeMillis(),
    val status: String
)

@Dao
interface ForwardLogDao {
    @Query("SELECT * FROM forward_logs ORDER BY timestamp DESC LIMIT 100")
    suspend fun getAllLogs(): List<ForwardLog>

    @Insert
    suspend fun insert(log: ForwardLog)

    @Query("DELETE FROM forward_logs WHERE timestamp < :threshold")
    suspend fun deleteOldLogs(threshold: Long)

    @Query("DELETE FROM forward_logs")
    suspend fun deleteAll()
}

@Database(entities = [ForwardLog::class], version = 1)
abstract class AppDatabase : RoomDatabase() {
    abstract fun forwardLogDao(): ForwardLogDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getDatabase(context: android.content.Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "forward_db").build()
                INSTANCE = instance
                instance
            }
        }
    }
}
