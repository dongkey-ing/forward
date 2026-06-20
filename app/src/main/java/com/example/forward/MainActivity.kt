package com.example.forward

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import com.google.gson.Gson
import java.text.SimpleDateFormat
import java.util.*

// --- 데이터 모델 ---
data class SimInfo(val id: Int, val name: String)

class MainActivity : ComponentActivity() {

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (!allGranted) {
            Toast.makeText(this, "필수 권한이 거부되었습니다. 기능을 원활히 사용할 수 없습니다.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        checkAndRequestPermissions()

        setContent {
            val sharedPref = remember { getSharedPreferences("SmsForwarderData", Context.MODE_PRIVATE) }
            val gson = remember { Gson() }
            
            var appStateData by remember { 
                val data = sharedPref.getString("app_data", null)
                val initialData = try { gson.fromJson(data, AppData::class.java) } catch(e: Exception) { null }
                mutableStateOf(initialData ?: AppData()) 
            }

            val darkTheme = when (appStateData.themeMode) {
                "DARK" -> true
                "LIGHT" -> false
                else -> isSystemInDarkTheme()
            }

            MaterialTheme(
                colorScheme = if (darkTheme) darkColorScheme(
                    primary = Color(0xFFD0BCFF),
                    surface = Color(0xFF1C1B1F),
                    background = Color(0xFF1C1B1F)
                ) else lightColorScheme(
                    primary = Color(0xFF6200EE),
                    surface = Color.White,
                    background = Color(0xFFF8F9FA)
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MainNavigation(
                        initialAppData = appStateData,
                        onAppDataChange = { newData ->
                            appStateData = newData
                            sharedPref.edit { putString("app_data", gson.toJson(newData)) }
                        }
                    )
                }
            }
        }
    }

    private fun checkAndRequestPermissions() {
        val permissions = arrayOf(
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CONTACTS
        )
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissionLauncher.launch(missing.toTypedArray())
        }
    }
}

sealed class Screen {
    object ProfileList : Screen()
    data class ProfileDetail(val profileId: Long) : Screen()
    object LogList : Screen()
    object Settings : Screen()
    data class TestSimulator(val profileId: Long) : Screen()
}

