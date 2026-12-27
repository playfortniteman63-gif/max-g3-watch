package cz.maxg3.watch

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Screen { CONNECT, PAIRING, HOME, PIN, UNDERGLOW, FLASH }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                MaxG3WatchApp()
            }
        }
    }
}

fun vibrateWatch(context: Context, ms: Long = 60L) {
    try {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    } catch (_: Exception) {}
}

@SuppressLint("MissingPermission")
@Composable
fun MaxG3WatchApp() {
    val context = LocalContext.current

    var currentScreen by remember { mutableStateOf(Screen.CONNECT) }
    var demoMode by remember { mutableStateOf(false) }
    var connectedScooter by remember { mutableStateOf<FoundScooter?>(null) }
    var bleStatus by remember { mutableStateOf("Odpojeno") }

    val bleClient = remember { ScooterBleClient(context) { bleStatus = it } }
    DisposableEffect(Unit) { onDispose { bleClient.disconnect() } }

    // BLE skenování
    var isScanning by remember { mutableStateOf(false) }
    val foundScooters = remember { mutableStateListOf<FoundScooter>() }
    var scanStatus by remember { mutableStateOf("Klepni na Hledat nebo Demo") }
    var pairingCountdown by remember { mutableIntStateOf(30) }

    val bluetoothAdapter: BluetoothAdapter? = remember {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    val scanCallback = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val rawName = result.scanRecord?.deviceName ?: device.name ?: return
                if (rawName.isNotBlank() && isLikelyScooter(rawName) && foundScooters.none { it.address == device.address }) {
                    foundScooters.add(FoundScooter(device.address, rawName, detectScooterModel(rawName)))
                }
            }
        }
    }

    fun stopBleScan() {
        try {
            if (isScanning) {
                bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
                isScanning = false
            }
        } catch (_: Exception) { isScanning = false }
    }

    fun startBleScan() {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) {
            scanStatus = "Zapni Bluetooth v hodinkách"
            return
        }
        try {
            foundScooters.clear()
            bluetoothAdapter.bluetoothLeScanner?.startScan(scanCallback)
            isScanning = true
            scanStatus = "Hledám koloběžky..."
        } catch (_: Exception) {
            scanStatus = "Chybí oprávnění pro BT"
            isScanning = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms.values.all { it }) startBleScan() else scanStatus = "Povol Bluetooth oprávnění"
    }

    fun checkPermissionsAndScan() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (needed.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            startBleScan()
        } else {
            permissionLauncher.launch(needed)
        }
    }

    LaunchedEffect(isScanning) {
        if (isScanning) {
            delay(12000)
            stopBleScan()
            scanStatus = if (foundScooters.isEmpty()) "Žádná koloběžka nenalezena" else "Vyber koloběžku:"
        }
    }

    LaunchedEffect(currentScreen) {
        if (currentScreen == Screen.PAIRING) {
            pairingCountdown = 30
            while (pairingCountdown > 0 && currentScreen == Screen.PAIRING) {
                delay(1000)
                pairingCountdown--
            }
        }
    }

    // Telemetrie & funkce MAX G3
    var profile by remember { mutableStateOf("S") }
    var speedLimit by remember { mutableIntStateOf(45) }
    var battery by remember { mutableIntStateOf(84) }
    var voltage by remember { mutableStateOf("47.8V") }
    var powerW by remember { mutableIntStateOf(420) }
    var tempC by remember { mutableIntStateOf(36) }
    var kersMode by remember { mutableStateOf("Medium") }
    var cruiseControl by remember { mutableStateOf(false) }
    var zeroStart by remember { mutableStateOf(false) }
    var kickstartSpeed by remember { mutableIntStateOf(5) }
    var pinCode by remember { mutableStateOf("") }
    var pinLockEnabled by remember { mutableStateOf(false) }

    // Barva čísel (rychlost červeně jako na displeji)
    val speedColors = listOf(
        "Červená" to Color(0xFFFF1E2D),
        "Bílá" to Color.White,
        "Modrá" to Color(0xFF00B4FF),
        "Zelená" to Color(0xFF00FF7F)
    )
    var speedColorIdx by remember { mutableIntStateOf(0) }

    // Underglow & Light Show
    var underglowOn by remember { mutableStateOf(true) }
    var underglowMode by remember { mutableStateOf("Breathing") }
    var usAmberMode by remember { mutableStateOf(true) }
    var underglowColorName by remember { mutableStateOf("Amber") }
    val underglowColors = listOf(
        "Amber" to Color(0xFFFF9800),
        "Neon Blue" to Color(0xFF00B4FF),
        "Acid Green" to Color(0xFF00FF7F),
        "Red" to Color(0xFFFF3344),
        "White" to Color.White
    )

    var lightShowOn by remember { mutableStateOf(false) }
    var lightShowPattern by remember { mutableStateOf("SHFW") }
    var lightShowStep by remember { mutableStateOf("Vypnuto") }

    LaunchedEffect(lightShowOn, lightShowPattern) {
        if (!lightShowOn) {
            lightShowStep = "Vypnuto"
            return@LaunchedEffect
        }
        val seq = when (lightShowPattern) {
            "Police" -> listOf("Levý (Modrá)", "Pravý (Červená)", "Stroboskop")
            "Hazard" -> listOf("Výstražné ZAP", "Výstražné VYP")
            else -> listOf("Levý blinkr", "Pravý blinkr", "Výstražné", "Hlavní světlo", "Underglow")
        }
        var i = 0
        while (lightShowOn) {
            lightShowStep = seq[i % seq.size]
            delay(if (lightShowPattern == "Police") 200 else 350)
            i++
        }
    }

    // Flasher + Vexora Lite inspekce
    var selectedFileName by remember { mutableStateOf<String?>(null) }
    var firmwareInfo by remember { mutableStateOf("Připraveno (IAP v2)") }
    var isFlashing by remember { mutableStateOf(false) }
    var flashProgress by remember { mutableFloatStateOf(0f) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "firmware.bin"
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                firmwareInfo = if (bytes != null) VexoraLite.inspectFirmware(bytes) else "Nelze přečíst"
            } catch (_: Exception) {
                firmwareInfo = "Soubor načten"
            }
            flashProgress = 0f
        }
    }

    LaunchedEffect(isFlashing) {
        if (isFlashing) {
            for (i in 1..100) {
                delay(35)
                flashProgress = i / 100f
                firmwareInfo = when {
                    i < 15 -> "Ověřuji TEA/CRC..."
                    i < 85 -> "Posílám bloky ($i%)..."
                    i < 98 -> "Kontroluji checksum..."
                    else -> "Hotovo! (Demo simulace)"
                }
            }
            vibrateWatch(context, 150L)
            isFlashing = false
        }
    }

    // Korunka / Luneta
    val listState = rememberScalingLazyListState()
    val focusRequester = remember { FocusRequester() }
    val coroutineScope = rememberCoroutineScope()
    LaunchedEffect(currentScreen) {
        try { focusRequester.requestFocus() } catch (_: Exception) {}
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onRotaryScrollEvent {
                    coroutineScope.launch { listState.scrollBy(it.verticalScrollPixels) }
                    true
                }
                .focusRequester(focusRequester)
                .focusable(),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(top = 30.dp, bottom = 44.dp, start = 14.dp, end = 14.dp)
        ) {
            when (currentScreen) {
                // --- PŘIPOJENÍ ---
                Screen.CONNECT -> {
                    item { Text("PŘIPOJENÍ", color = Color(0xFF00B4FF), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    item { Text(scanStatus, fontSize = 11.sp, color = Color.LightGray, textAlign = TextAlign.Center) }
                    item {
                        Chip(
                            onClick = { if (isScanning) stopBleScan() else checkPermissionsAndScan() },
                            label = { Text(if (isScanning) "Zastavit hledání..." else "Hledat koloběžku", fontSize = 13.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(backgroundColor = if (isScanning) Color(0xFF333333) else Color(0xFF00B4FF))
                        )
                    }
                    foundScooters.forEach { scooter ->
                        item {
                            Chip(
                                onClick = {
                                    stopBleScan()
                                    demoMode = false
                                    connectedScooter = scooter
                                    bleClient.connect(scooter.address)
                                    currentScreen = Screen.PAIRING
                                },
                                label = {
                                    Column {
                                        Text(scooter.modelName, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                        Text("Připojit • ${scooter.rawName}", fontSize = 9.sp, color = Color(0xFF00E676))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF1F2937))
                            )
                        }
                    }
                    item {
                        Chip(
                            onClick = {
                                stopBleScan()
                                demoMode = true
                                bleStatus = "DEMO"
                                connectedScooter = FoundScooter("DEMO", "N4GSD-DEMO", "Ninebot MAX G3")
                                currentScreen = Screen.HOME
                            },
                            label = { Text("Spustit Demo režim", fontSize = 13.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFFFFB703))
                        )
                    }
                }

                // --- PRESS POWER BUTTON ---
                Screen.PAIRING -> {
                    item { Text("PÁROVÁNÍ", color = Color(0xFFFFB703), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 4.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(34.dp), strokeWidth = 3.dp, indicatorColor = Color(0xFFFFB703))
                            Spacer(Modifier.height(8.dp))
                            Text("Press power button", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center)
                            Text("${connectedScooter?.modelName ?: "Koloběžka"} • $bleStatus (${pairingCountdown}s)", fontSize = 10.sp, color = Color.LightGray, textAlign = TextAlign.Center)
                        }
                    }
                    item {
                        Chip(
                            onClick = { currentScreen = Screen.HOME },
                            label = { Text("Potvrzeno / Pokračovat", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF00E676))
                        )
                    }
                    item {
                        Chip(
                            onClick = { bleClient.disconnect(); connectedScooter = null; currentScreen = Screen.CONNECT },
                            label = { Text("← Zrušit", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF333333))
                        )
                    }
                }

                // --- HLAVNÍ MENU ---
                Screen.HOME -> {
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(connectedScooter?.modelName ?: "MAX G3", color = if (demoMode) Color(0xFFFFB703) else Color(0xFF00E676), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(if (demoMode) "DEMO • $voltage • $tempC°C • ${powerW}W" else "$bleStatus • $voltage • $tempC°C", color = Color.Gray, fontSize = 9.sp)
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            Text("$battery%  •  ", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("$speedLimit km/h", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = speedColors[speedColorIdx].second)
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("E" to 20, "D" to 25, "S" to 45).forEach { (p, spd) ->
                                CompactChip(
                                    onClick = { profile = p; speedLimit = spd; vibrateWatch(context, 30L) },
                                    label = { Text(p, fontWeight = FontWeight.Bold) },
                                    colors = ChipDefaults.chipColors(backgroundColor = if (profile == p) Color(0xFF00B4FF) else Color(0xFF222222))
                                )
                            }
                        }
                    }
                    item {
                        Chip(
                            onClick = {
                                profile = "D"
                                speedLimit = 25
                                vibrateWatch(context, 120L)
                            },
                            label = { Text("PANIC (25 km/h)", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFFD62828))
                        )
                    }
                    item {
                        Chip(
                            onClick = { currentScreen = Screen.PIN },
                            label = { Text(if (pinLockEnabled) "PIN zámek: ZAP ($pinCode)" else "PIN zámek (CodeLock)", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(backgroundColor = if (pinLockEnabled) Color(0xFF00E676) else Color(0xFF1F2937))
                        )
                    }
                    item {
                        ToggleChip(
                            checked = zeroStart,
                            onCheckedChange = { zeroStart = it; kickstartSpeed = if (it) 0 else 5 },
                            label = { Text("Zero Start ($kickstartSpeed km/h)", fontSize = 12.sp) },
                            toggleControl = { Switch(checked = zeroStart) },
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        )
                    }
                    item {
                        Chip(
                            onClick = {
                                kersMode = when (kersMode) { "Weak" -> "Medium"; "Medium" -> "Strong"; else -> "Weak" }
                            },
                            label = { Text("KERS: $kersMode", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        ToggleChip(
                            checked = cruiseControl,
                            onCheckedChange = { cruiseControl = it },
                            label = { Text("Tempomat", fontSize = 12.sp) },
                            toggleControl = { Switch(checked = cruiseControl) },
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        )
                    }
                    item {
                        Chip(
                            onClick = { speedColorIdx = (speedColorIdx + 1) % speedColors.size },
                            label = { Text("Barva rychlosti: ${speedColors[speedColorIdx].first}", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        Chip(
                            onClick = { currentScreen = Screen.UNDERGLOW },
                            label = { Text("Světla & Light Show", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        Chip(
                            onClick = { currentScreen = Screen.FLASH },
                            label = { Text("Flash & Vexora Check", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        Chip(
                            onClick = { bleClient.disconnect(); connectedScooter = null; demoMode = false; currentScreen = Screen.CONNECT },
                            label = { Text("← Odpojit / Zpět", fontSize = 12.sp) },
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF333333)),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // --- PIN ZÁMEK (CodeLock) ---
                Screen.PIN -> {
                    item { Text("PIN ZÁMEK", fontWeight = FontWeight.Bold, color = Color(0xFFFFB703), fontSize = 13.sp) }
                    item { Text(if (pinCode.isEmpty()) "----" else pinCode, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("1", "2", "3").forEach { d ->
                                CompactChip(onClick = { if (pinCode.length < 4) pinCode += d }, label = { Text(d) })
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("4", "5", "6").forEach { d ->
                                CompactChip(onClick = { if (pinCode.length < 4) pinCode += d }, label = { Text(d) })
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("7", "8", "9").forEach { d ->
                                CompactChip(onClick = { if (pinCode.length < 4) pinCode += d }, label = { Text(d) })
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CompactChip(onClick = { if (pinCode.isNotEmpty()) pinCode = pinCode.dropLast(1) }, label = { Text("⌫") })
                            CompactChip(onClick = { if (pinCode.length < 4) pinCode += "0" }, label = { Text("0") })
                            CompactChip(
                                onClick = { pinLockEnabled = (pinCode.length == 4); vibrateWatch(context, 60L); currentScreen = Screen.HOME },
                                label = { Text("OK") },
                                colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF00E676))
                            )
                        }
                    }
                    item {
                        Chip(
                            onClick = { pinLockEnabled = false; pinCode = ""; currentScreen = Screen.HOME },
                            label = { Text("Vypnout PIN / Zpět", fontSize = 11.sp) },
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF333333))
                        )
                    }
                }

                // --- SVĚTLA & LIGHT SHOW ---
                Screen.UNDERGLOW -> {
                    item { Text("SVĚTLA & SHOW", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp) }
                    item {
                        ToggleChip(
                            checked = lightShowOn,
                            onCheckedChange = { lightShowOn = it },
                            label = { Text("Light Show", fontSize = 13.sp) },
                            toggleControl = { Switch(checked = lightShowOn) },
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        )
                    }
                    if (lightShowOn) {
                        item { Text("Svítí: $lightShowStep", fontSize = 11.sp, color = Color(0xFFFFB703), textAlign = TextAlign.Center) }
                    }
                    item {
                        Chip(
                            onClick = {
                                lightShowPattern = when (lightShowPattern) { "SHFW" -> "Police"; "Police" -> "Hazard"; else -> "SHFW" }
                            },
                            label = { Text("Režim: $lightShowPattern", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        ToggleChip(
                            checked = usAmberMode,
                            onCheckedChange = { usAmberMode = it },
                            label = { Text(if (usAmberMode) "US Amber: ZAP" else "EU Režim: ZAP", fontSize = 12.sp) },
                            toggleControl = { Switch(checked = usAmberMode) },
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        )
                    }
                    item {
                        ToggleChip(
                            checked = underglowOn,
                            onCheckedChange = { underglowOn = it },
                            label = { Text("Underglow ($underglowMode)", fontSize = 12.sp) },
                            toggleControl = { Switch(checked = underglowOn) },
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        )
                    }
                    item {
                        Chip(
                            onClick = {
                                underglowMode = when (underglowMode) { "Static" -> "Breathing"; "Breathing" -> "Flash"; else -> "Static" }
                            },
                            label = { Text("Efekt: $underglowMode", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    underglowColors.forEach { (name, color) ->
                        item {
                            Chip(
                                onClick = { underglowColorName = name; underglowOn = true },
                                label = { Text(name, fontSize = 12.sp, color = if (name == "White") Color.Black else Color.White) },
                                colors = ChipDefaults.chipColors(backgroundColor = if (underglowColorName == name) color else Color(0xFF222222)),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    item {
                        Chip(
                            onClick = { currentScreen = Screen.HOME },
                            label = { Text("← Zpět", fontSize = 13.sp) },
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF333333))
                        )
                    }
                }

                // --- FLASH & VEXORA INSPECT ---
                Screen.FLASH -> {
                    item { Text("FLASH & INSPECT", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp) }
                    item { Text(selectedFileName ?: "Žádný soubor nevybrán", fontSize = 10.sp, color = Color.LightGray, textAlign = TextAlign.Center) }
                    item {
                        Chip(
                            onClick = { filePicker.launch(arrayOf("*/*")) },
                            label = { Text("Vybrat .bin / .zip", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isFlashing
                        )
                    }
                    item {
                        Chip(
                            onClick = { if (!isFlashing) isFlashing = true },
                            label = { Text(if (isFlashing) "Flashuji..." else "Spustit flash", fontSize = 12.sp) },
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF00B4FF)),
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isFlashing && (demoMode || selectedFileName != null)
                        )
                    }
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 4.dp)) {
                            CircularProgressIndicator(progress = flashProgress, modifier = Modifier.size(36.dp), strokeWidth = 4.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(firmwareInfo, fontSize = 10.sp, color = Color(0xFF00E676), textAlign = TextAlign.Center)
                        }
                    }
                    item {
                        Chip(
                            onClick = { currentScreen = Screen.HOME },
                            label = { Text("← Zpět", fontSize = 13.sp) },
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF333333)),
                            enabled = !isFlashing
                        )
                    }
                }
            }
        }
    }
}
