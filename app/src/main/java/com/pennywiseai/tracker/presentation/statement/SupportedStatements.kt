package com.pennywiseai.tracker.presentation.statement

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pennywiseai.tracker.R
import com.pennywiseai.tracker.ui.theme.Dimensions
import com.pennywiseai.tracker.ui.theme.Spacing

/** One statement the import reads: its logo (or a lettermark when none is bundled) and name. */
private data class StatementSource(
    val name: String,
    @DrawableRes val logo: Int? = null,
    val mark: String? = null,
    val markColor: Color = Color.Unspecified,
    val markBackground: Color = Color.Unspecified,
)

// The PDF parsers in data/statement, in the order people are most likely to use them.
private val SOURCES = listOf(
    StatementSource("Google Pay", mark = "G Pay", markColor = Color(0xFF1A73E8), markBackground = Color.White),
    StatementSource("super.money", mark = "s.", markColor = Color.White, markBackground = Color(0xFF5B2EE5)),
    StatementSource("SBI", logo = R.drawable.ic_brand_sbi),
    StatementSource("Axis Bank", logo = R.drawable.ic_brand_axis_bank),
    StatementSource("PhonePe", logo = R.drawable.ic_brand_phonepe),
    StatementSource("Paytm", logo = R.drawable.ic_brand_paytm),
    StatementSource("ICICI", logo = R.drawable.ic_brand_icici_bank),
    StatementSource("slice", logo = R.drawable.ic_brand_slice),
)

/** The statements the import reads, as logos. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SupportedStatementsGrid(modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
        maxItemsInEachRow = 4,
    ) {
        SOURCES.forEach { SourceTile(it) }
    }
}

@Composable
private fun SourceTile(source: StatementSource) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp)) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(if (source.logo != null) Color.White else source.markBackground),
            contentAlignment = Alignment.Center,
        ) {
            if (source.logo != null) {
                Image(
                    painter = painterResource(source.logo),
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                )
            } else {
                Text(
                    text = source.mark.orEmpty(),
                    color = source.markColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }
        }
        Text(
            text = source.name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.padding(top = Spacing.xs),
        )
    }
}

/**
 * The import, from Home's menu: what it reads, as logos, and one button. Any of them
 * works — the app tells the statement apart by itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportStatementSheet(onChoosePdf: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimensions.Padding.content)
                .padding(bottom = Spacing.lg)
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            Text(
                text = stringResource(R.string.import_statement_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            SupportedStatementsGrid()
            ChoosePdfButton(onChoosePdf)
        }
    }
}

@Composable
fun ChoosePdfButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(Dimensions.Component.buttonHeight),
        shapes = ButtonDefaults.shapes(),
    ) {
        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(Dimensions.Icon.medium))
        Text(stringResource(R.string.import_statement_select_pdf), modifier = Modifier.padding(start = Spacing.sm))
    }
}