@Composable
fun MainNavigation(initialAppData: AppData, onAppDataChange: (AppData) -> Unit) {
    val context = LocalContext.current
    val db = remember { AppDatabase.getDatabase(context) }

    var currentScreen by remember { mutableStateOf<Screen>(Screen.ProfileList) }
    var appData by remember { mutableStateOf(initialAppData) }

    LaunchedEffect(appData) { onAppDataChange(appData) }

    when (val screen = currentScreen) {
        is Screen.ProfileList -> {
            ProfileListScreen(
                appData = appData,
                onToggleProfile = { id, active ->
                    appData = appData.copy(profiles = appData.profiles.map { if (it.id == id) it.copy(active = active) else it })
                },
                onAddProfile = {
                    val newId = System.currentTimeMillis()
                    appData = appData.copy(profiles = appData.profiles + Profile(id = newId, name = "새 프로필"))
                    currentScreen = Screen.ProfileDetail(newId)
                },
                onSelectProfile = { currentScreen = Screen.ProfileDetail(it) },
                onShowLogs = { currentScreen = Screen.LogList },
                onShowSettings = { currentScreen = Screen.Settings }
            )
        }
        is Screen.ProfileDetail -> {
            val profile = appData.profiles.find { it.id == screen.profileId }
            if (profile != null) {
                ProfileDetailScreen(
                    profile = profile,
                    onBack = { currentScreen = Screen.ProfileList },
                    onSave = { updated ->
                        appData = appData.copy(profiles = appData.profiles.map { if (it.id == updated.id) updated else it })
                        currentScreen = Screen.ProfileList
                    },
                    onDelete = {
                        appData = appData.copy(profiles = appData.profiles.filter { it.id != screen.profileId })
                        currentScreen = Screen.ProfileList
                    },
                    onTestSimulate = { currentScreen = Screen.TestSimulator(it) }
                )
            } else { currentScreen = Screen.ProfileList }
        }
        is Screen.LogList -> LogListScreen(db = db, onBack = { currentScreen = Screen.ProfileList })
        is Screen.Settings -> SettingsScreen(
            appData = appData,
            onBack = { currentScreen = Screen.ProfileList },
            onSave = { appData = it }
        )
        is Screen.TestSimulator -> {
            val profile = appData.profiles.find { it.id == screen.profileId }
            if (profile != null) {
                TestSimulatorScreen(profile = profile, onBack = { currentScreen = Screen.ProfileDetail(screen.profileId) })
            } else { currentScreen = Screen.ProfileList }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileListScreen(appData: AppData, onToggleProfile: (Long, Boolean) -> Unit, onAddProfile: () -> Unit, onSelectProfile: (Long) -> Unit, onShowLogs: () -> Unit, onShowSettings: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(title = { 
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("자동 전달 마스터", fontWeight = FontWeight.Bold)
                    if (!appData.isMasterSwitchOn) {
                        Badge(containerColor = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 8.dp)) { Text("OFF") }
                    }
                }
            },
                actions = { 
                    IconButton(onClick = onShowLogs) { Icon(Icons.Default.History, contentDescription = "기록") }
                    IconButton(onClick = onShowSettings) { Icon(Icons.Default.Settings, contentDescription = "설정") }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddProfile, containerColor = MaterialTheme.colorScheme.primary) {
                Icon(Icons.Default.Add, contentDescription = "추가", tint = Color.White)
            }
        }
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { BatteryOptimizationCard() }
            item { NotificationAccessCard() }
            items(appData.profiles, key = { it.id }) { profile ->
                Card(modifier = Modifier.fillMaxWidth().clickable { onSelectProfile(profile.id) }, shape = RoundedCornerShape(16.dp)) {
                    Row(modifier = Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(profile.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(if (profile.active) "현재 동작 중" else "중지됨", color = if (profile.active) Color(0xFF4CAF50) else Color.Gray, fontSize = 12.sp)
                        }
                        Switch(checked = profile.active, onCheckedChange = { onToggleProfile(profile.id, it) }, modifier = Modifier.scale(0.8f))
                    }
                }
            }
        }
    }
}

