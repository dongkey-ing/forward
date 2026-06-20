package com.example.forward

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.content.Context
import android.os.Build
import android.telephony.SmsManager
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationService : NotificationListenerService() {

    private val gson = Gson()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val packageName = sbn.packageName

        // 지원 앱 패키지 필터링
        // TODO: 감지 대상 앱을 프로필별로 사용자가 직접 선택할 수 있도록 개선 필요
        //       현재는 삼성 메시지 / 구글 메시지만 지원
        if (packageName != "com.samsung.android.messaging" &&
            packageName != "com.google.android.apps.messaging") return

        val extras = sbn.notification.extras
        val title = extras.getString("android.title") ?: return  // 발신자 이름/번호
        val text = extras.getCharSequence("android.text")?.toString() ?: return  // 메시지 내용

        // 설정 데이터 로드
        val sharedPref = getSharedPreferences("SmsForwarderData", Context.MODE_PRIVATE)
        val jsonString = sharedPref.getString("app_data", null) ?: return
        val appData = try {
            gson.fromJson(jsonString, AppData::class.java)
        } catch (e: Exception) { return }

        if (!appData.isMasterSwitchOn) return

        val activeProfiles = appData.profiles.filter { it.active }
        val isRcs = sbn.notification.extras.getString("android.substName") == null
        val statusTag = if (isRcs) "성공(RCS)" else "성공(SMS)"

        for (profile in activeProfiles) {
            if (profile.shouldForward(title, text)) {
                profile.targetNumbers.filter { it.isNotBlank() }.forEach { target ->
                    sendSMS(profile, target, title, text, statusTag)
                }
            }
        }
    }

    private fun sendSMS(profile: Profile, to: String, from: String, body: String, statusTag: String) {
        try {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(SmsManager::class.java)
                if (profile.simId != -1) manager.createForSubscriptionId(profile.simId) else manager
            } else {
                @Suppress("DEPRECATION")
                if (profile.simId != -1) SmsManager.getSmsManagerForSubscriptionId(profile.simId) else SmsManager.getDefault()
            }
            
            val message = "[전달: $from]\n$body"
            val parts = smsManager.divideMessage(message)
            smsManager.sendMultipartTextMessage(to, null, parts, null, null)
            
            // 로그 저장
            val db = AppDatabase.getDatabase(this)
            CoroutineScope(Dispatchers.IO).launch {
                db.forwardLogDao().insert(ForwardLog(profileName = profile.name, fromNumber = from, toNumber = to, messageBody = body, status = statusTag))
            }
        } catch (e: Exception) {
            val db = AppDatabase.getDatabase(this)
            CoroutineScope(Dispatchers.IO).launch {
                db.forwardLogDao().insert(ForwardLog(profileName = profile.name, fromNumber = from, toNumber = to, messageBody = body, status = "실패: ${e.message}"))
            }
        }
    }
}
