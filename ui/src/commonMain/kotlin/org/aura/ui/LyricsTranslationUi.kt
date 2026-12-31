package org.aura.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.LyricsTranslationLanguages
import org.aura.core.LyricsTranslationResult
import org.aura.core.TranslationOptions
import org.aura.core.TranslationProvider
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType

internal fun lyricsTranslationLanguageLabel(code: String?): String =
    if (code == null) "Off" else LyricsTranslationLanguages.label(code)

internal fun lyricsTranslationStatus(
    language: String?,
    translating: Boolean,
    translation: LyricsTranslationResult?,
): String? = when {
    language == null -> null
    translation is LyricsTranslationResult.PermissionRequired -> "Select a language to allow online translation on this device."
    translating -> "Translating lyrics…"
    translation is LyricsTranslationResult.SameLanguage ->
        "Lyrics are already in " +
            (LyricsTranslationLanguages.find(translation.language)?.name ?: translation.language) + "."
    translation is LyricsTranslationResult.RateLimited -> "Translation is paused briefly after a rate limit. Tap Retry shortly."
    translation is LyricsTranslationResult.ProviderError -> translation.message
    translation is LyricsTranslationResult.Unavailable -> "Translation unavailable. Check your connection."
    else -> null
}

@Composable
internal fun LyricsTranslationStatus(
    statusText: String?,
    canRetry: Boolean,
    onRetry: () -> Unit,
) {
    if (statusText == null) return
    val p = O
    Row(
        Modifier.padding(bottom = 7.dp, start = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            statusText,
            color = p.sub,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        if (canRetry) {
            Text(
                "Retry",
                color = p.limeInk,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(EdgePill)
                    .clickable(onClickLabel = "Retry translation", onClick = onRetry)
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
internal fun LyricsTranslateChip(
    language: String?,
    translating: Boolean,
    onClick: () -> Unit,
) {
    val p = O
    val active = language != null
    val label = when {
        translating -> "Translating…"
        language == null -> "Translate"
        else -> LyricsTranslationLanguages.label(language)
    }
    Row(
        Modifier
            .clip(EdgePill)
            .background(if (active) p.lime.copy(alpha = if (p.dark) 0.16f else 0.24f) else p.raised)
            .border(0.8.dp, if (active) p.limeInk.copy(alpha = 0.36f) else p.hairlineStrong, EdgePill)
            .clickable(onClickLabel = "Choose translation language", onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (translating) {
            CircularProgressIndicator(Modifier.size(13.dp), color = p.limeInk, strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
        } else {
            Symbol(Glyph.Lyrics, tint = if (active) p.limeInk else p.sub, size = 15.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            color = if (active) p.limeInk else p.ink,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 120.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricsLanguageSheet(
    current: String?,
    defaultLanguage: String,
    options: TranslationOptions,
    onSelect: (String?, TranslationOptions, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = O
    var query by remember { mutableStateOf("") }
    var provider by remember { mutableStateOf(options.provider) }
    var source by remember { mutableStateOf(options.source) }
    var choosingSource by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    val deepL = provider == TranslationProvider.DeepL
    val ready = !deepL || options.hasKey || token.isNotBlank()
    var pending by remember { mutableStateOf<String?>(null) }
    if (pending == "") {
        AlertDialog(onDismissRequest = { pending = null },
            title = { Text("DeepL key needed") },
            text = { Text("Enter a DeepL API Free key first, or choose Google to translate without a key.") },
            confirmButton = { TextButton({ pending = null }) { Text("OK") } })
    }
    pending?.takeIf { it.isNotBlank() }?.let { code ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Heading("Translate into " + LyricsTranslationLanguages.label(code) + "?", 21) },
            text = { Text(if (deepL) "When you view lyrics, DeepL receives the lyrics, language selection and your API key. Translations are cached locally. No automatic fallback to Google. Original only removes the saved key."
                else "When you view lyrics, including inline lyrics, Orphic sends the words and target language to Google Translate. For romanized lyrics, Google Input Tools may also receive the text and language. Translations are cached on this device. Choose Original only to stop.") },
            containerColor = p.sheetBg,
            dismissButton = { TextButton({ pending = null }) { Text("Cancel") } },
            confirmButton = { TextButton({ pending = null; onSelect(code, TranslationOptions(provider, source), token.trim()); onDismiss() }) { Text("Allow translation") } },
        )
    }
    val languages = remember(defaultLanguage) {
        val all = LyricsTranslationLanguages.all
        val preferred = all.firstOrNull { it.code.equals(defaultLanguage, ignoreCase = true) }
        if (preferred == null) all else listOf(preferred) + all.filterNot { it.code.equals(defaultLanguage, ignoreCase = true) }
    }
    val filtered = remember(query, languages) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) languages else languages.filter {
            it.name.lowercase().contains(q) ||
                it.nativeName.lowercase().contains(q) ||
                it.code.lowercase().contains(q)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Box(
            Modifier.fillMaxWidth().background(
                Brush.verticalGradient(
                    0f to p.lime.copy(alpha = if (p.dark) 0.08f else 0.06f),
                    0.35f to Color.Transparent,
                )
            )
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Gut).padding(bottom = 26.dp)) {
                Heading("Translate lyrics", 22, Modifier.padding(top = 10.dp, bottom = 4.dp))
                Text(
                    if (choosingSource) "Choose the original language. This applies to all songs until changed."
                    else if (deepL) "Choose a target language. DeepL needs your API Free key."
                    else "Choose a target language. Google needs no key.",
                    color = p.sub,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TranslationProvider.entries.forEach { option ->
                        FilterChip(selected = provider == option, onClick = { provider = option },
                            label = { Text(option.name) })
                        Spacer(Modifier.width(8.dp))
                    }
                    TextButton(onClick = { choosingSource = !choosingSource; query = "" }) {
                        Text(if (choosingSource) "Back" else "From " + if (source == "auto") "auto" else source)
                    }
                }
                if (deepL && !choosingSource) {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it.trim().take(256) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (options.hasKey) "Key saved · type to replace" else "DeepL API Free key") },
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(60) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Search languages", color = p.sub, fontSize = 14.sp) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.limeInk,
                        unfocusedBorderColor = p.hairlineStrong,
                        focusedTextColor = p.ink,
                        unfocusedTextColor = p.ink,
                        cursorColor = p.limeInk,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
                )
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(SegmentGap),
                ) {
                    if (query.isBlank()) {
                        LanguageRow(
                            title = if (choosingSource) "Auto-detect" else "Original only",
                            subtitle = if (choosingSource) "Detect for each song." else "Turn off and forget any stored API key.",
                            selected = if (choosingSource) source == "auto" else current == null,
                            pos = SegmentPos.First,
                            onClick = {
                                if (choosingSource) { source = "auto"; choosingSource = false }
                                else { onSelect(null, TranslationOptions(), ""); onDismiss() }
                            },
                        )
                    }
                    filtered.forEachIndexed { index, language ->
                        val pos = when {
                            filtered.size == 1 -> SegmentPos.Single
                            index == filtered.lastIndex -> SegmentPos.Last
                            index == 0 -> if (query.isBlank()) SegmentPos.Middle else SegmentPos.First
                            else -> SegmentPos.Middle
                        }
                        LanguageRow(
                            title = language.name,
                            subtitle = language.nativeName.takeIf { !it.equals(language.name, ignoreCase = true) },
                            selected = language.code.equals(if (choosingSource) source else current, ignoreCase = true),
                            pos = pos,
                            onClick = {
                                if (choosingSource) {
                                    source = language.code
                                    query = ""
                                    choosingSource = false
                                } else if (ready) pending = language.code
                                else pending = ""
                            },
                        )
                    }
                    if (filtered.isEmpty()) {
                        Box(Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(16.dp)) {
                            Text("No matching language", color = p.sub, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguageRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    pos: SegmentPos,
    onClick: () -> Unit,
) {
    val p = O
    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(target = 0.97f, onClick = onClick)
            .surfacePanel(pos, active = selected)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = p.ink,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (subtitle != null) {
                Text(subtitle, color = p.sub, fontSize = 12.sp, modifier = Modifier.padding(top = 1.dp))
            }
        }
        if (selected) Symbol(Glyph.Check, "Selected", p.limeInk, 19.dp)
    }
}
