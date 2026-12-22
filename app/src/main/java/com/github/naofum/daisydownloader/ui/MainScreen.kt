package com.github.naofum.daisydownloader.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.naofum.daisydownloader.ConversionRequest
import com.github.naofum.daisydownloader.ConversionResult
import com.github.naofum.daisydownloader.ConversionState
import com.github.naofum.daisydownloader.EpubFormat
import com.github.naofum.daisydownloader.MainViewModel
import com.github.naofum.daisydownloader.R

@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onOpenReader: (Uri) -> Unit,
    onShareEpub: (Uri, String) -> Unit,
) {
    val jobState by viewModel.jobState.collectAsStateWithLifecycle()
    val setup by viewModel.setup.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        val action = pendingAction
        pendingAction = null
        action?.invoke()
    }

    // Android 13 以上では通知権限を要求する（拒否されても処理自体は続行する）
    fun runWithNotificationPermission(action: () -> Unit) {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingAction = action
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        when (val state = jobState) {
            is ConversionState.Scanning,
            is ConversionState.Downloading,
            is ConversionState.Building,
            is ConversionState.Saving,
            -> RunningScreen(
                state = state,
                onCancel = { viewModel.onCancelConfirmed() },
            )

            is ConversionState.Completed -> ResultScreen(
                result = state.result,
                onOpenReader = onOpenReader,
                onShare = onShareEpub,
                onConvertAnother = { viewModel.onConvertAnother() },
            )

            else -> {
                if (setup.showOptions) {
                    OptionsScreen(
                        setup = setup,
                        awaiting = (state as? ConversionState.AwaitingAudioDecision)?.request,
                        errorMessage = (state as? ConversionState.Failed)?.message,
                        onFormatSelected = { viewModel.onFormatSelected(it) },
                        onDepthSelected = { viewModel.onDepthSelected(it) },
                        onStart = { runWithNotificationPermission { viewModel.onStartConversion() } },
                        onCreateTextOnly = { runWithNotificationPermission { viewModel.onCreateTextOnly() } },
                        onBackToOptions = { viewModel.onBackToOptions() },
                        onBackToUrl = { viewModel.onBackToUrl() },
                    )
                } else {
                    UrlInputScreen(
                        setup = setup,
                        onUrlChanged = { viewModel.onUrlChanged(it) },
                        onNext = { viewModel.onNextFromUrl() },
                    )
                }
            }
        }
    }
}

// ----------------------------------------------------------------------
// URL 入力画面
// ----------------------------------------------------------------------

@Composable
private fun UrlInputScreen(
    setup: MainViewModel.SetupState,
    onUrlChanged: (String) -> Unit,
    onNext: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(
            text = stringResource(R.string.url_screen_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .focusRequester(focusRequester)
                .focusable()
                .semantics { heading() },
        )
        Text(
            text = stringResource(R.string.url_screen_description),
            style = MaterialTheme.typography.bodyLarge,
        )
        OutlinedTextField(
            value = setup.url,
            onValueChange = onUrlChanged,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.url_input_label)) },
            placeholder = { Text(stringResource(R.string.url_input_placeholder)) },
            isError = setup.urlError,
            supportingText = if (setup.urlError) {
                {
                    Text(
                        text = stringResource(R.string.url_invalid),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onNext() }),
            textStyle = MaterialTheme.typography.bodyLarge,
            maxLines = 3,
        )
        Button(
            onClick = {
                keyboard?.hide()
                onNext()
            },
            enabled = setup.url.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp),
        ) {
            Text(stringResource(R.string.next))
        }
    }
}

// ----------------------------------------------------------------------
// 変換設定画面
// ----------------------------------------------------------------------

@Composable
private fun OptionsScreen(
    setup: MainViewModel.SetupState,
    awaiting: ConversionRequest?,
    errorMessage: String?,
    onFormatSelected: (EpubFormat) -> Unit,
    onDepthSelected: (Int) -> Unit,
    onStart: () -> Unit,
    onCreateTextOnly: () -> Unit,
    onBackToOptions: () -> Unit,
    onBackToUrl: () -> Unit,
) {
    BackHandler {
        if (awaiting != null || errorMessage != null) onBackToOptions() else onBackToUrl()
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = stringResource(R.string.options_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .focusRequester(focusRequester)
                .focusable()
                .semantics { heading() },
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.options_target_url),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(text = setup.url, style = MaterialTheme.typography.bodyLarge)
        }
        HorizontalDivider()
        Text(
            text = stringResource(R.string.options_format_label),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FormatOption(
                title = stringResource(R.string.format_multimedia),
                description = stringResource(R.string.format_multimedia_desc),
                selected = setup.format == EpubFormat.MULTIMEDIA,
                onClick = { onFormatSelected(EpubFormat.MULTIMEDIA) },
            )
            FormatOption(
                title = stringResource(R.string.format_text_only),
                description = stringResource(R.string.format_text_only_desc),
                selected = setup.format == EpubFormat.TEXT_ONLY,
                onClick = { onFormatSelected(EpubFormat.TEXT_ONLY) },
            )
        }
        HorizontalDivider()
        Text(
            text = stringResource(R.string.options_depth_label),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        Column(modifier = Modifier.selectableGroup()) {
            for (depth in 0..3) {
                DepthOption(
                    label = stringResource(depthLabelRes(depth)),
                    selected = setup.depth == depth,
                    onClick = { onDepthSelected(depth) },
                )
            }
        }
        Text(
            text = stringResource(R.string.options_depth_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onStart,
            enabled = awaiting == null && errorMessage == null,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp),
        ) {
            Text(stringResource(R.string.start_conversion))
        }
    }

    if (awaiting != null) {
        AlertDialog(
            onDismissRequest = onBackToOptions,
            title = { Text(stringResource(R.string.no_audio_title)) },
            text = { Text(stringResource(R.string.no_audio_message, awaiting.depth)) },
            confirmButton = {
                TextButton(onClick = onCreateTextOnly) {
                    Text(stringResource(R.string.create_text_only))
                }
            },
            dismissButton = {
                TextButton(onClick = onBackToOptions) {
                    Text(stringResource(R.string.back_to_options))
                }
            },
        )
    }

    if (errorMessage != null) {
        AlertDialog(
            onDismissRequest = onBackToOptions,
            title = { Text(stringResource(R.string.error_title)) },
            text = { Text(errorMessage) },
            confirmButton = {
                TextButton(onClick = onBackToOptions) {
                    Text(stringResource(R.string.back_to_options))
                }
            },
        )
    }
}