@Composable
fun BatteryOptimizationCard() {
    val context = LocalContext.current
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val isIgnoring = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        powerManager.isIgnoringBatteryOptimizations(context.packageName)
    } else true

    if (!isIgnoring) {
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("백그라운드 안정성 경고", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                Text("절전 모드에서 누락 없이 전달하려면 배터리 최적화에서 제외해야 합니다.", fontSize = 12.sp)
                TextButton(onClick = {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply { data = "package:${context.packageName}".toUri() }
                    context.startActivity(intent)
                }) { Text("설정하기", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
fun NotificationAccessCard() {
    val context = LocalContext.current
    val isEnabled = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    if (!isEnabled) {
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer), shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text("채팅+(RCS) 전달 기능 비활성화", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer)
                Text("아이폰이나 갤럭시 채팅+ 메시지를 가로채려면 '알림 접근' 권한이 필요합니다.", fontSize = 12.sp)
                TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("권한 허용하러 가기", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(appData: AppData, onBack: () -> Unit, onSave: (AppData) -> Unit) {
    var themeMode by remember { mutableStateOf(appData.themeMode) }
    var isMasterOn by remember { mutableStateOf(appData.isMasterSwitchOn) }
    var notifySuccess by remember { mutableStateOf(appData.notifyOnSuccess) }
    var notifyFailure by remember { mutableStateOf(appData.notifyOnFailure) }
    var logDays by remember { mutableFloatStateOf(appData.logRetentionDays.toFloat()) }

    BackHandler(onBack = onBack)
    Scaffold(
        topBar = { TopAppBar(title = { Text("전체 설정", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } }, actions = { IconButton(onClick = { onSave(appData.copy(themeMode = themeMode, isMasterSwitchOn = isMasterOn, notifyOnSuccess = notifySuccess, notifyOnFailure = notifyFailure, logRetentionDays = logDays.toInt())); onBack() }) { Icon(Icons.Default.Check, contentDescription = "저장") } }) }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Card(shape = RoundedCornerShape(16.dp)) { Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("마스터 스위치", fontWeight = FontWeight.Bold); Text("모든 기능을 한 번에 제어합니다.", fontSize = 12.sp, color = Color.Gray) }; Switch(checked = isMasterOn, onCheckedChange = { isMasterOn = it }) } }
            SectionHeader("테마 설정", Icons.Default.Palette)
            Card(shape = RoundedCornerShape(16.dp)) { Column(Modifier.padding(8.dp)) { listOf("SYSTEM" to "시스템 설정", "LIGHT" to "라이트 모드", "DARK" to "다크 모드").forEach { (mode, label) -> Row(modifier = Modifier.fillMaxWidth().clickable { themeMode = mode }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(selected = themeMode == mode, onClick = { themeMode = mode }); Text(label, modifier = Modifier.padding(start = 8.dp)) } } } }
            SectionHeader("알림 및 데이터", Icons.Default.Notifications)
            Card(shape = RoundedCornerShape(16.dp)) { Column(Modifier.padding(16.dp)) { ToggleRow("성공 시 알림", notifySuccess) { notifySuccess = it }; ToggleRow("실패 시 알림", notifyFailure) { notifyFailure = it }; Spacer(Modifier.height(8.dp)); Text("로그 보관 기간: ${logDays.toInt()}일", fontSize = 14.sp); Slider(value = logDays, onValueChange = { logDays = it }, valueRange = 7f..90f) } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TestSimulatorScreen(profile: Profile, onBack: () -> Unit) {
    val context = LocalContext.current
    var testSender by remember { mutableStateOf("") }
    var testMessage by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Scaffold(topBar = { TopAppBar(title = { Text("테스트 시뮬레이션") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } }) }) { padding ->
        Column(modifier = Modifier.padding(padding).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            Text("필터가 제대로 작동하는지 테스트해보세요.", fontSize = 14.sp, color = Color.Gray)
            OutlinedTextField(value = testSender, onValueChange = { testSender = it }, label = { Text("가상 발신 번호") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = testMessage, onValueChange = { testMessage = it }, label = { Text("가상 메시지 내용") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                val match = if (profile.filterGroups.isEmpty()) true else { profile.filterGroups.any { group -> if (group.logic == "AND") group.conditions.all { checkSim(it, testSender, testMessage) } else group.conditions.any { checkSim(it, testSender, testMessage) } } }
                testResult = if (match) "✅ 필터 조건과 일치합니다!" else "❌ 조건과 일치하지 않습니다."
            }, modifier = Modifier.fillMaxWidth()) { Text("로직 시뮬레이션 실행") }
            Button(onClick = { sendActualTestSms(context, profile, testSender, testMessage) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)) { Text("실제 테스트 문자 발송") }
            if (testResult != null) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) { Text(testResult!!, modifier = Modifier.padding(16.dp), fontWeight = FontWeight.Bold) }
        }
    }
}

fun sendActualTestSms(context: Context, profile: Profile, from: String, body: String) {
    try {
        val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { val manager = context.getSystemService(SmsManager::class.java); if (profile.simId != -1) manager.createForSubscriptionId(profile.simId) else manager } else { @Suppress("DEPRECATION") if (profile.simId != -1) SmsManager.getSmsManagerForSubscriptionId(profile.simId) else SmsManager.getDefault() }
        val message = "[테스트 전달: $from]\n$body"
        val parts = smsManager.divideMessage(message)
        profile.targetNumbers.filter { it.isNotBlank() }.forEach { target -> smsManager.sendMultipartTextMessage(target, null, parts, null, null) }
        Toast.makeText(context, "테스트 문자가 발송되었습니다.", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) { Toast.makeText(context, "발송 실패: ${e.message}", Toast.LENGTH_LONG).show() }
}

fun checkSim(condition: Condition, sender: String, message: String): Boolean {
    val msg = message.lowercase(); val key = condition.keyword.lowercase().trim()
    val sDigits = sender.replace(Regex("[^0-9]"), ""); val kDigits = condition.keyword.replace(Regex("[^0-9]"), "")
    if (condition.keyword.isBlank()) return false
    return when (condition.type) { "message_contains" -> msg.contains(key); "message_not_contains" -> !msg.contains(key); "sender_is" -> sDigits.isNotEmpty() && sDigits.endsWith(kDigits) && kDigits.length >= 8; "sender_contains" -> sDigits.contains(kDigits); else -> false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileDetailScreen(profile: Profile, onBack: () -> Unit, onSave: (Profile) -> Unit, onDelete: () -> Unit, onTestSimulate: (Long) -> Unit) {
    var profileName by remember { mutableStateOf(profile.name) }
    var isActive by remember { mutableStateOf(profile.active) }
    var isExpert by remember { mutableStateOf(profile.isExpertMode) }
    var selectedSimId by remember { mutableIntStateOf(profile.simId) }
    var targetNumbers by remember { mutableStateOf(profile.targetNumbers.ifEmpty { listOf("") }) }
    var filterGroups by remember { mutableStateOf(profile.filterGroups.ifEmpty { listOf(FilterGroup(id = System.currentTimeMillis(), logic = "AND", conditions = listOf(Condition(id = System.currentTimeMillis() + 1, type = "message_contains", keyword = "")))) }) }
    val context = LocalContext.current
    val simList = rememberSimList(context)
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = { TopAppBar(title = { Text("프로필 설정", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } }, actions = { IconButton(onClick = { onTestSimulate(profile.id) }) { Icon(Icons.Default.PlayCircle, null) }; IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, null, tint = Color.Red) } }) },
        bottomBar = { Surface(shadowElevation = 8.dp) { Button(onClick = { onSave(profile.copy(name = profileName, active = isActive, isExpertMode = isExpert, simId = selectedSimId, targetNumbers = targetNumbers.filter { it.isNotBlank() }, filterGroups = filterGroups.filter { it.conditions.any { c -> c.keyword.isNotBlank() } } )) }, modifier = Modifier.fillMaxWidth().padding(16.dp).height(56.dp), shape = RoundedCornerShape(16.dp)) { Icon(Icons.Default.Done, null); Spacer(Modifier.width(8.dp)); Text("저장 및 적용") } } }
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(top = 16.dp, bottom = 100.dp)) {
            item { Card { Column(Modifier.padding(16.dp)) { OutlinedTextField(value = profileName, onValueChange = { profileName = it }, label = { Text("프로필 이름") }, modifier = Modifier.fillMaxWidth(), singleLine = true); Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) { Text("전문가 모드 (복합 논리)", modifier = Modifier.weight(1f)); Switch(checked = isExpert, onCheckedChange = { isExpert = it }) }; if (simList.size > 1) { Spacer(Modifier.height(16.dp)); Text("발신 SIM", style = MaterialTheme.typography.labelMedium); simList.forEach { sim -> Row(Modifier.fillMaxWidth().clickable { selectedSimId = sim.id }, verticalAlignment = Alignment.CenterVertically) { RadioButton(selected = (selectedSimId == sim.id), onClick = { selectedSimId = sim.id }); Text(sim.name, fontSize = 14.sp) } } }; Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) { Text("프로필 활성화", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f)); Switch(checked = isActive, onCheckedChange = { isActive = it }) } } } }
            item { SectionHeader("1. 어디로 전달할까요?", Icons.AutoMirrored.Filled.Send) }
            itemsIndexed(targetNumbers) { index, number -> ContactPickerRow(value = number, onValueChange = { nv -> val nl = targetNumbers.toMutableList(); nl[index] = nv; targetNumbers = nl }, onDelete = { if (targetNumbers.size > 1) targetNumbers = targetNumbers.toMutableList().apply { removeAt(index) } }) }
            item { TextButton(onClick = { targetNumbers = targetNumbers + "" }) { Icon(Icons.Default.Add, null); Text("연락처 추가") } }
            item { SectionHeader("2. 필터링 조건", Icons.AutoMirrored.Filled.List) }
            if (isExpert) {
                itemsIndexed(filterGroups, key = { _, group -> group.id }) { gIndex, group -> FilterGroupCard(group = group, onUpdate = { newGroup -> val newList = filterGroups.toMutableList(); newList[gIndex] = newGroup; filterGroups = newList }, onDelete = { if (filterGroups.size > 1) filterGroups = filterGroups.toMutableList().apply { removeAt(gIndex) } }) }
                item { OutlinedButton(onClick = { filterGroups = filterGroups + FilterGroup(id = System.currentTimeMillis(), logic = "AND", conditions = listOf(Condition(id = System.currentTimeMillis() + 1, type = "message_contains", keyword = ""))) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Icon(Icons.Default.AddCircleOutline, null); Spacer(Modifier.width(8.dp)); Text("새 필터 그룹 추가") } }
            } else {
                item { val group = filterGroups.firstOrNull() ?: FilterGroup(); Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Column(Modifier.padding(16.dp)) { group.conditions.forEachIndexed { cIndex, condition -> key(condition.id) { ConditionRow(condition = condition, onUpdate = { newCond -> val newList = group.conditions.toMutableList(); newList[cIndex] = newCond; filterGroups = listOf(group.copy(conditions = newList)) }, onDelete = { if (group.conditions.size > 1) { val newList = group.conditions.toMutableList(); newList.removeAt(cIndex); filterGroups = listOf(group.copy(conditions = newList)) } }) } }; TextButton(onClick = { filterGroups = listOf(group.copy(conditions = group.conditions + Condition(id = System.currentTimeMillis(), type = "message_contains", keyword = ""))) }, modifier = Modifier.align(Alignment.End)) { Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp)); Text("키워드 추가") } } } }
            }
        }
    }
}

