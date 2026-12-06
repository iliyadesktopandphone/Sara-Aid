package com.ilia.saraai

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale

private val Bg = Color(0xFF08080B)
private val Panel = Color(0xFF171116)
private val Red = Color(0xFFFF3548)
private val Muted = Color(0xFFB9AEB2)
private val Green = Color(0xFF75D99A)

private const val STATUS_READY = "آماده دریافت فرمان"

private class UiState(
    val online: Boolean,
    val voiceLabel: String,
    val voiceOk: Boolean,
    val listening: Boolean,
    val status: String,
    val lastCommand: String,
    val lastReply: String
)

class MainActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var recognitionAvailable = false

    private var ttsReady by mutableStateOf(false)
    private var online by mutableStateOf(false)
    private var listening by mutableStateOf(false)
    private var status by mutableStateOf(STATUS_READY)
    private var lastCommand by mutableStateOf("برای شروع، روی میکروفون بزن")
    private var lastReply by mutableStateOf("")

    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        override fun onLost(network: Network) {
            online = false
        }
    }

    private val micPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startListening()
        else say("برای فرمان صوتی باید اجازه میکروفون را فعال کنی.")
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onError(error: Int) {
            listening = false
            status = STATUS_READY
            when (error) {
                SpeechRecognizer.ERROR_CLIENT -> Unit // لغو توسط خود برنامه
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    say("صدات رو متوجه نشدم. دوباره امتحان کن.")
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    say("سرویس گفتار به اینترنت نیاز دارد. اتصال را بررسی کن.")
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    say("اجازه میکروفون فعال نیست.")
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    say("سرویس گفتار مشغول است. چند ثانیه بعد دوباره امتحان کن.")
                else -> say("تشخیص گفتار با خطا روبه‌رو شد. دوباره امتحان کن.")
            }
        }

        override fun onResults(results: Bundle?) {
            listening = false
            val spoken = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty()
            if (spoken.isBlank()) {
                status = STATUS_READY
                say("صدات رو متوجه نشدم. دوباره امتحان کن.")
                return
            }
            lastCommand = spoken
            status = "در حال اجرای فرمان"
            handleCommand(spoken)
            status = STATUS_READY
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        tts = TextToSpeech(this, this)
        recognitionAvailable = SpeechRecognizer.isRecognitionAvailable(this)
        if (recognitionAvailable) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
                it.setRecognitionListener(recognitionListener)
            }
        }

        setContent {
            val voiceLabel = when {
                !recognitionAvailable -> "ناموجود"
                !ttsReady -> "فقط متن"
                else -> "آماده"
            }
            val state = UiState(
                online = online,
                voiceLabel = voiceLabel,
                voiceOk = recognitionAvailable,
                listening = listening,
                status = status,
                lastCommand = lastCommand,
                lastReply = lastReply
            )
            // رابط فارسی: چیدمان راست‌به‌چپ
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Bg, surface = Panel, primary = Red,
                        onBackground = Color.White, onSurface = Color.White
                    )
                ) {
                    SaraHome(
                        state = state,
                        onMic = { onMicClicked() },
                        onCommand = { handleCommand(it) },
                        onAppSettings = {
                            launch(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null)
                                ),
                                "باز کردن تنظیمات برنامه ممکن نشد."
                            )
                        }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val cm = connectivity
        online = cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        runCatching { cm.registerDefaultNetworkCallback(networkCallback) }
    }

    override fun onStop() {
        runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        if (listening) {
            speechRecognizer?.cancel()
            listening = false
            status = STATUS_READY
        }
        super.onStop()
    }

    override fun onInit(code: Int) {
        if (code == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale.forLanguageTag("fa-IR"))
            ttsReady = result != null &&
                result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    /** پاسخ را روی صفحه نشان می‌دهد و اگر صدای فارسی روی گوشی باشد می‌خواند. */
    private fun say(text: String) {
        lastReply = text
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sara_reply")
    }

    private fun onMicClicked() {
        if (listening) {
            speechRecognizer?.stopListening()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) startListening()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startListening() {
        val recognizer = speechRecognizer ?: run {
            say("تشخیص گفتار روی این دستگاه در دسترس نیست. برنامه «Google» یا سرویس گفتار را نصب و به‌روز کن.")
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        status = "در حال شنیدن..."
        listening = true
        recognizer.startListening(intent)
    }

    private fun normalize(raw: String): String =
        raw.lowercase(Locale.ROOT)
            .replace('\u064A', '\u06CC') // ي عربی → ی
            .replace('\u0643', '\u06A9') // ك عربی → ک
            .replace('\u200c', ' ')      // نیم‌فاصله → فاصله
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun launch(intent: Intent, failMessage: String) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            say(failMessage)
        } catch (_: SecurityException) {
            say(failMessage)
        }
    }

    private fun webSearch(raw: String) {
        launch(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(raw))),
            "باز کردن مرورگر ممکن نشد."
        )
    }

    private fun handleCommand(raw: String) {
        val q = normalize(raw)
        when {
            "تلگرام" in q || "telegram" in q -> openApp(listOf("org.telegram.messenger", "org.telegram.messenger.web"), "تلگرام")
            "واتساپ" in q || "واتس اپ" in q || "whatsapp" in q -> openApp(listOf("com.whatsapp"), "واتساپ")
            "دوربین" in q -> {
                say("دوربین رو باز می‌کنم.")
                launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE), "باز کردن دوربین ممکن نشد.")
            }
            "وای فای" in q || "wifi" in q -> {
                say("برای تغییر وای‌فای، صفحه تنظیمات اینترنت رو باز می‌کنم.")
                launch(Intent(Settings.ACTION_WIFI_SETTINGS), "باز کردن تنظیمات وای‌فای ممکن نشد.")
            }
            "بلوتوث" in q -> {
                say("تنظیمات بلوتوث رو باز می‌کنم.")
                launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "باز کردن تنظیمات بلوتوث ممکن نشد.")
            }
            "تنظیمات" in q -> {
                say("تنظیمات رو باز می‌کنم.")
                launch(Intent(Settings.ACTION_SETTINGS), "باز کردن تنظیمات ممکن نشد.")
            }
            "پیام" in q -> {
                say("متن و گیرنده پیام رو در برنامه پیامک وارد کن.")
                launch(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")), "برنامه پیامک پیدا نشد.")
            }
            "تماس" in q || "زنگ بزن" in q -> {
                say("شماره یا مخاطب رو از برنامه تماس انتخاب کن.")
                launch(Intent(Intent.ACTION_DIAL), "برنامه تماس پیدا نشد.")
            }
            "آب و هوا" in q || "آب وهوا" in q || "هوا" in q -> {
                say("برای دیدن وضعیت لحظه‌ای هوا، جست‌وجوی آنلاین رو باز می‌کنم.")
                webSearch(raw)
            }
            "دلار" in q || "طلا" in q -> {
                say("برای اطلاعات لحظه‌ای، جست‌وجوی اینترنتی رو باز می‌کنم.")
                webSearch(raw)
            }
            "کروم" in q || "مرورگر" in q || "جستجو" in q || "جست و جو" in q -> {
                say("مرورگر رو باز می‌کنم.")
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")), "باز کردن مرورگر ممکن نشد.")
            }
            else -> say("این فرمان هنوز به سارا اضافه نشده. می‌تونی از دکمه‌های دسترسی سریع استفاده کنی.")
        }
    }

    private fun openApp(packages: List<String>, name: String) {
        val launchIntent = packages.firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
        if (launchIntent != null) {
            say("$name رو باز می‌کنم.")
            launch(launchIntent, "باز کردن $name ممکن نشد.")
        } else {
            say("$name روی گوشی نصب نیست.")
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}

@Composable
private fun SaraHome(
    state: UiState,
    onMic: () -> Unit,
    onCommand: (String) -> Unit,
    onAppSettings: () -> Unit
) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val pulseScale by pulse.animateFloat(
        initialValue = 1f, targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "scale"
    )
    val scale = if (state.listening) pulseScale else 1f

    Box(Modifier.fillMaxSize().background(Bg)) {
        Box(
            Modifier.fillMaxWidth().height(360.dp).align(Alignment.TopCenter)
                .background(Brush.radialGradient(listOf(Color(0x66FF233D), Color.Transparent)))
        )
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("SARA AI", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                    Text("PERSONAL ASSISTANT", color = Red, fontSize = 10.sp, letterSpacing = 2.sp)
                }
                Surface(color = Color(0xFF24151A), shape = RoundedCornerShape(50)) {
                    Text(
                        if (state.listening) "● شنیدن" else "● آماده",
                        color = if (state.listening) Red else Green,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Text("وضعیت دستیار", color = Color.White, fontWeight = FontWeight.Bold)
            Row(
                Modifier.fillMaxWidth().padding(top = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusTile(
                    "اینترنت", if (state.online) "آنلاین" else "آفلاین", state.online,
                    if (state.online) Icons.Default.Wifi else Icons.Default.WifiOff,
                    Modifier.weight(1f)
                )
                StatusTile("موتور صوتی", state.voiceLabel, state.voiceOk, Icons.Default.GraphicEq, Modifier.weight(1f))
                StatusTile("عملیات", "آماده", true, Icons.Default.Bolt, Modifier.weight(1f))
            }

            Spacer(Modifier.height(20.dp))
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("S A R A", color = Color(0xFFFF6876), fontSize = 13.sp, letterSpacing = 7.sp)
                    Spacer(Modifier.height(18.dp))
                    Box(
                        Modifier.size(190.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                            .clip(RoundedCornerShape(38.dp))
                            .background(Brush.radialGradient(listOf(Color(0xFF4A111C), Color(0xFF160D12), Bg)))
                            .clickable(onClickLabel = "شروع یا توقف شنیدن") { onMic() },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.size(150.dp).clip(RoundedCornerShape(34.dp)).background(Color(0xFF241018)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = "میکروفون", tint = Red, modifier = Modifier.size(66.dp))
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(state.status, color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text(state.lastCommand, color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                    if (state.lastReply.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(state.lastReply, color = Color(0xFFFF6876), fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (state.listening) "برای توقف دوباره لمس کن" else "برای صحبت لمس کن",
                        color = Red, fontSize = 12.sp
                    )
                }
            }

            Text("دسترسی سریع", color = Color.White, fontWeight = FontWeight.Bold)
            val quick = listOf(
                Triple("دوربین", Icons.Default.CameraAlt, "دوربین"),
                Triple("تماس", Icons.Default.Call, "تماس"),
                Triple("پیامک", Icons.AutoMirrored.Filled.Message, "پیام"),
                Triple("تنظیمات", Icons.Default.Settings, "تنظیمات"),
                Triple("وای‌فای", Icons.Default.Wifi, "وای فای"),
                Triple("جست‌وجو", Icons.Default.Search, "جستجو")
            )
            Column(
                Modifier.padding(top = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quick.chunked(3).forEach { rowItems ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowItems.forEach { item ->
                            Surface(
                                modifier = Modifier.weight(1f).clickable { onCommand(item.third) },
                                color = Panel, shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, Color(0xFF47202A))
                            ) {
                                Column(
                                    Modifier.padding(vertical = 13.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(item.second, contentDescription = null, tint = Red)
                                    Spacer(Modifier.height(5.dp))
                                    Text(item.first, color = Color.White, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("نسخه ${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 10.sp)
                Text(
                    "مجوزها و تنظیمات برنامه",
                    color = Red, fontSize = 11.sp,
                    modifier = Modifier.clickable { onAppSettings() }.padding(8.dp)
                )
            }
        }
    }
}

@Composable
private fun StatusTile(
    title: String,
    detail: String,
    ok: Boolean,
    icon: ImageVector,
    modifier: Modifier
) {
    Surface(
        modifier, color = Panel, shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color(0xFF40202A))
    ) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = Red)
            Spacer(Modifier.height(4.dp))
            Text(title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(detail, color = if (ok) Green else Red, fontSize = 9.sp)
        }
    }
}
