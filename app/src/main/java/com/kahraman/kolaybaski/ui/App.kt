package com.kahraman.kolaybaski.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kahraman.kolaybaski.net.ConnectionMode
import com.kahraman.kolaybaski.printer.PrintQuality
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import com.kahraman.kolaybaski.net.BRIDGE_PORT
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilledTonalButton
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import android.os.Build
import com.kahraman.kolaybaski.printer.PaperSize
import com.kahraman.kolaybaski.printer.ScaleMode
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.kahraman.kolaybaski.print.remainingText
import com.kahraman.kolaybaski.print.PrinterWait

@Composable
fun App(vm: MainViewModel) {
    val state by vm.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.consumeMessage() }
    }
    val view = LocalView.current
    DisposableEffect(state.printing != null && !state.printingHidden) {
        view.keepScreenOn = state.printing != null && !state.printingHidden
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(enabled = state.document != null && state.printing == null) { vm.closeDocument() }
    BackHandler(enabled = state.document == null && state.screen == Screen.BRIDGE) { vm.closeBridgeScreen() }
    BackHandler(enabled = state.document == null && state.screen == Screen.MAINTENANCE) { vm.closeMaintenance() }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        AnimatedContent(
            targetState = state.document != null,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            modifier = Modifier.padding(pad),
            label = "screen",
        ) { hasDoc ->
            when {
                hasDoc -> PreviewScreen(state, vm)
                state.screen == Screen.BRIDGE -> BridgeScreen(state, vm)
                state.screen == Screen.MAINTENANCE -> MaintenanceScreen(state, vm)
                else -> HomeScreen(state, vm)
            }
        }
    }

    state.printing?.takeIf { !state.printingHidden }?.let { PrintingDialog(it, vm::cancelPrint, vm::hidePrintingDialog) }
    DuplexDialogs(state, vm)
    if (state.loading) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

// ------------------------------------------------------------------ Ana ekran

@Composable
private fun HomeScreen(state: UiState, vm: MainViewModel) {
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.openPdf(it, fromPicker = true) }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        vm.openImages(uris)
    }

    // Yatay ekranda / tablette içerik ortada ve okunur genişlikte kalsın
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(
        Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Kolay Baskı", style = MaterialTheme.typography.headlineMedium)
        Segmented(listOf("USB kablo", "Wi-Fi köprü"), if (state.mode == ConnectionMode.USB) 0 else 1) { i ->
            vm.setMode(if (i == 0) ConnectionMode.USB else ConnectionMode.WIFI)
        }
        if (state.mode == ConnectionMode.USB) PrinterCard(state.printer, onRefresh = vm::refreshPrinter, onGrant = vm::requestUsbPermission)
        else BridgeLinkCard(state, vm)
        state.error?.let { ErrorCard(it, vm) }
        QueueCard(state, vm)
        Spacer(Modifier.height(4.dp))
        Text("Ne yazdırmak istersin?", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigTile(
                Icons.Outlined.PictureAsPdf, "PDF belge", "Ödev, form, bilet",
                Modifier.weight(1f)
            ) { pdfPicker.launch(arrayOf("application/pdf")) }
            BigTile(
                Icons.Outlined.PhotoLibrary, "Fotoğraf", "Bir veya birden çok",
                Modifier.weight(1f)
            ) { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
        if (state.recent.isNotEmpty()) RecentCard(state.recent, vm)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Share, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(
                    "Başka uygulamalardan da yazdırabilirsin: Paylaş → Kolay Baskı, ya da menüden Yazdır → yazıcın.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(vertical = 6.dp)) {
                ToolRow(Icons.Outlined.Description, "Test sayfası yazdır", "Bağlantıyı ve renkleri dene", vm::openTestPage)
                ToolRow(Icons.Outlined.Build, "Yazıcı bakımı", "Nozul kontrolü, kafa temizliği", vm::openMaintenance)
                ToolRow(Icons.Outlined.Router, "Bu telefonu köprü yap", "Yazıcıyı Wi-Fi'ye aç (eski telefon için)", vm::openBridgeScreen)
            }
        }
    }
    }
}