@Composable
fun SectionHeader(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp)); Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold) } }

@Composable
fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) { Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Text(label, modifier = Modifier.weight(1f), fontSize = 14.sp); Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.scale(0.8f)) } }

@SuppressLint("MissingPermission")
@Composable
fun rememberSimList(context: Context): List<SimInfo> { return remember { val manager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager; val list = try { manager.activeSubscriptionInfoList } catch(e: Exception) { null } ?: emptyList(); val result = mutableListOf(SimInfo(-1, "시스템 기본 SIM")); list.forEachIndexed { index, info -> result.add(SimInfo(info.subscriptionId, "SIM ${index + 1}: ${info.displayName ?: info.carrierName}")) }; result } }

@Composable
fun ContactPickerRow(value: String, onValueChange: (String) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result -> if (result.resultCode == ComponentActivity.RESULT_OK) { val contactUri: Uri? = result.data?.data; contactUri?.let { uri -> val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER); context.contentResolver.query(uri, projection, null, null, null)?.use { cursor -> if (cursor.moveToFirst()) { val index = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER); val number = cursor.getString(index).replace("-", "").replace(" ", ""); onValueChange(number) } } } } }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) { OutlinedTextField(value = value, onValueChange = onValueChange, placeholder = { Text("01012345678") }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), singleLine = true, trailingIcon = { IconButton(onClick = { val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI); launcher.launch(intent) }) { Icon(Icons.Default.ContactPhone, null, tint = MaterialTheme.colorScheme.primary) } })
    IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, null, tint = Color.Red) } }
}

