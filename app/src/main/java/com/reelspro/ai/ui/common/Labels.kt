package com.reelspro.ai.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.reelspro.ai.R
import com.reelspro.core.AspectPreset

@Composable
fun aspectLabel(aspect: AspectPreset): String =
    if (aspect == AspectPreset.ORIGINAL) stringResource(R.string.ratio_original) else aspect.id

@Composable
fun aspectHint(aspect: AspectPreset): String = stringResource(
    when (aspect) {
        AspectPreset.ORIGINAL -> R.string.ratio_hint_original
        AspectPreset.PORTRAIT_9_16 -> R.string.ratio_hint_916
        AspectPreset.LANDSCAPE_16_9 -> R.string.ratio_hint_169
        AspectPreset.SQUARE_1_1 -> R.string.ratio_hint_11
        AspectPreset.PORTRAIT_4_5 -> R.string.ratio_hint_45
    }
)
