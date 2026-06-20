// SmsReceiver.kt
package com.example.smsforwarder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsManager
import android.util.Log
import com.google.gson.Gson

class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {

            val sharedPref = context.getSharedPreferences("SmsForwarderData", Context.MODE_PRIVATE)
            val jsonString = sharedPref.getString("app_data", null) ?: return

            val appData = try {
                Gson().fromJson(jsonString, AppData::class.java)
            } catch (e: Exception) {
                Log.e("SmsReceiver", "JSON 파싱 오류", e)
                return
            }

            val activeProfile = appData.profiles.find { it.id == appData.activeProfileId } ?: return
            val validTargets = activeProfile.targetNumbers.filter { it.isNotBlank() }
            if (validTargets.isEmpty()) return

            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)

            for (sms in messages) {
                val sender = sms.originatingAddress ?: ""
                val messageBody = sms.messageBody ?: ""

                if (shouldForward(activeProfile, sender, messageBody)) {
                    for (targetNumber in validTargets) {
                        sendSMS(targetNumber, "[전달] $sender\n$messageBody")
                    }
                }
            }
        }
    }

    private fun shouldForward(profile: Profile, sender: String, message: String): Boolean {
        if (profile.filterGroups.isEmpty()) return false

        for (group in profile.filterGroups) {
            if (group.conditions.isEmpty()) continue

            val isGroupMatch = group.conditions.all { condition ->
                checkCondition(condition, sender, message)
            }
            if (isGroupMatch) return true
        }
        return false
    }

    private fun checkCondition(condition: Condition, sender: String, message: String): Boolean {
        val msg = message.lowercase()
        val rawSender = sender.replace("-", "")
        val key = condition.keyword.lowercase()

        if (key.isBlank()) return false

        return when (condition.type) {
            "contains" -> msg.contains(key)
            "not_contains" -> !msg.contains(key)
            "starts_with" -> msg.startsWith(key)
            "sender_is" -> rawSender.contains(key.replace("-", ""))
            else -> false
        }
    }

    private fun sendSMS(phoneNumber: String, message: String) {
        try {
            val smsManager = SmsManager.getDefault()
            val parts = smsManager.divideMessage(message)
            smsManager.sendMultipartTextMessage(phoneNumber, null, parts, null, null)
        } catch (e: Exception) {
            Log.e("SmsReceiver", "전송 실패", e)
        }
    }
}
