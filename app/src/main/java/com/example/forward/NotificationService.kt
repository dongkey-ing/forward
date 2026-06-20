package com.example.forward

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import android.util.Log
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationService : NotificationListenerService() {

    private val gson = Gson()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val packageName = sbn.packageName
        // 메시지 앱 패키지 필터링 (삼성 메시지, 구글 메시지 등)
        if (packageName != "com.samsung.android.messaging" && 
            packageName != "com.google.android.apps.messaging") return

        val extras = sbn.notification.extras
        val title = extras.getString("android.title") // 보통 발신자 이름/번호
        val text = extras.getCharSequence("android.text")?.toString() // 메시지 내용

        if (title == null || text == null) return

        // 1. 설정 데이터 로드
        val sharedPref = getSharedPreferences("SmsForwarderData", Context.MODE_PRIVATE)
        val jsonString = sharedPref.getString("app_data", null) ?: return
        val appData = try {
            gson.fromJson(jsonString, AppData::class.java)
        } catch (e: Exception) { return }

        if (!appData.isMasterSwitchOn) return

        // 2. 활성 프로필 필터링
        val activeProfiles = appData.profiles.filter { it.active }

        // 중복 전달 방지: SmsReceiver가 이미 처리한 동일 메시지인 경우 차단
        if (MessageDuplicateChecker.isDuplicateAndRecord(title, text)) return

        for (profile in activeProfiles) {
            if (shouldForward(profile, title, text)) {
                profile.targetNumbers.filter { it.isNotBlank() }.forEach { target ->
                    sendSMS(profile, target, title, text)
                }
            }
        }
    }

    private fun shouldForward(profile: Profile, sender: String, message: String): Boolean {
        if (profile.filterGroups.isEmpty()) return true
        return profile.filterGroups.any { group ->
            if (group.logic == "AND") {
                group.conditions.all { checkCondition(it, sender, message) }
            } else {
                group.conditions.any { checkCondition(it, sender, message) }
            }
        }
    }

    private fun checkCondition(condition: Condition, sender: String, message: String): Boolean {
        val msgLower = message.lowercase()
        val keyLower = condition.keyword.lowercase().trim()
        val senderDigits = sender.replace(Regex("[^0-9]"), "")
        val keyDigits = condition.keyword.replace(Regex("[^0-9]"), "")

        if (condition.keyword.isBlank()) return false

        return when (condition.type) {
            "message_contains" -> msgLower.contains(keyLower)
            "message_not_contains" -> !msgLower.contains(keyLower)
            "sender_is" -> senderDigits.isNotEmpty() && senderDigits.endsWith(keyDigits) && keyDigits.length >= 8
            "sender_contains" -> senderDigits.contains(keyDigits)
            else -> false
        }
    }

    private fun sendSMS(profile: Profile, to: String, from: String, body: String) {
        try {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(SmsManager::class.java)
                if (profile.simId != -1) manager.createForSubscriptionId(profile.simId) else manager
            } else {
                if (profile.simId != -1) SmsManager.getSmsManagerForSubscriptionId(profile.simId) else SmsManager.getDefault()
            }
            
            val message = "[전달(RCS): $from]\n$body"
            val parts = smsManager.divideMessage(message)
            smsManager.sendMultipartTextMessage(to, null, parts, null, null)
            
            // 로그 저장
            val db = AppDatabase.getDatabase(this)
            CoroutineScope(Dispatchers.IO).launch {
                db.forwardLogDao().insert(ForwardLog(profileName = profile.name, fromNumber = from, toNumber = to, messageBody = body, status = "성공(RCS)"))
            }
        } catch (e: Exception) {
            val db = AppDatabase.getDatabase(this)
            CoroutineScope(Dispatchers.IO).launch {
                db.forwardLogDao().insert(ForwardLog(profileName = profile.name, fromNumber = from, toNumber = to, messageBody = body, status = "실패(RCS): ${e.message}"))
            }
        }
    }
}