/** Son açılan PDF'ler: tek dokunuşla yeniden aç */
@Composable
private fun RecentCard(items: List<RecentStore.Item>, vm: MainViewModel) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(
                "Son belgeler", style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.openRecent(item) }.padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.PictureAsPdf, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        item.name, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { vm.removeRecent(item) }) {
                        Icon(Icons.Outlined.Close, "Listeden çıkar", Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun PrinterCard(printer: PrinterState, onRefresh: () -> Unit, onGrant: () -> Unit) {
    val ok = printer.connected
    val needsPermission = ok && !printer.permitted
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onRefresh),
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (ok) Icons.Outlined.Print else Icons.Outlined.Usb, null, Modifier.size(28.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape)
                            .background(
                                when {
                                    needsPermission -> Color(0xFFE0A100)
                                    ok -> Color(0xFF2E9E6B)
                                    else -> MaterialTheme.colorScheme.outline
                                }
                            )
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            needsPermission -> "Bağlı · izin gerekli"
                            ok -> "Bağlı"
                            else -> "Bağlı değil"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                Text(
                    if (ok) printer.name else "Yazıcıyı OTG kablosuyla tak",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (!ok) Text(
                    "Yazıcı açık olmalı. Takınca kendiliğinden görünür.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (needsPermission) {
                    Text(
                        "Kolay Baskı'nın yazıcıyı kullanmasına izin ver.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    FilledTonalButton(onClick = onGrant) { Text("İzin ver") }
                }
            }
        }
    }
}

@Composable
private fun BigTile(icon: ImageVector, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier.aspectRatio(0.9f),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(icon, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ------------------------------------------------------------------ Önizleme + ayarlar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewScreen(state: UiState, vm: MainViewModel) {
    val doc = state.document ?: return
    val pager = rememberPagerState { doc.sheetCount }
    val context = LocalContext.current
    // Android 13+: baskı ilerlemesi bildirimde görünsün diye ilk baskıda izin iste (verilmese de baskı çalışır)
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.print() }
    val needsNotifPermission = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    val onPrint: () -> Unit = {
        if (needsNotifPermission) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.print()
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = vm::closeDocument) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Geri") }
            },
        )
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            // Yatay telefon / tablet: önizleme solda, ayarlar sağda
            val wide = maxWidth > maxHeight && maxWidth >= 560.dp
            val boxW = maxWidth
            val boxH = maxHeight
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    SheetPager(state, doc, pager, vm, Modifier.weight(1f).fillMaxHeight())
                    SettingsPanel(
                        state, doc, vm, onPrint, wide = true, maxSettingsHeight = boxH,
                        modifier = Modifier.width(minOf(420.dp, boxW * 0.5f)).fillMaxHeight(),
                    )
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    SheetPager(state, doc, pager, vm, Modifier.fillMaxWidth().weight(1f))
                    // Dar ekranda panel (ayarlar + hata kartı + Yazdır) en fazla %60 yer kaplar;
                    // yer azsa önce ayarlar kısalır, önizleme sıkışmaz
                    SettingsPanel(
                        state, doc, vm, onPrint, wide = false, maxSettingsHeight = boxH,
                        modifier = Modifier.fillMaxWidth().heightIn(max = boxH * 0.6f),
                    )
                }
            }
        }
    }
}

/** Kağıt yüzlerinin önizlemesi: seçilen kağıda nasıl oturacağını gösterir */
@Composable
private fun SheetPager(state: UiState, doc: DocumentState, pager: PagerState, vm: MainViewModel, modifier: Modifier) {
    val s = state.settings
    Box(modifier, contentAlignment = Alignment.Center) {
        HorizontalPager(
            state = pager,
            contentPadding = PaddingValues(horizontal = 56.dp),
            pageSpacing = 16.dp,
            modifier = Modifier.fillMaxSize().padding(vertical = 12.dp),
        ) { i ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val ratio = (s.paper.widthMm / s.paper.heightMm).toFloat()
                Box(
                    Modifier.fillMaxHeight().aspectRatio(ratio, matchHeightConstraintsFirst = true)
                        .shadow(6.dp, RoundedCornerShape(4.dp))
                        .background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = doc.previews[i]
                    if (bmp != null) Image(bmp.asImageBitmap(), "Kağıt yüzü ${i + 1}", Modifier.fillMaxSize())
                    else if (i >= MainViewModel.PREVIEW_LIMIT) Text(
                        "Önizleme ilk ${MainViewModel.PREVIEW_LIMIT} kağıt yüzüyle sınırlı.\nBu yüz de basılır.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.DarkGray,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(16.dp),
                    )
                    else CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            }
        }
        if (doc.sheetCount > 1 || s.duplex) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp),
            ) {
                Text(
                    if (s.duplex) {
                        val i = pager.currentPage
                        "Kağıt ${i / 2 + 1} · ${if (i % 2 == 0) "ön" else "arka"} yüz"
                    } else "${pager.currentPage + 1} / ${doc.sheetCount}",
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
        // Fotoğrafı tek tek döndür (kağıda tek fotoğrafken anlamlı)
        if (doc.isPhoto && s.pagesPerSheet == 1) {
            FilledTonalIconButton(
                onClick = { vm.rotatePhoto(pager.currentPage) },
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            ) { Icon(Icons.Outlined.Rotate90DegreesCw, "Bu fotoğrafı döndür") }
        }
    }
}

