package cz.maxg3.watch

import android.net.Uri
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.*
import kotlinx.coroutines.delay

enum class Screen { HOME, UNDERGLOW, FLASH }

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

@Composable
fun MaxG3WatchApp() {
    var currentScreen by remember { mutableStateOf(Screen.HOME) }
    var demoMode by remember { mutableStateOf(true) }
    var connected by remember { mutableStateOf(false) }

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
                Screen.HOME -> {
                    item {
                        Text(
                            text = if (demoMode) "MAX G3 • DEMO" else "MAX G3 • LIVE",
                            color = if (demoMode) Color(0xFFFFB703) else Color(0xFF00E676),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    item {
                        ToggleChip(
                            checked = demoMode,
                            onCheckedChange = {
                                demoMode = it
                                connected = it
                            },
                            label = { Text("Demo režim", fontSize = 13.sp) },
                            toggleControl = { Switch(checked = demoMode) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                        )
                    }
                    item {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 2.dp)
                        ) {
                            Text(
                                text = if (connected || demoMode) "$battery%  •  $speedLimit km/h" else "Odpojeno",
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
                }

                Screen.UNDERGLOW -> {
                    item {
                        Text("UNDERGLOW", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                    }
                    item {
                        ToggleChip(
                            checked = underglowOn,
                            onCheckedChange = { underglowOn = it },
                            label = { Text("Podsvícení", fontSize = 13.sp) },
                            toggleControl = { Switch(checked = underglowOn) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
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
                                onClick = {
                                    underglowColorName = name
                                    underglowOn = true
                                },
                                label = {
                                    Text(
                                        text = name,
                                        fontSize = 13.sp,
                                        color = if (name == "White") Color.Black else Color.White
                                    )
                                },
                                colors = ChipDefaults.chipColors(
                                    backgroundColor = if (underglowColorName == name) color else Color(0xFF222222)
                                ),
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
                    item {
                        Text("FLASH FIRMWARE", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
                    }
                    item {
                        Text(
                            text = selectedZipName ?: "Žádný ZIP nevybrán",
                            fontSize = 11.sp,
                            color = Color.LightGray,
                            textAlign = TextAlign.Center
                        )
                    }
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
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(
                                progress = flashProgress,
                                modifier = Modifier.size(38.dp),
                                strokeWidth = 4.dp
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = flashStatus,
                                fontSize = 11.sp,
                                color = Color(0xFF00E676),
                                textAlign = TextAlign.Center
                            )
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
