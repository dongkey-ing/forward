package com.example.forward

import android.util.Log

/**
 * 동일 메시지의 중복 전달을 방지하기 위한 싱글톤 캐시 유틸리티.
 *
 * 배경:
 * - 일반 SMS 수신 시, SmsReceiver(브로드캐스트)와 NotificationService(알림 리스너)가
 *   동시에 동일 메시지를 감지하여 각각 전달을 실행하는 문제가 발생.
 * - RCS(채팅+) 메시지는 SmsReceiver로는 수신 불가하므로 NotificationService만 처리.
 *
 * 해결 방식:
 * - 최초 전달 처리 시 메시지 키(발신번호|내용)와 타임스탬프를 캐시에 기록.
 * - 이후 DUPLICATE_WINDOW_MS(10초) 내에 동일 키의 메시지가 다시 들어오면 중복으로
 *   간주하여 전달을 차단. SmsReceiver와 NotificationService 중 먼저 작동한 쪽이 전달을 처리하고,
 *   나중에 들어오는 쪽은 차단됨.
 */
object MessageDuplicateChecker {

    private val sentCache = LinkedHashMap<String, Long>(16, 0.75f, true)

    // SMS 브로드캐스트와 알림 리스너의 최대 시간 차이보다 넉넉하게 설정 (10초)
    private const val DUPLICATE_WINDOW_MS = 10_000L

    /**
     * 주어진 발신자와 메시지 내용이 최근 DUPLICATE_WINDOW_MS 이내에 이미 전달된 적이 있는지 확인하고,
     * 중복이 아닐 경우 캐시에 등록한다.
     *
     * @param sender  발신자 식별자 (전화번호 또는 알림 title)
     * @param message 메시지 본문
     * @return true이면 중복 (전달 차단 필요), false이면 신규 (전달 진행 가능)
     */
    @Synchronized
    fun isDuplicateAndRecord(sender: String, message: String): Boolean {
        val now = System.currentTimeMillis()

        // 만료된 캐시 항목 제거
        val iterator = sentCache.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value > DUPLICATE_WINDOW_MS) {
                iterator.remove()
            }
        }

        // 발신번호는 숫자만 추출하여 정규화 (하이픈, 공백 제거)
        val normalizedSender = sender.replace(Regex("[^0-9]"), "")
        val normalizedMsg = message.trim()
        val key = "$normalizedSender|$normalizedMsg"

        val lastSentAt = sentCache[key]
        if (lastSentAt != null && (now - lastSentAt) < DUPLICATE_WINDOW_MS) {
            Log.d("DuplicateChecker", "중복 전달 감지 및 차단 — sender=$normalizedSender")
            return true
        }

        sentCache[key] = now
        return false
    }
}