@Composable
fun FilterGroupCard(group: FilterGroup, onUpdate: (FilterGroup) -> Unit, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp), shape = RoundedCornerShape(16.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("그룹 논리:", fontWeight = FontWeight.Bold, fontSize = 14.sp); Spacer(Modifier.width(8.dp)); LogicToggle(selected = group.logic, onSelect = { onUpdate(group.copy(logic = it)) }) }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Close, null, modifier = Modifier.size(18.dp)) }
            }
            Spacer(Modifier.height(12.dp))
            group.conditions.forEachIndexed { cIndex, condition -> key(condition.id) { ConditionRow(condition = condition, onUpdate = { newCond -> val newList = group.conditions.toMutableList(); newList[cIndex] = newCond; onUpdate(group.copy(conditions = newList)) }, onDelete = { if (group.conditions.size > 1) { val newList = group.conditions.toMutableList(); newList.removeAt(cIndex); onUpdate(group.copy(conditions = newList)) } }) } }
            TextButton(onClick = { onUpdate(group.copy(conditions = group.conditions + Condition(id = System.currentTimeMillis(), type = "message_contains", keyword = ""))) }, modifier = Modifier.align(Alignment.End) ) { Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp)); Text("조건 추가", fontSize = 13.sp) }
        }
    }
}

