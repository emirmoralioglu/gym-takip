package com.emir.gym.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.emir.gym.GymViewModel
import com.emir.gym.R
import com.emir.gym.data.BodyMeasurement
import com.emir.gym.data.BodyPhoto
import com.emir.gym.data.BodyWeight
import com.emir.gym.photos.BodyPhotoLogic
import com.emir.gym.photos.PhotoBitmaps
import com.emir.gym.ui.components.AppCard
import com.emir.gym.ui.components.ChipRow
import com.emir.gym.ui.components.EmptyState
import com.emir.gym.ui.components.PrimaryButton
import com.emir.gym.ui.components.SecondaryButton
import com.emir.gym.ui.components.SectionHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

private const val PAGE = 60
private const val NONE = -1L

/** Ilerleme > Vucut > Fotograflar: zaman cizgisi, goruntuleyici, duzenle/sil, karsilastir. */
@Composable
fun PhotosSection(vm: GymViewModel) {
    val photos by vm.bodyPhotos.collectAsState()
    val weights by vm.bodyWeights.collectAsState()
    val measurements by vm.measurements.collectAsState()
    val context = LocalContext.current

    var filter by rememberSaveable { mutableIntStateOf(0) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var viewingId by rememberSaveable { mutableLongStateOf(NONE) }
    var editingId by rememberSaveable { mutableLongStateOf(NONE) }
    var deletingId by rememberSaveable { mutableLongStateOf(NONE) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    var pickA by rememberSaveable { mutableLongStateOf(NONE) }
    var pickB by rememberSaveable { mutableLongStateOf(NONE) }

    // Ekleme formu durumu (kamera/galeri sonucu ekran donse de korunur).
    var addOpen by rememberSaveable { mutableStateOf(false) }
    var srcUri by rememberSaveable { mutableStateOf<String?>(null) }
    var tempPath by rememberSaveable { mutableStateOf<String?>(null) }
    var camPath by rememberSaveable { mutableStateOf<String?>(null) }

    fun discardTemp() { tempPath?.let { File(it).delete() }; tempPath = null; camPath = null; srcUri = null }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val p = camPath
        if (p != null) {
            val f = File(p)
            if (ok && f.isFile) { tempPath?.let { old -> if (old != p) File(old).delete() }; tempPath = p; srcUri = Uri.fromFile(f).toString() }
            else { f.delete(); camPath = null }
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) { tempPath?.let { File(it).delete() }; tempPath = null; camPath = null; srcUri = u.toString() }
    }
    val cameraFailed = stringResource(R.string.photos_camera_failed)
    val galleryFailed = stringResource(R.string.photos_gallery_failed)
    fun launchCamera() {
        try {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "body_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
            camPath = f.absolutePath
            camera.launch(uri)
        } catch (e: Exception) { camPath = null; vm.notify(cameraFailed) }
    }
    fun launchGallery() {
        try { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } catch (e: Exception) { vm.notify(galleryFailed) }
    }

    val angleKeys = BodyPhotoLogic.ANGLES
    val filterLabels = listOf(stringResource(R.string.photos_filter_all)) + angleKeys.map { angleLabel(it) }
    val filterIdx = filter.coerceIn(0, angleKeys.size)
    val filtered = remember(photos, filterIdx) { BodyPhotoLogic.filter(photos, if (filterIdx == 0) null else angleKeys[filterIdx - 1]) }
    val months = remember(filtered) { BodyPhotoLogic.groupByMonth(filtered) }

    fun exitCompare() { comparing = false; pickA = NONE; pickB = NONE }
    BackHandler(enabled = comparing) { exitCompare() }

    SectionHeader(stringResource(R.string.photos_title))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PrimaryButton(stringResource(R.string.photos_add), onClick = { addOpen = true }, modifier = Modifier.weight(1f))
        if (photos.size >= 2) {
            SecondaryButton(
                stringResource(if (comparing) R.string.photos_compare_cancel else R.string.photos_compare),
                onClick = { if (comparing) exitCompare() else comparing = true },
                modifier = Modifier.weight(1f),
            )
        }
    }
    if (comparing) {
        val n = (if (pickA != NONE) 1 else 0) + (if (pickB != NONE) 1 else 0)
        Text(stringResource(R.string.photos_compare_hint, n), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }

    if (photos.isEmpty()) {
        EmptyState(
            title = stringResource(R.string.photos_empty_title),
            message = stringResource(R.string.photos_empty_msg),
            icon = AssistantIcons.Photo,
        )
    } else {
        ChipRow(filterLabels, selectedIndex = filterIdx, onSelect = { filter = it; shown = PAGE })
        if (filtered.isEmpty()) {
            Text(stringResource(R.string.photos_empty_filter), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        var budget = shown
        for (month in months) {
            if (budget <= 0) break
            val part = month.photos.take(budget)
            budget -= part.size
            Text(month.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 4.dp))
            part.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { p ->
                        PhotoThumb(
                            vm, p, selected = p.id == pickA || p.id == pickB, modifier = Modifier.weight(1f),
                            onClick = {
                                if (comparing) {
                                    when {
                                        p.id == pickA -> pickA = NONE
                                        p.id == pickB -> pickB = NONE
                                        pickA == NONE -> pickA = p.id
                                        pickB == NONE -> pickB = p.id
                                    }
                                } else viewingId = p.id
                            },
                        )
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (filtered.size > shown) {
            SecondaryButton(stringResource(R.string.photos_more, filtered.size - shown), onClick = { shown += PAGE }, modifier = Modifier.fillMaxWidth())
        }
        Text(stringResource(R.string.photos_empty_msg), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    // Goruntuleyici
    val viewing = photos.firstOrNull { it.id == viewingId }
    if (viewing != null && editingId == NONE && deletingId == NONE) {
        PhotoViewer(
            vm, viewing, weights, measurements,
            onClose = { viewingId = NONE },
            onEdit = { editingId = viewing.id },
            onDelete = { deletingId = viewing.id },
        )
    }
    photos.firstOrNull { it.id == editingId }?.let { p ->
        PhotoMetaDialog(
            title = stringResource(R.string.photos_form_edit_title), initial = p, sourceReady = true, saving = false,
            onPickCamera = {}, onPickGallery = {}, showSource = false,
            onDismiss = { editingId = NONE },
            onSave = { angle, day, note -> if (vm.updateBodyPhoto(p.id, angle, day, note)) { editingId = NONE; vm.notify(context.getString(R.string.photos_updated)) } },
        )
    }
    photos.firstOrNull { it.id == deletingId }?.let { p ->
        ConfirmDialog(
            title = stringResource(R.string.photos_delete_title),
            text = stringResource(R.string.photos_delete_text),
            confirmLabel = stringResource(R.string.screens_delete),
            onConfirm = { deletingId = NONE; viewingId = NONE; vm.deleteBodyPhoto(p) },
            onDismiss = { deletingId = NONE },
        )
    }

    // Karsilastirma
    val a = photos.firstOrNull { it.id == pickA }
    val b = photos.firstOrNull { it.id == pickB }
    if (comparing && a != null && b != null) {
        CompareScreen(vm, a, b, weights, measurements, onClose = { pickA = NONE; pickB = NONE })
    }

    // Ekleme formu
    if (addOpen) {
        var saving by remember { mutableStateOf(false) }
        PhotoMetaDialog(
            title = stringResource(R.string.photos_form_add_title), initial = null, sourceReady = srcUri != null, saving = saving,
            onPickCamera = ::launchCamera, onPickGallery = ::launchGallery, showSource = true,
            onDismiss = { if (!saving) { discardTemp(); addOpen = false } },
            onSave = { angle, day, note ->
                val u = srcUri
                if (u != null && !saving) {
                    saving = true
                    vm.addBodyPhoto(Uri.parse(u), angle, day, note) { ok ->
                        saving = false
                        if (ok) { discardTemp(); addOpen = false; vm.notify(context.getString(R.string.photos_added)) }
                    }
                }
            },
        )
    }
}

@Composable
private fun angleLabel(angle: String): String = stringResource(
    when (angle) {
        "FRONT" -> R.string.photos_angle_front
        "SIDE" -> R.string.photos_angle_side
        "BACK" -> R.string.photos_angle_back
        else -> R.string.photos_angle_other
    }
)

private val PhotoDateFmt = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yy")

@Composable
private fun PhotoThumb(vm: GymViewModel, p: BodyPhoto, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, p.thumbName) {
        value = withContext(Dispatchers.IO) { vm.bodyPhotoFile(p.thumbName)?.let { PhotoBitmaps.load(it, 400) } }
    }
    val date = LocalDate.ofEpochDay(p.epochDay).format(PhotoDateFmt)
    val angle = angleLabel(p.angle)
    val desc = stringResource(R.string.photos_thumb_desc, date, angle)
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
    Box(
        modifier
            .aspectRatio(0.75f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .semantics { contentDescription = desc }
            .clickable(onClick = onClick),
    ) {
        bmp?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Text(
            "$date · $angle",
            Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0xCC000000)).padding(horizontal = 6.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ZoomableImage(bmp: Bitmap?, modifier: Modifier = Modifier) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    fun clamp(o: Offset, s: Float): Offset {
        val mx = size.width * (s - 1f) / 2f
        val my = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }
    Box(
        modifier
            .background(Color.Black)
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f })
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 5f)
                    offset = if (scale > 1f) clamp(offset + pan, scale) else Offset.Zero
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(
                bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            )
        } else {
            Text(stringResource(R.string.photos_missing), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun fullBitmap(vm: GymViewModel, p: BodyPhoto): Bitmap? {
    val bmp by produceState<Bitmap?>(null, p.fileName) {
        value = withContext(Dispatchers.IO) { vm.bodyPhotoFile(p.fileName)?.let { PhotoBitmaps.decode(it, 1600) } }
    }
    return bmp
}

@Composable
private fun PhotoViewer(
    vm: GymViewModel, p: BodyPhoto, weights: List<BodyWeight>, measurements: List<BodyMeasurement>,
    onClose: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
) {
    val bmp = fullBitmap(vm, p)
    val date = LocalDate.ofEpochDay(p.epochDay).format(DateFmt)
    val head = listOf(date, angleLabel(p.angle), p.note).filter { it.isNotBlank() }.joinToString(" · ")
    val line = remember(p, weights, measurements) {
        BodyPhotoLogic.measureLine(BodyPhotoLogic.nearestWeight(weights, p.epochDay)?.kg, BodyPhotoLogic.nearestWaist(measurements, p.epochDay))
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChatIconButton(AssistantIcons.Back, stringResource(R.string.photos_close), onClick = onClose)
                    Text(date, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                }
                ZoomableImage(bmp, Modifier.weight(1f).fillMaxWidth())
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(head, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    line?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface) }
                    Text(stringResource(R.string.photos_zoom_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SecondaryButton(stringResource(R.string.photos_edit), onClick = onEdit, modifier = Modifier.weight(1f))
                        SecondaryButton(stringResource(R.string.screens_delete), onClick = onDelete, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CompareScreen(
    vm: GymViewModel, x: BodyPhoto, y: BodyPhoto, weights: List<BodyWeight>, measurements: List<BodyMeasurement>, onClose: () -> Unit,
) {
    val (left, right) = if (x.epochDay <= y.epochDay) x to y else y to x
    val diff = remember(left, right, weights, measurements) { BodyPhotoLogic.diffText(left, right, weights, measurements) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChatIconButton(AssistantIcons.Back, stringResource(R.string.photos_close), onClick = onClose)
                    Text(stringResource(R.string.photos_compare_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                }
                Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(left, right).forEach { p ->
                        Column(Modifier.weight(1f).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ZoomableImage(fullBitmap(vm, p), Modifier.weight(1f).fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)))
                            Text(
                                LocalDate.ofEpochDay(p.epochDay).format(DateFmt) + " · " + angleLabel(p.angle),
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(diff, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    if (BodyPhotoLogic.anglesDiffer(left, right)) {
                        Text(stringResource(R.string.photos_different_angles), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

/** Ekleme ve duzenleme formu: (kaynak), aci, tarih, not. */
@Composable
private fun PhotoMetaDialog(
    title: String, initial: BodyPhoto?, sourceReady: Boolean, saving: Boolean, showSource: Boolean,
    onPickCamera: () -> Unit, onPickGallery: () -> Unit,
    onDismiss: () -> Unit, onSave: (angle: String, epochDay: Long, note: String) -> Unit,
) {
    val today = LocalDate.now().toEpochDay()
    var angleIdx by rememberSaveable { mutableIntStateOf(initial?.let { BodyPhotoLogic.ANGLES.indexOf(it.angle).coerceAtLeast(0) } ?: 0) }
    var day by rememberSaveable { mutableLongStateOf(initial?.epochDay ?: today) }
    var note by rememberSaveable { mutableStateOf(initial?.note.orEmpty()) }
    var pickDate by remember { mutableStateOf(false) }
    val labels = BodyPhotoLogic.ANGLES.map { angleLabel(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (showSource) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton(stringResource(R.string.photos_source_camera), onClick = onPickCamera, modifier = Modifier.weight(1f), enabled = !saving)
                        SecondaryButton(stringResource(R.string.photos_source_gallery), onClick = onPickGallery, modifier = Modifier.weight(1f), enabled = !saving)
                    }
                    Text(
                        stringResource(if (sourceReady) R.string.photos_selected else R.string.photos_not_selected),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (sourceReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(R.string.photos_angle_label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipRow(labels, selectedIndex = angleIdx, onSelect = { angleIdx = it })
                SecondaryButton(
                    stringResource(R.string.body_date_field) + ": " + LocalDate.ofEpochDay(day).format(DateFmt),
                    onClick = { pickDate = true }, modifier = Modifier.fillMaxWidth(),
                )
                GymField(note, { note = it.take(BodyPhotoLogic.MAX_NOTE) }, stringResource(R.string.photos_note_field), singleLine = true)
                if (saving) Text(stringResource(R.string.photos_saving), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                enabled = sourceReady && !saving,
                onClick = { onSave(BodyPhotoLogic.ANGLES[angleIdx], day, note) },
            ) { Text(stringResource(R.string.screens_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (pickDate) DatePickerBody(day, today, onPick = { day = it; pickDate = false }, onDismiss = { pickDate = false })
}