@Composable
private fun FormatOption(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                Text(text = description, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun DepthOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
    }
}

private fun depthLabelRes(depth: Int): Int = when (depth) {
    0 -> R.string.depth_0
    1 -> R.string.depth_1
    2 -> R.string.depth_2
    else -> R.string.depth_3
}

// ----------------------------------------------------------------------
// 実行中画面
// ----------------------------------------------------------------------

@Composable
private fun RunningScreen(
    state: ConversionState,
    onCancel: () -> Unit,
) {
    var showCancelDialog by remember { mutableStateOf(false) }
    BackHandler { showCancelDialog = true }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    var determinate = false
    var fraction = 0f
    val phaseLabel: String
    val detailLabel: String
    when (state) {
        is ConversionState.Scanning -> {
            phaseLabel = stringResource(R.string.phase_scanning)
            detailLabel = stringResource(R.string.phase_scanning_detail, state.pagesScanned, state.audioFound)
        }
        is ConversionState.Downloading -> {
            phaseLabel = stringResource(R.string.phase_downloading)
            detailLabel = stringResource(R.string.phase_downloading_detail, state.completed, state.total)
            determinate = true
            fraction = state.fraction.coerceIn(0f, 1f)
        }
        is ConversionState.Building -> {
            phaseLabel = stringResource(R.string.phase_building)
            detailLabel = if (state.format == EpubFormat.MULTIMEDIA) {
                stringResource(R.string.format_multimedia)
            } else {
                stringResource(R.string.format_text_only)
            }
        }
        is ConversionState.Saving -> {
            phaseLabel = stringResource(R.string.phase_saving)
            detailLabel = ""
        }
        else -> {
            phaseLabel = ""
            detailLabel = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text(
            text = stringResource(R.string.progress_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .focusRequester(focusRequester)
                .focusable()
                .semantics { heading() },
        )
        // 段階が変わったときだけ読み上げられるよう、ライブリージョンは段階名にのみ付ける
        Text(
            text = phaseLabel,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (determinate) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp),
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp),
            )
        }
        if (detailLabel.isNotEmpty()) {
            Text(text = detailLabel, style = MaterialTheme.typography.bodyLarge)
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = { showCancelDialog = true },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp),
        ) {
            Text(stringResource(R.string.cancel))
        }
    }

    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            title = { Text(stringResource(R.string.cancel_confirm_title)) },
            text = { Text(stringResource(R.string.cancel_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCancelDialog = false
                        onCancel()
                    },
                ) {
                    Text(stringResource(R.string.cancel_confirm_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelDialog = false }) {
                    Text(stringResource(R.string.cancel_confirm_no))
                }
            },
        )
    }
}

// ----------------------------------------------------------------------
// 結果画面
// ----------------------------------------------------------------------

@Composable
private fun ResultScreen(
    result: ConversionResult,
    onOpenReader: (Uri) -> Unit,
    onShare: (Uri, String) -> Unit,
    onConvertAnother: () -> Unit,
) {
    BackHandler { onConvertAnother() }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val uri = remember(result.uri) { Uri.parse(result.uri) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.result_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .focusRequester(focusRequester)
                .focusable()
                .semantics { heading() },
        )
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.result_saved_to, result.location),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = stringResource(R.string.result_chapters, result.chapterCount),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (result.failedAudioCount > 0) {
                    Text(
                        text = stringResource(R.string.result_audio_failed, result.failedAudioCount),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (result.skippedPageCount > 0) {
                    Text(
                        text = stringResource(R.string.result_pages_skipped, result.skippedPageCount),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (result.warnings.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.result_warnings, result.warnings.size),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    for (warning in result.warnings.take(3)) {
                        Text(text = "・$warning", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { onOpenReader(uri) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp),
        ) {
            Text(stringResource(R.string.open_with_reader))
        }
        OutlinedButton(
            onClick = { onShare(uri, result.bookTitle) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp),
        ) {
            Text(stringResource(R.string.share_epub))
        }
        OutlinedButton(
            onClick = onConvertAnother,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp),
        ) {
            Text(stringResource(R.string.convert_another))
        }
    }
}
