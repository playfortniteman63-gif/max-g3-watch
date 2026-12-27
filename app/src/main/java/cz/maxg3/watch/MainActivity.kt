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
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

enum class Screen { CONNECT, PAIRING, HOME, UNDERGLOW, FLASH }

data class FoundScooter(
    val address: String,
    val rawName: String,
    val modelName: String
)

fun detectScooterModel(name: String): String {
    val upper = name.uppercase()
    return when {
        upper.contains("G3") || upper.contains("MAX G3") || upper.contains("N4GSD") -> "Ninebot MAX G3"
        upper.contains("G30") || upper.contains("N4G") || upper.contains("MAX") -> "Ninebot G30 Max"
        upper.contains("F2") -> "Ninebot F2"
        upper.contains("NB") || upper.contains("NINEBOT") || upper.contains("SEGWAY") -> "Segway-Ninebot ($name)"
        upper.contains("MI ") || upper.contains("XIAOMI") || upper.contains("M365") -> "Xiaomi Scooter"
        else -> name
    }
}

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

@SuppressLint("MissingPermission")
@Composable
fun MaxG3WatchApp() {
    val context = LocalContext.current

    var currentScreen by remember { mutableStateOf(Screen.CONNECT) }
    var demoMode by remember { mutableStateOf(false) }
    var connectedScooter by remember { mutableStateOf<FoundScooter?>(null) }

    // BLE skenování
    var isScanning by remember { mutableStateOf(false) }
    val foundScooters = remember { mutableStateListOf<FoundScooter>() }
    var scanStatus by remember { mutableStateOf("Klepni na Hledat nebo Demo") }

    // Stav párování (Press power button)
    var pairingCountdown by remember { mutableIntStateOf(30) }

    val bluetoothAdapter: BluetoothAdapter? = remember {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        manager?.adapter
    }

    val scanCallback = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val rawName = result.scanRecord?.deviceName ?: device.name ?: return
                if (rawName.isBlank()) return

                val upper = rawName.uppercase()
                val looksLikeScooter = upper.contains("NB") || upper.contains("NINEBOT") ||
                        upper.contains("SEGWAY") || upper.contains("G3") || upper.contains("G30") ||
                        upper.contains("F2") || upper.contains("XIAOMI") || upper.contains("M365") ||
                        upper.contains("MAX") || upper.contains("N4G")

                if (looksLikeScooter && foundScooters.none { it.address == device.address }) {
                    foundScooters.add(
                        FoundScooter(
                            address = device.address,
                            rawName = rawName,
                            modelName = detectScooterModel(rawName)
                        )
                    )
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
        } catch (_: Exception) {
            isScanning = false
        }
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
        val granted = perms.values.all { it }
        if (granted) {
            startBleScan()
        } else {
            scanStatus = "Povol Bluetooth oprávnění"
        }
    }

    fun checkPermissionsAndScan() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val allGranted = needed.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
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

    // Stav koloběžky (Demo / Live)
    var profile by remember { mutableStateOf("S") }
    var speedLimit by remember { mutableIntStateOf(25) }
    var battery by remember { mutableIntStateOf(84) }
    var locked by remember { mutableStateOf(false) }

    // Underglow
    var underglowOn by remember { mutableStateOf(true) }
    var underglowMode by remember { mutableStateOf("Breathing") }
    var underglowColorName by remember { mutableStateOf("Neon Blue") }
    val underglowColors = listOf(
        "Neon Blue" to Color(0xFF00B4FF),
        "Acid Green" to Color(0xFF00FF7F),
        "Red" to Color(0xFFFF3344),
        "Purple" to Color(0xFFB366FF),
        "White" to Color(0xFFFFFFFF)
    )

    // Flasher
    var selectedZipName by remember { mutableStateOf<String?>(null) }
    var isFlashing by remember { mutableStateOf(false) }
    var flashProgress by remember { mutableFloatStateOf(0f) }
    var flashStatus by remember { mutableStateOf("Připraveno (IAP v2)") }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedZipName = uri.lastPathSegment?.substringAfterLast('/') ?: "firmware.zip"
            flashStatus = "Soubor načten"
            flashProgress = 0f
        }
    }

    LaunchedEffect(isFlashing) {
        if (isFlashing) {
            flashStatus = "Navazuji BLE relaci..."
            for (i in 1..100) {
                delay(40)
                flashProgress = i / 100f
                flashStatus = when {
                    i < 15 -> "Ověřuji hlavičku ZIP..."
                    i < 85 -> "Posílám bloky ($i%)..."
                    i < 98 -> "Kontroluji checksum..."
                    else -> "Hotovo! (Demo simulace)"
                }
            }
            isFlashing = false
        }
    }

    val listState = rememberScalingLazyListState()

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) }
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(top = 30.dp, bottom = 40.dp, start = 14.dp, end = 14.dp)
        ) {
            when (currentScreen) {
                Screen.CONNECT -> {
                    item {
                        Text(
                            text = "PŘIPOJENÍ",
                            color = Color(0xFF00B4FF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    item {
                        Text(
                            text = scanStatus,
                            fontSize = 11.sp,
                            color = Color.LightGray,
                            textAlign = TextAlign.Center
                        )
                    }
                    item {
                        Chip(
                            onClick = {
                                if (isScanning) stopBleScan() else checkPermissionsAndScan()
                            },
                            label = {
                                Text(
                                    text = if (isScanning) "Zastavit hledání..." else "Hledat koloběžku",
                                    fontSize = 13.sp
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(
                                backgroundColor = if (isScanning) Color(0xFF333333) else Color(0xFF00B4FF)
                            )
                        )
                    }
                    foundScooters.forEach { scooter ->
                        item {
                            Chip(
                                onClick = {
                                    stopBleScan()
                                    demoMode = false
                                    connectedScooter = scooter
                                    currentScreen = Screen.PAIRING
                                },
                                label = {
                                    Column {
                                        Text(
                                            text = scooter.modelName,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                        Text(
                                            text = "Připojit • ${scooter.rawName}",
                                            fontSize = 9.sp,
                                            color = Color(0xFF00E676)
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF1F2937))
                            )
                        }
                    }
                    item {
                        Spacer(Modifier.height(4.dp))
                        Chip(
                            onClick = {
                                stopBleScan()
                                demoMode = true
                                connectedScooter = FoundScooter("DEMO", "N4GSD-DEMO", "Ninebot MAX G3")
                                currentScreen = Screen.HOME
                            },
                            label = { Text("Spustit Demo režim", fontSize = 13.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFFFFB703))
                        )
                    }
                }

                Screen.PAIRING -> {
                    item {
                        Text(
                            text = "PÁROVÁNÍ",
                            color = Color(0xFFFFB703),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    item {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(34.dp),
                                strokeWidth = 3.dp,
                                indicatorColor = Color(0xFFFFB703)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Press power button",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Stiskni tlačítko napájení na\n${connectedScooter?.modelName ?: "koloběžce"} (${pairingCountdown}s)",
                                fontSize = 10.sp,
                                color = Color.LightGray,
                                textAlign = TextAlign.Center
                            )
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
                            onClick = {
                                connectedScooter = null
                                currentScreen = Screen.CONNECT
                            },
                            label = { Text("← Zrušit", fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF333333))
                        )
                    }
                }

                Screen.HOME -> {
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = connectedScooter?.modelName ?: "MAX G3",
                                color = if (demoMode) Color(0xFFFFB703) else Color(0xFF00E676),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (demoMode) "DEMO REŽIM" else "PŘIPOJENO (LIVE)",
                                color = Color.Gray,
                                fontSize = 9.sp
                            )
                        }
                    }
                    item {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 2.dp)
                        ) {
                            Text(
                                text = "$battery%  •  $speedLimit km/h",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "VCU 1.6.2 • MCU 1.5.0 • BLE 0.4.0",
                                fontSize = 9.sp,
                                color = Color.Gray,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    item {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("E" to 20, "D" to 25, "S" to 45).forEach { (p, spd) ->
                                CompactChip(
                                    onClick = {
                                        profile = p
                                        speedLimit = spd
                                    },
                                    label = { Text(p, fontWeight = FontWeight.Bold) },
                                    colors = ChipDefaults.chipColors(
                                        backgroundColor = if (profile == p) Color(0xFF00B4FF) else Color(0xFF222222)
                                    )
                                )
                            }
                        }
                    }
                    item {
                        Chip(
                            onClick = { locked = !locked },
                            label = {
                                Text(
                                    text = if (locked) "Odemknout koloběžku" else "Zamknout koloběžku",
                                    fontSize = 13.sp
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ChipDefaults.chipColors(
                                backgroundColor = if (locked) Color(0xFFD62828) else Color(0xFF1F2937)
                            )
                        )
                    }
                    item {
                        Chip(
                            onClick = { currentScreen = Screen.UNDERGLOW },
                            label = {
                                Text(
                                    text = "Underglow (${if (underglowOn) underglowColorName else "Vyp"})",
                                    fontSize = 13.sp
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    item {
                        Chip(
                            onClick = { currentScreen = Screen.FLASH },
                            label = { Text("Flash souboru (.zip)", fontSize = 13.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                                 item {
                        Chip(
                            onClick = {
                                connectedScooter = null
                                demoMode = false
                                currentScreen = Screen.CONNECT
                            },
                            label = { Text("← Odpojit / Zpět", fontSize = 12.sp) },
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF333333)),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Screen.UNDERGLOW -> {
                    item { Text("UNDERGLOW", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp) }
                    item {
                        ToggleChip(
                            checked = underglowOn,
                            onCheckedChange = { underglowOn = it },
                            label = { Text("Podsvícení", fontSize = 13.sp) },
                            toggleControl = { Switch(checked = underglowOn) },
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        )
                    }
                    item {
                        Chip(
                            onClick = {
                                underglowMode = when (underglowMode) {
                                    "Static" -> "Breathing"
                                    "Breathing" -> "Flash"
                                    else -> "Static"
                                }
                            },
                            label = { Text("Efekt: $underglowMode", fontSize = 13.sp) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    underglowColors.forEach { (name, color) ->
                        item {
                            Chip(
                                onClick = { underglowColorName = name; underglowOn = true },
                                label = { Text(name, fontSize = 13.sp, color = if (name == "White") Color.Black else Color.White) },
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

                Screen.FLASH -> {
                    item { Text("FLASH FIRMWARE", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp) }
                    item { Text(selectedZipName ?: "Žádný ZIP nevybrán", fontSize = 11.sp, color = Color.LightGray, textAlign = TextAlign.Center) }
                    item {
                        Chip(
                            onClick = { filePicker.launch(arrayOf("application/zip", "*/*")) },
                            label = { Text("Vybrat .zip soubor", fontSize = 13.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isFlashing
                        )
                    }
                    item {
                        Chip(
                            onClick = { if (!isFlashing) isFlashing = true },
                            label = { Text(if (isFlashing) "Flashuji..." else "Spustit flash", fontSize = 13.sp) },
                            colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF00B4FF)),
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isFlashing && (demoMode || selectedZipName != null)
                        )
                    }
                    item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 4.dp)) {
                            CircularProgressIndicator(progress = flashProgress, modifier = Modifier.size(38.dp), strokeWidth = 4.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(flashStatus, fontSize = 11.sp, color = Color(0xFF00E676), textAlign = TextAlign.Center)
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
