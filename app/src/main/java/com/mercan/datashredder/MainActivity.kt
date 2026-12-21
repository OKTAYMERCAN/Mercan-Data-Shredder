package com.mercan.datashredder

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

private enum class DataPattern(val label: String, val byteValue: Int?) {
    ZERO("Zero (0x00)", 0x00), ONES("One (0xFF)", 0xFF), ALT55("Alternating 0x55", 0x55),
    ALTA_A("Alternating 0xAA", 0xAA), RANDOM("Cryptographically random", null)
}

private data class EraseMethod(val name: String, val passes: List<DataPattern>, val note: String)

private val METHODS = listOf(
    EraseMethod("NIST SP 800-88 Clear (1 pass)", listOf(DataPattern.ZERO), "Logical overwrite example for Clear. NIST does not prescribe one universal byte pattern."),
    EraseMethod("DoD 5220.22-M legacy (3 pass)", listOf(DataPattern.RANDOM, DataPattern.ZERO, DataPattern.RANDOM), "Legacy overwrite convention; not a modern flash sanitization guarantee."),
    EraseMethod("HMG IS5 Enhanced-style (3 pass)", listOf(DataPattern.ZERO, DataPattern.RANDOM, DataPattern.ZERO), "Software overwrite sequence; device-specific guidance may differ."),
    EraseMethod("AFSSI 5020-style (3 pass)", listOf(DataPattern.ZERO, DataPattern.ONES, DataPattern.RANDOM), "Legacy magnetic-media overwrite convention."),
    EraseMethod("NAVSO P-5239-26-style (3 pass)", listOf(DataPattern.ZERO, DataPattern.ONES, DataPattern.RANDOM), "Legacy overwrite convention."),
    EraseMethod("BSI VSITR (7 pass)", listOf(DataPattern.ZERO, DataPattern.ONES, DataPattern.ZERO, DataPattern.ONES, DataPattern.ZERO, DataPattern.ONES, DataPattern.RANDOM), "German BSI-associated legacy overwrite pattern; not a flash purge."),
    EraseMethod("RCMP TSSIT OPS-II-style (7 pass)", listOf(DataPattern.ZERO, DataPattern.ONES, DataPattern.ZERO, DataPattern.ONES, DataPattern.ZERO, DataPattern.ONES, DataPattern.RANDOM), "Legacy overwrite convention."),
    EraseMethod("Bruce Schneier (7 pass)", listOf(DataPattern.ZERO, DataPattern.ONES) + List(5) { DataPattern.RANDOM }, "Two fixed-pattern passes followed by five random passes."),
    EraseMethod("Gutmann-inspired (35 pass)", (0 until 35).map { i -> when { i < 4 || i >= 31 -> DataPattern.RANDOM; i % 3 == 0 -> DataPattern.ALT55; i % 3 == 1 -> DataPattern.ALTA_A; else -> DataPattern.RANDOM } }, "35-pass inspired sequence, not the canonical encoding-specific Gutmann algorithm; generally unnecessary for flash."),
    EraseMethod("Single random pass", listOf(DataPattern.RANDOM), "Fast logical overwrite; does not bypass wear-leveling.")
)

private enum class TargetMode { FILE, FREE_SPACE }

