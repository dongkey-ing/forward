// DataModels.kt
package com.example.smsforwarder

data class AppData(
    val profiles: List<Profile> = listOf(Profile(1, "기본 설정", true, listOf(), listOf())),
    val activeProfileId: Long = 1
)

data class Profile(
    val id: Long = System.currentTimeMillis(),
    val name: String = "새 설정",
    val active: Boolean = false,
    val targetNumbers: List<String> = listOf(),
    val filterGroups: List<FilterGroup> = listOf()
)

data class FilterGroup(
    val id: Long = System.currentTimeMillis(),
    val conditions: List<Condition> = listOf(Condition(System.currentTimeMillis() + 1, "contains", ""))
)

data class Condition(
    val id: Long = System.currentTimeMillis(),
    val type: String = "contains", // contains, not_contains, starts_with, sender_is
    val keyword: String = ""
)
