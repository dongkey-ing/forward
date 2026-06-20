package com.example.forward

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import android.util.Log
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // 문자가 발송된 후 결과를 처리하는 액션
        if (intent.action == "SMS_SENT_ACTION") {
            handleSentResult(context, intent)
            return
        }

        if (intent.action == Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            val sharedPref = context.getSharedPreferences("SmsForwarderData", Context.MODE_PRIVATE)
            val jsonString = sharedPref.getString("app_data", null) ?: return

            val appData = try {
                Gson().fromJson(jsonString, AppData::class.java)
            } catch (e: Exception) { return }

            if (!appData.isMasterSwitchOn) return

            val activeProfiles = appData.profiles.filter { it.active }
            if (activeProfiles.isEmpty()) return

            val smsMessages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (smsMessages.isNullOrEmpty()) return
            
            val sender = smsMessages[0].originatingAddress ?: ""
            val fullMessageBody = smsMessages.joinToString("") { it.messageBody ?: "" }
            val db = AppDatabase.getDatabase(context)

            // 중복 전달 방지: NotificationService가 이미 처리한 동일 메시지인 경우 차단
            if (MessageDuplicateChecker.isDuplicateAndRecord(sender, fullMessageBody)) return

            for (profile in activeProfiles) {
                if (shouldForward(profile, sender, fullMessageBody)) {
                    for (target in profile.targetNumbers) {
                        if (target.isNotBlank()) {
                            sendSMS(context, profile, target, sender, fullMessageBody, db)
                        }
                    }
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
            "sender_is" -> senderDigits.endsWith(keyDigits) && keyDigits.length >= 8
            "sender_contains" -> senderDigits.contains(keyDigits)
            else -> false
        }
    }

    private fun sendSMS(context: Context, profile: Profile, to: String, from: String, body: String, db: AppDatabase) {
        try {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (profile.simId != -1) {
                    context.getSystemService(SmsManager::class.java).createForSubscriptionId(profile.simId)
                } else {
                    context.getSystemService(SmsManager::class.java)
                }
            } else {
                if (profile.simId != -1) {
                    @Suppress("DEPRECATION")
                    SmsManager.getSmsManagerForSubscriptionId(profile.simId)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
            }

            val forwardMessage = "[전달: $from]\n$body"
            
            // 발송 결과 추적을 위한 Intent 생성
            val sentIntent = PendingIntent.getBroadcast(
                context, 
                System.currentTimeMillis().toInt(),
                Intent("SMS_SENT_ACTION").apply {
                    putExtra("profileName", profile.name)
                    putExtra("from", from)
                    putExtra("to", to)
                    putExtra("body", body)
                },
                PendingIntent.FLAG_IMMUTABLE
            )

            val parts = smsManager.divideMessage(forwardMessage)
            val sentIntents = ArrayList<PendingIntent>().apply { repeat(parts.size) { add(sentIntent) } }
            
            smsManager.sendMultipartTextMessage(to, null, parts, sentIntents, null)
            
        } catch (e: Exception) {
            saveLog(db, profile.name, from, to, body, "발송 차단됨: ${e.message}")
        }
    }

    private fun handleSentResult(context: Context, intent: Intent) {
        val db = AppDatabase.getDatabase(context)
        val profileName = intent.getStringExtra("profileName") ?: "알 수 없음"
        val from = intent.getStringExtra("from") ?: ""
        val to = intent.getStringExtra("to") ?: ""
        val body = intent.getStringExtra("body") ?: ""
        
        val status = when (resultCode) {
            Activity.RESULT_OK -> "성공"
            SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "실패: 일반 오류 (통신사 차단 등)"
            SmsManager.RESULT_ERROR_NO_SERVICE -> "실패: 서비스 없음 (수신불가 지역)"
            SmsManager.RESULT_ERROR_NULL_PDU -> "실패: PDU 오류"
            SmsManager.RESULT_ERROR_RADIO_OFF -> "실패: 비행기 모드"
            else -> "실패: 알 수 없는 오류"
        }
        
        saveLog(db, profileName, from, to, body, status)
    }

    private fun saveLog(db: AppDatabase, profileName: String, from: String, to: String, body: String, status: String) {
        CoroutineScope(Dispatchers.IO).launch {
            db.forwardLogDao().insert(ForwardLog(profileName = profileName, fromNumber = from, toNumber = to, messageBody = body, status = status))
        }
    }
}
