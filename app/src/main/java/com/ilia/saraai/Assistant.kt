package com.ilia.saraai

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.view.KeyEvent
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * موتور فرمان سارا: فرمان فارسی را می‌فهمد و با APIهای عمومی اندروید اجرا می‌کند.
 * @param say پاسخ را نمایش می‌دهد (و اگر صدای فارسی باشد می‌خواند)
 * @param ensure مجوز لازم را می‌گیرد و بعد از موافقت کاربر، عملیات را اجرا می‌کند
 */
class Assistant(
    private val a: Activity,
    private val say: (String) -> Unit,
    private val ensure: (String, () -> Unit) -> Unit
) {
    private var torchOn = false

    // ---------------------------------------------------------------- ابزارها

    private fun normalize(raw: String): String {
        val sb = StringBuilder()
        for (ch in raw.lowercase(Locale.ROOT)) {
            val c: Char = when (ch) {
                '\u064A' -> '\u06CC'
                '\u0643' -> '\u06A9'
                '\u200c' -> ' '
                in '\u06F0'..'\u06F9' -> '0' + (ch - '\u06F0')
                in '\u0660'..'\u0669' -> '0' + (ch - '\u0660')
                else -> ch
            }
            sb.append(c)
        }
        return sb.toString()
            .replace(Regex("[؟?!.،,]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private val numberWords = mapOf(
        "صفر" to 0, "یک" to 1, "یه" to 1, "دو" to 2, "سه" to 3, "چهار" to 4, "پنج" to 5,
        "شش" to 6, "شیش" to 6, "هفت" to 7, "هشت" to 8, "نه" to 9, "ده" to 10,
        "یازده" to 11, "دوازده" to 12, "سیزده" to 13, "چهارده" to 14, "پانزده" to 15,
        "پونزده" to 15, "شانزده" to 16, "شونزده" to 16, "هفده" to 17, "هیجده" to 18,
        "هجده" to 18, "نوزده" to 19, "بیست" to 20, "سی" to 30, "چهل" to 40,
        "پنجاه" to 50, "شصت" to 60
    )

    private fun numberOf(token: String): Int? = token.toIntOrNull() ?: numberWords[token]

    private fun extractNumbers(q: String): List<Int> {
        val t = q.replace(":", " ").split(" ").filter { it.isNotEmpty() }
        val out = mutableListOf<Int>()
        var i = 0
        while (i < t.size) {
            val v = numberOf(t[i])
            if (v != null) {
                var n = v
                if (n in 20..90 && n % 10 == 0 && i + 2 < t.size && t[i + 1] == "و") {
                    val u = numberOf(t[i + 2])
                    if (u != null && u in 1..9) {
                        n += u
                        i += 2
                    }
                }
                out.add(n)
            }
            i++
        }
        return out
    }

    private fun launch(intent: Intent, fail: String) {
        try {
            a.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            say(fail)
        } catch (_: SecurityException) {
            say(fail)
        }
    }

    private fun tokensWithout(q: String, fillers: Set<String>): String =
        q.split(" ").filter { it.isNotEmpty() && it !in fillers }.joinToString(" ")

    private fun webSearch(query: String) {
        launch(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))),
            "باز کردن مرورگر ممکن نشد."
        )
    }

    // ------------------------------------------------------------ ورودی اصلی

    fun handle(raw: String) {
        val q = normalize(raw)
        fun has(vararg w: String) = w.any { it in q }

        if (q.isEmpty()) return

        // راهنما و گپ
        if (has("راهنما", "چه کار", "چکار", "چیکار", "چه کمکی")) { help(); return }
        if (q.length < 14 && has("سلام", "درود", "hello")) {
            say("سلام! من سارا هستم. چه کاری برات انجام بدم؟"); return
        }
        if (has("اسمت چیه", "اسمت چی", "تو کی هستی", "کی هستی")) {
            say("من سارا هستم، دستیار صوتی شخصی تو."); return
        }
        if (has("حالت چطوره", "چطوری", "خوبی")) { say("خوبم، ممنون! تو چطوری؟"); return }
        if (has("ممنون", "مرسی", "دستت درد نکنه")) { say("خواهش می‌کنم."); return }
        if (has("جوک", "بخندون")) {
            say(listOf(
                "به دوستم گفتم چرا کامپیوتر سرما نمی‌خوره؟ گفت چون ویندوز داره و ویندوزش همیشه بسته‌ست.",
                "معلم پرسید: ۲ به‌علاوه ۲ چنده؟ شاگرد گفت: ماشین‌حساب دارم، اجازه هست؟"
            ).random())
            return
        }

        // تایمر
        if (has("تایمر", "زمان سنج", "شمارش معکوس") ||
            (has("دقیقه دیگه", "ثانیه دیگه", "بعد از") && has("یادم", "خبرم"))
        ) { setTimer(q); return }

        // آلارم
        if (has("آلارم", "الارم", "زنگ بیدار", "بیدارم کن", "بیدار کن", "ساعت بیدار")) {
            if (has("پاک", "حذف", "لغو", "نشون", "لیست", "ببین")) {
                say("آلارم‌ها رو نشون می‌دم.")
                launch(Intent(AlarmClock.ACTION_SHOW_ALARMS), "برنامه ساعت پیدا نشد.")
            } else setAlarm(q)
            return
        }

        // یادآوری و رویداد تقویم
        if (has("یادآوری", "یادم بنداز", "یادم بنداز", "رویداد", "جلسه", "قرار ملاقات")) {
            val title = tokensWithout(q, setOf(
                "یادآوری", "یادم", "بنداز", "رویداد", "جلسه", "قرار", "ملاقات", "برای",
                "بذار", "بساز", "تنظیم", "کن", "یه", "یک", "لطفا"
            ))
            say("رویداد رو در تقویم آماده می‌کنم. ذخیره‌اش کن.")
            launch(
                Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, title),
                "برنامه تقویم پیدا نشد."
            )
            return
        }

        // ساعت، تاریخ، باتری
        if (has("ساعت") && has("چنده", "چند", "الان", "بگو")) {
            say("ساعت " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) + " است."); return
        }
        if (has("تاریخ", "چندمه", "چندم", "چه روزی", "امروز چه")) {
            val fmt = android.icu.text.DateFormat.getDateInstance(
                android.icu.text.DateFormat.FULL,
                android.icu.util.ULocale("fa_IR@calendar=persian")
            )
            say("امروز " + fmt.format(java.util.Date()) + " است.")
            return
        }
        if (has("باتری", "شارژ") && has("چند", "چقدر", "درصد", "وضعیت")) { battery(); return }

        // چراغ قوه
        if (has("چراغ قوه", "فلش", "چراغقوه")) {
            val on = if (has("خاموش", "قطع", "بسته")) false
            else if (has("روشن", "بزن", "فعال")) true else !torchOn
            torch(on); return
        }

        // خواندن اعلان‌ها (واتساپ، تلگرام، بله و...)
        if (has("اعلان", "نوتیفیکیشن", "نوتیف") && has("بخون", "بخوان", "چیه", "چی اومد", "ببین")) {
            readNotifications(q); return
        }

        // کنترل سیستم (نیاز به سرویس دسترسی‌پذیری)
        val globalAction: Int? = when {
            has("اسکرین شات", "عکس از صفحه") -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
            has("قفل کن", "صفحه رو قفل", "قفل صفحه") -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            has("صفحه اصلی", "برو خانه", "برو خونه", "هوم") -> AccessibilityService.GLOBAL_ACTION_HOME
            has("برگرد", "برو عقب", "بک") -> AccessibilityService.GLOBAL_ACTION_BACK
            has("برنامه های اخیر", "برنامه های اخیر") -> AccessibilityService.GLOBAL_ACTION_RECENTS
            has("اعلان ها رو باز", "اعلانات", "پایین بکش", "نوتیفیکیشن") -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            has("تنظیمات سریع", "کنترل سنتر") -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            has("گوشی رو خاموش", "منوی پاور") -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
            else -> null
        }
        if (globalAction != null) { systemAction(globalAction); return }

        // رسانه و صدا
        if (has("آهنگ", "موزیک", "موسیقی") && has("پخش", "بزن", "پلی", "بذار", "بخون")) {
            val query = tokensWithout(q, setOf(
                "آهنگ", "آهنگی", "موزیک", "موسیقی", "پخش", "کن", "بزن", "پلی", "بذار",
                "بخون", "از", "رو", "را", "یه", "یک", "لطفا", "بعدی", "قبلی"
            ))
            if (query.isEmpty()) { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); say("پخش می‌کنم."); return }
            say("آهنگ $query رو پخش می‌کنم.")
            launch(
                Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                    .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    .putExtra(SearchManager.QUERY, query),
                "برنامه پخش موسیقی پیدا نشد."
            )
            return
        }
        if (has("بعدی", "next")) { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT); say("آهنگ بعدی."); return }
        if (has("قبلی", "previous")) { mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); say("آهنگ قبلی."); return }
        if (has("مکث", "توقف", "وایسا", "پاز", "pause", "آهنگ رو قطع", "موزیک رو قطع")) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE); say("متوقف شد."); return
        }
        if (has("پخش کن", "ادامه بده", "play")) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); say("پخش می‌کنم."); return
        }
        if (has("صدا", "ولوم", "volume") && !has("ضبط")) { volume(q); return }

        // دوربین و گالری
        if (has("گالری", "عکس هام", "عکسام", "عکس های من")) { openApp("گالری"); return }
        if (has("سلفی")) { autoPhoto(front = true); return }
        if (has("فیلم بگیر", "ویدیو", "فیلمبرداری", "فیلم برداری")) { camera(front = has("جلو"), video = true); return }
        if (has("عکس")) { autoPhoto(front = false); return }
        if (has("دوربین")) { camera(front = false, video = false); return }

        // پیامک
        if (has("پیام", "پیامک", "اس ام اس", "sms")) {
            if (has("بخون", "بخوان", "آخر", "جدید", "چی اومد", "خوندن")) { readLastSms(); return }
            val m = Regex(
                "(?:به|برای) (.+?) (?:پیام |پیامک |اس ام اس )?(?:بده|بفرست|بنویس|بگو|بفرستید)(?: (.*))?"
            ).find(q)
            if (m != null) {
                sendSms(cleanName(m.groupValues[1]), m.groupValues[2].trim()); return
            }
            say("پیامک رو باز می‌کنم.")
            launch(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")), "برنامه پیامک پیدا نشد.")
            return
        }

        // تماس
        if (has("زنگ بزن", "تماس", "شماره گیری", "call")) { call(q); return }

        // محاسبه
        if (has("بعلاوه", "به علاوه", "منهای", "ضربدر", "ضرب در", "تقسیم", "جمع")) {
            val nums = extractNumbers(q)
            if (nums.size >= 2) { calc(q, nums[0].toDouble(), nums[1].toDouble()); return }
        }

        // مسیریابی
        if (has("مسیر", "مسیریابی", "نقشه", "نزدیک ترین", "نزدیکترین", "آدرس", "ببر")) {
            val place = tokensWithout(q, setOf(
                "مسیریابی", "مسیر", "به", "تا", "نقشه", "نشون", "بده", "بگیر", "برو", "رو", "را",
                "راهنمایی", "کن", "برای", "لطفا", "ببر", "منو", "آدرس", "از"
            ))
            if (place.isEmpty()) {
                say("نقشه رو باز می‌کنم.")
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")), "برنامه نقشه پیدا نشد.")
            } else {
                say("$place رو روی نقشه نشون می‌دم.")
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))), "برنامه نقشه پیدا نشد.")
            }
            return
        }

        // ترجمه
        if (has("ترجمه")) {
            val text = tokensWithout(q, setOf(
                "ترجمه", "کن", "کنید", "به", "انگلیسی", "فارسی", "عربی", "ترکی", "فرانسه",
                "آلمانی", "اسپانیایی", "روسی", "رو", "را", "این", "لطفا", "بگو"
            ))
            val tl = when {
                has("انگلیسی") -> "en"
                has("عربی") -> "ar"
                has("ترکی") -> "tr"
                has("فرانسه") -> "fr"
                has("آلمانی") -> "de"
                has("اسپانیایی") -> "es"
                has("روسی") -> "ru"
                else -> "fa"
            }
            say("مترجم رو باز می‌کنم.")
            launch(
                Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://translate.google.com/?sl=auto&tl=$tl&op=translate&text=" + Uri.encode(text)
                )),
                "باز کردن مترجم ممکن نشد."
            )
            return
        }

        // یوتیوب
        if (has("یوتیوب") && has("پخش", "جستجو", "سرچ", "ویدیو")) {
            val query = tokensWithout(q, setOf(
                "یوتیوب", "پخش", "کن", "جستجو", "سرچ", "ویدیو", "در", "توی", "تو", "رو", "از", "بزن"
            ))
            say("در یوتیوب جستجو می‌کنم.")
            launch(
                Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://www.youtube.com/results?search_query=" + Uri.encode(query)
                )),
                "باز کردن یوتیوب ممکن نشد."
            )
            return
        }

        // هوا و قیمت‌ها
        if (has("آب و هوا", "آب وهوا", "هوای", "وضعیت هوا")) {
            say("وضعیت هوا رو جستجو می‌کنم."); webSearch(raw); return
        }
        if (has("دلار", "یورو", "طلا", "سکه", "بیتکوین", "قیمت")) {
            say("قیمت لحظه‌ای رو جستجو می‌کنم."); webSearch(raw); return
        }

        // تنظیمات سیستم (اندروید اجازه روشن/خاموش مستقیم نمی‌دهد؛ صفحه مربوطه باز می‌شود)
        for ((keys, action) in settingsMap) {
            if (keys.any { it in q }) {
                say("اندروید اجازه نمی‌ده برنامه‌ها این کار رو مستقیم انجام بدن. صفحه مربوطه رو باز می‌کنم.")
                launch(Intent(action), "باز کردن این تنظیمات ممکن نشد.")
                return
            }
        }

        // جستجوی وب
        if (has("جستجو", "جست و جو", "سرچ", "search", "گوگل کن")) {
            val query = tokensWithout(q, setOf(
                "جستجو", "جست", "و", "جو", "کن", "سرچ", "search", "در", "گوگل", "رو", "را",
                "کنید", "بزن", "لطفا", "برای"
            ))
            if (query.isEmpty()) {
                say("مرورگر رو باز می‌کنم.")
                launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")), "باز کردن مرورگر ممکن نشد.")
            } else {
                say("$query رو جستجو می‌کنم."); webSearch(query)
            }
            return
        }
        if (has("مرورگر", "کروم")) {
            if (has("باز", "اجرا")) { openApp("کروم"); return }
        }

        // مخاطب جدید
        if (has("مخاطب جدید", "ذخیره شماره", "شماره جدید")) {
            say("صفحه افزودن مخاطب رو باز می‌کنم.")
            launch(Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE), "برنامه مخاطبین پیدا نشد.")
            return
        }

        // باز کردن هر برنامه‌ای
        if (has("باز کن", "باز کنید", "اجرا کن", "برو به", "برو تو", "برو توی", "open", "بازش کن")) {
            val name = tokensWithout(q, setOf(
                "باز", "کن", "کنید", "اجرا", "برو", "به", "تو", "توی", "رو", "را", "برنامه",
                "اپلیکیشن", "اپ", "لطفا", "open", "بازش"
            ))
            if (name.isNotEmpty()) { openApp(name); return }
        }

        // تنظیمات عمومی
        if (has("تنظیمات")) {
            say("تنظیمات رو باز می‌کنم.")
            launch(Intent(Settings.ACTION_SETTINGS), "باز کردن تنظیمات ممکن نشد.")
            return
        }

        say("این فرمان رو نفهمیدم. بگو «راهنما» تا ببینی چه کارهایی بلدم.")
    }

    // ------------------------------------------------------------ عملیات‌ها

    private fun help() {
        say(
            "می‌تونی بگی: عکس بگیر، سلفی بگیر، فیلم بگیر، اسکرین‌شات بگیر، قفل کن، برو صفحه اصلی، اعلان‌هام رو بخون، پیام آخرم رو بخون، به علی پیام بده سلام، " +
                "به علی زنگ بزن، آلارم بذار برای ساعت هفت و نیم، تایمر ده دقیقه، چراغ قوه روشن کن، " +
                "صدا رو زیاد کن، آهنگ بعدی، مسیریابی به کافه، ترجمه کن، ساعت چنده، باتری چنده، " +
                "اینستاگرام رو باز کن، جستجو کن ..."
        )
    }

    private fun camera(front: Boolean, video: Boolean) {
        say(
            (if (video) "فیلمبرداری" else if (front) "دوربین سلفی" else "دوربین") +
                " رو باز می‌کنم. دکمه ضبط رو خودت بزن."
        )
        val intent = Intent(if (video) MediaStore.ACTION_VIDEO_CAPTURE else MediaStore.ACTION_IMAGE_CAPTURE)
        if (front) {
            intent.putExtra("android.intent.extras.CAMERA_FACING", 1)
            intent.putExtra("android.intent.extras.LENS_FACING_FRONT", 1)
            intent.putExtra("android.intent.extra.USE_FRONT_CAMERA", true)
        }
        launch(intent, "باز کردن دوربین ممکن نشد.")
    }

    private fun setTimer(q: String) {
        val nums = extractNumbers(q)
        val secs = when {
            "نیم ساعت" in q -> 1800
            nums.isEmpty() -> null
            "ثانیه" in q -> nums[0]
            "ساعت" in q -> nums[0] * 3600
            else -> nums[0] * 60
        }
        if (secs == null || secs <= 0) {
            say("مدت تایمر رو هم بگو. مثلا: تایمر ده دقیقه"); return
        }
        say("تایمر رو تنظیم می‌کنم.")
        launch(
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, secs)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "SARA")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            "برنامه ساعت پیدا نشد."
        )
    }

    private fun setAlarm(q: String) {
        val nums = extractNumbers(q)
        if (nums.isEmpty()) {
            say("ساعت آلارم رو هم بگو. مثلا: آلارم بذار برای ساعت هفت و نیم صبح"); return
        }
        var h = nums[0]
        val m = when {
            "نیم" in q -> 30
            "ربع" in q -> 15
            nums.size > 1 -> nums[1]
            else -> 0
        }
        val pm = listOf("عصر", "بعد از ظهر", "بعدازظهر", "شب", "غروب").any { it in q }
        if (pm && h < 12) h += 12
        if (h !in 0..23 || m !in 0..59) { say("ساعت درست نبود. دوباره بگو."); return }
        say("آلارم رو برای ساعت " + "%02d:%02d".format(h, m) + " تنظیم می‌کنم.")
        launch(
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, h)
                .putExtra(AlarmClock.EXTRA_MINUTES, m)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "SARA")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            "برنامه ساعت پیدا نشد."
        )
    }

    private fun battery() {
        val bm = a.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        say("باتری $pct درصد است" + if (bm.isCharging) " و در حال شارژ است." else ".")
    }

    private fun torch(on: Boolean) {
        try {
            val cm = a.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                val c = cm.getCameraCharacteristics(it)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
            if (id == null) { say("این گوشی چراغ قوه ندارد."); return }
            cm.setTorchMode(id, on)
            torchOn = on
            say(if (on) "چراغ قوه روشن شد." else "چراغ قوه خاموش شد.")
        } catch (_: Exception) {
            say("دسترسی به چراغ قوه ممکن نشد.")
        }
    }

    private fun volume(q: String) {
        val am = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val flag = AudioManager.FLAG_SHOW_UI
        try {
            when {
                listOf("بی صدا", "سکوت", "ساکت", "قطع").any { it in q } -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, flag); say("صدا قطع شد.")
                }
                listOf("حداکثر", "آخر", "فول").any { it in q } -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), flag)
                    say("صدا روی حداکثر رفت.")
                }
                listOf("زیاد", "بلند", "بالا", "بیشتر", "افزایش").any { it in q } -> {
                    repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, flag) }
                    say("صدا زیاد شد.")
                }
                listOf("کم", "آروم", "پایین", "کمتر", "کاهش").any { it in q } -> {
                    repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, flag) }
                    say("صدا کم شد.")
                }
                else -> launch(Intent(Settings.Panel.ACTION_VOLUME), "باز کردن صدا ممکن نشد.")
            }
        } catch (_: SecurityException) {
            say("تغییر صدا ممکن نشد.")
        }
    }

    private fun mediaKey(code: Int) {
        val am = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun calc(q: String, x: Double, y: Double) {
        val r: Double? = when {
            "بعلاوه" in q || "به علاوه" in q || "جمع" in q -> x + y
            "منهای" in q -> x - y
            "ضربدر" in q || "ضرب در" in q -> x * y
            "تقسیم" in q -> if (y == 0.0) null else x / y
            else -> null
        }
        if (r == null) { say("این محاسبه ممکن نیست."); return }
        val text = if (r == Math.floor(r) && Math.abs(r) < 1e12) r.toLong().toString() else "%.4f".format(r)
        say("جواب: $text")
    }

    // ------------------------------------------------- عکس خودکار و سیستم

    private fun autoPhoto(front: Boolean) {
        ensure(Manifest.permission.CAMERA) {
            val owner = a as? LifecycleOwner
            if (owner == null) say("باز کردن دوربین ممکن نشد.") else capturePhoto(owner, front)
        }
    }

    private fun capturePhoto(owner: LifecycleOwner, front: Boolean) {
        say(if (front) "سلفی می‌گیرم. آماده باش..." else "عکس می‌گیرم...")
        val future = ProcessCameraProvider.getInstance(a)
        future.addListener({
            try {
                val provider = future.get()
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                provider.unbindAll()
                provider.bindToLifecycle(owner, selector, capture)
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "SARA_" + System.currentTimeMillis())
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SaraAI")
                }
                val options = ImageCapture.OutputFileOptions.Builder(
                    a.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
                ).build()
                // کمی صبر می‌کنیم تا نورسنجی و فوکوس دوربین آماده شود
                Handler(Looper.getMainLooper()).postDelayed({
                    capture.takePicture(
                        options, ContextCompat.getMainExecutor(a),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                provider.unbindAll()
                                say("عکس گرفته شد و در گالری، پوشه SaraAI ذخیره شد.")
                            }

                            override fun onError(exception: ImageCaptureException) {
                                provider.unbindAll()
                                say("گرفتن عکس ممکن نشد.")
                            }
                        }
                    )
                }, 1500)
            } catch (_: Exception) {
                say("باز کردن دوربین ممکن نشد.")
            }
        }, ContextCompat.getMainExecutor(a))
    }

    private fun systemAction(action: Int) {
        val svc = SaraAccessibilityService.instance
        if (svc == null) {
            say("برای این کار باید سرویس دسترسی‌پذیری سارا روشن باشد. صفحه‌اش رو باز می‌کنم.")
            launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "باز کردن تنظیمات دسترسی‌پذیری ممکن نشد.")
            return
        }
        if (!svc.performGlobalAction(action)) say("اجرای این کار روی این گوشی ممکن نشد.")
    }

    private fun readNotifications(q: String) {
        if (!NotificationManagerCompat.getEnabledListenerPackages(a).contains(a.packageName)) {
            say("برای خواندن اعلان‌ها باید دسترسی اعلان‌ها رو برای سارا روشن کنی. صفحه‌اش رو باز می‌کنم.")
            launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), "باز کردن تنظیمات اعلان‌ها ممکن نشد.")
            return
        }
        var list = SaraNotificationListener.recent()
        if ("واتساپ" in q || "واتس اپ" in q) list = list.filter { it.pkg == "com.whatsapp" }
        else if ("تلگرام" in q) list = list.filter { it.pkg.startsWith("org.telegram") }
        val top = list.take(5)
        if (top.isEmpty()) say("اعلان جدیدی ندارم.")
        else say(top.joinToString(". ") { "${it.app}: ${it.title} ${it.text}".trim() })
    }

    // ------------------------------------------------------ مخاطبین و پیامک

    private fun cleanName(s: String) =
        tokensWithout(s, setOf("رو", "را", "لطفا", "یه", "یک"))

    private fun findNumber(name: String): String? {
        val variants = listOf(name, name.replace('\u06CC', '\u064A').replace('\u06A9', '\u0643'))
        for (v in variants) {
            val c = a.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                arrayOf("%$v%"), null
            ) ?: continue
            c.use { if (it.moveToFirst()) return it.getString(0) }
        }
        return null
    }

    private fun call(q: String) {
        val digits = Regex("\\+?[0-9][0-9 ]{5,}").find(q)?.value?.replace(" ", "")
        if (digits != null) { dial(digits); return }
        val m = Regex("(?:زنگ بزن به|تماس بگیر با|تماس بگیر به|تماس با|زنگ به|شماره گیری کن|call) (.+)").find(q)
            ?: Regex("(?:به|با) (.+?) (?:زنگ بزن|تماس بگیر|تماس بگیرید|زنگ بزنید)").find(q)
        val name = m?.let { cleanName(it.groupValues[1]) }.orEmpty()
        if (name.isEmpty()) {
            say("صفحه شماره‌گیری رو باز می‌کنم.")
            launch(Intent(Intent.ACTION_DIAL), "برنامه تماس پیدا نشد.")
            return
        }
        ensure(Manifest.permission.READ_CONTACTS) {
            val num = findNumber(name)
            if (num == null) say("مخاطبی با نام $name پیدا نکردم.")
            else { say("شماره $name رو می‌گیرم. دکمه تماس رو بزن."); dial(num) }
        }
    }

    private fun dial(number: String) =
        launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))), "برنامه تماس پیدا نشد.")

    private fun sendSms(name: String, body: String) {
        ensure(Manifest.permission.READ_CONTACTS) {
            val num = findNumber(name)
            if (num == null) say("مخاطبی با نام $name پیدا نکردم.")
            else {
                say("پیامک برای $name آماده شد. دکمه ارسال رو خودت بزن.")
                launch(
                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num)))
                        .putExtra("sms_body", body),
                    "برنامه پیامک پیدا نشد."
                )
            }
        }
    }

    private fun readLastSms() {
        ensure(Manifest.permission.READ_SMS) {
            try {
                val cursor = a.contentResolver.query(
                    Telephony.Sms.Inbox.CONTENT_URI,
                    arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY),
                    null, null, Telephony.Sms.DEFAULT_SORT_ORDER
                )
                if (cursor == null) {
                    say("دسترسی به پیامک‌ها ممکن نشد. مجوز پیامک رو در تنظیمات برنامه بررسی کن.")
                } else {
                    cursor.use { c ->
                        if (c.moveToFirst()) {
                            say("پیام آخر از ${c.getString(0).orEmpty()}: ${c.getString(1).orEmpty()}")
                        } else say("پیامی پیدا نشد.")
                    }
                }
            } catch (_: SecurityException) {
                say("دسترسی به پیامک‌ها مسدود است. مجوز پیامک رو فعال کن.")
            }
        }
    }

    // ----------------------------------------------------------- برنامه‌ها

    private val settingsMap: List<Pair<List<String>, String>> = listOf(
        listOf("وای فای", "wifi", "wi-fi", "اینترنت", "دیتا", "داده موبایل") to Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
        listOf("بلوتوث", "بلوتوس") to Settings.ACTION_BLUETOOTH_SETTINGS,
        listOf("حالت هواپیما", "هواپیما") to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
        listOf("nfc", "ان اف سی") to Settings.ACTION_NFC_SETTINGS,
        listOf("روشنایی", "نور صفحه", "نمایشگر", "صفحه نمایش") to Settings.ACTION_DISPLAY_SETTINGS,
        listOf("صرفه جویی", "باتری") to Settings.ACTION_BATTERY_SAVER_SETTINGS,
        listOf("لوکیشن", "موقعیت مکانی", "جی پی اس", "gps") to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        listOf("مزاحم نشو", "مزاحم نشوید", "dnd", "حالت سکوت") to Settings.ACTION_SOUND_SETTINGS,
        listOf("هات اسپات", "هاتسپات", "اشتراک اینترنت") to Settings.ACTION_WIRELESS_SETTINGS,
        listOf("فضای ذخیره", "حافظه گوشی") to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        listOf("زبان گوشی", "تنظیمات زبان") to Settings.ACTION_LOCALE_SETTINGS,
        listOf("دسترسی پذیری") to Settings.ACTION_ACCESSIBILITY_SETTINGS
    )

    private val aliases: Map<String, List<String>> = mapOf(
        "اینستاگرام" to listOf("instagram"), "اینستا" to listOf("instagram"),
        "یوتیوب" to listOf("youtube"), "تلگرام" to listOf("telegram"),
        "واتساپ" to listOf("whatsapp"), "واتس اپ" to listOf("whatsapp"),
        "گوگل" to listOf("googlequicksearchbox", "google"), "کروم" to listOf("chrome"),
        "مرورگر" to listOf("chrome", "browser", "firefox"),
        "نقشه" to listOf("maps"), "گوگل مپ" to listOf("maps"), "نشان" to listOf("neshan"),
        "بلد" to listOf("balad"), "بله" to listOf("ir.nasim", "bale"), "ایتا" to listOf("eitaa"),
        "روبیکا" to listOf("rubika"), "اسنپ" to listOf("snapp"), "تپسی" to listOf("tapsi"),
        "دیوار" to listOf("divar"), "دیجی کالا" to listOf("digikala"), "دیجیکالا" to listOf("digikala"),
        "ماشین حساب" to listOf("calculator"), "تقویم" to listOf("calendar"), "ساعت" to listOf("clock"),
        "گالری" to listOf("gallery", "photos"), "فایل" to listOf("files", "file manager", "documents"),
        "مخاطبین" to listOf("contacts"), "جیمیل" to listOf("gmail"), "ایمیل" to listOf("gmail", "mail"),
        "پلی استور" to listOf("android.vending"), "اسپاتیفای" to listOf("spotify"),
        "نتفلیکس" to listOf("netflix"), "دوربین" to listOf("camera"), "یادداشت" to listOf("notes"),
        "ضبط صدا" to listOf("recorder"), "ترجمه" to listOf("translate")
    )

    private fun openApp(spoken: String) {
        val name = normalize(spoken)
        val pm = a.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val apps = pm.queryIntentActivities(main, 0)

        val keys = mutableListOf<String>()
        aliases[name]?.let { keys.addAll(it) }
        aliases.entries.firstOrNull { it.key in name }?.let { keys.addAll(it.value) }
        keys.add(name)

        for (k in keys) {
            val key = k.lowercase(Locale.ROOT)
            val hit = apps.firstOrNull {
                normalize(it.loadLabel(pm).toString()).contains(key) ||
                    it.activityInfo.packageName.lowercase(Locale.ROOT).contains(key)
            }
            val intent = hit?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
            if (intent != null) {
                say("${hit?.loadLabel(pm) ?: name} رو باز می‌کنم.")
                launch(intent, "باز کردن برنامه ممکن نشد.")
                return
            }
        }
        say("برنامه «$spoken» رو روی گوشی پیدا نکردم.")
    }
}
