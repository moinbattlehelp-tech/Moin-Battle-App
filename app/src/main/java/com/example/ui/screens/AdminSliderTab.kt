package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.data.model.SliderBanner
import com.example.data.model.SliderImageUrlValidator
import com.example.ui.components.GamingCard
import com.example.ui.components.ShimmerBlock
import com.example.ui.components.rememberGamingShimmerBrush
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
fun AdminSliderManagementTab(
    sliders: List<SliderBanner>,
    onUploadAndSaveSlider: (
        sliderId: String?,
        imageBytes: ByteArray?,
        existingImageUrl: String,
        title: String,
        subtitle: String,
        isActive: Boolean,
        sortOrder: Int,
        onResult: (Boolean, String) -> Unit
    ) -> Unit,
    onToggleSliderActive: (SliderBanner) -> Unit,
    onDeleteSlider: (String) -> Unit
) {
    var showEditorDialog by remember { mutableStateOf(false) }
    var editingSlider by remember { mutableStateOf<SliderBanner?>(null) }
    var sliderToDelete by remember { mutableStateOf<SliderBanner?>(null) }

    val activeCount = remember(sliders) { sliders.count { it.isActive } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_slider_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GamingCard(
                borderColor = NeonGreen.copy(alpha = 0.45f),
                backgroundColor = CardSurface
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "HOME SLIDERS / BANNERS",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black,
                            color = TextPrimary,
                            letterSpacing = 0.8.sp
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = SliderImageUrlValidator.RECOMMENDED_SIZE_LABEL,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = ElectricCyan,
                            modifier = Modifier.testTag("admin_slider_recommended_size")
                        )
                        Text(
                            text = "$activeCount Active / ${sliders.size} Total • Synced realtime to User App",
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            editingSlider = null
                            showEditorDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonGreen,
                            contentColor = ObsidianBg
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("admin_add_slider_button")
                    ) {
                        Icon(Icons.Default.AddPhotoAlternate, contentDescription = "Upload Slider", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Upload", fontWeight = FontWeight.Black, fontSize = 12.sp)
                    }
                }
            }
        }

        if (sliders.isEmpty()) {
            item {
                GamingCard(borderColor = CardBorder, backgroundColor = CardSurface) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "No sliders uploaded yet",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Upload a 16:9 banner to display it automatically on the User App Home screen.",
                            color = TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        } else {
            items(sliders, key = { it.id }) { slider ->
                AdminSliderRowCard(
                    slider = slider,
                    onToggleActive = { onToggleSliderActive(slider) },
                    onEdit = {
                        editingSlider = slider
                        showEditorDialog = true
                    },
                    onDelete = { sliderToDelete = slider }
                )
            }
        }
    }

    if (showEditorDialog) {
        val nextSortOrder = remember(sliders, editingSlider) {
            editingSlider?.sortOrder ?: ((sliders.maxOfOrNull { it.sortOrder } ?: 0) + 1)
        }
        AdminSliderEditorDialog(
            initialSlider = editingSlider,
            defaultSortOrder = nextSortOrder,
            onDismiss = {
                showEditorDialog = false
                editingSlider = null
            },
            onUploadAndSave = onUploadAndSaveSlider
        )
    }

    sliderToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { sliderToDelete = null },
            containerColor = CardSurface,
            title = {
                Text("Delete Slider?", color = TextPrimary, fontWeight = FontWeight.Black)
            },
            text = {
                Text(
                    text = "Remove \"${target.title.ifBlank { "Slider #${target.sortOrder}" }}\" from Firestore and Firebase Storage?",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSlider(target.id)
                        sliderToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed, contentColor = Color.White)
                ) {
                    Text("Delete", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { sliderToDelete = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun AdminSliderRowCard(
    slider: SliderBanner,
    onToggleActive: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val imageRequest = remember(slider.id, slider.imageUrl, slider.updatedAtMillis) {
        val cacheKey = "${slider.id}_${slider.imageUrl}_${slider.updatedAtMillis}"
        ImageRequest.Builder(context)
            .data(slider.imageUrl)
            .memoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .crossfade(true)
            .build()
    }

    GamingCard(
        borderColor = if (slider.isActive) NeonGreen.copy(alpha = 0.5f) else CardBorder,
        backgroundColor = CardSurface
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Strict 16:9 preview frame
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DarkSurface)
                    .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
            ) {
                SubcomposeAsyncImage(
                    model = imageRequest,
                    contentDescription = slider.title.ifBlank { "Slider Banner" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    loading = {
                        ShimmerBlock(brush = rememberGamingShimmerBrush(), cornerRadius = 0.dp, modifier = Modifier.fillMaxSize())
                    },
                    error = {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.BrokenImage, contentDescription = "Invalid image", tint = CrimsonRed)
                        }
                    }
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = if (slider.isActive) NeonGreen else CrimsonRed,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (slider.isActive) "ACTIVE" else "INACTIVE",
                            color = if (slider.isActive) ObsidianBg else Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Surface(
                        color = ObsidianBg.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "Order #${slider.sortOrder}",
                            color = ElectricCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = slider.title.ifBlank { "(No Title)" },
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (slider.subtitle.isNotBlank()) {
                        Text(
                            text = slider.subtitle,
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Switch(
                    checked = slider.isActive,
                    onCheckedChange = { onToggleActive() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = ObsidianBg,
                        checkedTrackColor = NeonGreen
                    )
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onEdit,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ElectricCyan),
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit Slider", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Edit", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onDelete,
                    border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed),
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete Slider", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun AdminSliderEditorDialog(
    initialSlider: SliderBanner?,
    defaultSortOrder: Int,
    onDismiss: () -> Unit,
    onUploadAndSave: (
        sliderId: String?,
        imageBytes: ByteArray?,
        existingImageUrl: String,
        title: String,
        subtitle: String,
        isActive: Boolean,
        sortOrder: Int,
        onResult: (Boolean, String) -> Unit
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var title by remember { mutableStateOf(initialSlider?.title ?: "") }
    var subtitle by remember { mutableStateOf(initialSlider?.subtitle ?: "") }
    var sortOrderText by remember { mutableStateOf(defaultSortOrder.toString()) }
    var isActive by remember { mutableStateOf(initialSlider?.isActive ?: true) }
    var selectedImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var selectedPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isUploading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val existingImageUrl = initialSlider?.imageUrl.orEmpty()

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        errorMessage = null
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                try {
                    val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext null
                    val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                        ?: return@withContext null
                    val maxWidth = 1920
                    val scaled = if (bmp.width > maxWidth) {
                        val targetHeight = ((bmp.height.toFloat() / bmp.width.toFloat()) * maxWidth).toInt().coerceAtLeast(1)
                        Bitmap.createScaledBitmap(bmp, maxWidth, targetHeight, true)
                    } else {
                        bmp
                    }
                    val baos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 88, baos)
                    scaled to baos.toByteArray()
                } catch (_: Throwable) {
                    null
                }
            }
            if (decoded != null) {
                selectedPreviewBitmap = decoded.first
                selectedImageBytes = decoded.second
            } else {
                errorMessage = "Could not read selected image. Please choose another JPG/PNG image."
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isUploading) onDismiss() },
        containerColor = CardSurface,
        title = {
            Column {
                Text(
                    text = if (initialSlider == null) "Upload New Slider" else "Edit Slider",
                    color = TextPrimary,
                    fontWeight = FontWeight.Black,
                    fontSize = 18.sp
                )
                Text(
                    text = SliderImageUrlValidator.RECOMMENDED_SIZE_LABEL,
                    color = ElectricCyan,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 16:9 Live Preview Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DarkSurface)
                        .border(1.dp, NeonGreen.copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        selectedPreviewBitmap != null -> {
                            Image(
                                bitmap = selectedPreviewBitmap!!.asImageBitmap(),
                                contentDescription = "Selected Slider Preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        SliderImageUrlValidator.isValidRemoteImageUrl(existingImageUrl) -> {
                            SubcomposeAsyncImage(
                                model = existingImageUrl,
                                contentDescription = "Current Slider Preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        else -> {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.Image, contentDescription = null, tint = TextMuted, modifier = Modifier.size(32.dp))
                                Text(
                                    text = "16:9 Banner Preview",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = !isUploading,
                    border = BorderStroke(1.dp, ElectricCyan),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ElectricCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("admin_slider_pick_image_btn")
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (selectedImageBytes != null) "Change Selected Image" else "Choose 16:9 Image",
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(80) },
                    label = { Text("Title (Optional)") },
                    singleLine = true,
                    enabled = !isUploading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_slider_title_input")
                )

                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it.take(140) },
                    label = { Text("Subtitle (Optional)") },
                    singleLine = true,
                    enabled = !isUploading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_slider_subtitle_input")
                )

                OutlinedTextField(
                    value = sortOrderText,
                    onValueChange = { sortOrderText = it.filter { ch -> ch.isDigit() }.take(4) },
                    label = { Text("Sort Order (1, 2, 3...)") },
                    singleLine = true,
                    enabled = !isUploading,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_slider_sort_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Active on User App", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("Shows immediately in realtime", color = TextSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = isActive,
                        onCheckedChange = { isActive = it },
                        enabled = !isUploading,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = NeonGreen
                        )
                    )
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        color = CrimsonRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val sortOrder = sortOrderText.toIntOrNull() ?: defaultSortOrder
                    if (selectedImageBytes == null && !SliderImageUrlValidator.isValidRemoteImageUrl(existingImageUrl)) {
                        errorMessage = "Please select a 16:9 banner image to upload."
                        return@Button
                    }
                    isUploading = true
                    errorMessage = null
                    onUploadAndSave(
                        initialSlider?.id,
                        selectedImageBytes,
                        existingImageUrl,
                        title,
                        subtitle,
                        isActive,
                        sortOrder
                    ) { ok, msg ->
                        isUploading = false
                        if (ok) {
                            onDismiss()
                        } else {
                            errorMessage = msg
                        }
                    }
                },
                enabled = !isUploading,
                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = ObsidianBg),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("admin_slider_save_btn")
            ) {
                if (isUploading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = ObsidianBg,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Uploading...", fontWeight = FontWeight.Bold)
                } else {
                    Text("Save Slider", fontWeight = FontWeight.Black)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isUploading) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}