/** Baskı ayarları + Yazdır düğmesi. Dar ekranda alttan açılır/katlanır, genişte sağda sabit durur. */
@Composable
private fun SettingsPanel(
    state: UiState, doc: DocumentState, vm: MainViewModel, onPrint: () -> Unit,
    wide: Boolean, maxSettingsHeight: Dp, modifier: Modifier,
) {
    val s = state.settings
    var advanced by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(true) }
    val pageCountToPrint = vm.selectedPages()?.size ?: 0
    val papers = vm.paperCount()
    val offline = state.mode == ConnectionMode.USB && !state.printer.connected

    Surface(
        shape = if (wide) RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
        else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier,
    ) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = if (wide) 12.dp else 6.dp)) {
            if (!wide) {
                // Başlık satırı: dokununca ayarlar katlanır, önizleme büyür
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { open = !open }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Ayarlar", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        if (open) "Gizle" else "Göster",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess, null)
                }
            }
            // weight(fill = false): ayarlar kalan yer kadar uzar, fazlası kaydırılır; Yazdır hep görünür
            AnimatedVisibility(wide || open, modifier = Modifier.weight(1f, fill = wide)) {
                Column(
                    Modifier.heightIn(max = maxSettingsHeight).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Kopya", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        FilledTonalIconButton(
                            onClick = { vm.updateSettings { it.copy(copies = (it.copies - 1).coerceAtLeast(1)) } },
                            enabled = s.copies > 1,
                        ) { Icon(Icons.Outlined.Remove, "Azalt") }
                        Text("${s.copies}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 14.dp))
                        FilledTonalIconButton(
                            onClick = { vm.updateSettings { it.copy(copies = (it.copies + 1).coerceAtMost(50)) } },
                        ) { Icon(Icons.Outlined.Add, "Artır") }
                    }

                    SectionLabel("Kalite ve hız")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrintQuality.entries.forEach { q ->
                            QualityCard(q, selected = s.quality == q, modifier = Modifier.weight(1f)) {
                                vm.updateSettings { it.copy(quality = q) }
                            }
                        }
                    }
                    Text(s.quality.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    SectionLabel("Renk")
                    Segmented(listOf("Renkli", "Siyah-beyaz"), if (s.color) 0 else 1) { i ->
                        vm.updateSettings { it.copy(color = i == 0) }
                    }

                    SectionLabel("Kağıt")
                    // Kısa etiketler: dar ekranda "…" ile kesilmesin
                    Segmented(PaperSize.entries.map { shortLabel(it) }, s.paper.ordinal) { i ->
                        vm.updateSettings { it.copy(paper = PaperSize.entries[i]) }
                    }

                    SectionLabel("Bir kağıda")
                    val perSheet = listOf(1, 2, 4)
                    Segmented(listOf("1 sayfa", "2 sayfa", "4 sayfa"), perSheet.indexOf(s.pagesPerSheet).coerceAtLeast(0)) { i ->
                        vm.updateSettings { it.copy(pagesPerSheet = perSheet[i]) }
                    }

                    SectionLabel("Ölçek")
                    // "Gerçek boyut" yalnızca PDF'de ve kağıda tek sayfa basılırken anlamlı
                    val scales = if (!doc.isPhoto && s.pagesPerSheet == 1) ScaleMode.entries.toList()
                        else listOf(ScaleMode.FIT, ScaleMode.FILL)
                    val effectiveScale = scales.getOrNull(scales.indexOf(s.scale)) ?: ScaleMode.FIT
                    Segmented(scales.map { shortLabel(it) }, scales.indexOf(s.scale).coerceAtLeast(0)) { i ->
                        vm.updateSettings { it.copy(scale = scales[i]) }
                    }
                    Text(
                        when (effectiveScale) {
                            ScaleMode.FIT -> "Sayfanın tamamı görünür, kenarlarda boşluk kalabilir"
                            ScaleMode.FILL -> "Kağıt boşluksuz dolar, taşan kenarlar kırpılır (fotoğraflar için)"
                            ScaleMode.ACTUAL -> "Belgedeki boyutuyla (%100) basılır; kağıttan büyükse kenarlar kesilir"
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (effectiveScale == ScaleMode.FILL) {
                        SectionLabel("Kırpılınca hangi kısım kalsın")
                        Segmented(listOf("Üst / sol", "Orta", "Alt / sağ"), s.fillAlign + 1) { i ->
                            vm.updateSettings { it.copy(fillAlign = i - 1) }
                        }
                    }

                    SwitchRow(
                        "Çift taraflı (elle)",
                        if (state.duplexCalibrated) "Önce ön yüzler basılır, sonra kağıtları çevirip tepsiye koyarsın"
                        else "İlk seferde aşağıdaki ayar denemesini yapman önerilir (2 kağıt)",
                        s.duplex,
                    ) { v -> vm.updateSettings { it.copy(duplex = v) } }
                    if (s.duplex) TextButton(onClick = vm::startDuplexCalibration, contentPadding = PaddingValues(0.dp)) {
                        Icon(Icons.Outlined.FlipToBack, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.duplexCalibrated) "Ayar denemesini tekrarla" else "Ayar denemesi yap")
                    }

                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { advanced = !advanced }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Diğer ayarlar", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                        Icon(if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    }
                    AnimatedVisibility(advanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (doc.pageCount > 1) OutlinedTextField(
                                value = state.pageRangeText,
                                onValueChange = vm::setPageRange,
                                label = { Text("Sayfalar") },
                                placeholder = { Text("Tümü — ör. 1-3, 5") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SwitchRow(
                                "Tek yönlü baskı",
                                "Daha yavaş; dikey çizgiler ve küçük yazılar daha düzgün çıkar",
                                s.unidirectional,
                            ) { v -> vm.updateSettings { it.copy(unidirectional = v) } }
                            SwitchRow("Yatay sayfaları döndür", "Yatay sayfa dikey kağıda sığsın diye çevrilir", s.autoRotate) { v ->
                                vm.updateSettings { it.copy(autoRotate = v) }
                            }
                        }
                    }
                    // Geniş ekranda hata kartı ayarlarla birlikte kayar: yatay telefonda yükseklik azdır,
                    // sabit dursa Yazdır düğmesini sıkıştırır
                    if (wide) state.error?.let { ErrorCard(it, vm) }
                    Spacer(Modifier.height(2.dp))
                }
            }

            if (!wide) state.error?.let {
                Spacer(Modifier.height(10.dp))
                ErrorCard(it, vm)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                listOf(shortLabel(s.paper), if (s.color) "Renkli" else "Siyah-beyaz", s.quality.label,
                    if (s.copies > 1) "${s.copies} kopya" else null,
                    if (s.pagesPerSheet > 1) "Kağıda ${s.pagesPerSheet}" else null,
                    if (s.duplex) "Çift taraflı" else null,
                    if (s.unidirectional) "Tek yönlü" else null).filterNotNull().joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            Button(
                onClick = onPrint,
                enabled = pageCountToPrint > 0 && !(s.duplex && state.duplex != null),
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.Print, null)
                Spacer(Modifier.width(10.dp))
                Text(
                    when {
                        pageCountToPrint == 0 -> "Sayfa aralığını düzelt"
                        // Yazıcı takılı değilse iş sıraya girer, takılınca basılır
                        offline && s.duplex -> "Ön yüzleri sıraya ekle · $papers kağıt"
                        offline -> "Sıraya ekle · $papers kağıt"
                        s.duplex -> "Ön yüzleri yazdır · $papers kağıt"
                        else -> "Yazdır · $papers kağıt"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            // Hata kartı açıksa aynı uyarıyı ikinci kez yazma
            if (state.error == null && state.mode == ConnectionMode.USB && !state.printer.connected) Text(
                "Yazıcı bağlı değil. İş sıraya alınır; yazıcıyı OTG ile takınca kendiliğinden basılır.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            else if (state.error == null && state.mode == ConnectionMode.USB && state.printer.connected && !state.printer.permitted) Text(
                "Yazıcıya erişim izni yok; Yazdır'a basınca izin istenecek.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** Seçim düğmelerinde dar ekrana sığan kısa adlar */
private fun shortLabel(p: PaperSize) = when (p) {
    PaperSize.PHOTO_10x15 -> "10×15"
    else -> p.label
}

private fun shortLabel(m: ScaleMode) = when (m) {
    ScaleMode.ACTUAL -> "%100"
    else -> m.label
}

// ------------------------------------------------------------------ Hata kartı

/** Kapatılana kadar görünen hata; uygun çözüm düğmesiyle */
@Composable
private fun ErrorCard(error: AppError, vm: MainViewModel) {
    val fg = MaterialTheme.colorScheme.onErrorContainer
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ErrorOutline, null, tint = fg)
                Spacer(Modifier.width(10.dp))
                Text(error.title, style = MaterialTheme.typography.titleSmall, color = fg, modifier = Modifier.weight(1f))
                IconButton(onClick = vm::dismissError) { Icon(Icons.Outlined.Close, "Kapat", tint = fg) }
            }
            Text(error.detail, style = MaterialTheme.typography.bodySmall, color = fg, modifier = Modifier.padding(end = 12.dp))
            error.fix?.let { fix ->
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = { vm.applyFix(fix) }) { Text(fix.label) }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Kalite seçimi: simge + ad + hız etiketi; seçili kart vurgulanır. */
@Composable
private fun QualityCard(q: PrintQuality, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (icon, speed) = when (q) {
        PrintQuality.DRAFT -> Icons.Outlined.Speed to "Hızlı"
        PrintQuality.NORMAL -> Icons.Outlined.Description to "Dengeli"
        PrintQuality.HIGH -> Icons.Outlined.AutoAwesome to "Yavaş"
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = modifier,
    ) {
        Column(
            Modifier.padding(vertical = 12.dp, horizontal = 8.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(icon, null, Modifier.size(22.dp))
            Text(q.label, style = MaterialTheme.typography.titleSmall)
            Text(speed, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, label ->
            SegmentedButton(
                selected = i == selected,
                onClick = { onSelect(i) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

@Composable
private fun SwitchRow(text: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

// ------------------------------------------------------------------ Yazdırma penceresi

@Composable
private fun PrintingDialog(p: PrintProgress, onCancel: () -> Unit, onHide: () -> Unit) {
    AlertDialog(
        onDismissRequest = onHide,
        icon = { Icon(Icons.Outlined.Print, null) },
        title = { Text("Yazdırılıyor") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(p.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // Aşama: önce sayfa telefonda hazırlanır (çizim + renk ayrımı), sonra yazıcıya gönderilir
                Text(
                    (if (p.sending) "Yazıcıya gönderiliyor" else "Sayfa hazırlanıyor") + " · Kağıt ${p.page} / ${p.total}"
                )
                LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth())
                Row {
                    Text("%${(p.fraction * 100).toInt()}", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    remainingText(p.remainingMs)?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (p.queued > 0) Text("Sırada ${p.queued} iş daha", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Kabloyu çıkarma. Uygulamayı kapatabilirsin; baskı bildirim panelinde sürer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onHide) { Text("Arka planda sürsün") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Bu işi iptal et") } },
    )
}

// ------------------------------------------------------------------ Yazdırma kuyruğu kartı

@Composable
private fun QueueCard(state: UiState, vm: MainViewModel) {
    val p = state.printing
    val waitingJob = state.waitingJob
    if (p == null && waitingJob == null && state.queue.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Yazdırma kuyruğu", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (state.queue.isNotEmpty()) TextButton(onClick = vm::cancelAll) { Text("Tümünü iptal") }
            }
            // Sırası gelen iş yazıcıyı bekliyor: takılınca kendiliğinden başlar
            if (waitingJob != null) {
                val noPermission = state.printerWait == PrinterWait.NO_PERMISSION
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Usb, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (noPermission) "Yazıcı izni bekleniyor" else "Yazıcı bekleniyor",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                if (noPermission) "Yukarıdaki yazıcı kartında \"İzin ver\"e dokun."
                                else "Yazıcıyı OTG ile takınca ${1 + state.queue.size} iş sırayla basılacak.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("1.", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(30.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f)) {
                        Text(waitingJob.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text("Sırası geldi · ${waitingJob.totalPages} kağıt yüzü", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = vm::cancelPrint) { Icon(Icons.Outlined.Close, "Sıradan çıkar") }
                }
            }
            if (p != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Print, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            listOfNotNull(
                                if (p.sending) "Gönderiliyor" else "Hazırlanıyor",
                                "Kağıt ${p.page} / ${p.total}",
                                remainingText(p.remainingMs),
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = vm::cancelPrint) { Icon(Icons.Outlined.Close, "Bu işi iptal et") }
                }
                LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth())
            }
            state.queue.forEachIndexed { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + if (waitingJob != null) 2 else 1}.", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(30.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.weight(1f)) {
                        Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text("Sırada · ${item.totalPages} kağıt yüzü", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.cancelQueued(item.id) }) { Icon(Icons.Outlined.Close, "Sıradan çıkar") }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Wi-Fi köprü kartı (asıl telefon)

@Composable
private fun BridgeLinkCard(state: UiState, vm: MainViewModel) {
    val link = state.bridgeLink
    val ok = link is BridgeLink.Found
    var editing by rememberSaveable { mutableStateOf(false) }
    var hostText by rememberSaveable { mutableStateOf(state.manualHost) }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    if (link is BridgeLink.Searching) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else Icon(if (ok) Icons.Outlined.Wifi else Icons.Outlined.WifiOff, null, Modifier.size(28.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when (link) {
                            is BridgeLink.Found -> "Köprü bulundu"
                            BridgeLink.Searching -> "Köprü aranıyor…"
                            BridgeLink.NotFound -> "Köprü bulunamadı"
                            BridgeLink.Idle -> "Wi-Fi köprü"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        if (link is BridgeLink.Found) link.address.host else "Eski telefonda köprüyü aç",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (link is BridgeLink.NotFound) Text(
                        "İki telefon da aynı Wi-Fi'de olmalı.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::searchBridge, enabled = link !is BridgeLink.Searching) { Text("Yeniden ara") }
                TextButton(onClick = { editing = !editing }) {
                    Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("IP gir")
                }
            }
            AnimatedVisibility(editing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hostText,
                        onValueChange = { hostText = it },
                        label = { Text("Köprünün IP adresi") },
                        placeholder = { Text("192.168.1.34") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(onClick = { vm.setManualHost(hostText); editing = false }) { Text("Kaydet") }
                }
            }
            if (state.manualHost.isNotBlank()) Text(
                "Elle girilen adres kullanılıyor. Otomatik arama için kutuyu boşaltıp kaydet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ------------------------------------------------------------------ Köprü ekranı (eski telefon)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BridgeScreen(state: UiState, vm: MainViewModel) {
    val status by vm.bridgeStatus.collectAsState()
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.startBridge() }
    val start = {
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.startBridge()
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Köprü modu") },
            navigationIcon = {
                IconButton(onClick = vm::closeBridgeScreen) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Geri") }
            },
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "Bu telefon yazıcıya OTG ile bağlı kalır. Evdeki Wi-Fi'ye bağlı diğer telefonlar buraya gönderir, bu telefon yazıcıya aktarır.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PrinterCard(state.printer, onRefresh = vm::refreshPrinter, onGrant = vm::requestUsbPermission)

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = if (status.running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Router, null)
                        Spacer(Modifier.width(10.dp))
                        Text(if (status.running) "Köprü açık" else "Köprü kapalı", style = MaterialTheme.typography.titleMedium)
                    }
                    if (status.running) {
                        Text("Adres: ${status.ip ?: "Wi-Fi bağlı değil"} · port $BRIDGE_PORT", style = MaterialTheme.typography.bodyMedium)
                        Text("Basılan iş: ${status.jobs}", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (status.lastMessage.isNotBlank()) Text(
                        status.lastMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status.lastMessage.startsWith("Hata")) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Button(
                onClick = { if (status.running) vm.stopBridge() else start() },
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (status.running) "Köprüyü durdur" else "Köprüyü başlat", style = MaterialTheme.typography.titleMedium) }

            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("İpuçları", style = MaterialTheme.typography.titleSmall)
                    Text("• Ekranı kapatabilirsin; köprü bildirim çubuğunda çalışmaya devam eder.", style = MaterialTheme.typography.bodySmall)
                    Text("• Telefonu şarjda tutmak için şarj girişli OTG adaptörü kullan. Her telefon OTG'deyken şarj olmaz.", style = MaterialTheme.typography.bodySmall)
                    Text("• Ayarlar → Pil bölümünden Kolay Baskı'yı \"kısıtlama yok / optimize etme\" yap.", style = MaterialTheme.typography.bodySmall)
                    Text("• Diğer telefonda Wi-Fi köprü'yü seç; bu telefonu kendisi bulur.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Araç satırı (ana ekran)

@Composable
private fun ToolRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ------------------------------------------------------------------ Yazıcı bakımı

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaintenanceScreen(state: UiState, vm: MainViewModel) {
    var confirmClean by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Yazıcı bakımı") },
            navigationIcon = {
                IconButton(onClick = vm::closeMaintenance) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Geri") }
            },
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "Çıktıda beyaz çizgiler, soluk ya da eksik renk varsa sırayla: 1) nozul kontrolü, 2) gerekirse kafa temizliği, 3) tekrar nozul kontrolü.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MaintenanceCard(
                Icons.Outlined.GridOn, "1. Nozul kontrolü",
                "Yazıcı kendi test desenini basar. Çizgilerde kopukluk ya da eksik varsa o renkte nozul tıkalıdır. Kağıt tak.",
                "Deseni yazdır", vm::nozzleCheck,
                extra = { NozzleSample() },
            )
            MaintenanceCard(
                Icons.Outlined.CleaningServices, "2. Kafa temizliği",
                "Yazıcı kafayı pompayla temizler (1–2 dk, kağıt gerekmez). Biraz mürekkep harcar; yalnızca desende sorun varsa yap." +
                    if (state.recentCleanings > 0) "\nSon 12 saatte ${state.recentCleanings} kez temizlik yapıldı." else "",
                "Temizliği başlat", { confirmClean = true },
            )
            MaintenanceCard(
                Icons.Outlined.FlipToBack, "Çift taraflı baskı ayarı",
                "2 kağıtlık deneme: önce ön yüzler (1 ve 3) basılır, kağıtları çevirip tepsiye koyarsın, sonra arka yüzler (2 ve 4). " +
                    "Sonucu söylersin; uygulama arka yüzlerin sırasını ve yönünü yazıcına göre ayarlar." +
                    if (state.duplexCalibrated) "\nAyar yapıldı." else "\nHenüz ayar yapılmadı.",
                "Denemeyi başlat", vm::startDuplexCalibration,
            )
            MaintenanceCard(
                Icons.Outlined.WaterDrop, "Mürekkep tazeleme sayfası",
                "Her renkten düz şeritler basar, tüm nozulları çalıştırır. Uzun süre kullanılmayan yazıcıda hafif tıkanıklıkları açabilir; temizlikten az mürekkep harcar.",
                "Sayfayı yazdır", vm::printCleaningPage,
            )
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("İpuçları", style = MaterialTheme.typography.titleSmall)
                    Text("• Art arda 3 temizlikten sonra düzelme yoksa yazıcıyı kapat, en az 6 saat (tercihen bir gece) beklet, sonra tekrar dene.", style = MaterialTheme.typography.bodySmall)
                    Text("• Gereksiz temizlik mürekkep harcar ve yazıcının atık mürekkep pedini doldurur.", style = MaterialTheme.typography.bodySmall)
                    Text("• Tıkanmayı önlemek için yazıcıyı haftada bir kez renkli bir sayfa basarak çalıştır.", style = MaterialTheme.typography.bodySmall)
                    Text("• Tanklardaki mürekkep alt çizginin altına inmesin; kafaya hava girerse temizlik gerekebilir.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (confirmClean) AlertDialog(
        onDismissRequest = { confirmClean = false },
        icon = { Icon(Icons.Outlined.CleaningServices, null) },
        title = { Text("Kafa temizliği yapılsın mı?") },
        text = { Text("Yazıcı yaklaşık 1–2 dakika ses çıkararak çalışır ve biraz mürekkep harcar. Bu sırada yazıcıyı kapatma.") },
        confirmButton = { TextButton(onClick = { confirmClean = false; vm.headClean() }) { Text("Başlat") } },
        dismissButton = { TextButton(onClick = { confirmClean = false }) { Text("Vazgeç") } },
    )
    if (state.cleanWarning) AlertDialog(
        onDismissRequest = vm::dismissCleanWarning,
        title = { Text("Çok sık temizlik") },
        text = {
            Text("Son 12 saatte ${state.recentCleanings} kez temizlik yapıldı. Düzelme yoksa yazıcıyı kapatıp en az 6 saat bekletmek genelde daha etkilidir; sık temizlik mürekkep harcar ve atık pedi doldurur.")
        },
        confirmButton = { TextButton(onClick = vm::dismissCleanWarning) { Text("Beklerim") } },
        dismissButton = { TextButton(onClick = { vm.headClean(force = true) }) { Text("Yine de temizle") } },
    )
}

@Composable
private fun MaintenanceCard(
    icon: ImageVector, title: String, body: String, action: String, onAction: () -> Unit,
    /** Açıklamanın altında gösterilecek ek içerik (ör. örnek desen) */
    extra: (@Composable () -> Unit)? = null,
) {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            extra?.invoke()
            FilledTonalButton(onClick = onAction) { Text(action) }
        }
    }
}

// ------------------------------------------------------------------ Elle çift taraflı

@Composable
private fun DuplexDialogs(state: UiState, vm: MainViewModel) {
    when (val d = state.duplex) {
        is DuplexStep.Flip -> AlertDialog(
            onDismissRequest = {},
            icon = { Icon(Icons.Outlined.FlipToBack, null) },
            title = { Text("Kağıtları çevir") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlipIllustration()
                    Text("1. Yazıcı ön yüzleri basmayı bitirene kadar bekle.")
                    Text("2. Çıkan kağıtları sırasını bozmadan topla.")
                    Text("3. Destenin tamamını yan kenarından (kitap sayfası çevirir gibi) çevir: basılı yüzler arkaya baksın.")
                    Text("4. Desteyi ilk koyduğun gibi arka tepsiye koy: sayfaların üst kenarı aşağıda, yazıcının içine doğru.")
                    if (d.calibration) Text(
                        "Bu bir deneme: sonuç ters çıkarsa sorun değil, uygulama ayarını düzeltecek.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { Button(onClick = vm::printBacks) { Text("Arka yüzleri bas") } },
            dismissButton = { TextButton(onClick = vm::abandonDuplex) { Text("Vazgeç") } },
        )
        DuplexStep.Calibrate -> {
            var orderOk by remember { mutableStateOf<Boolean?>(null) }
            var uprightOk by remember { mutableStateOf<Boolean?>(null) }
            AlertDialog(
                onDismissRequest = {},
                icon = { Icon(Icons.Outlined.FlipToBack, null) },
                title = { Text("Deneme nasıl çıktı?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("1 yazan kağıdın arkasında 2 mi yazıyor?")
                        Segmented(listOf("Evet", "Hayır, 4 yazıyor"), when (orderOk) { true -> 0; false -> 1; null -> -1 }) { orderOk = it == 0 }
                        Text("Kağıdı yan kenarından çevirince arka yüzdeki ok da yukarıyı gösteriyor mu?")
                        Segmented(listOf("Evet", "Hayır, ters"), when (uprightOk) { true -> 0; false -> 1; null -> -1 }) { uprightOk = it == 0 }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { vm.finishCalibration(orderOk == true, uprightOk == true) },
                        enabled = orderOk != null && uprightOk != null,
                    ) { Text("Kaydet") }
                },
                dismissButton = { TextButton(onClick = vm::abandonDuplex) { Text("Sonra") } },
            )
        }
        else -> {}
    }
}

// ------------------------------------------------------------------ Açıklayıcı çizimler

/** Elle çift taraflı: destenin nasıl çevrilip tepsiye konacağı */
@Composable
private fun FlipIllustration() {
    val ink = MaterialTheme.colorScheme.onSurface
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
            PaperSketch(printed = true, ink = ink, accent = accent)
            Spacer(Modifier.height(4.dp))
            Text("Çıkan deste:\nbasılı yüz üstte", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
        }
        Icon(Icons.Outlined.SwapHoriz, "çevir", tint = accent, modifier = Modifier.size(32.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
            PaperSketch(printed = false, ink = ink, accent = accent)
            Spacer(Modifier.height(4.dp))
            Text("Yan kenarından çevir,\nüst kenar tepsiye", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun PaperSketch(printed: Boolean, ink: Color, accent: Color) {
    Canvas(Modifier.size(width = 60.dp, height = 80.dp)) {
        val w = size.width
        val h = size.height
        drawRect(Color.White)
        drawRect(ink.copy(alpha = 0.6f), style = Stroke(1.dp.toPx()))
        if (printed) {
            // Yukarıyı gösteren ok + yazı satırları
            drawPath(Path().apply { moveTo(w / 2, h * 0.08f); lineTo(w * 0.7f, h * 0.27f); lineTo(w * 0.3f, h * 0.27f); close() }, accent)
            for (i in 0 until 5) {
                val y = h * (0.40f + i * 0.11f)
                drawLine(Color.Gray, Offset(w * 0.15f, y), Offset(w * (if (i == 4) 0.6f else 0.85f), y), strokeWidth = 2.dp.toPx())
            }
        } else {
            // Boş yüz üstte; sayfanın üst kenarı artık aşağıda, yazıcıya o taraf girer
            drawLine(accent, Offset(w / 2, h * 0.35f), Offset(w / 2, h * 0.76f), strokeWidth = 3.dp.toPx())
            drawPath(Path().apply { moveTo(w / 2, h * 0.93f); lineTo(w * 0.7f, h * 0.73f); lineTo(w * 0.3f, h * 0.73f); close() }, accent)
        }
    }
}

/** Nozul kontrolü: sağlam ve tıkalı desen örneği yan yana */
@Composable
private fun NozzleSample() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            NozzlePattern(broken = false, modifier = Modifier.fillMaxWidth().height(56.dp))
            Text("Sağlam: tüm çizgiler tam", style = MaterialTheme.typography.labelSmall)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            NozzlePattern(broken = true, modifier = Modifier.fillMaxWidth().height(56.dp))
            Text("Tıkalı: eksik / kopuk çizgi", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun NozzlePattern(broken: Boolean, modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(6.dp)).background(Color.White)) {
        val colors = listOf(Color(0xFF1A1A1A), Color(0xFF00A3E0), Color(0xFFE0007A), Color(0xFFF2C200))
        val pad = 4.dp.toPx()
        val groupW = (size.width - pad * 2) / colors.size
        val steps = 8
        val stepH = (size.height - pad * 2) / steps
        val segW = (groupW - pad) / steps * 1.8f
        colors.forEachIndexed { g, col ->
            for (i in 0 until steps) {
                // Tıkalı örnekte macentada iki, siyahta bir basamak eksik
                if (broken && ((g == 2 && (i == 2 || i == 5)) || (g == 0 && i == 6))) continue
                val x = pad + g * groupW + i * (groupW - pad - segW) / (steps - 1)
                val y = pad + i * stepH + stepH / 2
                drawLine(col, Offset(x, y), Offset(x + segW, y), strokeWidth = 2.dp.toPx())
            }
        }
    }
}