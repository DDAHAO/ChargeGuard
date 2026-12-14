package com.chargeguard.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.chargeguard.ui.theme.Dimens
import com.chargeguard.ui.theme.LocalChargeGuardPalette

/**
 * 分组卡片（06 文档 §3 S2）：圆角 24、卡片底色、1dp hairline 描边，组内分隔线同色。
 * 不写分组标题（06 §3：分层靠留白与卡片，不靠标题）。
 */
@Composable
fun GroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalChargeGuardPalette.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.cardRadius),
        color = palette.card,
        border = BorderStroke(Dimens.hairline, palette.hairline)
    ) {
        Column(content = content)
    }
}