@Composable
fun ConditionRow(condition: Condition, onUpdate: (Condition) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result -> if (result.resultCode == ComponentActivity.RESULT_OK) { val contactUri: Uri? = result.data?.data; contactUri?.let { uri -> val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER); context.contentResolver.query(uri, projection, null, null, null)?.use { cursor -> if (cursor.moveToFirst()) { val index = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER); val number = cursor.getString(index).replace("-", "").replace(" ", ""); onUpdate(condition.copy(keyword = number)) } } } } }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        var expanded by remember { mutableStateOf(false) }
        Box(modifier = Modifier.weight(0.4f)) { OutlinedButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) { Text(getConditionLabel(condition.type), fontSize = 11.sp) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) { listOf("message_contains" to "내용 포함", "message_not_contains" to "내용 제외", "sender_is" to "번호 일치", "sender_contains" to "번호 포함").forEach { (type, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { onUpdate(condition.copy(type = type)); expanded = false }) } } }
        Spacer(Modifier.width(8.dp))
        OutlinedTextField(value = condition.keyword, onValueChange = { onUpdate(condition.copy(keyword = it)) }, modifier = Modifier.weight(0.5f), textStyle = LocalTextStyle.current.copy(fontSize = 14.sp), singleLine = true, shape = RoundedCornerShape(8.dp), trailingIcon = if (condition.type.startsWith("sender")) { { IconButton(onClick = { val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI); launcher.launch(intent) }) { Icon(Icons.Default.ContactPhone, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) } } } else null )
        IconButton(onClick = onDelete, modifier = Modifier.weight(0.1f)) { Icon(Icons.Default.Delete, null, modifier = Modifier.size(18.dp), tint = Color.Gray) }
    }
}

@Composable
fun LogicToggle(selected: String, onSelect: (String) -> Unit) { Row(modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) { listOf("AND", "OR").forEach { logic -> val isSelected = selected == logic; Box(modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent).clickable { onSelect(logic) }.padding(horizontal = 12.dp, vertical = 4.dp)) { Text(logic, color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Bold) } } } }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogListScreen(db: AppDatabase, onBack: () -> Unit) {
    var logs by remember { mutableStateOf(listOf<ForwardLog>()) }
    LaunchedEffect(Unit) { logs = db.forwardLogDao().getAllLogs() }
    BackHandler(onBack = onBack)
    Scaffold(topBar = { TopAppBar(title = { Text("전달 기록", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) } }) }) { padding ->
        if (logs.isEmpty()) { Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) { Text("기록이 없습니다.") } }
        else { LazyColumn(modifier = Modifier.padding(padding).fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { items(logs) { log -> Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Column(Modifier.padding(12.dp)) { Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(log.profileName, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary); Text(SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(log.timestamp)), fontSize = 12.sp, color = Color.Gray) }; Text("보낸사람: ${log.fromNumber}", fontSize = 13.sp); Text("상태: ${log.status}", color = if (log.status == "성공") Color(0xFF4CAF50) else Color.Red, fontWeight = FontWeight.Bold, fontSize = 13.sp); Text(log.messageBody, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) } } } } }
    }
}

private fun getConditionLabel(type: String): String = when (type) { "message_contains" -> "내용 포함"; "message_not_contains" -> "내용 제외"; "sender_is" -> "번호 일치"; "sender_contains" -> "번호 포함"; else -> "선택" }