class MainActivity : ComponentActivity() {
    private var selectedUri by mutableStateOf<Uri?>(null)
    private var selectedName by mutableStateOf("Dosya seçilmedi")
    private var treeUri by mutableStateOf<Uri?>(null)
    private var treeName by mutableStateOf("Klasör seçilmedi")
    private var running by mutableStateOf(false)
    private var progress by mutableFloatStateOf(0f)
    private var status by mutableStateOf("Başlamak için hedef seçin.")
    private var detail by mutableStateOf("")
    private var elapsed by mutableLongStateOf(0L)
    private var written by mutableLongStateOf(0L)
    private var speed by mutableStateOf("0 MB/s")
    private var job: Job? = null

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedUri = uri
            selectedName = uri.lastPathSegment?.substringAfterLast('/') ?: "Seçilen dosya"
            status = "Dosya seçildi. Devam etmeden önce yedek alın."
        }
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            treeUri = uri
            treeName = DocumentFile.fromTreeUri(this, uri)?.name ?: "Seçilen klasör"
            status = "Klasör seçildi. Yalnızca bu klasör altında geçici dosyalar oluşturulacak."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val prefs = remember { getSharedPreferences("mercan_settings", MODE_PRIVATE) }
            var themeChoice by remember { mutableStateOf(prefs.getString("theme", "dark") ?: "dark") }
            var languageChoice by remember { mutableStateOf(prefs.getString("language", "tr") ?: "tr") }
            var rootMode by remember { mutableStateOf(prefs.getBoolean("root_mode", false)) }
            var rootStatus by remember { mutableStateOf("Henüz kontrol edilmedi.") }
            var settingsOpen by remember { mutableStateOf(false) }
            var target by remember { mutableStateOf(TargetMode.FILE) }
            LaunchedEffect(themeChoice) { prefs.edit().putString("theme", themeChoice).apply() }
            LaunchedEffect(languageChoice) { prefs.edit().putString("language", languageChoice).apply() }
            fun tx(tr: String, en: String) = if (languageChoice == "en") en else tr
            LaunchedEffect(rootMode) { prefs.edit().putBoolean("root_mode", rootMode).apply() }
            var methodIndex by remember { mutableIntStateOf(1) }
            var customMode by remember { mutableStateOf(false) }
            var customZero by remember { mutableStateOf(true) }
            var customOne by remember { mutableStateOf(false) }
            var customRandom by remember { mutableStateOf(true) }
            var custom55 by remember { mutableStateOf(false) }
            var customAA by remember { mutableStateOf(false) }
            var repeats by remember { mutableIntStateOf(1) }
            val customMethodSelection = remember { mutableStateListOf<Int>() }
            val method = METHODS[methodIndex]
            val selectedPresetPasses = customMethodSelection.flatMap { METHODS[it].passes }
            val customPasses = (selectedPresetPasses + buildList {
                if (customZero) add(DataPattern.ZERO)
                if (customOne) add(DataPattern.ONES)
                if (custom55) add(DataPattern.ALT55)
                if (customAA) add(DataPattern.ALTA_A)
                if (customRandom) add(DataPattern.RANDOM)
            }).ifEmpty { listOf(DataPattern.RANDOM) }.let { list -> List(repeats) { list }.flatten() }

            val appColors = when (themeChoice) {
                "light" -> lightColorScheme(primary = Color(0xFF087F65), secondary = Color(0xFF00695C), background = Color(0xFFF3F7F6), surface = Color.White)
                "oled" -> darkColorScheme(primary = Color(0xFF70E0B5), secondary = Color(0xFF80CBC4), background = Color.Black, surface = Color(0xFF080B0A))
                else -> darkColorScheme(primary = Color(0xFF65D6AD), secondary = Color(0xFF80CBC4), background = Color(0xFF101416), surface = Color(0xFF1B2326))
            }
            MaterialTheme(colorScheme = appColors) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilterChip(selected = !settingsOpen, onClick = { settingsOpen = false }, label = { Text(tx("Ana sayfa", "Home")) })
                            FilterChip(selected = settingsOpen, onClick = { settingsOpen = true }, label = { Text(tx("Ayarlar", "Settings")) })
                        }
                        if (!settingsOpen) {
                        Text("Mercan Data Shredder", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
                        Text(tx("Dosya ve boş alan için kontrollü üzerine yazma", "Controlled overwriting for files and free space"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        StorageInspectorCard()

                        Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tx("SİLME HEDEFİ", "ERASE TARGET"), color = MaterialTheme.colorScheme.primary)
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                RadioButton(target == TargetMode.FILE, onClick = { if (!running) target = TargetMode.FILE }, enabled = !running)
                                Text(tx("Dosya", "File"))
                                Spacer(Modifier.width(18.dp))
                                RadioButton(target == TargetMode.FREE_SPACE, onClick = { if (!running) target = TargetMode.FREE_SPACE }, enabled = !running)
                                Text(tx("Boş alanı doldur / temizle", "Fill / wipe free space"))
                            }
                            if (target == TargetMode.FILE) {
                                Text(selectedName)
                                OutlinedButton(onClick = { filePicker.launch(arrayOf("*/*")) }, enabled = !running) { Text(tx("Dosya seç", "Choose file")) }
                            } else {
                                Text(treeName)
                                OutlinedButton(onClick = { folderPicker.launch(null) }, enabled = !running) { Text(tx("Dahili depolamada klasör seç", "Choose internal storage folder")) }
                                Text("Seçilen klasörde geçici dosyalar oluşturulur, seçilen desenlerle yazılır ve işlem sonunda silinir.", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                            }
                        } }

                        Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tx("SİLME YÖNTEMİ", "ERASURE METHOD"), color = MaterialTheme.colorScheme.primary)
                            METHODS.forEachIndexed { index, item ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    RadioButton(selected = !customMode && methodIndex == index, onClick = { if (!running) { methodIndex = index; customMode = false } }, enabled = !running)
                                    Column(Modifier.weight(1f)) {
                                        Text(item.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(item.note, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                                    }
                                }
                            }
                            Divider()
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                RadioButton(selected = customMode, onClick = { if (!running) customMode = true }, enabled = !running)
                                Text(tx("Özel yöntem oluştur", "Create custom method"), color = MaterialTheme.colorScheme.primary)
                            }
                            if (customMode) {
                                Text(tx("Birleştirilecek hazır yöntemler", "Preset methods to combine"), style = MaterialTheme.typography.titleSmall)
                                METHODS.forEachIndexed { index, preset ->
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = customMethodSelection.contains(index),
                                            onCheckedChange = { checked -> if (checked && !customMethodSelection.contains(index)) customMethodSelection.add(index) else if (!checked) customMethodSelection.remove(index) },
                                            enabled = !running
                                        )
                                        Text(preset.name, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Text(tx("Ek desenler (seçilen yöntemlerin sonuna eklenir)", "Additional patterns (appended to selected methods)"), style = MaterialTheme.typography.titleSmall)
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(customZero, { customZero = it }, enabled = !running); Text(tx("Sıfır", "Zero")) }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(customOne, { customOne = it }, enabled = !running); Text(tx("Bir", "One")) }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(customRandom, { customRandom = it }, enabled = !running); Text(tx("Rastgele", "Random")) }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(custom55, { custom55 = it }, enabled = !running); Text("0x55") }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(customAA, { customAA = it }, enabled = !running); Text("0xAA") }
                                Text(tx("Desen dizisini kaç kez tekrarlasın: $repeats", "Pattern sequence repeats: $repeats"))
                                Slider(value = repeats.toFloat(), onValueChange = { repeats = it.toInt() }, valueRange = 1f..10f, steps = 8, enabled = !running)
                                Text(tx("Toplam geçiş: ${customPasses.size}", "Total passes: ${customPasses.size}"), style = MaterialTheme.typography.bodySmall)
                            }
                        } }

                        Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tx("İŞLEM DURUMU", "OPERATION STATUS"), color = MaterialTheme.colorScheme.primary)
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Text("${(progress * 100).toInt()}% • ${written / 1048576} MB yazıldı")
                            Text(tx("Süre: ${elapsed}s    Hız: $speed", "Time: ${elapsed}s    Speed: $speed"))
                            Text(status)
                            if (detail.isNotBlank()) Text(detail, color = Color.LightGray)
                        } }

                        Button(onClick = {
                            val uri = selectedUri
                            val folder = treeUri
                            if (target == TargetMode.FILE && uri == null) { status = "Önce bir dosya seçin."; return@Button }
                            if (target == TargetMode.FREE_SPACE && folder == null) { status = "Önce dahili depolamada bir klasör seçin."; return@Button }
                            val passes = if (customMode) customPasses else method.passes
                            val targetMode = target
                            running = true; progress = 0f; written = 0; elapsed = 0; detail = ""; status = "Hazırlanıyor…"
                            job = lifecycleScope.launch {
                                val start = System.currentTimeMillis()
                                val result = withContext(Dispatchers.IO) {
                                    try {
                                        if (targetMode == TargetMode.FILE) eraseFile(requireNotNull(uri), passes, start)
                                        else wipeFreeSpace(requireNotNull(folder), passes, start)
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { "Hata: ${e.message ?: e.javaClass.simpleName}" }
                                }
                                status = result
                                detail = when {
                                    result.startsWith("Tamamlandı") -> "Yazma işlemi tamamlandı; Android depolama denetleyicisinin fiziksel NAND hücrelerini yeniden eşlemediği doğrulanamaz."
                                    result.startsWith("İptal") -> "İşlem kısmen tamamlanmış olabilir. Kalan geçici dosyaları seçilen klasörde .mercan_shred_ önekiyle kontrol edin."
                                    else -> "İşlemin tamamlandığı doğrulanamadı. Depolama sağlayıcısı yazmayı reddetmiş olabilir."
                                }
                                if (result.startsWith("Tamamlandı")) progress = 1f
                                running = false
                            }
                        }, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text(tx("SİLMEYİ BAŞLAT", "START ERASURE")) }
                        OutlinedButton(onClick = { job?.cancel(); running = false; status = "İptal edildi. Kısmi yazma gerçekleşmiş olabilir."; }, enabled = running, modifier = Modifier.fillMaxWidth()) { Text(tx("İPTAL ET", "CANCEL")) }

                        Text("ÖNEMLİ: Boş alan temizleme yalnızca seçtiğiniz klasörün bulunduğu dahili paylaşımlı depolama alanında geçici dosyalarla çalışır. Sistem kararlılığı için en az 512 MB veya toplam kapasitenin %5'i (hangisi büyükse) boş bırakılır. Android uygulamaları tüm fiziksel flash bloklarına erişemez. Wear-leveling, over-provisioning ve TRIM nedeniyle hiçbir yazılım tabanlı dosya üzerine yazma işlemi fiziksel silme garantisi vermez.", color = Color(0xFFFFCC80), style = MaterialTheme.typography.bodySmall)
                        Text("NIST SP 800-88, NASA ve diğer kurumların medya sanitizasyon yönergeleri tek bir evrensel çok geçişli byte dizisi değildir. Gutmann yöntemi ise eski manyetik disk kodlamaları için tasarlanmıştır; modern flash depolamada 35 geçiş genellikle ek güvence sağlamaz.", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                        } else {
                            Text(tx("AYARLAR", "SETTINGS"), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                            Card { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(tx("Dil", "Language"), style = MaterialTheme.typography.titleLarge)
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    RadioButton(selected = languageChoice == "tr", onClick = { languageChoice = "tr" })
                                    Text("Türkçe")
                                    Spacer(Modifier.width(18.dp))
                                    RadioButton(selected = languageChoice == "en", onClick = { languageChoice = "en" })
                                    Text("English")
                                }
                            } }
                            Card {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(tx("Görünüm", "Appearance"), style = MaterialTheme.typography.titleLarge)
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        RadioButton(selected = themeChoice == "light", onClick = { themeChoice = "light" })
                                        Text(tx("Açık", "Light"))
                                    }
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        RadioButton(selected = themeChoice == "dark", onClick = { themeChoice = "dark" })
                                        Text(tx("Koyu", "Dark"))
                                    }
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        RadioButton(selected = themeChoice == "oled", onClick = { themeChoice = "oled" })
                                        Column {
                                            Text(tx("OLED siyah", "OLED black"))
                                            Text(tx("Gerçek siyah arka plan; OLED ekranlarda koyu piksel kullanımı.", "True black background for OLED displays."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                            Card {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(tx("Root modu (deneysel)", "Root mode (experimental)"), style = MaterialTheme.typography.titleLarge)
                                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(tx("Root erişimini kontrol et", "Check root access"))
                                            Text("Açıldığında yalnızca root erişimi denetlenir; depolama bölümlerine yazma veya sanitize komutu çalıştırılmaz.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Switch(checked = rootMode, onCheckedChange = { rootMode = it })
                                    }
                                    Button(onClick = {
                                        if (!rootMode) {
                                            rootStatus = "Önce root modunu etkinleştirin."
                                        } else {
                                            rootStatus = "Kontrol ediliyor…"
                                            lifecycleScope.launch(Dispatchers.IO) {
                                                val result = try {
                                                    val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
                                                    val output = process.inputStream.bufferedReader().use { it.readText() }
                                                    val code = process.waitFor()
                                                    if (code == 0 && output.contains("uid=0")) "Root erişimi doğrulandı (uid=0). Bu sürüm root üzerinden sanitize komutu çalıştırmaz."
                                                    else "Root erişimi doğrulanamadı veya izin verilmedi."
                                                } catch (e: Exception) {
                                                    "su aracı bulunamadı ya da root isteği reddedildi."
                                                }
                                                withContext(Dispatchers.Main) { rootStatus = result }
                                            }
                                        }
                                    }, enabled = rootMode) { Text("Root erişimini kontrol et") }
                                    Text(rootStatus, style = MaterialTheme.typography.bodySmall)
                                    Text("Root olmak wear-leveling'i kapatmaz. Root, uygulamanın erişim sınırlarını genişletebilir; ancak UFS/eMMC denetleyicisinin gizli bloklarına erişim veya fiziksel hücre silme garantisi vermez. Gerçek Purge için cihaz/denetleyici destekli sanitize ya da doğrulanmış kriptografik silme gerekir.", color = Color(0xFFFFB86B), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Card {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(tx("Silme güvenliği", "Erasure safety"), style = MaterialTheme.typography.titleLarge)
                                    Text("• İşlemden önce yedek alın. Yanlış dosya seçimi geri döndürülemez veri kaybına yol açabilir.")
                                    Text("• Çoklu geçişler flash bellekte daha fazla yazma ve aşınma oluşturabilir; daha fazla geçiş otomatik olarak daha güvenli değildir.")
                                    Text("• Dosya üzerine yazma, bulut yedeklerini, uygulama özel alanlarını, mesaj veritabanlarını veya diğer kullanıcı profillerini kapsamaz.")
                                    Text("• Cihazı elden çıkarırken üreticinin fabrika sıfırlama ve hesap kaldırma prosedürünü izleyin; şifreleme ve anahtar silme durumunu kontrol edin.")
                                    Text("• İşlem raporu ve doğrulama özelliği bu sürümde henüz bulunmuyor.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Card {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(tx("Hakkında", "About"), style = MaterialTheme.typography.titleLarge)
                                    Text("Mercan Data Shredder", style = MaterialTheme.typography.titleMedium)
                                    Text(tx("Geliştirici: Oktay Mercan", "Developer: Oktay Mercan"))
                                    Text(tx("Sürüm: 1.0", "Version: 1.0"))
                                    Text(tx("Lisans: GNU General Public License v3.0 (GPL-3.0). Bu yazılım herhangi bir garanti olmaksızın sunulur. Lisansın tam metni için aşağıdaki bağlantıyı açın.", "License: GNU General Public License v3.0 (GPL-3.0). This software is provided without warranty. Open the link below for the full license text."), style = MaterialTheme.typography.bodySmall)
                                    Text(tx("Üçüncü taraf bileşenler ve atıflar", "Third-party components and attributions"), style = MaterialTheme.typography.titleSmall)
                                    Text("• AndroidX Jetpack: Activity Compose, Compose UI, Material 3, Material Icons Extended, Lifecycle Runtime KTX, DocumentFile — Apache License 2.0.")
                                    Text("• Kotlin / Kotlin Standard Library — Apache License 2.0.")
                                    Text("• Android Gradle Plugin 8.7.3 and Kotlin Gradle plugins 2.0.21 are build-time tools; they are not embedded as app features. Apache License 2.0.")
                                    Text(tx("Uygulamanın silme algoritması ve işlem akışı bu proje kapsamında yazılmıştır; yukarıdaki kütüphaneler platform ve arayüz altyapısı sağlar.", "The erasure routines and application workflow are implemented in this project; the libraries above provide platform and UI infrastructure."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    OutlinedButton(onClick = {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/OKTAYMERCAN/Mercan-Data-Shredder")))
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Text(tx("GitHub deposunu aç", "Open GitHub repository"))
                                    }
                                    OutlinedButton(onClick = {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/OKTAYMERCAN/Mercan-Data-Shredder/blob/main/LICENSE")))
                                    }, modifier = Modifier.fillMaxWidth()) {
                                        Text(tx("GPL-3.0 lisans metnini görüntüle", "View GPL-3.0 license"))
                                    }
                                }
                            }
                            Text("Mercan Data Shredder • 1.0", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    private suspend fun eraseFile(uri: Uri, passes: List<DataPattern>, start: Long): String {
        val pfd = contentResolver.openFileDescriptor(uri, "rw") ?: error("Dosya yazma için açılamadı.")
        val size = pfd.use { it.statSize }
        require(size > 0) { "Dosya boyutu bilinmiyor veya dosya boş; işlem durduruldu." }
        var total = 0L
        val expected = size * passes.size
        passes.forEachIndexed { index, pattern ->
            currentCoroutineContext().ensureActive()
            val descriptor = contentResolver.openFileDescriptor(uri, "rw") ?: error("Dosya yeniden açılamadı.")
            descriptor.use { fd ->
                FileOutputStream(fd.fileDescriptor).use { out ->
                    out.channel.position(0)
                    writePass(out, size, pattern) { delta ->
                        total += delta
                        publish(total, expected, start)
                    }
                    out.fd.sync()
                }
            }
        }
        return "Tamamlandı: dosyaya ${passes.size} geçiş yazıldı."
    }

    private suspend fun wipeFreeSpace(uri: Uri, passes: List<DataPattern>, start: Long): String {
        val treeId = android.provider.DocumentsContract.getTreeDocumentId(uri)
        require(treeId.startsWith("primary:")) { "Lütfen dahili paylaşımlı depolama üzerindeki bir klasör seçin; SD kart hedefi bu sürümde desteklenmiyor." }
        val root = DocumentFile.fromTreeUri(this, uri) ?: error("Seçilen klasöre erişilemiyor.")
        require(root.canWrite()) { "Seçilen klasöre yazma izni yok." }
        val stats = StatFs(Environment.getExternalStorageDirectory().absolutePath)
        val reserve = max(512L * 1024 * 1024, stats.totalBytes / 20)
        val initialFree = stats.availableBytes
        val targetBytes = (initialFree - reserve).coerceAtLeast(0L)
        require(targetBytes >= 8L * 1024 * 1024) { "Güvenli sistem boşluğu korununca doldurulabilecek yeterli alan kalmıyor." }
        val chunkSize = 64L * 1024 * 1024
        val created = mutableListOf<DocumentFile>()
        var filled = 0L
        var totalWritten = 0L
        val expected = targetBytes * passes.size
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val free = StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes
                val remaining = free - reserve
                if (remaining < 8L * 1024 * 1024) break
                val thisSize = min(chunkSize, remaining).coerceAtLeast(0L)
                if (thisSize < 8L * 1024 * 1024) break
                val file = root.createFile("application/octet-stream", ".mercan_shred_${System.currentTimeMillis()}_${created.size}.tmp") ?: break
                created.add(file)
                filled += thisSize
                try {
                    passes.forEach { pattern ->
                        currentCoroutineContext().ensureActive()
                        val fd = contentResolver.openFileDescriptor(file.uri, "rw") ?: error("Geçici dosya açılamadı.")
                        fd.use { descriptor ->
                            FileOutputStream(descriptor.fileDescriptor).use { out ->
                                out.channel.position(0)
                                writePass(out, thisSize, pattern) { delta ->
                                    totalWritten += delta
                                    publish(totalWritten, expected, start)
                                }
                                out.fd.sync()
                            }
                        }
                    }
                } catch (e: IOException) {
                    file.delete()
                    created.remove(file)
                    if (created.isEmpty()) throw e
                    break
                }
            }
            require(created.isNotEmpty()) { "Güvenli boşluk sınırına ulaşmadan geçici dosya oluşturulamadı." }
            val deleted = created.count { it.delete() }
            return if (deleted == created.size) "Tamamlandı: yaklaşık ${filled / 1048576} MB geçici alan ${passes.size} geçişle yazıldı ve geçici dosyalar silindi." else "Yazma bitti ancak ${created.size - deleted} geçici dosya silinemedi; klasörden elle kontrol edin."
        } catch (e: CancellationException) {
            throw e
        } finally {
            // If cancelled or interrupted, leave recoverable files visible rather than silently claiming cleanup.
        }
    }

    private suspend fun writePass(out: FileOutputStream, size: Long, pattern: DataPattern, onProgress: suspend (Long) -> Unit): Long {
        val buffer = ByteArray(1024 * 1024)
        val random = SecureRandom()
        var offset = 0L
        while (offset < size) {
            val count = min(buffer.size.toLong(), size - offset).toInt()
            if (pattern == DataPattern.RANDOM) random.nextBytes(buffer)
            else java.util.Arrays.fill(buffer, pattern.byteValue!!.toByte())
            out.write(buffer, 0, count)
            offset += count
            onProgress(count.toLong())
        }
        out.flush()
        return offset
    }

    private suspend fun publish(total: Long, expected: Long, start: Long) {
        withContext(Dispatchers.Main) {
            written = total
            progress = (total.toDouble() / expected.coerceAtLeast(1L)).toFloat().coerceIn(0f, 0.99f)
            elapsed = (System.currentTimeMillis() - start) / 1000
            speed = String.format(Locale.US, "%.2f MB/s", total / 1048576.0 / max(1L, elapsed))
        }
    }
}
