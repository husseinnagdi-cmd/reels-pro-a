package com.reelspro.ai.ui.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reelspro.ai.R
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.CheckId
import com.reelspro.core.Formatting
import com.reelspro.core.ReelCheck

/** Reel check (rules, not a prediction) and title/hashtag ideas from what is said in the reel. */
@Composable
fun AssistPanel(vm: EditorViewModel, ui: EditorUiState) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label(stringResource(R.string.assist_title))
        Hint(stringResource(R.string.assist_hint))
        if (ui.reviewBusy) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.assist_working))
            }
        } else {
            Button(onClick = vm::reviewReel) {
                Text(stringResource(if (ui.review == null) R.string.assist_run else R.string.assist_again))
            }
        }
        val review = ui.review ?: return@Column
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${review.score}", fontSize = 40.sp, fontWeight = FontWeight.Black,
                color = if (review.score >= 75) RpColors.Electric else if (review.score >= 50) RpColors.Magenta else RpColors.Error)
            Column(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.assist_out_of))
                LinearProgressIndicator(progress = { review.score / 100f }, modifier = Modifier.fillMaxWidth())
            }
        }
        review.checks.forEach { CheckRow(it) }
        if (ui.titleIdeas.isEmpty() && ui.hashtagIdeas.isEmpty()) {
            Hint(stringResource(R.string.assist_no_words))
        } else {
            Label(stringResource(R.string.assist_ideas))
            Hint(stringResource(R.string.assist_ideas_hint))
            ui.titleIdeas.forEach { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t, Modifier.weight(1f))
                    TextButton(onClick = { copy(context, t) }) { Text(stringResource(R.string.assist_copy)) }
                }
            }
            if (ui.hashtagIdeas.isNotEmpty()) {
                val tags = ui.hashtagIdeas.joinToString(" ")
                Text(tags, color = RpColors.Electric)
                OutlinedButton(onClick = { copy(context, tags) }) { Text(stringResource(R.string.assist_copy_tags)) }
            }
        }
    }
}

@Composable
private fun CheckRow(c: ReelCheck) {
    val text = when (c.id) {
        CheckId.LENGTH -> if (c.passed) stringResource(R.string.check_length_ok, Formatting.time(c.value))
            else stringResource(R.string.check_length_tip, Formatting.time(c.value))
        CheckId.VERTICAL -> stringResource(if (c.passed) R.string.check_vertical_ok else R.string.check_vertical_tip)
        CheckId.HOOK -> stringResource(if (c.passed) R.string.check_hook_ok else R.string.check_hook_tip)
        CheckId.CAPTIONS -> stringResource(if (c.passed) R.string.check_captions_ok else R.string.check_captions_tip)
        CheckId.PACING -> if (c.passed) stringResource(R.string.check_pacing_ok, Formatting.time(c.value))
            else stringResource(R.string.check_pacing_tip, Formatting.time(c.value))
        CheckId.SOUND -> stringResource(if (c.passed) R.string.check_sound_ok else R.string.check_sound_tip)
        CheckId.DEAD_AIR -> if (c.passed) stringResource(R.string.check_pauses_ok, c.value.toInt())
            else stringResource(R.string.check_pauses_tip, c.value.toInt())
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(
            if (c.passed) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, contentDescription = null,
            tint = if (c.passed) RpColors.Electric else RpColors.Magenta, modifier = Modifier.size(20.dp),
        )
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text("${c.points}/${c.max}", color = RpColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("text", text))
    Toast.makeText(context, R.string.assist_copied, Toast.LENGTH_SHORT).show()
}
