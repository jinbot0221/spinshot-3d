package kr.lastore.spinshot

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun CaptureFramingGuide(modifier: Modifier, accent: Color) {
    Canvas(modifier) {
        val left = size.width * 0.13f
        val right = size.width * 0.87f
        val top = size.height * 0.19f
        val bottom = size.height * 0.73f
        val cornerLength = minOf(right - left, bottom - top) * 0.14f

        fun guideLine(start: Offset, end: Offset, color: Color, width: Float) {
            drawLine(Color.Black.copy(alpha = 0.55f), start, end, width + 1.5.dp.toPx(), StrokeCap.Round)
            drawLine(color, start, end, width, StrokeCap.Round)
        }

        for (third in 1..2) {
            val x = left + (right - left) * third / 3f
            val y = top + (bottom - top) * third / 3f
            val grid = Color.White.copy(alpha = 0.68f)
            guideLine(Offset(x, top), Offset(x, bottom), grid, 1.dp.toPx())
            guideLine(Offset(left, y), Offset(right, y), grid, 1.dp.toPx())
        }

        fun corner(x: Float, y: Float, towardX: Float, towardY: Float) {
            val origin = Offset(x, y)
            guideLine(origin, Offset(x + cornerLength * towardX, y), accent, 3.dp.toPx())
            guideLine(origin, Offset(x, y + cornerLength * towardY), accent, 3.dp.toPx())
        }

        corner(left, top, 1f, 1f)
        corner(right, top, -1f, 1f)
        corner(left, bottom, 1f, -1f)
        corner(right, bottom, -1f, -1f)
    }
}

internal fun captureAngleHint(kind: String): String = when (kind) {
    "upper" -> "상품을 위에서 약 30~45° 내려다보며 같은 거리로 한 바퀴 더 돌아요."
    "front" -> "상품 정면을 향해 가운데에 서고, 모서리까지 화면에 담아요."
    "left" -> "상품의 왼쪽 면을 정면에서 담아요."
    "right" -> "상품의 오른쪽 면을 정면에서 담아요."
    "back" -> "상품 뒤쪽의 전체 모양을 담아요."
    "top" -> "상품 바로 위에서 윗면의 네 모서리나 테두리를 담아요."
    "damage" -> "흠집이 있는 위치를 먼저 담고, 휴대폰을 안정적으로 잡아 가까이 찍어요."
    "parts" -> "구성품을 펼쳐 놓고 하나씩 구분되게 담아요."
    "main" -> "상품 전체가 잘 보이는 각도를 골라 가이드 가운데에 담아요."
    else -> "상품 높이에서 같은 거리로 한 바퀴 돌며, 앞 사진과 절반 이상 겹치게 찍어요."
}

@Composable
internal fun CaptureGuideDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("상품 촬영 방법") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                GuideStep("촬영 준비", "조명이 고르게 닿는 곳에 상품을 고정하세요. 상품 전체가 구도 가이드에 여유 있게 들어오도록 맞추세요.")
                GuideStep(
                    "기본 높이 한 바퀴",
                    "같은 높이와 거리에서 한 걸음씩 이동하며 약 ${Rules.DRAFT_SUGGESTION}장을 찍으세요. 앞 사진과 상품 모습이 절반 이상 겹치게 찍습니다.",
                    R.drawable.capture_guide_level,
                    "상품과 휴대폰을 같은 높이에 두고 상품 주변을 한 바퀴 도는 그림",
                )
                GuideStep(
                    "위쪽 사선 한 바퀴",
                    "휴대폰을 높여 상품을 30~45° 내려다보며 한 바퀴 더 찍으세요. 최종 복원에는 총 ${Rules.FINAL_SUGGESTION}~60장을 권장합니다.",
                    R.drawable.capture_guide_upper,
                    "휴대폰을 높여 상품을 비스듬히 내려다보면서 한 바퀴 도는 그림",
                )
                GuideStep("상세 사진", "대표·정면·옆면·후면·윗면은 해당 분류로 찍으세요. 흠집이나 구성품은 따로 가까이 담아 두세요.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
private fun GuideStep(heading: String, guidance: String, @DrawableRes illustration: Int? = null, description: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(heading, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        if (illustration != null) {
            Image(painterResource(illustration), contentDescription = description,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        }
        Text(guidance, style = MaterialTheme.typography.bodyMedium)
    }
}
